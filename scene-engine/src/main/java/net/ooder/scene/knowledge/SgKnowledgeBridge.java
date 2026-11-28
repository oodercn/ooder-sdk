package net.ooder.scene.knowledge;

import net.ooder.scene.flow.constant.SceneGroupId;
import net.ooder.scene.skill.knowledge.SceneGroupKnowledgeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.knowledge.SgKnowledgeBridge;

/**
 * SG知识桥接适配器 — 将SceneGroupKnowledgeService的知识配置桥接到IntentKnowledgeConfig。
 * <p>
 * 设计目标：逐步替代IntentKnowledgeConfig直接读取JSON文件的模式，
 * 通过SG接口统一获取知识，实现知识源的配置化和可扩展性。
 * <p>
 * 桥接策略：
 * 1. IntentKnowledgeConfig仍作为内部缓存和快速查询的载体
 * 2. SgKnowledgeBridge从SG接口获取知识并注入到IntentKnowledgeConfig
 * 3. 未通过SG获取到的知识项降级回IntentKnowledgeConfig的本地JSON
 * 4. 支持运行时刷新（SG配置变更时调用refresh()同步）
 *
 * @since 2.5.0
 */
public class SgKnowledgeBridge {

    private static final Logger log = LoggerFactory.getLogger(SgKnowledgeBridge.class);

    private final SceneGroupKnowledgeService sgService;
    private final IntentKnowledgeConfig localConfig;
    private final Set<String> bridgedKeys = ConcurrentHashMap.newKeySet();
    private volatile boolean initialized = false;

    // ★ SG组到字段映射 — 知识已从独立文件拆解到各SG组，主读取从SG核心6组获取
    private static final Map<String, List<String>> SG_FIELD_MAPPING = new LinkedHashMap<>();
    static {
        SG_FIELD_MAPPING.put(SceneGroupId.UNDERSTAND, Arrays.asList(
            "intentKeywords", "buildLevelKeywords", "sceneRouting", "textPatterns", "firstRoundGuard",
            "capabilityInference", "chartSemantic"
        ));
        SG_FIELD_MAPPING.put(SceneGroupId.DESIGN, Arrays.asList(
            "componentTypeMapping", "sceneDispatch", "designReasoning", "viewTypeMappings",
            "svgpaperTemplates", "scenarioSteps", "componentDefaults",
            "svgIntent", "deepLayout", "sceneRegistry"
        ));
        SG_FIELD_MAPPING.put(SceneGroupId.GENERATE, Arrays.asList(
            "fieldSemantic", "fallbackConfig", "promptTemplates",
            "formLayoutTemplates", "navViewTemplates", "gridTemplates", "galleryTemplates",
            "chartTemplates", "treeTemplates",
            "interactionLevels", "buildPhases", "llmInteractionMode"
        ));
        SG_FIELD_MAPPING.put(SceneGroupId.QUALITY, Arrays.asList(
            "validation", "lowQualityDetection", "userStories",
            "buildModeValidation", "persistenceLayerValidation", "workModeValidation",
            "debugAudit"
        ));
        SG_FIELD_MAPPING.put(SceneGroupId.INTEGRATE, Arrays.asList(
            "workModeStepMapping", "dataFlywheel", "integrationPatterns",
            "sceneInternalization", "crossModeBridge", "persistenceTemplates",
            "nodeTypeMapping", "orchestrationPatterns", "persistenceKnowledge"
        ));
        SG_FIELD_MAPPING.put(SceneGroupId.WORK, Arrays.asList(
            "intentKeywords", "roleBasedAccess", "collaborationKnowledge",
            "executionDispatch", "intentRouting",
            "bpmTemplates", "trustProgression",
            "bpmProcess", "configManage", "skillPlugin", "bpmDesigner"
        ));
        // ★ 扩展SG组：独立知识库文件（保留注册仅向后兼容降级读取，权威数据已在各核心SG组中）
        SG_FIELD_MAPPING.put("SG-DICTIONARY", Arrays.asList(
            "capabilityInference", "chartSemantic", "svgIntent", "deepLayout",
            "bpmProcess", "configManage", "skillPlugin", "debugAudit",
            "persistence", "fieldSemantic", "sceneRegistry", "bpmDesigner",
            "formLayoutTemplates", "navViewTemplates", "gridTemplates", "galleryTemplates",
            "chartTemplates", "treeTemplates", "svgpaperTemplates", "bpmTemplates",
            "groupTemplates", "tabsTemplates", "buttonViewsTemplates", "containerTemplates"
        ));
        SG_FIELD_MAPPING.put("SG-ORCHESTRATION", Arrays.asList(
            "orchestrationPatterns", "buildLevels", "buildTiers", "scenarioGroups",
            "nodeTypeMapping"
        ));
        SG_FIELD_MAPPING.put("SG-VIEW-DEFAULTS", Arrays.asList(
            "grid", "gallery", "chart", "tree", "group", "tabs", "buttonViews",
            "svgpaper", "container", "form", "navtree", "buttonlayout", "shared"
        ));
        SG_FIELD_MAPPING.put("SG-INTERACTION", Arrays.asList(
            "interactionLevels", "buildPhases", "llmInteractionMode", "trustProgression"
        ));
    }

