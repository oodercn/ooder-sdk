package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmCollectionItem;
import net.ooder.bpm.metadata.enums.AgentType;
import net.ooder.bpm.metadata.enums.KnowledgeScope;
import net.ooder.bpm.metadata.enums.ExecutorType;
import net.ooder.bpm.metadata.enums.WorkMode;
import net.ooder.bpm.metadata.enums.A2uiTemplate;
import net.ooder.bpm.metadata.enums.A2uiMode;
import net.ooder.bpm.metadata.enums.PipelineMode;
import net.ooder.bpm.metadata.enums.HarnessType;
import net.ooder.bpm.metadata.enums.AssertionMode;
import net.ooder.bpm.metadata.enums.BranchStrategy;
import net.ooder.bpm.metadata.enums.AttachmentFormat;
import net.ooder.bpm.metadata.enums.CrudPattern;
import net.ooder.scene.flow.persistence.ContextLayer;

import java.util.*;

/**
 * 活动扩展配置 - BPMDesigner Activity面板的完整配置模型。
 *
 * <p>将分散在 ActivityDefinition.config Map 中的配置抽取为结构化模型，
 * 对齐BPMDesigner的Activity扩展面板，涵盖：</p>
 * <ul>
 *   <li>LLM配置 — 模型、采样参数、systemPrompt、FC-Tools</li>
 *   <li>上下文策略 — 层选择、压缩阈值、分裂/合并行为</li>
 *   <li>Agent配置 — agentType、capabilities、mcpTools</li>
 *   <li>知识绑定 — knowledgeScope、knowledgeLayer、注入优先级</li>
 *   <li>技能配置 — skillId、skillParams、executorType</li>
 *   <li>场景配置 — sceneGroupId、domainHint、workMode</li>
 * </ul>
 *
 * <p>设计原则：LLM节点根据上下文6层模型特性，进行全新设计——
 * 可选择读取哪些层、压缩哪些层、在分裂/合并时如何处理上下文。</p>
 *
 * <p>★ 注解驱动：所有字段标注 @BpmField，由 BpmPanelSchemaReflector 反射生成
 * 前端 SchemaRenderer 可消费的面板 schema，path 前缀 "config." 表示存储在
 * ActivityDefinition.config Map 中。</p>
 */
public class ActivityExtensionConfig {

    // ===== LLM配置 =====
    // ★ 2026-09-07 消费摸底（spec 第十节 10.1 A类）：引擎LLM由场景组级配置驱动
    //   （SceneGroupExecutionEngine L304-343 sgLlmConfig→working层→UnifiedSceneLlmConfig/UnifiedLlmService），
    //   活动级字段从未接入 resolveLlmSource 链路。llmModel/llmTemperature/llmMaxTokens/systemPromptRef
    //   待 W3-1 spike 接线后恢复面板；llmProvider/llmTopP/llmStream/llmTimeout 无恢复计划
    //   （provider由UnifiedLlmService统一管理，stream/timeout属传输层由场景组管）。
    //   字段与 fromConfig/toConfig 保留，兼容存量定义反序列化。

    @Deprecated private String llmProvider;

    // ★ 2026-09-07 W3-1 接线（spec 第十一节方案A）：llmModel/llmTemperature/llmMaxTokens/systemPromptRef 已通过
    //   LlmAgentDelegateImpl.applyActivityLlmOverrides + UnifiedLlmServiceSpiAdapter 透传进 ChatRequest，
    //   面板恢复显示（真实消费点）。
    @BpmField(label = "LLM模型名", type = "text", section = "LLM配置", order = 2,
              path = "config.", placeholder = "如: deepseek-chat",
              description = "活动级模型覆盖（W3-1接线：透传进ChatRequest，未配置用全局模型)")
    private String llmModel;

    @BpmField(label = "采样温度", type = "number", section = "LLM配置", order = 3,
              defaultValue = "0.7", min = "0", max = "2", path = "config.",
              description = "活动级温度覆盖（W3-1接线：透传进ChatRequest) 0=确定性, 2=高随机性")
    private Double llmTemperature;

    @BpmField(label = "最大输出Token", type = "number", section = "LLM配置", order = 4,
              defaultValue = "4096", min = "1", path = "config.",
              description = "活动级最大输出token覆盖（W3-1接线：透传进ChatRequest)")
    private Integer llmMaxTokens;

    @Deprecated private Double llmTopP;

    @BpmField(label = "System Prompt", type = "textarea", section = "LLM配置", order = 6,
              path = "config.", placeholder = "系统提示词模板ID或内联文本",
              description = "System Prompt模板ID或内联文本")
    private String systemPromptRef;

    @BpmField(label = "FC工具列表", type = "grid", section = "LLM配置", order = 7,
              path = "config.",
              description = "Function Calling工具列表（W1-4已接线：经ToolRegistry合入FC tools参数）")
    @BpmCollectionItem(itemLabel = "工具")
    private List<String> fcTools = new ArrayList<>();

    @Deprecated private boolean llmStream = true;

    @Deprecated private Long llmTimeout;

    @BpmField(label = "FC-Loop最大轮次", type = "number", defaultValue = "5", section = "LLM配置", order = 10,
              min = "1", max = "20", path = "config.",
              description = "Function Calling循环最大轮次。活动级配置优先于守卫默认（builder 兜底 3）",
              consumer = "LlmAgentDelegateImpl:349-355(活动级优先) → FunctionCallingLoopExecutor",
              observeKey = "fcLoopMaxRounds")
    private int fcLoopMaxRounds = 5;

    // ===== 上下文策略（LLM节点全新设计） =====

    @BpmField(label = "读取上下文层", type = "select", section = "上下文策略", order = 1,
              defaultValue = "SYSTEM,PROCESS,KNOWLEDGE,HISTORY,WORKING", path = "config.",
              enumClass = "net.ooder.scene.flow.persistence.ContextLayer",
              description = "多选: 按优先级排列的上下文层，决定LLM可见的上下文层组合（W1-1接线：LlmAgentDelegateImpl.buildContextMessages）",
              consumer = "LlmAgentDelegateImpl#buildContextMessages:221-250")
    private List<ContextLayer> contextReadLayers = new ArrayList<>(Arrays.asList(
        ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE,
        ContextLayer.HISTORY, ContextLayer.WORKING
    ));

    @BpmField(label = "写入上下文层", type = "select", defaultValue = "WORKING", section = "上下文策略", order = 2,
              enumClass = "net.ooder.scene.flow.persistence.ContextLayer", path = "config.",
              description = "活动产出写入哪个上下文层",
              consumer = "SkillFlowEngine#resolveActivityWriteLayer:2117-2133")
    private ContextLayer contextWriteLayer = ContextLayer.WORKING;

