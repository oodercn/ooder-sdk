package net.ooder.scene.registry;

import java.util.*;

import net.ooder.scene.knowledge.IntentKnowledgeConfig;

/**
 * 组件类型注册表（scene-engine 侧，数据源 = {@link IntentKnowledgeConfig}）。
 *
 * <p><b>T4-1 治理说明</b>：本类原位于 {@code net.ooder.rad.nlp.registry}，而 ooder-pro 中存在
 * **同包同名的另一实现**（`ooder-pro\...\rad\nlp\registry\ComponentTypeRegistry`，数据源为
 * JSON 资源，方法集不同）→ 两个 jar 在类路径上存在**同 FQN 重复类**：编译期各自解析本模块源码，
 * **运行期取哪个取决于 jar 顺序**，属潜在 NoSuchMethodError / 行为漂移风险。</p>
 *
 * <p>本次将 scene-engine 侧改包到 {@code net.ooder.scene.nlp.registry}，从根上消除同名冲突；
 * 同时一并清除 scene-engine 内 `net.ooder.rad.*` 的包名穿透（包层级应反映模块归属）。</p>
 */
public class ComponentTypeRegistry {

    private static final ComponentTypeRegistry INSTANCE = new ComponentTypeRegistry();

    private final Map<String, String> intentTypeMap = new HashMap<>();
    private final Map<String, String> keywordTypeMap = new HashMap<>();
    private final Map<String, String> configGeneratorTypeMap = new HashMap<>();
    private final Set<String> excludeFromLayoutUpgrade = new HashSet<>();

    private ComponentTypeRegistry() {
        IntentKnowledgeConfig config = IntentKnowledgeConfig.getInstance();
        intentTypeMap.putAll(config.getIntentTypeMap());
        keywordTypeMap.putAll(config.getKeywordTypeMap());
        configGeneratorTypeMap.putAll(config.getConfigGeneratorTypeMap());
        // 加载排除升级列表
        List<String> excludeList = config.getExcludeFromLayoutUpgrade();
        if (excludeList != null) {
            excludeFromLayoutUpgrade.addAll(excludeList);
        }
    }

    public static ComponentTypeRegistry getInstance() {
        return INSTANCE;
    }

    public String resolveComponentTypeByIntent(String intent) {
        return intentTypeMap.get(intent);
    }

    public String resolveTypeFromKeywords(String query) {
        if (query == null || query.isEmpty()) return null;
        // 按关键词长度降序匹配，确保"标签导航"(4字符)优先于"导航"(2字符)
        String matchedKeyword = null;
        String matchedType = null;
        for (Map.Entry<String, String> entry : keywordTypeMap.entrySet()) {
            if (query.contains(entry.getKey())) {
                if (matchedKeyword == null || entry.getKey().length() > matchedKeyword.length()) {
                    matchedKeyword = entry.getKey();
                    matchedType = entry.getValue();
                }
            }
        }
        System.out.println("[DIAG-KEYWORD] resolveTypeFromKeywords: query='" + query + "' → matchedKeyword='" + matchedKeyword + "' matchedType='" + matchedType + "'");
        return matchedType;
    }

    public boolean isHighConfidenceKeyword(String query, String type) {
        return true;
    }

    public boolean isKeywordTypeMoreSpecific(String query, String keywordType, String currentType) {
        return false;
    }

    public String resolveConfigGeneratorType(String componentType) {
        if (componentType == null) return null;
        return configGeneratorTypeMap.getOrDefault(componentType, componentType);
    }

    public List<String> inferFields(String query, String componentType) {
        return Collections.emptyList();
    }

    /**
     * 检查组件类型是否应排除在布局升级之外
     * （如ECharts、NavTree、SVGPaper等不应被升级为Layout）
     */
    public boolean isExcludeFromLayoutUpgrade(String componentType) {
        return excludeFromLayoutUpgrade.contains(componentType);
    }
}