    public SgKnowledgeBridge(SceneGroupKnowledgeService sgService, IntentKnowledgeConfig localConfig) {
        this.sgService = sgService;
        this.localConfig = localConfig != null ? localConfig : IntentKnowledgeConfig.getInstance();
    }

    /**
     * 初始化桥接：从SG加载知识并注入到IntentKnowledgeConfig
     */
    public synchronized void initialize() {
        if (initialized) {
            return;
        }
        try {
            for (Map.Entry<String, List<String>> entry : SG_FIELD_MAPPING.entrySet()) {
                String groupId = entry.getKey();
                List<String> fields = entry.getValue();
                try {
                    Map<String, Object> sgConfig = sgService.getKnowledgeConfig(groupId);
                    if (sgConfig != null && !sgConfig.isEmpty()) {
                        for (String field : fields) {
                            if (sgConfig.containsKey(field)) {
                                bridgedKeys.add(groupId + "." + field);
                                log.debug("[SgKnowledgeBridge] 已桥接: {}.{}", groupId, field);
                            }
                        }
                        log.info("[SgKnowledgeBridge] 已加载SG组: {}, 字段数={}", groupId, sgConfig.size());
                    }
                } catch (Exception e) {
                    log.warn("[SgKnowledgeBridge] 加载SG组失败: {}, 降级到本地配置: {}", groupId, e.getMessage());
                }
            }
            initialized = true;
            log.info("[SgKnowledgeBridge] 初始化完成, 已桥接{}个字段", bridgedKeys.size());
        } catch (Exception e) {
            log.error("[SgKnowledgeBridge] 初始化失败: {}", e.getMessage());
        }
    }

    /**
     * 从SG获取指定组的指定字段值
     * 降级策略：SG无结果时返回null，调用方应回退到IntentKnowledgeConfig
     */
    @SuppressWarnings("unchecked")
    public <T> T getFromSg(String groupId, String field, Class<T> type) {
        if (sgService == null) {
            return null;
        }
        try {
            Map<String, Object> config = sgService.getKnowledgeConfig(groupId);
            if (config != null && config.containsKey(field)) {
                Object value = config.get(field);
                if (type.isInstance(value)) {
                    return (T) value;
                }
            }
        } catch (Exception e) {
            log.debug("[SgKnowledgeBridge] SG查询失败: {}.{}, 降级: {}", groupId, field, e.getMessage());
        }
        return null;
    }

    /**
     * 获取SG知识配置的完整Map（用于直接注入IntentKnowledgeConfig）
     */
    public Map<String, Object> getSgConfig(String groupId) {
        if (sgService == null) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> config = sgService.getKnowledgeConfig(groupId);
            return config != null ? config : Collections.emptyMap();
        } catch (Exception e) {
            log.debug("[SgKnowledgeBridge] SG配置获取失败: {}, 降级", groupId);
            return Collections.emptyMap();
        }
    }

    /**
     * 刷新指定SG组的知识（SG配置变更后调用）
     */
    public void refresh(String groupId) {
        if (sgService != null) {
            sgService.refresh(groupId);
            log.info("[SgKnowledgeBridge] 已刷新SG组: {}", groupId);
        }
    }

    /**
     * 刷新所有SG组知识
     */
    public void refreshAll() {
        if (sgService != null) {
            sgService.refreshAll();
            // 重新初始化桥接
            initialized = false;
            initialize();
            log.info("[SgKnowledgeBridge] 已刷新所有SG组");
        }
    }

    /**
     * 检查指定字段是否已通过SG桥接
     */
    public boolean isBridged(String groupId, String field) {
        return bridgedKeys.contains(groupId + "." + field);
    }

    /**
     * 获取所有已桥接的字段
     */
    public Set<String> getBridgedKeys() {
        return Collections.unmodifiableSet(bridgedKeys);
    }

    /**
     * 获取SG服务是否可用
     */
    public boolean isSgAvailable() {
        return sgService != null;
    }

    /**
     * 获取SG到IntentKnowledgeConfig字段的映射表
     */
    public static Map<String, List<String>> getSgFieldMapping() {
        return Collections.unmodifiableMap(SG_FIELD_MAPPING);
    }
}