    @BpmField(label = "压缩策略", type = "section", section = "上下文策略", order = 3,
              path = "config.",
              description = "压缩策略配置（展开CompressionStrategy内部字段）")
    private CompressionStrategy compressionStrategy = new CompressionStrategy();

    @BpmField(label = "分裂行为", type = "select", defaultValue = "DEEP_COPY_WITH_BRANCH", section = "上下文策略", order = 4,
              enumClass = "net.ooder.scene.flow.definition.ActivityExtensionConfig$SplitBehavior",
              path = "config.",
              description = "分裂时此节点的上下文处理方式")
    private SplitBehavior splitBehavior = SplitBehavior.DEEP_COPY_WITH_BRANCH;

    @BpmField(label = "合并行为", type = "select", defaultValue = "MERGE_WITH_CONFLICT_DETECT", section = "上下文策略", order = 5,
              enumClass = "net.ooder.scene.flow.definition.ActivityExtensionConfig$MergeBehavior",
              path = "config.",
              description = "合并时各分支上下文处理方式")
    private MergeBehavior mergeBehavior = MergeBehavior.MERGE_WITH_CONFLICT_DETECT;

    @BpmField(label = "自动保存快照", type = "checkbox", defaultValue = "true", section = "上下文策略", order = 6,
              path = "config.",
              description = "是否在routeTo前自动保存历史快照")
    private boolean autoSaveSnapshot = true;

    // ===== Agent配置 =====
    // ★ 2026-09-07 消费摸底（10.1 D/F类）：agentType 执行分派由 ActivityType 驱动
    //   （ActivityDispatcher.executeActivity L189），capabilities 与活字段 capabilityList 重复。

    @Deprecated private AgentType agentType;

    @Deprecated private List<String> capabilities = new ArrayList<>();

    @BpmField(label = "MCP工具列表", type = "grid", section = "Agent配置", order = 3,
              path = "config.",
              description = "MCP工具引用列表（W1-4已接线：与fcTools同管道合入FC tools参数）")
    @BpmCollectionItem(itemLabel = "工具")
    private List<String> mcpTools = new ArrayList<>();

    @BpmField(label = "Agent端点URL", type = "text", section = "Agent配置", order = 4,
              path = "config.", placeholder = "如: http://localhost:8080/agent",
              description = "远程Agent时使用的端点URL")
    private String agentEndpoint;

    // ===== 知识绑定 =====
    // ★ 2026-09-07 消费摸底（10.1 B类）：本组 5 字段与流程级 KnowledgeBinding 是平行重复建模——
    //   KnowledgeBinding 已实现 Level-3 activityId 活动级绑定，KnowledgeFlywheel.injectKnowledgeToContext
    //   按 flow→lane→activity 三级消费（SkillFlowEngine L1365）。字段永不接线（冗余建模），
    //   W2-1 面板改以 knowledgeBindings(activityId=当前活动) 为数据模型。

    @Deprecated private KnowledgeScope knowledgeScope = KnowledgeScope.PROJECT;

    @Deprecated private ContextLayer knowledgeInjectLayer = ContextLayer.KNOWLEDGE;

    @Deprecated private List<String> knowledgeRefs = new ArrayList<>();

    @Deprecated private int knowledgeInjectPriority = 50;

    @Deprecated private boolean autoInjectKnowledge = true;

    // ===== 技能配置 =====
    // ★ 2026-09-07 消费摸底（10.1 D类）：executorType 无多执行器路由（注册表 skillId→executor），
    //   maxRetry 由边级 Transition.maxRetry 消费。skillParams 已 W1-5 接线保留。

    @BpmField(label = "技能参数", type = "keyvalue", section = "技能配置", order = 1,
              path = "config.",
              description = "传递给ActivityExecutor的参数（W1-5已接线：经SkillExecutionContext.getSkillParams()透传）")
    private Map<String, Object> skillParams = new HashMap<>();

    @Deprecated private ExecutorType executorType = ExecutorType.SYNC;

    @Deprecated private int maxRetry = 0;

    // ===== 场景配置 =====

    @BpmField(label = "场景组ID", type = "text", section = "场景配置", order = 1,
              path = "config.", placeholder = "如: rad",
              description = "场景组标识")
    private String sceneGroupId;

    @BpmField(label = "领域提示", type = "text", section = "场景配置", order = 2,
              path = "config.",
              description = "用于domain-scoped SceneGroup")
    private String domainHint;

    // ★ T36-④(2026-09-29)：面板默认值与说明同步统一到权威词汇表 architect/business/chat
    //   （原先 defaultValue=STANDALONE、说明列 5 个旧值 —— 面板写出的值与引擎判定的值不是一套词汇，属静默错配）。
    @BpmField(label = "工作模式", type = "select", defaultValue = "architect", section = "场景配置", order = 3,
              enumClass = "net.ooder.bpm.metadata.enums.WorkMode",
              path = "config.",
              description = "architect（设计/构建）/ business（业务）/ chat（对话）")
    private WorkMode workMode;

    // ===== 权限配置（迁移自 ActivityRightProperty，2026-08-01） =====
    // ★ 2026-09-07 消费摸底（10.1 E类）：遗留 RBAC（right 包枚举体系）与 scene-engine 无桥接，
    //   UnifiedPerformerConfig/RouteToEngine 仅消费 performerList/delegateStrategy/candidateUsers/candidateGroups。
    //   visibleRoles/executableRoles 待 W3-2（org-server 角色展开映射）接线后恢复面板。

    @Deprecated private String rightGroups;

    @Deprecated private String rightStrategy;

    @Deprecated private String visibleRoles;

    @Deprecated private String executableRoles;

    @Deprecated private String adminRoles;

    @Deprecated private String observerRoles;

    // ★ 2026-10-17（域权限 P2）：删除 dataScope —— 弃用且全仓零消费的死字段。
    //   数据权限改由 B 层 domain.yaml 的 baseline/FieldPolicy 统一声明（见 ooder-authz-core）。

    // ===== 服务配置（迁移自 ActivityServiceProperty） =====
    // ★ 2026-09-07 消费摸底（10.1 D类）：TASK 已统一由 skillId 驱动（ActivityDefinition L33，
    //   TaskMode SERVICE/SCRIPT 已移除），ActivityDispatcher 无服务调用分支。物理删除候选（W4）。

    @Deprecated private String serviceImpl;

    @Deprecated private String serviceMethod;

    @Deprecated private Long serviceTimeout;

