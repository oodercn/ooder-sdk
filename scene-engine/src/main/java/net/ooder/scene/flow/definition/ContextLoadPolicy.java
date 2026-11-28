package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.scene.flow.persistence.ContextLayer;

import java.util.*;

/**
 * 上下文装载策略 — 对齐DeepSeek缓存优化的分级装载模型。
 *
 * <h3>核心思想：</h3>
 * <ul>
 *   <li>静态层(SYSTEM/PROCESS/KNOWLEDGE) — 流程定义不变则token完全相同，最大化DeepSeek前缀缓存命中</li>
 *   <li>动态层(HISTORY/WORKING) — 按需装载，按级别控制装载量</li>
 *   <li>实例数据分级 — standard摘要/deepDesign详细/onDemand按需</li>
 * </ul>
 *
 * <h3>DeepSeek缓存规则：</h3>
 * <ul>
 *   <li>缓存从第0个token开始的前缀完全匹配才命中</li>
 *   <li>最小缓存单位64 tokens</li>
 *   <li>cache_hit按$0.014/M计费（约90%折扣）</li>
 * </ul>
 */
public class ContextLoadPolicy {

    /** 静态持久化层 — 固定前缀，缓存友好 */
    @BpmField(label = "静态层", type = "text", section = "上下文装载策略", order = 1,
              path = "contextLoadPolicy.staticLayers",
              defaultValue = "SYSTEM,PROCESS,KNOWLEDGE",
              description = "静态持久化层（缓存友好），逗号分隔的ContextLayer名",
              consumer = "ContextLoadPolicyResolver.layerScope()（仅当 definition.json 显式声明 staticLayers 时生效；未声明则回落存量层组合）",
              observeKey = "staticLayers")
    private List<ContextLayer> staticLayers = new ArrayList<>(Arrays.asList(
        ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE
    ));

    /** 动态层 — 按需装载 */
    @BpmField(label = "动态层", type = "text", section = "上下文装载策略", order = 2,
              path = "contextLoadPolicy.dynamicLayers",
              defaultValue = "HISTORY,WORKING",
              description = "动态层（按需装载），逗号分隔的ContextLayer名",
              consumer = "无运行时消费方（getDynamicLayers() 零调用方；仅参与 definition.json 序列化，运行期动态层由 loadLevels.<层>.layers 决定）",
              observeKey = "dynamicLayers", status = "orphan")
    private List<ContextLayer> dynamicLayers = new ArrayList<>(Arrays.asList(
        ContextLayer.HISTORY, ContextLayer.WORKING
    ));

    /** 装载级别配置 */
    private Map<String, LoadLevelConfig> loadLevels = new LinkedHashMap<>();

    /**
     * ★ 接线(2026-09-11)：definition.json 中<b>显式声明</b>过的级别字段键（{@code "<level>.<field>"}）。
     *
     * <p>用于区分"用户显式配置"与"工厂默认值"，运行时仅对<b>显式配置</b>的参数改变行为
     * （如 instanceDataMode），避免存量流程因默认值而从全量渲染悄悄变成截断渲染。</p>
     *
     * <p><b>判定口径（2026-09-12 修正）</b>：{@link #toMap()} 会把 level 的 5 个字段<b>全量序列化</b>进
     * definition.json，因此"键存在"<b>不能</b>作为显式依据（否则 50 个流程全部被误判为显式）。
     * 现改为：<b>与内置级别的出厂值逐字段比对，不同才算显式</b>；<b>自定义级别</b>（非 standard/deepDesign）
     * 因为其存在本身即为人为声明，故其全部键均视为显式。</p>
     */
    private transient Set<String> explicitLevelKeys = new HashSet<>();

    /** ★ 接线(2026-09-11)：definition.json 顶层<b>显式声明</b>的策略字段（口径同 {@link #explicitLevelKeys}：与出厂值不同才算） */
    private transient Set<String> explicitPolicyKeys = new HashSet<>();

    /** 该级别的该字段是否在 definition.json 中被显式声明（区分工厂默认值） */
    public boolean hasExplicitLevelKey(String levelName, String field) {
        return levelName != null && field != null && explicitLevelKeys.contains(levelName + "." + field);
    }

    /** 顶层策略字段是否被显式声明 */
    public boolean hasExplicitPolicyKey(String field) {
        return field != null && explicitPolicyKeys.contains(field);
    }

