package net.ooder.bpm.metadata.enums;

import net.ooder.bpm.metadata.definition.GuardConfig;

import java.util.*;

/**
 * 流程分类配置画像 — 每个ProcessClassification对应一套默认配置。
 *
 * <p>将散落在各处的"按分类if/else"硬编码统一收敛到此处。</p>
 *
 * <h3>职责：</h3>
 * <ul>
 *   <li>守卫默认值 — 不同分类有不同的LLM轮次/Token/重试上限</li>
 *   <li>插件集映射 — 前端面板根据分类加载不同的插件集</li>
 *   <li>引擎类型偏好 — 分类决定使用LOCAL还是REMOTE引擎</li>
 *   <li>上下文装载策略偏好 — 分类决定上下文装载深度</li>
 * </ul>
 */
public class ClassificationProfile {

    private final ProcessClassification classification;
    private final GuardConfig defaultGuardConfig;
    private final List<String> pluginSet;
    private final EnginePreference enginePreference;
    private final ContextPreference contextPreference;
    private final List<String> elementGroups;       // ★ 该分类下可用的元素组
    private final PhaseConfig phaseConfig;           // ★ 阶段配置（原 swimlaneConfig）
    private final boolean allowSubprocess;          // ★ 是否允许子流程节点
    private final boolean allowCallActivity;        // ★ 是否允许流程跳转节点
    // ★ T10: 插件装载配置 — 为每个插件提供 enable/order/params 细粒度控制
    //   pluginConfigs 为空时，退化到 pluginSet（全部启用，order=列表序号）
    private final Map<String, PluginLoadConfig> pluginConfigs;

    // ===== 偏好枚举 =====

    public enum EnginePreference {
        /** 本地JVM内执行 — 适合高频、短时、需即时响应的场景 */
        LOCAL,
        /** 远程跨节点执行 — 适合长时、需持久化、审批流的场景 */
        REMOTE,
        /** 本地优先、远程降级 — 默认策略 */
        LOCAL_PREFERRED
    }

    public enum ContextPreference {
        /** 轻量上下文 — pipeline/场景编排类，快速装载 */
        LIGHTWEIGHT,
        /** 标准上下文 — 默认 */
        STANDARD,
        /** 深度上下文 — 专利审查/深度设计等需要大量知识注入的场景 */
        DEEP
    }

    // ===== 阶段配置 =====

    /**
     * 阶段配置 — 替代原 SwimlaneConfig。
     * 定义流程分类的默认阶段划分，每个阶段对应流程执行的一个逻辑阶段。
     */
    public static class PhaseConfig {
        /** 是否启用阶段 */
        private final boolean phaseEnabled;
        /** 阶段方向: vertical(竖排,时间轴从上到下) */
        private final String phaseOrientation;
        /** 默认阶段列表 */
        private final List<PhaseDef> defaultPhases;
        /** 是否允许用户自定义添加阶段 */
        private final boolean allowCustomPhases;
        /** 标签位置: left(最左侧) */
        private final String phaseLabelPosition;

        public PhaseConfig(boolean phaseEnabled, String phaseOrientation,
                              List<PhaseDef> defaultPhases,
                              boolean allowCustomPhases, String phaseLabelPosition) {
            this.phaseEnabled = phaseEnabled;
            this.phaseOrientation = phaseOrientation;
            this.defaultPhases = defaultPhases != null ? Collections.unmodifiableList(defaultPhases) : Collections.emptyList();
            this.allowCustomPhases = allowCustomPhases;
            this.phaseLabelPosition = phaseLabelPosition;
        }

        public static PhaseConfig disabled() {
            return new PhaseConfig(false, "vertical", null, false, "left");
        }

        public static PhaseConfig enabled(boolean allowCustom, PhaseDef... phases) {
            return new PhaseConfig(true, "vertical", Arrays.asList(phases), allowCustom, "left");
        }

        public boolean isPhaseEnabled() { return phaseEnabled; }
        public String getPhaseOrientation() { return phaseOrientation; }
        public List<PhaseDef> getDefaultPhases() { return defaultPhases; }
        public boolean isAllowCustomPhases() { return allowCustomPhases; }
        public String getPhaseLabelPosition() { return phaseLabelPosition; }