    // ===== A2UI配置（迁移自 AgentA2UIProperty） =====
    // ★ 2026-09-07 消费摸底（10.1 E类）：活动级 A2UI 渲染半成品，无消费点。

    @Deprecated private String a2uiTemplate;

    @Deprecated private String a2uiMode;

    // ===== Pipeline配置（迁移自 PipelineStepProperty） =====
    // ★ 2026-09-07 消费摸底（10.1 E类）：管线能力由 ScenarioOrchestrator 的 NlpPipelineStep
    //   注册驱动（自有 NLP 域模型），活动级字段零消费。

    @Deprecated private String pipelineMode;

    @Deprecated private List<Map<String, Object>> pipelineSteps = new ArrayList<>();

    // ===== 测试配置（迁移自 HarnessConfigProperty） =====
    // ★ 2026-09-07 消费摸底（10.1 E类）：流程节点级测试基建未立项（HarnessType/AssertionMode 枚举零消费，
    //   LlmRuleGenerator.testRule 为规则测试自有模型）。待测试基建立项后接线。

    @Deprecated private String harnessType;

    @Deprecated private List<Map<String, Object>> testCases = new ArrayList<>();

    @Deprecated private String assertionMode;

    @Deprecated private String mockData;

    // ===== 分支配置（迁移自 SplitMergeProperty） =====
    // ★ 2026-08-13 审计: splitMode/joinMode与ActivityDefinition顶层字段重复，标记冗余
    // ★ 2026-10-16 属性面板审计：**摘除 @BpmField**。这两个字段零运行时消费（分支决策由
    //   ActivityDefinition.splitMode + Transition.priority/condition + noMatchPolicy 驱动），
    //   与顶层字段重复建模，却仍在面板「分支配置」section 展示 ⇒ 用户配了不生效（死配置）。
    //   字段与 getter/toConfig 保留（存量 definition.json 反序列化兼容），只是不再上面板误导用户。
    private String splitMode;

    private String joinMode;

    // ★ 2026-09-07 消费摸底（10.1 D类）：分支决策由 splitMode+Transition.priority+condition+noMatchPolicy
    //   驱动（RoutingService.handleXorSplit），BranchStrategy 枚举整体零消费，RANDOM 未实现。
    @Deprecated private String branchStrategy;

    // ===== 附件配置（迁移自 AttachmentConfigProperty） =====
    // ★ 2026-10-16 属性面板审计：**摘除 @BpmField** —— 这三个字段零运行时消费
    //   （getAttachmentFormat/getAttachmentFields/getAttachmentConfigVfsPath 全仓零调用），
    //   却在面板「附件配置」section 展示 ⇒ 死配置误导用户。字段/getter/toConfig 保留以兼容存量 JSON。
    private String attachmentFormat;

    @BpmCollectionItem(itemLabel = "字段",
              columns = {"fieldName:字段名", "fieldType:类型", "required:必填"})
    private List<Map<String, Object>> attachmentFields = new ArrayList<>();

    private String attachmentConfigVfsPath;

    // ===== CRUD配置（迁移自 CrudConfigProperty） =====
    // ★ 2026-09-07 消费摸底（10.1 E类）：NLP CRUD 生成走自有配置，流程驱动 CRUD 未立项（CrudPattern 零消费）。

    @Deprecated private String crudPattern;

    @Deprecated private String crudTableName;

    // ===== ★ C06: GRID 集合属性 (对应 @TreeGridAnnotation 标注的属性Bean) =====

    /**
     * 技能列表 (GRID 集合属性)
     * <p>每项结构: {skillId, skillName, skillVersion, skillPriority, enabled}</p>
     * <p>对应 AgentSkillListProperty Bean, 由 GridDataCollector 收集后存储到 config.skillList</p>
     */
    @BpmField(label = "技能列表", type = "grid", section = "技能配置", order = 4,
              path = "config.",
              description = "技能列表，每项含skillId/skillName/skillVersion/skillPriority/enabled",
              consumer = "LlmAgentDelegateImpl#appendEnabledIds → mergeConfiguredTools(合并进 FC tools)")
    @BpmCollectionItem(itemLabel = "技能",
              columns = {"skillId:技能ID", "skillName:技能名称", "skillVersion:版本", "skillPriority:优先级", "enabled:启用"})
    private List<Map<String, Object>> skillList = new ArrayList<>();

    /**
     * 能力映射列表 (GRID 集合属性)
     * <p>每项结构: {capabilityId, capabilityName, capabilityType, scope, enabled}</p>
     * <p>对应 AgentCapabilityListProperty Bean</p>
     */
    @BpmField(label = "能力映射列表", type = "grid", section = "Agent配置", order = 5,
              path = "config.",
              description = "能力映射列表，每项含capabilityId/capabilityName/capabilityType/scope/enabled",
              consumer = "LlmAgentDelegateImpl#appendEnabledIds → mergeConfiguredTools(合并进 FC tools)")
    @BpmCollectionItem(itemLabel = "能力",
              columns = {"capabilityId:能力ID", "capabilityName:能力名称", "capabilityType:类型", "scope:范围", "enabled:启用"})
    private List<Map<String, Object>> capabilityList = new ArrayList<>();

    /**
     * 事件订阅列表 (GRID 集合属性)
     * <p>每项结构: {eventType, subscriber, callback, filter}</p>
     * <p>对应 AgentEventProperty Bean 中的集合部分</p>
     */
    @BpmField(label = "事件订阅列表", type = "grid", section = "事件配置", order = 1,
              path = "config.",
              description = "事件订阅列表，每项含eventType/subscriber/callback/filter；"
                  + "subscriber 前缀 agent:/capability:/group: 决定受众，裸值按 SAME_PROCESS",
              consumer = "ActivityDispatcher#registerDeclaredSubscribers → AgentEventBridge（同活动多订阅，#eventType-n 区分）")
    @BpmCollectionItem(itemLabel = "订阅",
              columns = {"eventType:事件类型", "subscriber:订阅者", "callback:回调", "filter:过滤器"})
    private List<Map<String, Object>> eventSubscribers = new ArrayList<>();

    /**
     * 路由分支列表 (GRID 集合属性)
     * <p>每项结构: {branchId, condition, targetActivity, priority, isDefault}</p>
     * <p>对应 GatewayConfigProperty Bean 中的集合部分</p>
     */
    @BpmField(label = "路由分支列表", type = "grid", section = "流程控制", order = 20,
              path = "config.",
              description = "路由分支列表，每项含branchId/condition/targetActivity/priority/isDefault；"
                  + "出边缺失或全部条件未命中时按 priority 评估，优先于 noMatchPolicy",
              consumer = "RoutingService#tryDeclaredRouteBranches（出边缺失/未命中分支）")
    @BpmCollectionItem(itemLabel = "分支",
              columns = {"branchId:分支ID", "condition:条件", "targetActivity:目标活动", "priority:优先级", "isDefault:默认"})
    private List<Map<String, Object>> routeBranches = new ArrayList<>();