    /** 默认装载级别 */
    @BpmField(label = "默认装载级别", type = "select", defaultValue = "standard", section = "上下文装载策略", order = 3,
              path = "contextLoadPolicy.defaultLoadLevel",
              enumClass = "net.ooder.scene.flow.definition.ContextLoadPolicyResolver$LoadLevelName",
              description = "standard=标准级别 / deepDesign=深度设计级别",
              consumer = "ContextLoadPolicyResolver 默认级别选取（经 getDefaultLoadLevelName()）",
              observeKey = "defaultLoadLevel")
    private String defaultLoadLevel = "standard";

    public ContextLoadPolicy() {
        // 默认standard级别
        loadLevels.put("standard", LoadLevelConfig.standard());
        // 默认deepDesign级别
        loadLevels.put("deepDesign", LoadLevelConfig.deepDesign());
    }

    // ===== 装载级别配置 =====
    //
    // ★ KB-8 路径治理(2026-09-11)：**已移除本内部类的 `@BpmPanel` 注解**。
    //   原因：反射器会递归展开"被注册 Bean 的内部 @BpmPanel 类"（BpmPanelSchemaReflector#collectFields），
    //   于是本类的 5 个字段会以**无 path 的平铺字段**进入 proc-context 面板 —— 写入的是
    //   `data.instanceDataMode` 这类顶层键，而真实数据位于 `contextLoadPolicy.loadLevels.<层名>.<字段>`
    //   （由 {@link #fromMap}/{@link #toMap} 读写 Map，fromMap 不读平铺键）→ 编辑为静默空操作，
    //   且会在 definition.json 里残留死键。
    //   为何不直接补 path：`loadLevels` 是以**层名为键的 Map**，静态 `@BpmField.path` 无法表达"第几层"
    //   （同一个 Java 字段无法对应 standard/deepDesign 两套路径）。要真正可编辑需把持久化形态改为
    //   "带层名键的列表 + 面板 grid"，涉及 definition.json 兼容迁移 → 列入下轮（见方案 §8.4）。
    //   字段上的 @BpmField 予以保留：作为该层级配置的形状文档，供后续 UI 复用。
    public static class LoadLevelConfig {
        /** 该级别装载的上下文层 */
        @BpmField(label = "装载层", type = "text", section = "装载级别", order = 1)
        private List<ContextLayer> layers;

        /** 实例数据装载模式: summary / detail / on-demand */
        @BpmField(label = "实例数据模式", type = "select", defaultValue = "summary", section = "装载级别", order = 2,
                  enumClass = "net.ooder.scene.flow.definition.ContextLoadPolicyResolver$InstanceDataMode",
                  description = "summary=摘要（截断）/ detail=明细（全量）/ on-demand=按需（仅键名）")
        private String instanceDataMode;

        /** 最多装载的历史轮次 */
        @BpmField(label = "历史轮次", type = "number", section = "装载级别", order = 3)
        private int maxHistoryRounds;

        /** 该级别Token预算上限 */
        @BpmField(label = "Token预算", type = "number", section = "装载级别", order = 4)
        private int tokenBudget;

        /** 是否为深度设计模式（影响UI提示和工具可用性） */
        @BpmField(label = "深度设计模式", type = "checkbox", defaultValue = "false", section = "装载级别", order = 5)
        private boolean deepDesignMode;

        public LoadLevelConfig() {}

        public static LoadLevelConfig standard() {
            LoadLevelConfig config = new LoadLevelConfig();
            config.layers = Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS,
                ContextLayer.KNOWLEDGE, ContextLayer.HISTORY, ContextLayer.WORKING);
            config.instanceDataMode = "summary";
            config.maxHistoryRounds = 3;
            config.tokenBudget = 8000;
            config.deepDesignMode = false;
            return config;
        }