        /** @deprecated 使用 isPhaseEnabled() */
        @Deprecated
        public boolean isEnabled() { return phaseEnabled; }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("phaseEnabled", phaseEnabled);
            map.put("phaseOrientation", phaseOrientation);
            map.put("allowCustomPhases", allowCustomPhases);
            map.put("phaseLabelPosition", phaseLabelPosition);
            List<Map<String, Object>> phaseList = new ArrayList<>();
            for (PhaseDef phase : defaultPhases) {
                phaseList.add(phase.toMap());
            }
            map.put("defaultPhases", phaseList);
            return map;
        }
    }

    // ===== 阶段定义 =====

    /**
     * 阶段定义 — 替代原 SwimlaneDef。
     * 每个阶段包含ID、显示名称、颜色、图标、排序和允许的活动类型。
     */
    public static class PhaseDef {
        private final String phaseId;
        private final String displayName;
        private final String phaseColor;
        private final int phaseOrder;
        private final String icon;
        private final List<String> allowedActivityTypes;

        public PhaseDef(String phaseId, String displayName, String phaseColor, int phaseOrder, String icon, String... allowedTypes) {
            this.phaseId = phaseId;
            this.displayName = displayName;
            this.phaseColor = phaseColor;
            this.phaseOrder = phaseOrder;
            this.icon = icon;
            this.allowedActivityTypes = allowedTypes != null ? Collections.unmodifiableList(Arrays.asList(allowedTypes)) : Collections.emptyList();
        }

        public String getPhaseId() { return phaseId; }
        public String getDisplayName() { return displayName; }
        public String getPhaseColor() { return phaseColor; }
        public int getPhaseOrder() { return phaseOrder; }
        public String getIcon() { return icon; }
        public List<String> getAllowedActivityTypes() { return allowedActivityTypes; }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("phaseId", phaseId);
            map.put("displayName", displayName);
            map.put("phaseColor", phaseColor);
            map.put("phaseOrder", phaseOrder);
            map.put("icon", icon);
            map.put("allowedActivityTypes", allowedActivityTypes);
            return map;
        }
    }

    // ===== 已弃用的泳道配置（为向后兼容保留） =====

    /** @deprecated 使用 PhaseConfig */
    @Deprecated
    public static class SwimlaneConfig {
        private final boolean enabled;
        private final String orientation;
        private final List<SwimlaneDef> defaultLanes;
        private final boolean allowCustomLanes;
        private final String labelPosition;

        public SwimlaneConfig(boolean enabled, String orientation, List<SwimlaneDef> defaultLanes, boolean allowCustomLanes, String labelPosition) {
            this.enabled = enabled;
            this.orientation = orientation;
            this.defaultLanes = defaultLanes != null ? Collections.unmodifiableList(defaultLanes) : Collections.emptyList();
            this.allowCustomLanes = allowCustomLanes;
            this.labelPosition = labelPosition;
        }

        public static SwimlaneConfig disabled() { return new SwimlaneConfig(false, "vertical", null, false, "left"); }
        public static SwimlaneConfig vertical(boolean allowCustom, SwimlaneDef... lanes) { return new SwimlaneConfig(true, "vertical", Arrays.asList(lanes), allowCustom, "left"); }
        public boolean isEnabled() { return enabled; }
        public String getOrientation() { return orientation; }
        public List<SwimlaneDef> getDefaultLanes() { return defaultLanes; }
        public boolean isAllowCustomLanes() { return allowCustomLanes; }
        public String getLabelPosition() { return labelPosition; }
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("enabled", enabled); map.put("orientation", orientation);
            map.put("allowCustomLanes", allowCustomLanes); map.put("labelPosition", labelPosition);
            List<Map<String, Object>> laneList = new ArrayList<>();
            for (SwimlaneDef lane : defaultLanes) laneList.add(lane.toMap());
            map.put("defaultLanes", laneList);
            return map;
        }
    }

    /** @deprecated 使用 PhaseDef */
    @Deprecated
    public static class SwimlaneDef {
        private final String id; private final String name; private final String color;
        private final int order; private final List<String> allowedActivityTypes;
        public SwimlaneDef(String id, String name, String color, int order, String... allowedTypes) {
            this.id = id; this.name = name; this.color = color; this.order = order;
            this.allowedActivityTypes = allowedTypes != null ? Collections.unmodifiableList(Arrays.asList(allowedTypes)) : Collections.emptyList();
        }
        public String getId() { return id; } public String getName() { return name; }
        public String getColor() { return color; } public int getOrder() { return order; }
        public List<String> getAllowedActivityTypes() { return allowedActivityTypes; }
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id); map.put("name", name); map.put("color", color);
            map.put("order", order); map.put("allowedActivityTypes", allowedActivityTypes);
            return map;
        }
    }

    // ===== T10: 插件装载配置 =====

    /**
     * 单个插件的装载配置 — 允许按分类细化控制每个插件的启用/顺序/参数。
     *
     * <p>由 ClassificationProfile.pluginConfigs 持有，key=pluginId。</p>
     */
    public static class PluginLoadConfig {
        private final String pluginId;
        private final boolean enabled;
        private final int order;
        private final Map<String, Object> params;

        public PluginLoadConfig(String pluginId, boolean enabled, int order, Map<String, Object> params) {
            this.pluginId = pluginId;
            this.enabled = enabled;
            this.order = order;
            this.params = params != null ? Collections.unmodifiableMap(params) : Collections.emptyMap();
        }

        /** 默认启用配置（order=0，无参数） */
        public static PluginLoadConfig enabled(String pluginId) {
            return new PluginLoadConfig(pluginId, true, 0, null);
        }

        /** 指定顺序的启用配置 */
        public static PluginLoadConfig ordered(String pluginId, int order) {
            return new PluginLoadConfig(pluginId, true, order, null);
        }

        /** 禁用配置 */
        public static PluginLoadConfig disabled(String pluginId) {
            return new PluginLoadConfig(pluginId, false, 0, null);
        }

        public String getPluginId() { return pluginId; }
        public boolean isEnabled() { return enabled; }
        public int getOrder() { return order; }
        public Map<String, Object> getParams() { return params; }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("pluginId", pluginId);
            map.put("enabled", enabled);
            map.put("order", order);
            map.put("params", params);
            return map;
        }
    }

    // ===== 构造 =====

    private ClassificationProfile(ProcessClassification classification,
                                   GuardConfig defaultGuardConfig,
                                   List<String> pluginSet,
                                   EnginePreference enginePreference,
                                   ContextPreference contextPreference,
                                   List<String> elementGroups,
                                   PhaseConfig phaseConfig,
                                   boolean allowSubprocess,
                                   boolean allowCallActivity,
                                   Map<String, PluginLoadConfig> pluginConfigs) {
        this.classification = classification;
        this.defaultGuardConfig = defaultGuardConfig;
        this.pluginSet = Collections.unmodifiableList(pluginSet);
        this.enginePreference = enginePreference;
        this.contextPreference = contextPreference;
        this.elementGroups = Collections.unmodifiableList(elementGroups);
        this.phaseConfig = phaseConfig;
        this.allowSubprocess = allowSubprocess;
        this.allowCallActivity = allowCallActivity;
        this.pluginConfigs = pluginConfigs != null
            ? Collections.unmodifiableMap(pluginConfigs) : Collections.emptyMap();
    }

    // ===== 全量画像注册表 =====

    private static final Map<ProcessClassification, ClassificationProfile> REGISTRY = new EnumMap<>(ProcessClassification.class);

    // ★ T10: 运行时插件配置覆盖 — 允许通过API动态调整某分类下插件的 enable/order/params，
    //   而无需修改静态注册表。key=classification → (key=pluginId → PluginLoadConfig)
    private static final Map<ProcessClassification, Map<String, PluginLoadConfig>> PLUGIN_CONFIG_OVERRIDES =
        new EnumMap<>(ProcessClassification.class);

    static {
        // ──────── 编排型分类 ────────

        register(ProcessClassification.PIPELINE, builder()
            .guardConfig(guard(50, 40, 300000, 250000, 2, false,
                               3, 5, 0, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "pipeline-step")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "quality_gate", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(true).allowCallActivity(false)
        );

        register(ProcessClassification.SCENARIO, builder()
            .guardConfig(guard(80, 60, 400000, 350000, 3, false,
                               5, 5, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "scene-basic", "scene-control", "scene-params",
                       "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "quality_gate", "agent_task")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_input",   "输入", "#4FC3F7", 1, "ri-download-line", "REQUIREMENT_ANALYSIS", "INTENT_RECOGNITION"),
                new PhaseDef("phase_process", "处理", "#81C784", 2, "ri-refresh-line", "ARCHITECTURE_DESIGN", "FOUR_SEPARATION", "DESIGN_ASSEMBLY"),
                new PhaseDef("phase_output",  "输出", "#FFB74D", 3, "ri-upload-line", "CONFIG_GENERATION", "DESIGN_BRIDGE", "PROJECT_INTEGRATION")
            ))
            .allowSubprocess(true).allowCallActivity(true)
        );

        register(ProcessClassification.BUILD, builder()
            .guardConfig(guard(60, 50, 350000, 300000, 2, false,
                               3, 5, 0, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "pipeline-step")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "decision", "basic_task", "engineering_build", "agent_task")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_design", "设计层", "#4FC3F7", 1, "ri-pencil-ruler-line", "MODULE_INTEGRATION", "BUILD_SPI"),
                new PhaseDef("phase_code",   "代码层", "#81C784", 2, "ri-code-line", "BUILD_VIEW", "BUILD_REPOSITORY", "BUILD_API"),
                new PhaseDef("phase_data",   "数据层", "#FFB74D", 3, "ri-database-line", "BUILD_AGGREGATE", "BUILD_AGGROOT")
            ))
            .allowSubprocess(true).allowCallActivity(false)
        );

        register(ProcessClassification.BPM, builder()
            .guardConfig(guard(200, 160, 800000, 700000, 5, false,
                               3, 10, 2, 64000, 128000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-flow", "activity-right",
                       "activity-form", "human-confirm", "human-task", "gateway-config",
                       "activity-advanced", "route-basic", "route-condition")
            .enginePreference(EnginePreference.REMOTE)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "task", "subprocess_call", "quality_gate")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_init",   "发起", "#4FC3F7", 1, "ri-send-plane-line", "HUMAN_TASK", "HUMAN_AGENT"),
                new PhaseDef("phase_review", "审批", "#81C784", 2, "ri-check-double-line", "HUMAN_AGENT", "APPROVAL_GATE"),
                new PhaseDef("phase_exec",   "执行", "#FFB74D", 3, "ri-play-circle-line", "TASK", "SERVICE", "LLM_AGENT"),
                new PhaseDef("phase_end",    "归档", "#A1887F", 4, "ri-archive-line", "SCRIPT")
            ))
            .allowSubprocess(true).allowCallActivity(true)
        );

        register(ProcessClassification.SKILL_ORCHESTRATION, builder()
            .guardConfig(guard(100, 80, 500000, 400000, 3, false,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "agent-config", "agent-a2ui", "agent-llm",
                       "agent-event", "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "skill_orchestration", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(true).allowCallActivity(false)
        );

        register(ProcessClassification.HARNESS, builder()
            .guardConfig(guard(150, 120, 600000, 500000, 5, false,
                               5, 10, 3, 64000, 128000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "agent-config", "agent-llm", "agent-event",
                       "harness-config", "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "basic_task", "quality_gate", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.CRUD, builder()
            .guardConfig(guard(40, 30, 200000, 160000, 1, false,
                               2, 3, 0, 16000, 32000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-form", "activity-advanced",
                       "crud-config")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "basic_task", "crud_elements")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        // ──────── 领域型分类 ────────

        register(ProcessClassification.INTENT_DISPATCH, builder()
            .guardConfig(guard(30, 25, 150000, 120000, 1, false,
                               2, 3, 0, 16000, 32000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.UI_DESIGN, builder()
            .guardConfig(guard(100, 80, 500000, 400000, 3, true,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "pipeline-step")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(true).allowCallActivity(true)
        );

        register(ProcessClassification.DEEP_DESIGN, builder()
            .guardConfig(guard(200, 160, 800000, 700000, 5, true,
                               5, 10, 2, 64000, 128000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "pipeline-step")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "quality_gate", "agent_task")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_analysis", "分析", "#4FC3F7", 1, "ri-search-line", "REQUIREMENT_ANALYSIS", "ENTITY_MODELING"),
                new PhaseDef("phase_design",   "设计", "#81C784", 2, "ri-draft-line", "ARCHITECTURE_DESIGN", "FOUR_SEPARATION"),
                new PhaseDef("phase_build",    "构建", "#FFB74D", 3, "ri-hammer-line", "DESIGN_ASSEMBLY", "CONFIG_GENERATION")
            ))
            .allowSubprocess(true).allowCallActivity(true)
        );

        register(ProcessClassification.PERSISTENCE_LAYER, builder()
            .guardConfig(guard(80, 60, 400000, 350000, 2, false,
                               3, 5, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-service", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "basic_task", "engineering_build", "agent_task")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_entity", "实体层", "#4FC3F7", 1, "ri-database-2-line", "BUILD_SPI", "BUILD_AGGROOT"),
                new PhaseDef("phase_repo",   "仓储层", "#81C784", 2, "ri-storage-line", "BUILD_REPOSITORY", "BUILD_API"),
                new PhaseDef("phase_view",   "视图层", "#FFB74D", 3, "ri-window-line", "BUILD_VIEW", "BUILD_AGGREGATE")
            ))
            .allowSubprocess(true).allowCallActivity(false)
        );

        register(ProcessClassification.PATENT_EXAMINATION, builder()
            .guardConfig(guard(300, 250, 1000000, 800000, 5, true,
                               5, 15, 3, 128000, 256000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "pipeline-step")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "quality_gate", "agent_task")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_form",          "形式审查", "#4FC3F7", 1, "ri-file-search-line", "TASK", "SERVICE"),
                new PhaseDef("phase_substantive",   "实质审查", "#81C784", 2, "ri-search-eye-line", "LLM_AGENT", "AGENT_TASK"),
                new PhaseDef("phase_decision",      "决定",     "#FFB74D", 3, "ri-gavel-line", "HUMAN_AGENT", "APPROVAL_GATE")
            ))
            .allowSubprocess(true).allowCallActivity(true)
        );

        register(ProcessClassification.PAGE_DEBUG, builder()
            .guardConfig(guard(50, 40, 200000, 160000, 2, false,
                               3, 5, 0, 16000, 32000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.CONFIG_MANAGEMENT, builder()
            .guardConfig(guard(40, 30, 200000, 160000, 1, false,
                               2, 3, 0, 16000, 32000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-advanced")
            .enginePreference(EnginePreference.LOCAL)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.BPM_ORCHESTRATION, builder()
            .guardConfig(guard(100, 80, 500000, 400000, 3, false,
                               3, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "activity-flow", "activity-right",
                       "activity-form", "activity-advanced", "route-basic", "route-condition")
            .enginePreference(EnginePreference.REMOTE)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "task", "subprocess_call", "quality_gate")
            .phaseConfig(PhaseConfig.enabled(true,
                new PhaseDef("phase_design", "设计", "#4FC3F7", 1, "ri-pencil-ruler-line", "TASK", "SERVICE"),
                new PhaseDef("phase_review", "评审", "#81C784", 2, "ri-team-line", "HUMAN_AGENT", "APPROVAL_GATE"),
                new PhaseDef("phase_deploy", "部署", "#FFB74D", 3, "ri-rocket-line", "SCRIPT", "SERVICE")
            ))
            .allowSubprocess(true).allowCallActivity(true)
        );

        // ──────── 编排型分类(补充) ────────

        register(ProcessClassification.KNOWLEDGE, builder()
            .guardConfig(guard(100, 80, 500000, 400000, 3, false,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        // ──────── BF系列: 业务场景简化流程 (2026-08-01) ────────

        register(ProcessClassification.DATA_ANALYSIS, builder()
            .guardConfig(guard(50, 40, 300000, 250000, 2, false,
                               3, 5, 0, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "decision", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.HR_MANAGEMENT, builder()
            .guardConfig(guard(60, 50, 350000, 300000, 2, false,
                               3, 5, 0, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables", "process-rightGroups",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "activity-form", "human-confirm", "human-task")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.STANDARD)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(true).allowCallActivity(false)
        );

        register(ProcessClassification.PATENT_APPLICATION, builder()
            .guardConfig(guard(80, 60, 400000, 350000, 3, false,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "human-confirm")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "basic_task", "agent_task", "quality_gate")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.DOCUMENT_LIBRARY, builder()
            .guardConfig(guard(100, 80, 500000, 400000, 3, false,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "basic_task", "agent_task")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        register(ProcessClassification.APPROVAL_FLOW, builder()
            .guardConfig(guard(30, 20, 200000, 150000, 1, false,
                               2, 3, 0, 16000, 32000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables",
                       "activity-basic", "activity-form", "human-confirm", "human-task",
                       "route-basic", "route-condition")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.LIGHTWEIGHT)
            .elementGroups("boundary", "decision", "basic_task", "business_activity")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(false).allowCallActivity(false)
        );

        // ──────── 财务流程 (2026-09-02)：业务流水日报/业务付款导出/开票回款对账 ────────
        register(ProcessClassification.FINANCE, builder()
            .guardConfig(guard(80, 60, 400000, 320000, 3, false,
                               5, 8, 1, 32000, 64000))
            .pluginSet("process-basic", "process-startEnd", "process-timing",
                       "process-listeners", "process-variables",
                       "activity-basic", "activity-timing", "agent-config", "agent-llm",
                       "activity-advanced", "human-confirm", "human-task")
            .enginePreference(EnginePreference.LOCAL_PREFERRED)
            .contextPreference(ContextPreference.DEEP)
            .elementGroups("boundary", "decision", "basic_task", "business_activity", "agent_task", "quality_gate")
            .phaseConfig(PhaseConfig.disabled())
            .allowSubprocess(true).allowCallActivity(false)
        );
    }

    // ===== 查询API =====

    /**
     * 获取指定分类的配置画像
     * ★ 2026-08-26 归一动(从根修): 移除「未注册分类静默回退 BPM」的降级。
     *   REGISTRY 已注册 21 个分类画像, 覆盖 flow-registry 全部 40 流程的 classification;
     *   若传入分类未命中, 属配置错误(新分类未注册画像), 应显式暴露而非静默套用 BPM 默认阶段
     *   (BPM 固定「发起/审批/执行/归档」会污染已归类流程阶段语义, 见 v5.4.4 任务3)。
     */
    public static ClassificationProfile of(ProcessClassification classification) {
        if (classification == null) {
            // ★ null 分类: 视作未指定, 归一到 BPM(历史默认), 显式标注而非静默
            return REGISTRY.get(ProcessClassification.BPM);
        }
        ClassificationProfile profile = REGISTRY.get(classification);
        if (profile == null) {
            throw new IllegalStateException(
                "[ClassificationProfile] 未注册分类画像: " + classification.getCode()
                + " — 请为 flow-registry 中该 classification 注册 ClassificationProfile(register 静态块)");
        }
        return profile;
    }

    /**
     * 获取指定分类码的配置画像
     */
    public static ClassificationProfile ofCode(String code) {
        return of(ProcessClassification.fromCode(code));
    }

    /**
     * 获取全量画像列表（供前端API使用）
     */
    public static List<ClassificationProfile> all() {
        return new ArrayList<>(REGISTRY.values());
    }

    // ===== T10: 运行时插件配置覆盖 API =====

    /**
     * ★ T10: 应用插件配置覆盖 — 为指定分类的某个插件设置 enable/order/params。
     * 覆盖优先于静态注册表中的 pluginConfigs。
     * @param classification 流程分类
     * @param pluginId 插件ID
     * @param config 装载配置（null 表示清除该插件的覆盖）
     */
    public static synchronized void applyPluginConfigOverride(ProcessClassification classification,
                                                               String pluginId, PluginLoadConfig config) {
        if (classification == null || pluginId == null) return;
        Map<String, PluginLoadConfig> overrides = PLUGIN_CONFIG_OVERRIDES.computeIfAbsent(
            classification, k -> new LinkedHashMap<>());
        if (config == null) {
            overrides.remove(pluginId);
        } else {
            overrides.put(pluginId, config);
        }
    }

    /**
     * ★ T10: 批量应用插件配置覆盖
     */
    public static synchronized void applyPluginConfigOverrides(ProcessClassification classification,
                                                                Map<String, PluginLoadConfig> configs) {
        if (classification == null) return;
        if (configs == null || configs.isEmpty()) {
            PLUGIN_CONFIG_OVERRIDES.remove(classification);
        } else {
            Map<String, PluginLoadConfig> overrides = PLUGIN_CONFIG_OVERRIDES.computeIfAbsent(
                classification, k -> new LinkedHashMap<>());
            overrides.clear();
            overrides.putAll(configs);
        }
    }

    /**
     * ★ T10: 清除指定分类的全部插件配置覆盖（恢复静态注册表默认）
     */
    public static synchronized void clearPluginConfigOverrides(ProcessClassification classification) {
        if (classification != null) PLUGIN_CONFIG_OVERRIDES.remove(classification);
    }

    /**
     * ★ T10: 获取指定分类的插件配置覆盖（运行时叠加层）
     */
    public static Map<String, PluginLoadConfig> getPluginConfigOverrides(ProcessClassification classification) {
        Map<String, PluginLoadConfig> overrides = PLUGIN_CONFIG_OVERRIDES.get(classification);
        return overrides != null ? Collections.unmodifiableMap(overrides) : Collections.emptyMap();
    }

    /**
     * ★ P3-FIX: 获取所有分类的插件配置覆盖（用于持久化）
     */
    public static Map<ProcessClassification, Map<String, PluginLoadConfig>> getAllPluginConfigOverrides() {
        return Collections.unmodifiableMap(PLUGIN_CONFIG_OVERRIDES);
    }

    // ===== Getters =====

    public ProcessClassification getClassification() { return classification; }
    public GuardConfig getDefaultGuardConfig() { return defaultGuardConfig; }
    public EnginePreference getEnginePreference() { return enginePreference; }
    public ContextPreference getContextPreference() { return contextPreference; }
    public List<String> getElementGroups() { return elementGroups; }
    public PhaseConfig getPhaseConfig() { return phaseConfig; }

    /** @deprecated 使用 getPhaseConfig() */
    @Deprecated
    public SwimlaneConfig getSwimlaneConfig() {
        // 保持向后兼容：将 PhaseConfig 映射为 SwimlaneConfig
        if (phaseConfig == null) return SwimlaneConfig.disabled();
        List<SwimlaneDef> lanes = new ArrayList<>();
        for (PhaseDef pd : phaseConfig.getDefaultPhases()) {
            lanes.add(new SwimlaneDef(pd.getPhaseId(), pd.getDisplayName(), pd.getPhaseColor(),
                pd.getPhaseOrder(), pd.getAllowedActivityTypes().toArray(new String[0])));
        }
        return new SwimlaneConfig(phaseConfig.isPhaseEnabled(), phaseConfig.getPhaseOrientation(),
            lanes, phaseConfig.isAllowCustomPhases(), phaseConfig.getPhaseLabelPosition());
    }

    public boolean isAllowSubprocess() { return allowSubprocess; }
    public boolean isAllowCallActivity() { return allowCallActivity; }

    /**
     * ★ T10: 获取插件装载配置（key=pluginId → enable/order/params）。
     * 合并静态 pluginConfigs 与运行时覆盖（覆盖优先）。
     * 合并结果为空表示未配置细粒度控制，应退化到 pluginSet。
     */
    public Map<String, PluginLoadConfig> getPluginConfigs() {
        Map<String, PluginLoadConfig> overrides = getPluginConfigOverrides(classification);
        if (overrides.isEmpty()) {
            return pluginConfigs;
        }
        // 合并：覆盖优先于静态配置
        Map<String, PluginLoadConfig> merged = new LinkedHashMap<>();
        if (pluginConfigs != null) merged.putAll(pluginConfigs);
        merged.putAll(overrides);
        return Collections.unmodifiableMap(merged);
    }

    /**
     * 获取启用的插件ID列表（按 order 排序）。
     * ★ T10: 优先消费 pluginConfigs + 运行时覆盖（仅返回 enabled 且按 order 排序）；
     *   二者均为空时退化到原始 pluginSet（全部启用，保持声明顺序）。
     */
    public List<String> getPluginSet() {
        Map<String, PluginLoadConfig> effective = getPluginConfigs();
        if (effective != null && !effective.isEmpty()) {
            List<PluginLoadConfig> enabled = new ArrayList<>();
            for (PluginLoadConfig cfg : effective.values()) {
                if (cfg.isEnabled()) enabled.add(cfg);
            }
            // 按 order 升序，order 相同保持插入顺序
            enabled.sort(Comparator.comparingInt(PluginLoadConfig::getOrder));
            List<String> ids = new ArrayList<>(enabled.size());
            for (PluginLoadConfig cfg : enabled) ids.add(cfg.getPluginId());
            return Collections.unmodifiableList(ids);
        }
        return pluginSet;
    }

    /**
     * 原始插件集（未经 pluginConfigs 过滤/排序的声明顺序）— 供审计/降级使用
     */
    public List<String> getDeclaredPluginSet() { return pluginSet; }

    /**
     * 获取分类编码（前端消费）
     */
    public String getCode() { return classification.getCode(); }

    /**
     * 获取分类标签（前端消费）
     */
    public String getLabel() { return classification.getLabel(); }

    /**
     * 转为Map（供API序列化）
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", classification.getCode());
        map.put("label", classification.getLabel());
        map.put("group", classification.belongsTo(ProcessClassification.Group.ORCHESTRATION) ? "ORCHESTRATION" : "DOMAIN");
        map.put("enginePreference", enginePreference.name());
        map.put("contextPreference", contextPreference.name());
        map.put("defaultGuardConfig", defaultGuardConfig.toMap());
        // ★ T10: pluginSet 输出经 pluginConfigs 过滤/排序后的启用列表
        map.put("pluginSet", getPluginSet());
        // ★ P1-FIX: 输出 declaredPluginSet — 原始声明插件集（含被禁用插件），前端编辑对话框依赖此字段
        map.put("declaredPluginSet", getDeclaredPluginSet());
        map.put("elementGroups", elementGroups);
        map.put("phaseConfig", phaseConfig.toMap());
        map.put("allowSubprocess", allowSubprocess);
        map.put("allowCallActivity", allowCallActivity);
        // ★ T10: 输出插件装载配置（合并静态+运行时覆盖，enable/order/params），空时为 {}
        Map<String, PluginLoadConfig> effectiveConfigs = getPluginConfigs();
        Map<String, Object> configsMap = new LinkedHashMap<>();
        if (effectiveConfigs != null) {
            for (Map.Entry<String, PluginLoadConfig> entry : effectiveConfigs.entrySet()) {
                configsMap.put(entry.getKey(), entry.getValue().toMap());
            }
        }
        map.put("pluginConfigs", configsMap);
        return map;
    }

    // ===== 注册 =====

    private static void register(ProcessClassification classification, Builder builder) {
        REGISTRY.put(classification, builder.build(classification));
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private GuardConfig guardConfig;
        private List<String> pluginSet;
        private EnginePreference enginePreference = EnginePreference.LOCAL_PREFERRED;
        private ContextPreference contextPreference = ContextPreference.STANDARD;
        private List<String> elementGroups;
        private PhaseConfig phaseConfig;
        private boolean allowSubprocess;
        private boolean allowCallActivity;
        private Map<String, PluginLoadConfig> pluginConfigs;   // ★ T10

        public Builder guardConfig(GuardConfig guardConfig) { this.guardConfig = guardConfig; return this; }
        public Builder pluginSet(String... plugins) { this.pluginSet = Arrays.asList(plugins); return this; }
        public Builder enginePreference(EnginePreference pref) { this.enginePreference = pref; return this; }
        public Builder contextPreference(ContextPreference pref) { this.contextPreference = pref; return this; }
        public Builder elementGroups(String... groups) { this.elementGroups = Arrays.asList(groups); return this; }
        public Builder phaseConfig(PhaseConfig config) { this.phaseConfig = config; return this; }

        /** @deprecated 使用 phaseConfig() */
        @Deprecated
        public Builder swimlaneConfig(SwimlaneConfig config) {
            if (config == null) {
                this.phaseConfig = PhaseConfig.disabled();
            } else {
                List<PhaseDef> phases = new ArrayList<>();
                for (SwimlaneDef lane : config.getDefaultLanes()) {
                    phases.add(new PhaseDef(lane.getId(), lane.getName(), lane.getColor(),
                        lane.getOrder(), "ri-folder-line",
                        lane.getAllowedActivityTypes().toArray(new String[0])));
                }
                this.phaseConfig = new PhaseConfig(config.isEnabled(), config.getOrientation(),
                    phases, config.isAllowCustomLanes(), config.getLabelPosition());
            }
            return this;
        }

        public Builder allowSubprocess(boolean allow) { this.allowSubprocess = allow; return this; }
        public Builder allowCallActivity(boolean allow) { this.allowCallActivity = allow; return this; }

        /** ★ T10: 设置插件装载配置（key=pluginId → enable/order/params） */
        public Builder pluginConfigs(Map<String, PluginLoadConfig> configs) {
            this.pluginConfigs = configs; return this;
        }
        /** ★ T10: 便捷方法 — 追加单个插件配置 */
        public Builder pluginConfig(String pluginId, PluginLoadConfig config) {
            if (this.pluginConfigs == null) this.pluginConfigs = new LinkedHashMap<>();
            this.pluginConfigs.put(pluginId, config); return this;
        }

        public ClassificationProfile build(ProcessClassification classification) {
            return new ClassificationProfile(
                classification,
                guardConfig != null ? guardConfig : new GuardConfig(),
                pluginSet != null ? pluginSet : Collections.emptyList(),
                enginePreference,
                contextPreference,
                elementGroups != null ? elementGroups : Collections.emptyList(),
                phaseConfig != null ? phaseConfig : PhaseConfig.disabled(),
                allowSubprocess,
                allowCallActivity,
                pluginConfigs
            );
        }
    }

    // ===== GuardConfig工厂 =====

    /**
     * 快速创建GuardConfig — 参数顺序：
     * processLevel: maxLlmRounds, llmRoundWarnAt, maxTotalTokens, tokenWarnAt, maxBackwardCount, deepDesignRequired
     * activityLevel: maxLlmLoopCount, fcLoopMaxRounds, maxRetry, maxTokensPerCall, tokenBudgetPerActivity
     */
    private static GuardConfig guard(int pMaxRounds, int pWarnAt, int pMaxTokens, int pTokenWarn,
                                      int pMaxBackward, boolean pDeepDesign,
                                      int aMaxLoop, int aFcMax, int aMaxRetry, int aMaxTokenPerCall, int aTokenBudget) {
        GuardConfig config = new GuardConfig();
        GuardConfig.ProcessGuard pg = config.getProcessLevel();
        pg.setMaxLlmRounds(pMaxRounds);
        pg.setLlmRoundWarnAt(pWarnAt);
        pg.setMaxTotalTokens(pMaxTokens);
        pg.setTokenWarnAt(pTokenWarn);
        pg.setMaxBackwardCount(pMaxBackward);
        pg.setDeepDesignRequired(pDeepDesign);

        GuardConfig.ActivityGuard ag = config.getActivityLevel();
        ag.setMaxLlmLoopCount(aMaxLoop);
        ag.setFcLoopMaxRounds(aFcMax);
        ag.setMaxRetry(aMaxRetry);
        ag.setMaxTokensPerCall(aMaxTokenPerCall);
        ag.setTokenBudgetPerActivity(aTokenBudget);

        return config;
    }
}