    /**
     * 处理人列表 (GRID 集合属性)
     * <p>每项结构: {performerType, performerId, performerName, delegateStrategy}</p>
     * <p>对应 DialogPerformerProperty Bean 中的集合部分</p>
     */
    @BpmField(label = "处理人列表", type = "grid", section = "人工操作", order = 10,
              path = "config.",
              description = "处理人列表，每项含performerType/performerId/performerName/delegateStrategy",
              consumer = "UnifiedPerformerConfig.fromActivityDefinition → RouteToEngine:988/1110(多人/候选池解析)")
    @BpmCollectionItem(itemLabel = "处理人",
              columns = {"performerType:类型", "performerId:ID", "performerName:名称", "delegateStrategy:委托策略"})
    private List<Map<String, Object>> performerList = new ArrayList<>();

    // ===== ★ 附件来源元数据（CRUD编排模式新增） =====

    /** 附件格式来源 (word/excel/pdf/html/csv/figma) */
    private String attachmentSource;

    /** 附件解析出的字段列表 */
    private List<String> attachmentParsedFields = new ArrayList<>();

    /** 附件布局信息 */
    private Map<String, Object> attachmentParsedLayout = new HashMap<>();

    /** 附件样式信息 */
    private Map<String, Object> attachmentParsedStyles = new HashMap<>();

    /** 附件建议的组件类型 (FORM/TREEGRID) */
    private String attachmentSuggestedComponentType;

    /** 附件VFS路径 */
    private String attachmentVfsPath;

    /** 附件内容SHA-256哈希（去重用） */
    private String attachmentContentHash;

    /** 附件解析文本VFS路径（大文件中间态） */
    private String attachmentParsedTextVfsPath;

    // ===== 对齐方法 =====

    /**
     * 从ActivityDefinition.config Map构建
     */
    public static ActivityExtensionConfig fromConfig(Map<String, Object> config) {
        if (config == null) return new ActivityExtensionConfig();
        ActivityExtensionConfig ext = new ActivityExtensionConfig();

        // LLM配置
        ext.llmProvider = getStr(config, "llmProvider");
        ext.llmModel = getStr(config, "llmModel");
        ext.llmTemperature = getDbl(config, "llmTemperature");
        ext.llmMaxTokens = getInt(config, "llmMaxTokens");
        ext.llmTopP = getDbl(config, "llmTopP");
        ext.systemPromptRef = getStr(config, "systemPromptRef");
        ext.llmStream = getBool(config, "llmStream", true);
        ext.llmTimeout = getLong(config, "llmTimeout");
        ext.fcLoopMaxRounds = getInt(config, "fcLoopMaxRounds", 5);
        ext.fcTools = getStrList(config, "fcTools");

        // 上下文策略
        ext.contextReadLayers = getLayerList(config, "contextReadLayers",
            Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS, ContextLayer.KNOWLEDGE, ContextLayer.HISTORY, ContextLayer.WORKING));
        ext.contextWriteLayer = getLayer(config, "contextWriteLayer", ContextLayer.WORKING);
        ext.autoSaveSnapshot = getBool(config, "autoSaveSnapshot", true);

        // 压缩
        Map<String, Object> comp = getMap(config, "compressionStrategy");
        if (comp != null) {
            ext.compressionStrategy = CompressionStrategy.fromMap(comp);
        }

        // Agent
        ext.agentType = AgentType.fromConfigValue(getStr(config, "agentType"));
        ext.capabilities = getStrList(config, "capabilities");
        ext.mcpTools = getStrList(config, "mcpTools");
        ext.agentEndpoint = getStr(config, "agentEndpoint");

        // 知识
        ext.knowledgeScope = KnowledgeScope.fromConfigValue(getStr(config, "knowledgeScope"), KnowledgeScope.PROJECT);
        ext.knowledgeInjectLayer = getLayer(config, "knowledgeInjectLayer", ContextLayer.KNOWLEDGE);
        ext.knowledgeRefs = getStrList(config, "knowledgeRefs");
        ext.knowledgeInjectPriority = getInt(config, "knowledgeInjectPriority", 50);
        ext.autoInjectKnowledge = getBool(config, "autoInjectKnowledge", true);

        // 技能
        ext.skillParams = getMap(config, "skillParams") != null ? getMap(config, "skillParams") : new HashMap<>();
        ext.executorType = ExecutorType.fromConfigValue(getStr(config, "executorType"), ExecutorType.SYNC);
        ext.maxRetry = getInt(config, "maxRetry", 0);

        // 场景
        ext.sceneGroupId = getStr(config, "sceneGroupId");
        ext.domainHint = getStr(config, "domainHint");
        ext.workMode = WorkMode.fromConfigValue(getStr(config, "workMode"));

        // ★ v2 (2026-08-01): 8 个新 section 字段（迁移自 legacy @PanelPlugin）
        // 权限配置
        ext.rightGroups = getStr(config, "rightGroups");
        ext.rightStrategy = getStr(config, "rightStrategy");
        ext.visibleRoles = getStr(config, "visibleRoles");
        ext.executableRoles = getStr(config, "executableRoles");
        ext.adminRoles = getStr(config, "adminRoles");
        ext.observerRoles = getStr(config, "observerRoles");
        // 服务配置
        ext.serviceImpl = getStr(config, "serviceImpl");
        ext.serviceMethod = getStr(config, "serviceMethod");
        ext.serviceTimeout = getLong(config, "serviceTimeout");
        // A2UI配置
        ext.a2uiTemplate = getStr(config, "a2uiTemplate");
        ext.a2uiMode = getStr(config, "a2uiMode");
        // Pipeline配置
        ext.pipelineMode = getStr(config, "pipelineMode");
        ext.pipelineSteps = getMapList(config, "pipelineSteps");
        // 测试配置
        ext.harnessType = getStr(config, "harnessType");
        ext.testCases = getMapList(config, "testCases");
        ext.assertionMode = getStr(config, "assertionMode");
        ext.mockData = getStr(config, "mockData");
        // 分支配置
        ext.splitMode = getStr(config, "splitMode");
        ext.joinMode = getStr(config, "joinMode");
        ext.branchStrategy = getStr(config, "branchStrategy");
        // 附件配置
        ext.attachmentFormat = getStr(config, "attachmentFormat");
        ext.attachmentFields = getMapList(config, "attachmentFields");
        ext.attachmentConfigVfsPath = getStr(config, "attachmentConfigVfsPath");
        // CRUD配置
        ext.crudPattern = getStr(config, "crudPattern");
        ext.crudTableName = getStr(config, "crudTableName");