        public static LoadLevelConfig deepDesign() {
            LoadLevelConfig config = new LoadLevelConfig();
            config.layers = Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS,
                ContextLayer.KNOWLEDGE, ContextLayer.HISTORY, ContextLayer.WORKING);
            config.instanceDataMode = "detail";
            config.maxHistoryRounds = 10;
            config.tokenBudget = 32000;
            config.deepDesignMode = true;
            return config;
        }

        // Getters & Setters
        public List<ContextLayer> getLayers() { return layers; }
        public void setLayers(List<ContextLayer> layers) { this.layers = layers; }
        public String getInstanceDataMode() { return instanceDataMode; }
        public void setInstanceDataMode(String instanceDataMode) { this.instanceDataMode = instanceDataMode; }
        public int getMaxHistoryRounds() { return maxHistoryRounds; }
        public void setMaxHistoryRounds(int maxHistoryRounds) { this.maxHistoryRounds = maxHistoryRounds; }
        public int getTokenBudget() { return tokenBudget; }
        public void setTokenBudget(int tokenBudget) { this.tokenBudget = tokenBudget; }
        public boolean isDeepDesignMode() { return deepDesignMode; }
        public void setDeepDesignMode(boolean deepDesignMode) { this.deepDesignMode = deepDesignMode; }
    }

    // ===== 从Map构建 =====

    public static ContextLoadPolicy fromMap(Map<String, Object> map) {
        if (map == null) return new ContextLoadPolicy();
        ContextLoadPolicy policy = new ContextLoadPolicy();

        policy.staticLayers = getLayerList(map, "staticLayers",
            Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE));
        policy.dynamicLayers = getLayerList(map, "dynamicLayers",
            Arrays.asList(ContextLayer.HISTORY, ContextLayer.WORKING));

        // ★ 接线(2026-09-12)：顶层字段同样"与出厂值不同才算显式"
        //   （toMap 会全量序列化，键存在不等于人为声明）
        if (!policy.staticLayers.equals(DEFAULT_STATIC_LAYERS)) {
            policy.explicitPolicyKeys.add("staticLayers");
        }
        if (!policy.dynamicLayers.equals(DEFAULT_DYNAMIC_LAYERS)) {
            policy.explicitPolicyKeys.add("dynamicLayers");
        }

        Map<String, Object> levelsMap = getMap(map, "loadLevels");
        if (levelsMap != null) {
            policy.loadLevels = new LinkedHashMap<>();
            ContextLoadPolicy seed = new ContextLoadPolicy();
            for (Map.Entry<String, Object> entry : levelsMap.entrySet()) {
                if (entry.getValue() instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> levelMap = (Map<String, Object>) entry.getValue();
                    LoadLevelConfig loaded = loadLevelFromMap(levelMap);
                    policy.loadLevels.put(entry.getKey(), loaded);
                    // ★ 接线(2026-09-12)：记录"显式声明"的级别字段（与出厂值比对，自定义级别整体视为显式）
                    collectExplicitLevelKeys(policy, entry.getKey(), loaded, seed.loadLevels.get(entry.getKey()));
                }
            }
        }

        String defaultLevel = getStr(map, "defaultLoadLevel");
        if (defaultLevel != null) {
            policy.defaultLoadLevel = defaultLevel;
            if (!DEFAULT_DEFAULT_LEVEL.equals(defaultLevel)) {
                policy.explicitPolicyKeys.add("defaultLoadLevel");
            }
        }

        return policy;
    }

    /** 出厂默认装载层组合（与 {@link #toMap()} 无关，用于判别"显式"） */
    private static final List<ContextLayer> DEFAULT_STATIC_LAYERS =
        Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE);
    private static final List<ContextLayer> DEFAULT_DYNAMIC_LAYERS =
        Arrays.asList(ContextLayer.HISTORY, ContextLayer.WORKING);
    private static final String DEFAULT_DEFAULT_LEVEL = "standard";

    /**
     * 记录"显式声明"的级别字段键。
     *
     * @param builtin 该级别名的出厂配置（{@code null} 表示自定义级别 → 其全部键视为显式）
     */
    private static void collectExplicitLevelKeys(ContextLoadPolicy policy, String levelName,
                                                 LoadLevelConfig loaded, LoadLevelConfig builtin) {
        if (levelName == null || loaded == null) return;
        if (builtin == null) {
            // 自定义级别：存在即人为声明
            policy.explicitLevelKeys.add(levelName + ".layers");
            policy.explicitLevelKeys.add(levelName + ".instanceDataMode");
            policy.explicitLevelKeys.add(levelName + ".maxHistoryRounds");
            policy.explicitLevelKeys.add(levelName + ".tokenBudget");
            policy.explicitLevelKeys.add(levelName + ".deepDesignMode");
            return;
        }
        if (!Objects.equals(loaded.getLayers(), builtin.getLayers())) {
            policy.explicitLevelKeys.add(levelName + ".layers");
        }
        if (!Objects.equals(loaded.getInstanceDataMode(), builtin.getInstanceDataMode())) {
            policy.explicitLevelKeys.add(levelName + ".instanceDataMode");
        }
        if (loaded.getMaxHistoryRounds() != builtin.getMaxHistoryRounds()) {
            policy.explicitLevelKeys.add(levelName + ".maxHistoryRounds");
        }
        if (loaded.getTokenBudget() != builtin.getTokenBudget()) {
            policy.explicitLevelKeys.add(levelName + ".tokenBudget");
        }
        if (loaded.isDeepDesignMode() != builtin.isDeepDesignMode()) {
            policy.explicitLevelKeys.add(levelName + ".deepDesignMode");
        }
    }

    private static LoadLevelConfig loadLevelFromMap(Map<String, Object> map) {
        LoadLevelConfig config = new LoadLevelConfig();
        config.setLayers(getLayerList(map, "layers",
            Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE, ContextLayer.HISTORY, ContextLayer.WORKING)));
        config.setInstanceDataMode(getStr(map, "instanceDataMode", "summary"));
        config.setMaxHistoryRounds(getInt(map, "maxHistoryRounds", 3));
        config.setTokenBudget(getInt(map, "tokenBudget", 8000));
        config.setDeepDesignMode(getBool(map, "deepDesignMode", false));
        return config;
    }

    /** 转为Map（用于序列化到definition.json） */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("staticLayers", layerNames(staticLayers));
        map.put("dynamicLayers", layerNames(dynamicLayers));

        Map<String, Object> levelsMap = new LinkedHashMap<>();
        for (Map.Entry<String, LoadLevelConfig> entry : loadLevels.entrySet()) {
            levelsMap.put(entry.getKey(), loadLevelToMap(entry.getValue()));
        }
        map.put("loadLevels", levelsMap);
        map.put("defaultLoadLevel", defaultLoadLevel);

        return map;
    }

    private Map<String, Object> loadLevelToMap(LoadLevelConfig config) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("layers", layerNames(config.getLayers()));
        map.put("instanceDataMode", config.getInstanceDataMode());
        map.put("maxHistoryRounds", config.getMaxHistoryRounds());
        map.put("tokenBudget", config.getTokenBudget());
        map.put("deepDesignMode", config.isDeepDesignMode());
        return map;
    }

    // ===== 便捷方法 =====

    /** 获取指定级别的配置，不存在则返回standard */
    /** 默认装载级别<b>名称</b>（注意：{@link #getDefaultLoadLevel()} 返回的是该级别的参数对象） */
    public String getDefaultLoadLevelName() { return defaultLoadLevel; }

    public LoadLevelConfig getLoadLevel(String levelName) {
        LoadLevelConfig config = loadLevels.get(levelName);
        return config != null ? config : loadLevels.getOrDefault("standard", LoadLevelConfig.standard());
    }

    /** 获取默认装载级别 */
    public LoadLevelConfig getDefaultLoadLevel() {
        return getLoadLevel(defaultLoadLevel);
    }

    // ===== Getters & Setters =====

    public List<ContextLayer> getStaticLayers() { return staticLayers; }
    public void setStaticLayers(List<ContextLayer> staticLayers) { this.staticLayers = staticLayers; }
    public List<ContextLayer> getDynamicLayers() { return dynamicLayers; }
    public void setDynamicLayers(List<ContextLayer> dynamicLayers) { this.dynamicLayers = dynamicLayers; }
    public Map<String, LoadLevelConfig> getLoadLevels() { return loadLevels; }
    public void setLoadLevels(Map<String, LoadLevelConfig> loadLevels) { this.loadLevels = loadLevels; }

    // ===== 工具方法 =====

    private static String getStr(Map<String, Object> m, String k) { return getStr(m, k, null); }
    private static String getStr(Map<String, Object> m, String k, String def) {
        Object v = m.get(k); return v != null ? v.toString() : def;
    }
    private static Integer getInt(Map<String, Object> m, String k, int def) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).intValue() : def;
    }
    private static boolean getBool(Map<String, Object> m, String k, boolean def) {
        Object v = m.get(k); return v instanceof Boolean ? (Boolean)v : def;
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> getMap(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Map ? (Map<String, Object>) v : null;
    }
    private static List<ContextLayer> getLayerList(Map<String, Object> m, String k, List<ContextLayer> def) {
        Object v = m.get(k);
        if (v instanceof List) {
            List<ContextLayer> layers = new ArrayList<>();
            for (Object item : (List<?>) v) {
                try { layers.add(ContextLayer.valueOf(item.toString())); } catch (Exception e) { /* skip */ }
            }
            return layers.isEmpty() ? def : layers;
        }
        return def;
    }
    private static List<String> layerNames(List<ContextLayer> layers) {
        List<String> names = new ArrayList<>();
        for (ContextLayer l : layers) names.add(l.name()); // 使用枚举大写名匹配JSON
        return names;
    }
}
