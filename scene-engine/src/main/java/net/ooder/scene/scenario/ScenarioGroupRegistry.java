package net.ooder.scene.scenario;

import net.ooder.scene.flow.constant.SceneGroupId;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 编排场景组注册中心 - 注册和管理所有编排场景组定义。
 *
 * <p>在 {@code @PostConstruct} 阶段注册6大编排场景组：</p>
 * <ol>
 *   <li>SG-UNDERSTAND (理解阶段) - 意图识别+实体建模</li>
 *   <li>SG-DESIGN (设计阶段) - 架构设计+四分离</li>
 *   <li>SG-GENERATE (生成阶段) - 配置+元数据+桥接</li>
 *   <li>SG-QUALITY (质量阶段) - 审计+校验+兜底</li>
 *   <li>SG-INTEGRATE (集成阶段) - 项目+模块+构建</li>
 *   <li>SG-WORK (工作阶段) - 跨模块集成和发布</li>
 * </ol>
 *
 * <p>流水线顺序：SG-UNDERSTAND → SG-DESIGN → SG-GENERATE → SG-QUALITY → SG-INTEGRATE</p>
 * <p>SG-WORK 为独立分支，不在标准流水线中。</p>
 *
 * @since 2.5.0
 */
@Component
public class ScenarioGroupRegistry {

    private static final Logger log = LoggerFactory.getLogger(ScenarioGroupRegistry.class);

    private final Map<String, ScenarioGroup> registry = new ConcurrentHashMap<>();

    /**
     * 注册所有编排场景组
     */
    @PostConstruct
    public void init() {
        registerUnderstandGroup();
        registerDesignGroup();
        registerGenerateGroup();
        registerQualityGroup();
        registerIntegrateGroup();
        registerWorkGroup();

        log.info("[ScenarioGroupRegistry] Registered {} scenario groups: {}",
                registry.size(), registry.keySet());
    }

    /**
     * 获取指定编排场景组
     *
     * @param groupId 编排场景组ID
     * @return 编排场景组，不存在返回 null
     */
    public ScenarioGroup getScenarioGroup(String groupId) {
        return registry.get(groupId);
    }

    /**
     * 获取所有编排场景组
     *
     * @return 不可修改的编排场景组列表
     */
    public List<ScenarioGroup> getAllScenarioGroups() {
        return Collections.unmodifiableList(new ArrayList<>(registry.values()));
    }

    /**
     * 获取所有已注册的编排场景组ID
     *
     * @return ID列表
     */
    public List<String> getAllGroupIds() {
        return new ArrayList<>(registry.keySet());
    }

    /**
     * 注册编排场景组
     *
     * @param scenarioGroup 编排场景组
     */
    public void register(ScenarioGroup scenarioGroup) {
        if (scenarioGroup != null && scenarioGroup.getGroupId() != null) {
            registry.put(scenarioGroup.getGroupId(), scenarioGroup);
            log.debug("[ScenarioGroupRegistry] Registered: {}", scenarioGroup.getGroupId());
        }
    }

    /**
     * 注销编排场景组
     *
     * @param groupId 编排场景组ID
     */
    public void unregister(String groupId) {
        registry.remove(groupId);
        log.debug("[ScenarioGroupRegistry] Unregistered: {}", groupId);
    }

    // ===== 私有注册方法 =====