        // ★ C06: GRID 集合属性
        ext.skillList = getMapList(config, "skillList");
        ext.capabilityList = getMapList(config, "capabilityList");
        ext.eventSubscribers = getMapList(config, "eventSubscribers");
        ext.routeBranches = getMapList(config, "routeBranches");
        ext.performerList = getMapList(config, "performerList");

        // ★ 附件来源元数据
        ext.attachmentSource = getStr(config, "_attachmentSource");
        ext.attachmentSuggestedComponentType = getStr(config, "_attachmentComponentType");
        ext.attachmentVfsPath = getStr(config, "_attachmentVfsPath");
        ext.attachmentContentHash = getStr(config, "_attachmentContentHash");
        ext.attachmentParsedTextVfsPath = getStr(config, "_attachmentParsedTextVfsPath");
        Object parsedFields = config.get("_parsedFields");
        if (parsedFields instanceof List) {
            ext.attachmentParsedFields = getStrList(config, "_parsedFields");
        }
        Object parsedLayout = config.get("_parsedLayout");
        if (parsedLayout instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> layoutMap = (Map<String, Object>) parsedLayout;
            ext.attachmentParsedLayout = layoutMap;
        }
        Object parsedStyles = config.get("_parsedStyles");
        if (parsedStyles instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> stylesMap = (Map<String, Object>) parsedStyles;
            ext.attachmentParsedStyles = stylesMap;
        }

        return ext;
    }

    /**
     * 转换为ActivityDefinition.config Map
     */
    public Map<String, Object> toConfig() {
        Map<String, Object> config = new LinkedHashMap<>();

        if (llmProvider != null) config.put("llmProvider", llmProvider);
        if (llmModel != null) config.put("llmModel", llmModel);
        if (llmTemperature != null) config.put("llmTemperature", llmTemperature);
        if (llmMaxTokens != null) config.put("llmMaxTokens", llmMaxTokens);
        if (llmTopP != null) config.put("llmTopP", llmTopP);
        if (systemPromptRef != null) config.put("systemPromptRef", systemPromptRef);
        if (!llmStream) config.put("llmStream", false);
        if (llmTimeout != null) config.put("llmTimeout", llmTimeout);
        if (fcLoopMaxRounds != 5) config.put("fcLoopMaxRounds", fcLoopMaxRounds);
        if (!fcTools.isEmpty()) config.put("fcTools", fcTools);

        config.put("contextReadLayers", layerNames(contextReadLayers));
        config.put("contextWriteLayer", contextWriteLayer.getKey());
        if (!autoSaveSnapshot) config.put("autoSaveSnapshot", false);
        config.put("compressionStrategy", compressionStrategy.toMap());

        if (agentType != null) config.put("agentType", agentType.getConfigValue());
        if (!capabilities.isEmpty()) config.put("capabilities", capabilities);
        if (!mcpTools.isEmpty()) config.put("mcpTools", mcpTools);
        if (agentEndpoint != null) config.put("agentEndpoint", agentEndpoint);

        config.put("knowledgeScope", knowledgeScope.getConfigValue());
        config.put("knowledgeInjectLayer", knowledgeInjectLayer.getKey());
        if (!knowledgeRefs.isEmpty()) config.put("knowledgeRefs", knowledgeRefs);
        if (knowledgeInjectPriority != 50) config.put("knowledgeInjectPriority", knowledgeInjectPriority);
        if (!autoInjectKnowledge) config.put("autoInjectKnowledge", false);

        if (!skillParams.isEmpty()) config.put("skillParams", skillParams);
        if (executorType != ExecutorType.SYNC) config.put("executorType", executorType.getConfigValue());
        if (maxRetry > 0) config.put("maxRetry", maxRetry);

        if (sceneGroupId != null) config.put("sceneGroupId", sceneGroupId);
        if (domainHint != null) config.put("domainHint", domainHint);
        if (workMode != null) config.put("workMode", workMode.getConfigValue());

        // ★ v2 (2026-08-01): 8 个新 section 字段写入（迁移自 legacy @PanelPlugin）
        // 权限配置
        if (rightGroups != null) config.put("rightGroups", rightGroups);
        if (rightStrategy != null) config.put("rightStrategy", rightStrategy);
        if (visibleRoles != null) config.put("visibleRoles", visibleRoles);
        if (executableRoles != null) config.put("executableRoles", executableRoles);
        if (adminRoles != null) config.put("adminRoles", adminRoles);
        if (observerRoles != null) config.put("observerRoles", observerRoles);
        // 服务配置
        if (serviceImpl != null) config.put("serviceImpl", serviceImpl);
        if (serviceMethod != null) config.put("serviceMethod", serviceMethod);
        if (serviceTimeout != null) config.put("serviceTimeout", serviceTimeout);
        // A2UI配置
        if (a2uiTemplate != null) config.put("a2uiTemplate", a2uiTemplate);
        if (a2uiMode != null) config.put("a2uiMode", a2uiMode);
        // Pipeline配置
        if (pipelineMode != null) config.put("pipelineMode", pipelineMode);
        if (!pipelineSteps.isEmpty()) config.put("pipelineSteps", pipelineSteps);
        // 测试配置
        if (harnessType != null) config.put("harnessType", harnessType);
        if (!testCases.isEmpty()) config.put("testCases", testCases);
        if (assertionMode != null) config.put("assertionMode", assertionMode);
        if (mockData != null) config.put("mockData", mockData);
        // 分支配置
        if (splitMode != null) config.put("splitMode", splitMode);
        if (joinMode != null) config.put("joinMode", joinMode);
        if (branchStrategy != null) config.put("branchStrategy", branchStrategy);
        // 附件配置
        if (attachmentFormat != null) config.put("attachmentFormat", attachmentFormat);
        if (!attachmentFields.isEmpty()) config.put("attachmentFields", attachmentFields);
        if (attachmentConfigVfsPath != null) config.put("attachmentConfigVfsPath", attachmentConfigVfsPath);
        // CRUD配置
        if (crudPattern != null) config.put("crudPattern", crudPattern);
        if (crudTableName != null) config.put("crudTableName", crudTableName);

        // ★ C06: GRID 集合属性
        if (!skillList.isEmpty()) config.put("skillList", skillList);
        if (!capabilityList.isEmpty()) config.put("capabilityList", capabilityList);
        if (!eventSubscribers.isEmpty()) config.put("eventSubscribers", eventSubscribers);
        if (!routeBranches.isEmpty()) config.put("routeBranches", routeBranches);
        if (!performerList.isEmpty()) config.put("performerList", performerList);

        return config;
    }

    // ===== 内部模型 =====

    /**
     * 压缩策略 — LLM节点专属的上下文压缩配置
     */
    public static class CompressionStrategy {
        /** 是否启用压缩 */
        private boolean enabled = true;

        /** 压缩触发阈值（字符数） */
        private int thresholdChars = 8000;

        /** 压缩目标层（WORKING→HISTORY） */
        private ContextLayer compressFrom = ContextLayer.WORKING;
        private ContextLayer compressTo = ContextLayer.HISTORY;

        /** 保留键列表（这些键不会被压缩，只保留引用标记） */
        private List<String> preserveKeys = new ArrayList<>(Arrays.asList(
            "projectId", "sceneGroupId", "instanceId", "processDefId",
            "currentActivityId", "workMode", "buildLevel"
        ));

        /** 压缩块列表（这些键只保留引用标记，不保留完整内容） */
        private List<String> compressBlocks = new ArrayList<>(Arrays.asList(
            "genJson", "componentTree", "rawLlmOutput", "designerJson"
        ));

        /** 是否启用二次压缩（多活动HISTORY→流程级摘要） */
        private boolean enableSecondaryCompression = true;

        /** 二次压缩触发活动数 */
        private int secondaryCompressionThreshold = 5;

        public CompressionStrategy() {}

        public static CompressionStrategy fromMap(Map<String, Object> map) {
            CompressionStrategy cs = new CompressionStrategy();
            if (map == null) return cs;
            cs.enabled = getBool(map, "enabled", true);
            cs.thresholdChars = getInt(map, "thresholdChars", 8000);
            cs.compressFrom = getLayer(map, "compressFrom", ContextLayer.WORKING);
            cs.compressTo = getLayer(map, "compressTo", ContextLayer.HISTORY);
            cs.preserveKeys = getStrList(map, "preserveKeys");
            cs.compressBlocks = getStrList(map, "compressBlocks");
            cs.enableSecondaryCompression = getBool(map, "enableSecondaryCompression", true);
            cs.secondaryCompressionThreshold = getInt(map, "secondaryCompressionThreshold", 5);
            return cs;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("enabled", enabled);
            map.put("thresholdChars", thresholdChars);
            map.put("compressFrom", compressFrom.getKey());
            map.put("compressTo", compressTo.getKey());
            map.put("preserveKeys", preserveKeys);
            map.put("compressBlocks", compressBlocks);
            map.put("enableSecondaryCompression", enableSecondaryCompression);
            map.put("secondaryCompressionThreshold", secondaryCompressionThreshold);
            return map;
        }

        // Getters
        public boolean isEnabled() { return enabled; }
        public int getThresholdChars() { return thresholdChars; }
        public ContextLayer getCompressFrom() { return compressFrom; }
        public ContextLayer getCompressTo() { return compressTo; }
        public List<String> getPreserveKeys() { return preserveKeys; }
        public List<String> getCompressBlocks() { return compressBlocks; }
        public boolean isEnableSecondaryCompression() { return enableSecondaryCompression; }
        public int getSecondaryCompressionThreshold() { return secondaryCompressionThreshold; }
    }

    /** 分裂行为枚举 */
    public enum SplitBehavior {
        /** 深拷贝+分支注入（默认，对齐Actor模型私有状态） */
        DEEP_COPY_WITH_BRANCH,
        /** 引用共享（SYSTEM/PROCESS层行为） */
        REFERENCE_SHARE,
        /** 继承（KNOWLEDGE层行为） */
        INHERIT
    }

    /** 合并行为枚举 */
    public enum MergeBehavior {
        /** 合并+冲突检测（默认，保留_mergedConflicts和_mergedOutputs） */
        MERGE_WITH_CONFLICT_DETECT,
        /** 覆盖（last-write-wins） */
        LAST_WRITE_WINS,
        /** 保留所有分支独立输出 */
        PRESERVE_ALL_BRANCHES
    }

    // ===== 工具方法 =====

    private static String getStr(Map<String, Object> m, String k) { return getStr(m, k, null); }
    private static String getStr(Map<String, Object> m, String k, String def) {
        Object v = m.get(k); return v != null ? v.toString() : def;
    }
    private static Double getDbl(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).doubleValue() : null;
    }
    private static Integer getInt(Map<String, Object> m, String k) { return getInt(m, k, 0); }
    private static Integer getInt(Map<String, Object> m, String k, int def) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).intValue() : def;
    }
    private static Long getLong(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).longValue() : null;
    }
    private static boolean getBool(Map<String, Object> m, String k, boolean def) {
        Object v = m.get(k); return v instanceof Boolean ? (Boolean)v : def;
    }
    @SuppressWarnings("unchecked")
    private static List<String> getStrList(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof List ? (List<String>) v : new ArrayList<>();
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> getMap(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Map ? (Map<String, Object>) v : null;
    }
    /**
     * ★ C06: 从 config 读取 List<Map<String,Object>> (GRID 集合数据)
     * 兼容前端可能传来的 JSONArray 或 List 形式
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> getMapList(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (!(v instanceof List)) return new ArrayList<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : (List<?>) v) {
            if (item instanceof Map) {
                result.add((Map<String, Object>) item);
            }
        }
        return result;
    }
    private static ContextLayer getLayer(Map<String, Object> m, String k, ContextLayer def) {
        Object v = m.get(k);
        if (v instanceof String) { try { return ContextLayer.valueOf((String)v); } catch (Exception e) { return def; } }
        return def;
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
        for (ContextLayer l : layers) names.add(l.getKey());
        return names;
    }

    // ===== Getters =====

    public String getLlmProvider() { return llmProvider; }
    public void setLlmProvider(String llmProvider) { this.llmProvider = llmProvider; }
    public String getLlmModel() { return llmModel; }
    public void setLlmModel(String llmModel) { this.llmModel = llmModel; }
    public Double getLlmTemperature() { return llmTemperature; }
    public void setLlmTemperature(Double llmTemperature) { this.llmTemperature = llmTemperature; }
    public Integer getLlmMaxTokens() { return llmMaxTokens; }
    public void setLlmMaxTokens(Integer llmMaxTokens) { this.llmMaxTokens = llmMaxTokens; }
    public Double getLlmTopP() { return llmTopP; }
    public void setLlmTopP(Double llmTopP) { this.llmTopP = llmTopP; }
    public String getSystemPromptRef() { return systemPromptRef; }
    public void setSystemPromptRef(String systemPromptRef) { this.systemPromptRef = systemPromptRef; }
    public List<String> getFcTools() { return fcTools; }
    public void setFcTools(List<String> fcTools) { this.fcTools = fcTools; }
    public boolean isLlmStream() { return llmStream; }
    public void setLlmStream(boolean llmStream) { this.llmStream = llmStream; }
    public Long getLlmTimeout() { return llmTimeout; }
    public void setLlmTimeout(Long llmTimeout) { this.llmTimeout = llmTimeout; }
    public int getFcLoopMaxRounds() { return fcLoopMaxRounds; }
    public void setFcLoopMaxRounds(int fcLoopMaxRounds) { this.fcLoopMaxRounds = fcLoopMaxRounds; }
    public List<ContextLayer> getContextReadLayers() { return contextReadLayers; }
    public void setContextReadLayers(List<ContextLayer> contextReadLayers) { this.contextReadLayers = contextReadLayers; }
    public ContextLayer getContextWriteLayer() { return contextWriteLayer; }
    public void setContextWriteLayer(ContextLayer contextWriteLayer) { this.contextWriteLayer = contextWriteLayer; }
    public CompressionStrategy getCompressionStrategy() { return compressionStrategy; }
    public void setCompressionStrategy(CompressionStrategy compressionStrategy) { this.compressionStrategy = compressionStrategy; }
    public SplitBehavior getSplitBehavior() { return splitBehavior; }
    public void setSplitBehavior(SplitBehavior splitBehavior) { this.splitBehavior = splitBehavior; }
    public MergeBehavior getMergeBehavior() { return mergeBehavior; }
    public void setMergeBehavior(MergeBehavior mergeBehavior) { this.mergeBehavior = mergeBehavior; }
    public boolean isAutoSaveSnapshot() { return autoSaveSnapshot; }
    public void setAutoSaveSnapshot(boolean autoSaveSnapshot) { this.autoSaveSnapshot = autoSaveSnapshot; }
    public AgentType getAgentType() { return agentType; }
    public void setAgentType(AgentType agentType) { this.agentType = agentType; }
    /** 兼容方法 — 支持字符串设置 agentType（供前端/JSON反序列化使用） */
    public void setAgentTypeString(String agentType) { this.agentType = AgentType.fromConfigValue(agentType); }
    public List<String> getCapabilities() { return capabilities; }
    public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
    public List<String> getMcpTools() { return mcpTools; }
    public void setMcpTools(List<String> mcpTools) { this.mcpTools = mcpTools; }
    public String getAgentEndpoint() { return agentEndpoint; }
    public void setAgentEndpoint(String agentEndpoint) { this.agentEndpoint = agentEndpoint; }
    public KnowledgeScope getKnowledgeScope() { return knowledgeScope; }
    public void setKnowledgeScope(KnowledgeScope knowledgeScope) { this.knowledgeScope = knowledgeScope; }
    /** 兼容方法 — 支持字符串设置 knowledgeScope */
    public void setKnowledgeScopeString(String knowledgeScope) { this.knowledgeScope = KnowledgeScope.fromConfigValue(knowledgeScope, KnowledgeScope.PROJECT); }
    public ContextLayer getKnowledgeInjectLayer() { return knowledgeInjectLayer; }
    public void setKnowledgeInjectLayer(ContextLayer knowledgeInjectLayer) { this.knowledgeInjectLayer = knowledgeInjectLayer; }
    public List<String> getKnowledgeRefs() { return knowledgeRefs; }
    public void setKnowledgeRefs(List<String> knowledgeRefs) { this.knowledgeRefs = knowledgeRefs; }
    public int getKnowledgeInjectPriority() { return knowledgeInjectPriority; }
    public void setKnowledgeInjectPriority(int knowledgeInjectPriority) { this.knowledgeInjectPriority = knowledgeInjectPriority; }
    public boolean isAutoInjectKnowledge() { return autoInjectKnowledge; }
    public void setAutoInjectKnowledge(boolean autoInjectKnowledge) { this.autoInjectKnowledge = autoInjectKnowledge; }
    public Map<String, Object> getSkillParams() { return skillParams; }
    public void setSkillParams(Map<String, Object> skillParams) { this.skillParams = skillParams; }
    public ExecutorType getExecutorType() { return executorType; }
    public void setExecutorType(ExecutorType executorType) { this.executorType = executorType; }
    /** 兼容方法 — 支持字符串设置 executorType */
    public void setExecutorTypeString(String executorType) { this.executorType = ExecutorType.fromConfigValue(executorType, ExecutorType.SYNC); }
    public int getMaxRetry() { return maxRetry; }
    public void setMaxRetry(int maxRetry) { this.maxRetry = maxRetry; }
    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }
    public String getDomainHint() { return domainHint; }
    public void setDomainHint(String domainHint) { this.domainHint = domainHint; }
    public WorkMode getWorkMode() { return workMode; }
    public void setWorkMode(WorkMode workMode) { this.workMode = workMode; }
    /** 兼容方法 — 支持字符串设置 workMode */
    public void setWorkModeString(String workMode) { this.workMode = WorkMode.fromConfigValue(workMode); }

    // ===== ★ v2 (2026-08-01): 8 个新 section 字段 Getters/Setters =====

    // 权限配置
    public String getRightGroups() { return rightGroups; }
    public void setRightGroups(String rightGroups) { this.rightGroups = rightGroups; }
    public String getRightStrategy() { return rightStrategy; }
    public void setRightStrategy(String rightStrategy) { this.rightStrategy = rightStrategy; }
    public String getVisibleRoles() { return visibleRoles; }
    public void setVisibleRoles(String visibleRoles) { this.visibleRoles = visibleRoles; }
    public String getExecutableRoles() { return executableRoles; }
    public void setExecutableRoles(String executableRoles) { this.executableRoles = executableRoles; }
    public String getAdminRoles() { return adminRoles; }
    public void setAdminRoles(String adminRoles) { this.adminRoles = adminRoles; }
    public String getObserverRoles() { return observerRoles; }
    public void setObserverRoles(String observerRoles) { this.observerRoles = observerRoles; }

    // 服务配置
    public String getSystemServiceImpl() { return serviceImpl; }
    public void setServiceImpl(String serviceImpl) { this.serviceImpl = serviceImpl; }
    public String getServiceMethod() { return serviceMethod; }
    public void setServiceMethod(String serviceMethod) { this.serviceMethod = serviceMethod; }
    public Long getServiceTimeout() { return serviceTimeout; }
    public void setServiceTimeout(Long serviceTimeout) { this.serviceTimeout = serviceTimeout; }

    // A2UI配置
    public String getA2uiTemplate() { return a2uiTemplate; }
    public void setA2uiTemplate(String a2uiTemplate) { this.a2uiTemplate = a2uiTemplate; }
    public String getA2uiMode() { return a2uiMode; }
    public void setA2uiMode(String a2uiMode) { this.a2uiMode = a2uiMode; }

    // Pipeline配置
    public String getPipelineMode() { return pipelineMode; }
    public void setPipelineMode(String pipelineMode) { this.pipelineMode = pipelineMode; }
    public List<Map<String, Object>> getPipelineSteps() { return pipelineSteps; }
    public void setPipelineSteps(List<Map<String, Object>> pipelineSteps) {
        this.pipelineSteps = pipelineSteps != null ? pipelineSteps : new ArrayList<>();
    }

    // 测试配置
    public String getHarnessType() { return harnessType; }
    public void setHarnessType(String harnessType) { this.harnessType = harnessType; }
    public List<Map<String, Object>> getTestCases() { return testCases; }
    public void setTestCases(List<Map<String, Object>> testCases) {
        this.testCases = testCases != null ? testCases : new ArrayList<>();
    }
    public String getAssertionMode() { return assertionMode; }
    public void setAssertionMode(String assertionMode) { this.assertionMode = assertionMode; }
    public String getMockData() { return mockData; }
    public void setMockData(String mockData) { this.mockData = mockData; }

    // 分支配置
    public String getSplitMode() { return splitMode; }
    public void setSplitMode(String splitMode) { this.splitMode = splitMode; }
    public String getJoinMode() { return joinMode; }
    public void setJoinMode(String joinMode) { this.joinMode = joinMode; }
    public String getBranchStrategy() { return branchStrategy; }
    public void setBranchStrategy(String branchStrategy) { this.branchStrategy = branchStrategy; }

    // 附件配置
    public String getAttachmentFormat() { return attachmentFormat; }
    public void setAttachmentFormat(String attachmentFormat) { this.attachmentFormat = attachmentFormat; }
    public List<Map<String, Object>> getAttachmentFields() { return attachmentFields; }
    public void setAttachmentFields(List<Map<String, Object>> attachmentFields) {
        this.attachmentFields = attachmentFields != null ? attachmentFields : new ArrayList<>();
    }
    public String getAttachmentConfigVfsPath() { return attachmentConfigVfsPath; }
    public void setAttachmentConfigVfsPath(String attachmentConfigVfsPath) { this.attachmentConfigVfsPath = attachmentConfigVfsPath; }

    // CRUD配置
    public String getCrudPattern() { return crudPattern; }
    public void setCrudPattern(String crudPattern) { this.crudPattern = crudPattern; }
    public String getCrudTableName() { return crudTableName; }
    public void setCrudTableName(String crudTableName) { this.crudTableName = crudTableName; }

    // ===== ★ C06: GRID 集合属性 Getters/Setters =====

    public List<Map<String, Object>> getSkillList() { return skillList; }
    public void setSkillList(List<Map<String, Object>> skillList) {
        this.skillList = skillList != null ? skillList : new ArrayList<>();
    }

    public List<Map<String, Object>> getCapabilityList() { return capabilityList; }
    public void setCapabilityList(List<Map<String, Object>> capabilityList) {
        this.capabilityList = capabilityList != null ? capabilityList : new ArrayList<>();
    }

    public List<Map<String, Object>> getEventSubscribers() { return eventSubscribers; }
    public void setEventSubscribers(List<Map<String, Object>> eventSubscribers) {
        this.eventSubscribers = eventSubscribers != null ? eventSubscribers : new ArrayList<>();
    }

    public List<Map<String, Object>> getRouteBranches() { return routeBranches; }
    public void setRouteBranches(List<Map<String, Object>> routeBranches) {
        this.routeBranches = routeBranches != null ? routeBranches : new ArrayList<>();
    }

    public List<Map<String, Object>> getPerformerList() { return performerList; }
    public void setPerformerList(List<Map<String, Object>> performerList) {
        this.performerList = performerList != null ? performerList : new ArrayList<>();
    }

    // ===== 附件来源元数据 getter/setter =====
    public String getAttachmentSource() { return attachmentSource; }
    public void setAttachmentSource(String attachmentSource) { this.attachmentSource = attachmentSource; }
    public List<String> getAttachmentParsedFields() { return attachmentParsedFields; }
    public void setAttachmentParsedFields(List<String> attachmentParsedFields) { this.attachmentParsedFields = attachmentParsedFields; }
    public Map<String, Object> getAttachmentParsedLayout() { return attachmentParsedLayout; }
    public void setAttachmentParsedLayout(Map<String, Object> attachmentParsedLayout) { this.attachmentParsedLayout = attachmentParsedLayout; }
    public Map<String, Object> getAttachmentParsedStyles() { return attachmentParsedStyles; }
    public void setAttachmentParsedStyles(Map<String, Object> attachmentParsedStyles) { this.attachmentParsedStyles = attachmentParsedStyles; }
    public String getAttachmentSuggestedComponentType() { return attachmentSuggestedComponentType; }
    public void setAttachmentSuggestedComponentType(String attachmentSuggestedComponentType) { this.attachmentSuggestedComponentType = attachmentSuggestedComponentType; }
    public String getAttachmentVfsPath() { return attachmentVfsPath; }
    public void setAttachmentVfsPath(String attachmentVfsPath) { this.attachmentVfsPath = attachmentVfsPath; }
    public String getAttachmentContentHash() { return attachmentContentHash; }
    public void setAttachmentContentHash(String attachmentContentHash) { this.attachmentContentHash = attachmentContentHash; }
    public String getAttachmentParsedTextVfsPath() { return attachmentParsedTextVfsPath; }
    public void setAttachmentParsedTextVfsPath(String attachmentParsedTextVfsPath) { this.attachmentParsedTextVfsPath = attachmentParsedTextVfsPath; }

    /**
     * ★ C06: 通用集合属性 getter — 按名称获取 GRID 集合数据
     * 供 SkillFlowEngine 等运行时统一消费, 避免硬编码每个集合名
     * @param collectionName 集合属性名 (skillList/capabilityList/eventSubscribers/routeBranches/performerList)
     * @return 集合数据, 未知名返回空列表
     */
    public List<Map<String, Object>> getCollection(String collectionName) {
        if (collectionName == null) return new ArrayList<>();
        switch (collectionName) {
            case "skillList": return skillList;
            case "capabilityList": return capabilityList;
            case "eventSubscribers": return eventSubscribers;
            case "routeBranches": return routeBranches;
            case "performerList": return performerList;
            default: return new ArrayList<>();
        }
    }
}