    private void registerUnderstandGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.UNDERSTAND)
                .displayName("理解阶段")
                .description("意图识别与实体建模，解析用户自然语言需求")
                .stepIds(Arrays.asList(
                        "system_design",        // order=5, 条件激活
                        "intent_classification", // order=10
                        "entity_extraction",     // order=20
                        "entity_resolution"      // order=22, 条件激活
                ))
                .knowledgeGroupId(SceneGroupId.UNDERSTAND)
                .requiredCapabilities(Arrays.asList(
                        "NLP_INTENT_CLASSIFICATION",
                        "NLP_ENTITY_EXTRACTION",
                        "NLP_ENTITY_RESOLUTION"
                ))
                .parallel(true)
                .nextGroupId(SceneGroupId.DESIGN)
                .fallbackAgentId(null)
                .build());
    }

    private void registerDesignGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.DESIGN)
                .displayName("设计阶段")
                .description("架构设计与四分离，将需求转化为结构化设计")
                .stepIds(Arrays.asList(
                        "module_decomposition", // order=25, 条件激活
                        "four_separation",      // order=4 (DesignStage order)
                        "design_assembly"       // order=5 (DesignStage order)
                ))
                .knowledgeGroupId(SceneGroupId.DESIGN)
                .requiredCapabilities(Arrays.asList(
                        "DESIGN_FOUR_SEPARATION",
                        "DESIGN_MODULE_DECOMPOSITION",
                        "DESIGN_ASSEMBLY"
                ))
                .parallel(false)
                .nextGroupId(SceneGroupId.GENERATE)
                .fallbackAgentId(SceneGroupId.UNDERSTAND)
                .build());
    }

    private void registerGenerateGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.GENERATE)
                .displayName("生成阶段")
                .description("配置生成与元数据构建，将设计转化为组件配置")
                .stepIds(Arrays.asList(
                        "config_generation", // order=30
                        "skill_generation",  // order=10~20, 动态
                        "design_bridge"      // order=40, 条件激活
                ))
                .knowledgeGroupId(SceneGroupId.GENERATE)
                .requiredCapabilities(Arrays.asList(
                        "GENERATE_CONFIG",
                        "GENERATE_METADATA",
                        "DESIGN_BRIDGE"
                ))
                .parallel(true)
                .nextGroupId(SceneGroupId.QUALITY)
                .fallbackAgentId(SceneGroupId.DESIGN)
                .build());
    }

    private void registerQualityGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.QUALITY)
                .displayName("质量阶段")
                .description("四分离审计与场景校验，确保生成质量达标")
                .stepIds(Arrays.asList(
                        "llm_fallback",   // order=35, 条件激活
                        "cls_audit",      // order=45
                        "cls_validation"  // order=48
                ))
                .knowledgeGroupId(SceneGroupId.QUALITY)
                .requiredCapabilities(Arrays.asList(
                        "QUALITY_CLS_AUDIT",
                        "QUALITY_CLS_VALIDATION",
                        "QUALITY_TASK"
                ))
                .parallel(false)
                .nextGroupId(SceneGroupId.INTEGRATE)
                .fallbackAgentId(SceneGroupId.GENERATE)
                .build());
    }

    private void registerIntegrateGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.INTEGRATE)
                .displayName("集成阶段")
                .description("项目集成与构建编译，将生成结果落盘交付")
                .stepIds(Arrays.asList(
                        "project_integration",  // order=50
                        "module_integration",   // order=55, 条件激活
                        "build_genSPI",         // order=61
                        "build_genView",        // order=62
                        "build_getRepository",  // order=63
                        "build_getAgg",         // order=64
                        "build_genAPI",         // order=65
                        "build_getAggroot"      // order=66
                ))
                .knowledgeGroupId(SceneGroupId.INTEGRATE)
                .requiredCapabilities(Arrays.asList(
                        "INTEGRATE_PROJECT",
                        "INTEGRATE_MODULE",
                        "BUILD_COMPILER",
                        "BUILD_API_BINDING"
                ))
                .parallel(false)
                .nextGroupId(null) // 集成阶段是流水线终点
                .fallbackAgentId(SceneGroupId.QUALITY)
                .build());
    }

    private void registerWorkGroup() {
        register(ScenarioGroup.builder()
                .groupId(SceneGroupId.WORK)
                .displayName("工作阶段")
                .description("跨模块集成和发布支持，不走NLP管线，由ChatScene直接处理")
                .stepIds(Arrays.asList(
                        "skill_execution",
                        "config_modification",
                        "page_debug",
                        "persistence_management"
                ))
                .knowledgeGroupId(SceneGroupId.WORK)
                .requiredCapabilities(Arrays.asList(
                        "SKILL_EXECUTION",
                        "CONFIG_MODIFICATION",
                        "PAGE_DEBUG",
                        "PERSISTENCE_MANAGEMENT"
                ))
                .parallel(true)
                .nextGroupId(null)  // 独立分支，无下一组
                .fallbackAgentId(null)
                .build());
    }
}
