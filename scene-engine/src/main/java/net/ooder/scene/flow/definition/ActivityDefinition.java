package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.ooder.annotation.Attributetype;
import net.ooder.annotation.DurationUnit;
import net.ooder.bpm.client.*;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.metadata.annotation.BpmCollectionItem;
import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.JoinMode;
import net.ooder.bpm.metadata.enums.NoMatchPolicy;
import net.ooder.bpm.metadata.enums.SplitMode;
import net.ooder.bpm.metadata.enums.activitydef.*;
import net.ooder.common.CommonYesNoEnum;
import net.ooder.config.ActivityDefImpl;

/**
 * 活动定义 - SkillFlow流程中的最小执行单元定义。
 *
 * <p>统一抽象 NlpSkillFlowNode、WorkflowNode、PipelineWorkflowStepDefinition，
 * 每个Activity对应一个可执行的Skill执行器。</p>
 *
 * <p>命名约定：{step前缀}_{节点名}，如 ic_rag_check, dg_designer_demotion</p>
 *
 * <h3>v4 架构变更：</h3>
 * <ul>
 *   <li>ActivityType精简为6核心类型: TASK/LLM_AGENT/AGENT_EVENT/HUMAN/SUBPROCESS/CALL_ACTIVITY</li>
 *   <li>TASK 统一由 skillId 驱动（技能绑定）；原 TaskMode 枚举(SKILLS/SCENE_GROUP/SERVICE/SCRIPT)已移除——
 *       SERVICE/SCRIPT 降级为 SKILLS 执行，SCENE_GROUP 场景逻辑并入 SUBPROCESS</li>
 *   <li>SUBPROCESS 承载场景组(activitysSet)：type=SUBPROCESS 且 embeddedActivities 非空时，
 *       由 activitysSetSceneGroupId/activitysSetContextInjection/activitysSetLlmSource 描述场景配置，
 *       运行时路由到 SceneGroupExecutionEngine 自驱动</li>
 *   <li>LLM_AGENT子模式(llmMode): SINGLE(独立LLM)/HARNESS(多轮校验)/PROGRESSIVE(渐进式自主驱动)</li>
 *   <li>HUMAN子模式(humanMode): CONFIRM(确认)/FORM(表单)/APPROVAL(审批)/DELEGATE(委托)</li>
 *   <li>AGENT_EVENT强制分支分裂 + eventMergeMode(JOIN_BACK/MERGE_JOIN/AUTO_ADVANCE)</li>
 *   <li>移除所有旧兼容类型(LLM_CALL/HUMAN_AGENT/HUMAN_TASK/AGENT_TASK/GATEWAY/LOOP等)</li>
 *   <li>移除 FailureStrategy → 由 noMatchPolicy + Transition(BACKWARD) 替代</li>
 * </ul>
 */
public class ActivityDefinition  {

    /** 活动唯一ID，如 "ic_rag_check" */
    @BpmField(label = "活动ID", type = "text", readonly = true, required = true, section = "基本信息", order = 1)
    private String activityId;

    /** 显示名称 */
    @BpmField(label = "显示名称", type = "text", section = "基本信息", order = 2)
    private String displayName;

    /** 描述 */
    @BpmField(label = "描述", type = "textarea", section = "基本信息", order = 3, placeholder = "描述此活动的作用...")
    private String description;

    /** 活动类型 - 仅执行语义，无控制语义 */
    @BpmField(label = "活动类型", type = "select", defaultValue = "TASK", section = "基本信息", order = 4,
              enumClass = "net.ooder.bpm.metadata.enums.ActivityType", required = true,
              description = "8种: START/END/TASK/LLM_AGENT/HUMAN/AGENT_EVENT/SUBPROCESS/CALL_ACTIVITY")
    private ActivityType type;

    /** 所属泳道ID */
    @BpmField(label = "所属泳道", type = "text", section = "基本信息", order = 7,
              description = "活动所属泳道ID，用于泳道分组渲染")
    private String swimLaneId;

    /** 泳道内执行顺序 */
    private int order;

    /**
     * ★★★ P1 分阶段架构(2026-07-30): 所属阶段ID
     * <p>空表示归属默认阶段(兼容旧流程，未启用分阶段的流程忽略此字段)。</p>
     * <p>非空时，前端按阶段分组渲染(阶段导航条+阶段时间轴)，
     * 后端按阶段推进(plan作用域限定到阶段，HUMAN作用域隔离到阶段)。</p>
     *
     * @see net.ooder.scene.flow.definition.PhaseDefinition
     */
    // ★ 2026-10-13（财务流程 UI 审计修复 #2）：type 由 select 改为 text。
    //   原 select 无 enumClass/dataSource → 后端下发 options=[] → 前端渲染空下拉，
    //   空值既无「未分配」占位也无可选阶段（阶段列表需按流程动态加载，见 RAD/docs/bpm-field-audit.md P1）。
    //   收敛为 text + placeholder：空值显式提示「未分配」，可直接填写阶段ID（与 bpm-field-audit 建议的
    //   "或改为 text+自动补全" 一致）。
    @BpmField(label = "所属阶段", type = "text", section = "基本信息", order = 5,
              placeholder = "未分配",
              description = "活动归属的阶段ID，用于分阶段时间轴和plan作用域(空=未分配/默认阶段)")
    private String phaseRef;

    /** 绑定的Skill执行器ID */
    @BpmField(label = "技能执行器ID", type = "text", section = "基本信息", order = 6,
              description = "绑定的Skill执行器ID，TASK类型必填")
    private String skillId;

    // ==================== ★ 2026-10-17（属性消费审计接线 #1）：超时策略三字段 ====================
    //   背景：面板「交互」Tab 一直可填超时时间/时间单位/超时策略，但 scene-engine 的
    //   ActivityDefinition **没有这三个字段** ⇒ JSON 反序列化时被静默丢弃，配置根本存不下来
    //   （比"存了但引擎不读"更严重）。此处补齐模型字段（@BpmField 使 schema/面板同步可用），
    //   为 ResumeService 看门狗消费（超时告警/策略建议）铺路。

    /** 处理期限（数值，与 durationUnit 配合；0/空 = 不限） */
    @BpmField(label = "超时时间", type = "number", defaultValue = "0", section = "交互", order = 13,
              description = "人工活动的处理期限（与时间单位配合；0 或空 = 不限）")
    private Integer limit;

    /** 时间单位（MINUTE/HOUR/DAY） */
    @BpmField(label = "时间单位", type = "select", defaultValue = "HOUR", section = "交互", order = 14,
              enumClass = "net.ooder.scene.flow.definition.ActivityDurationUnit",
              description = "超时时间单位：MINUTE / HOUR / DAY")
    private String durationUnit = "HOUR";

    /**
     * 到期处理办法。
     * <p>取值与旧引擎 {@code ActivityDefDeadLineOperation} 对齐：
     * DEFAULT（仅告警）/ DELAY（延期）/ TAKEBACK（自动收回）/ SURROGATE（代办接收）。</p>
     * <p>当前 scene-engine 只消费到「告警 + 建议」，不自动执行 TAKEBACK/SURROGATE
     * （避免无执行证据时制造伪闭环）。</p>
     */
    @BpmField(label = "超时策略", type = "select", defaultValue = "DEFAULT", section = "交互", order = 15,
              enumClass = "net.ooder.scene.flow.definition.ActivityDeadlineOperation",
              description = "DEFAULT=仅告警 / DELAY=建议延期 / TAKEBACK=建议收回 / SURROGATE=建议代办")
    private String deadlineOperation = "DEFAULT";

    /** 入边汇聚模式 - 替代Gateway的Join */
    @BpmField(label = "汇聚模式", type = "select", defaultValue = "XOR_JOIN", section = "流程控制", order = 11,
              enumClass = "net.ooder.bpm.metadata.enums.JoinMode",
              description = "XOR_JOIN=任一汇聚 / AND_JOIN=全部汇聚 / COMPLEX_JOIN=混合汇聚 / NONE=无汇聚")
    private JoinMode joinMode = JoinMode.XOR_JOIN;

    /** 出边分裂模式 - 替代Gateway的Split */
    @BpmField(label = "分支模式", type = "select", defaultValue = "XOR_SPLIT", section = "流程控制", order = 10,
              enumClass = "net.ooder.bpm.metadata.enums.SplitMode",
              description = "AND_SPLIT=并行分支 / XOR_SPLIT=排他分支 / DEFAULT=默认")
    private SplitMode splitMode = SplitMode.XOR_SPLIT;

    /** 无路由匹配策略 - 替代FailureStrategy */
    @BpmField(label = "无匹配策略", type = "select", defaultValue = "SKIP", section = "流程控制", order = 12,
              enumClass = "net.ooder.bpm.metadata.enums.NoMatchPolicy",
              description = "FAIL/SKIP/DEFAULT/RETRY_LAST/WAIT/ESCALATE_HUMAN")
    private NoMatchPolicy noMatchPolicy = NoMatchPolicy.SKIP;

    /** 所需输入标识列表 */
    @BpmField(label = "所需输入", type = "grid", section = "基本信息", order = 8,
              description = "所需输入标识列表，用于上游产物消费")
    @BpmCollectionItem(itemLabel = "输入")
    private List<String> requiredInputs = new ArrayList<>();

    /** 产出标识列表 */
    @BpmField(label = "产出标识", type = "grid", section = "基本信息", order = 9,
              description = "产出标识列表，供下游活动消费")
    @BpmCollectionItem(itemLabel = "产出")
    private List<String> producedOutputs = new ArrayList<>();

    /**
     * 是否需要人工确认。
     *
     * <p><b>诚实口径（2026-10-17 属性审计）</b>：该字段**不改变执行分支**——它只被写入
     * pauseInfo（SkillFlowEngine:3487 / ResumeService:1291 / ActivityDispatcher:2228 /
     * RoutingService:1520）与执行摘要（ExecutionSummaryWriter:90），供前端展示与事后审计。
     "执行前人工闸门"请使用 HUMAN 节点（humanMode + 办理人）实现。</p>
     */
    @BpmField(label = "需人工确认", type = "checkbox", defaultValue = "false", section = "基本设置", order = 1,
              description = "仅进入暂停信息与执行摘要（展示/审计用），不拦截执行；执行前人工闸门请用 HUMAN 节点",
              consumer = "SkillFlowEngine:3487/ResumeService:1291/ActivityDispatcher:2228 → pauseInfo；ExecutionSummaryWriter:90 → 执行摘要",
              observeKey = "pauseInfo.humanConfirmRequired / execSummary.humanConfirmRequired")
    private boolean humanConfirmRequired;

    /** 活动特定配置（含 llmPluginRef, capabilityRefs, knowledgeBinding 等） */
    private Map<String, Object> config = new HashMap<>();

    /** ★ 守卫配置 — 活动级LLM循环守卫（覆盖流程级默认值） */
    @BpmField(label = "活动级守卫", type = "section", section = "基本设置", order = 2,
              description = "活动级LLM循环守卫配置，覆盖流程级默认值")
    private GuardConfig.ActivityGuard guardConfig = new GuardConfig.ActivityGuard();

    /** 是否启用 */
    @BpmField(label = "是否启用", type = "checkbox", defaultValue = "true", section = "基本设置", order = 3,
              description = "活动是否启用，禁用时跳过执行")
    private boolean enabled = true;

    /**
     * ★ 监听器配置 — 三层监听器机制
     * <ul>
     *   <li>通用层(generic): 所有活动共享，如SseEventPushListener</li>
     *   <li>领域层(domain): 按流程classification分发，如 &lt;领域分类&gt;</li>
     *   <li>业务定制层(custom): 按活动ID精确匹配</li>
     * </ul>
     */
    @BpmField(label = "监听器列表", type = "grid", section = "监听器", order = 1,
              description = "三层监听器：通用层(generic)/领域层(domain)/业务定制层(custom)")
    @BpmCollectionItem(itemLabel = "监听器",
              columns = {"event:事件类型", "className:实现类", "type:类型"})
    private List<Listener> listeners = new ArrayList<>();

    /**
     * ★ 展现注解 — 控制前端渲染行为
     * <ul>
     *   <li>displayMode: 渲染模式(card/list/markdown/table)</li>
     *   <li>collapsible: 是否可折叠</li>
     *   <li>showDuration: 是否显示耗时</li>
     *   <li>icon: 步骤图标</li>
     * </ul>
     */
    @BpmField(label = "展现注解", type = "keyvalue", section = "扩展", order = 10,
              description = "控制前端渲染行为：displayMode/collapsible/showDuration/icon等")
    private Map<String, Object> displayAnnotation = new HashMap<>();

    /** ★ 预估执行时间（毫秒），用于前端进度条和时间预估。0=未知 */
    @BpmField(label = "预估执行时间", type = "number", defaultValue = "0", section = "时序配置", order = 1,
              unit = "毫秒", description = "预估执行时间(毫秒)，0=未知，用于前端进度条和时间预估")
    private long estimatedDurationMs;

    /** 所属流程定义 */
    private ProcessDefinition processDefinition;

    // ===== ★ v4 子模式字段 =====
    // 注：TASK 子模式(TaskMode)已移除——TASK 统一由 skillId 驱动技能绑定执行；
    //     场景组自驱动逻辑已并入 SUBPROCESS（见下方 activitysSet 字段）。

    /** ★ LLM_AGENT子模式 — 区分独立LLM/harness/渐进式 */
    @BpmField(label = "LLM子模式", type = "select", defaultValue = "SINGLE", section = "子模式", order = 21,
              enumClass = "net.ooder.scene.flow.definition.ActivityDefinition$LlmMode",
              visibleWhen = "type == 'LLM_AGENT'",
              description = "SINGLE=独立LLM / HARNESS=多轮校验 / PROGRESSIVE=渐进式自主驱动")
    private LlmMode llmMode = LlmMode.SINGLE;

    /** ★ HUMAN子模式 — 区分确认/表单/审批/委托 */
    @BpmField(label = "HUMAN子模式", type = "select", defaultValue = "CONFIRM", section = "子模式", order = 22,
              enumClass = "net.ooder.scene.flow.definition.ActivityDefinition$HumanMode",
              visibleWhen = "type == 'HUMAN'",
              description = "CONFIRM=确认 / FORM=表单 / APPROVAL=审批 / DELEGATE=委托 / EXCEPTION_INTERVENTION=例外介入")
    private HumanMode humanMode = HumanMode.CONFIRM;

    /** ★ AGENT_EVENT事件合并模式 — 事件分支满足条件后如何回归主流程 */
    @BpmField(label = "事件合并模式", type = "select", defaultValue = "AUTO_ADVANCE", section = "子模式", order = 23,
              enumClass = "net.ooder.scene.flow.definition.ActivityDefinition$EventMergeMode",
              visibleWhen = "type == 'AGENT_EVENT'",
              description = "JOIN_BACK=回到分裂节点 / MERGE_JOIN=到指定汇聚 / AUTO_ADVANCE=直接推进")
    private EventMergeMode eventMergeMode = EventMergeMode.AUTO_ADVANCE;

    /**
     * ★ S2/G3(2026-10-11): AGENT_EVENT 语义模式。
     * <p>详见 docs/workflow-concept-alignment.md §8.7/§8.9。**空** ⇒ 采用全局缺省
     * （{@code scene.flow.agent-event.default-mode}，缺省 {@code SYNC_PAUSE}）。</p>
     */
    @BpmField(label = "事件模式", type = "select", section = "子模式", order = 24,
              enumClass = "net.ooder.scene.flow.definition.ActivityDefinition$EventMode",
              visibleWhen = "type == 'AGENT_EVENT'",
              description = "SYNC_PAUSE=暂停等待事件/HUMAN并由LLM决定路由(默认) / PARALLEL_HOOK=埋点不阻断并独立激活分支")
    private EventMode eventMode;

    // 注：原 TASK 场景字段 sceneGroupId / sceneGroupContextInjection / llmConfigInherit 已移除——
    //     场景配置改由 SUBPROCESS 的 activitysSetSceneGroupId / activitysSetContextInjection /
    //     activitysSetLlmSource 承载（见下方 Phase C 字段块）。

    /** ★ 合并汇聚节点ID — eventMergeMode=MERGE_JOIN时必填，指定AND_JOIN汇聚节点 */
    @BpmField(label = "合并汇聚节点ID", type = "text", section = "子模式", order = 27,
              placeholder = "如: join_node_1",
              visibleWhen = "eventMergeMode == 'MERGE_JOIN'",
              description = "eventMergeMode=MERGE_JOIN时必填，指定AND_JOIN汇聚节点ID")
    private String mergeJoinNodeId;

    // ===== ★ 2026-10-10（A2A 审计任务 T6-schema）：活动级「委托目标」一等字段（可选） =====

    /**
     * ★ 2026-10-10（A2A 审计任务 T6-schema）：BPM routeTo 委托目标 agentId（可选）。
     * <p>非空时，{@code RouteToEngine.executeRouteTo} 会通过 6 参 {@code routeToWithType}
     * 将该 agentId 透传至远端 BPM（注入 {@code RightCtx.AGENT_ID}），实现活动级跨节点委托。</p>
     * <p><b>向后兼容</b>：默认 null（可来自活动 JSON 一等字段 {@code delegationTargetAgentId}，
     * 或 {@code config} 同名键），为空时不改变任何既有路由行为。</p>
     */
    private String delegationTargetAgentId;

    /**
     * ★ 2026-10-10（A2A 审计任务 T6-schema）：委托目标节点 ID（可选，本期仅声明不消费）。
     * <p>来源同 {@link #delegationTargetAgentId}（活动 JSON 一等字段或
     * {@code config.delegationTargetNodeId}）。</p>
     */
    private String delegationTargetNodeId;

    // ===== ★ Phase C: activitysSet 字段（SUBPROCESS+embeddedActivities 承载场景组活动副本）=====

    /**
     * ★ activitysSet 内嵌活动副本 — SUBPROCESS 类型作为 SG activitysSet 时承载场景 process-def 的活动副本。
     * <p>编辑仅针对当前流程场景的副本有效，不修改原始 process-def（copy-on-write 语义）。</p>
     * <p>当此字段非空且 type=SUBPROCESS 时，该活动被识别为 activitysSet，
     * 运行时路由到 SceneGroupExecutionEngine，双击可在设计器中以子流程方式打开编辑。</p>
     */
    private List<ActivityDefinition> embeddedActivities = new ArrayList<>();

    /** ★ activitysSet 关联的场景组ID — SUBPROCESS+embeddedActivities 时必填，如 "rad" */
    private String activitysSetSceneGroupId;

    /** ★ activitysSet 上下文注入 — 等价于原 sceneGroupContextInjection，SUBPROCESS 承载时使用 */
    private Map<String, Object> activitysSetContextInjection = new HashMap<>();

    /** ★ activitysSet LLM 来源 — SG_OWN / PROCESS_FALLBACK，SUBPROCESS 承载时使用 */
    private LlmSource activitysSetLlmSource;

    public ActivityDefinition() {}

    // ===== Getters & Setters =====

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public ActivityType getType() { return type; }
    public void setType(ActivityType type) { this.type = type; }

    public String getSwimLaneId() { return swimLaneId; }
    public void setSwimLaneId(String swimLaneId) { this.swimLaneId = swimLaneId; }

    public int getOrder() { return order; }
    public void setOrder(int order) { this.order = order; }

    /** ★★★ P1 分阶段架构: 所属阶段ID */
    public String getPhaseRef() { return phaseRef; }
    public void setPhaseRef(String phaseRef) { this.phaseRef = phaseRef; }

    public String getSkillId() { return skillId; }
    public void setSkillId(String skillId) { this.skillId = skillId; }

    /** ★ 2026-10-17：处理期限（0/空 = 不限） */
    public Integer getLimit() { return limit; }
    public void setLimit(Integer limit) { this.limit = limit; }

    /** ★ 2026-10-17：时间单位（MINUTE/HOUR/DAY） */
    public String getDurationUnit() { return durationUnit; }
    public void setDurationUnit(String durationUnit) { this.durationUnit = durationUnit; }

    /** ★ 2026-10-17：到期处理办法（DEFAULT/DELAY/TAKEBACK/SURROGATE） */
    public String getDeadlineOperation() { return deadlineOperation; }
    public void setDeadlineOperation(String deadlineOperation) { this.deadlineOperation = deadlineOperation; }

    public JoinMode getJoinMode() { return joinMode; }
    public void setJoinMode(JoinMode joinMode) { this.joinMode = joinMode != null ? joinMode : JoinMode.XOR_JOIN; }

    public SplitMode getSplitMode() { return splitMode; }
    public void setSplitMode(SplitMode splitMode) { this.splitMode = splitMode != null ? splitMode : SplitMode.XOR_SPLIT; }

    public NoMatchPolicy getNoMatchPolicy() { return noMatchPolicy; }
    public void setNoMatchPolicy(NoMatchPolicy noMatchPolicy) { this.noMatchPolicy = noMatchPolicy != null ? noMatchPolicy : NoMatchPolicy.SKIP; }

    public List<String> getRequiredInputs() { return requiredInputs; }
    public void setRequiredInputs(List<String> requiredInputs) { this.requiredInputs = requiredInputs != null ? requiredInputs : new ArrayList<>(); }

    public List<String> getProducedOutputs() { return producedOutputs; }
    public void setProducedOutputs(List<String> producedOutputs) { this.producedOutputs = producedOutputs != null ? producedOutputs : new ArrayList<>(); }

    public boolean isHumanConfirmRequired() { return humanConfirmRequired; }
    public void setHumanConfirmRequired(boolean humanConfirmRequired) { this.humanConfirmRequired = humanConfirmRequired; }

    public Map<String, Object> getConfig() { return config; }
    public void setConfig(Map<String, Object> config) { this.config = config != null ? config : new HashMap<>(); }

    public GuardConfig.ActivityGuard getGuardConfig() { return guardConfig; }
    public void setGuardConfig(GuardConfig.ActivityGuard guardConfig) { this.guardConfig = guardConfig != null ? guardConfig : new GuardConfig.ActivityGuard(); }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public List<Listener> getListeners() { return listeners; }


    public void setListeners(List<Listener> listeners) { this.listeners = listeners != null ? listeners : new ArrayList<>(); }

    public Map<String, Object> getDisplayAnnotation() { return displayAnnotation; }
    public void setDisplayAnnotation(Map<String, Object> displayAnnotation) { this.displayAnnotation = displayAnnotation != null ? displayAnnotation : new HashMap<>(); }

    public long getEstimatedDurationMs() { return estimatedDurationMs; }
    public void setEstimatedDurationMs(long estimatedDurationMs) { this.estimatedDurationMs = estimatedDurationMs; }

    public ProcessDefinition getProcessDefinition() { return processDefinition; }
    public void setProcessDefinition(ProcessDefinition processDefinition) { this.processDefinition = processDefinition; }

    // ===== ★ v4 子模式 Getters & Setters =====

    public LlmMode getLlmMode() { return llmMode; }
    public void setLlmMode(LlmMode llmMode) { this.llmMode = llmMode != null ? llmMode : LlmMode.SINGLE; }

    /** ★ Phase 5: 任务执行模式 */
    public TaskExecutionMode getTaskExecutionMode() { return taskExecutionMode; }
    public void setTaskExecutionMode(TaskExecutionMode taskExecutionMode) {
        this.taskExecutionMode = taskExecutionMode != null ? taskExecutionMode : TaskExecutionMode.LOCAL;
    }

    public HumanMode getHumanMode() { return humanMode; }
    public void setHumanMode(HumanMode humanMode) { this.humanMode = humanMode != null ? humanMode : HumanMode.CONFIRM; }

    public EventMergeMode getEventMergeMode() { return eventMergeMode; }
    public void setEventMergeMode(EventMergeMode eventMergeMode) { this.eventMergeMode = eventMergeMode != null ? eventMergeMode : EventMergeMode.AUTO_ADVANCE; }

    /** ★ S2/G3: AGENT_EVENT 语义模式（可空 ⇒ 采用全局缺省）。 */
    public EventMode getEventMode() { return eventMode; }
    public void setEventMode(EventMode eventMode) { this.eventMode = eventMode; }

    /** ★ 合并汇聚节点ID — eventMergeMode=MERGE_JOIN时必填 */
    public String getMergeJoinNodeId() { return mergeJoinNodeId; }
    public void setMergeJoinNodeId(String mergeJoinNodeId) { this.mergeJoinNodeId = mergeJoinNodeId; }

    // ===== ★ 2026-10-10（A2A 审计任务 T6-schema）：委托目标 Getters & Setters =====

    /**
     * ★ 委托目标 agentId（可选）。
     * <p>优先返回活动级一等字段；为空时回退解析 {@code config} 同名键
     * {@code delegationTargetAgentId}（兼容 definition.json 中把委托目标写在活动 config 里）。</p>
     * <p>默认（两处均未配置）返回 null → 不改变既有行为。</p>
     */
    public String getDelegationTargetAgentId() {
        if (delegationTargetAgentId != null && !delegationTargetAgentId.isEmpty()) {
            return delegationTargetAgentId;
        }
        return _configString("delegationTargetAgentId");
    }
    public void setDelegationTargetAgentId(String delegationTargetAgentId) { this.delegationTargetAgentId = delegationTargetAgentId; }

    /**
     * ★ 委托目标节点 ID（可选）。优先一等字段，为空时回退 {@code config.delegationTargetNodeId}。
     */
    public String getDelegationTargetNodeId() {
        if (delegationTargetNodeId != null && !delegationTargetNodeId.isEmpty()) {
            return delegationTargetNodeId;
        }
        return _configString("delegationTargetNodeId");
    }
    public void setDelegationTargetNodeId(String delegationTargetNodeId) { this.delegationTargetNodeId = delegationTargetNodeId; }

    /** ★ 2026-10-10（T6-schema）：从 config 读取字符串键，空串归一为 null。 */
    private String _configString(String key) {
        if (config == null || key == null) return null;
        Object v = config.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    // ===== ★ Phase C: activitysSet Getters & Setters =====

    public List<ActivityDefinition> getEmbeddedActivities() { return embeddedActivities; }
    public void setEmbeddedActivities(List<ActivityDefinition> embeddedActivities) {
        this.embeddedActivities = embeddedActivities != null ? embeddedActivities : new ArrayList<>();
    }

    public String getActivitysSetSceneGroupId() { return activitysSetSceneGroupId; }
    public void setActivitysSetSceneGroupId(String activitysSetSceneGroupId) {
        this.activitysSetSceneGroupId = activitysSetSceneGroupId;
    }

    public Map<String, Object> getActivitysSetContextInjection() { return activitysSetContextInjection; }
    public void setActivitysSetContextInjection(Map<String, Object> injection) {
        this.activitysSetContextInjection = injection != null ? injection : new HashMap<>();
    }

    public LlmSource getActivitysSetLlmSource() { return activitysSetLlmSource; }
    public void setActivitysSetLlmSource(LlmSource activitysSetLlmSource) {
        this.activitysSetLlmSource = activitysSetLlmSource;
    }

    /**
     * ★ 是否为 activitysSet（SG 内部活动块副本）
     * <p>判定条件：type=SUBPROCESS 且 embeddedActivities 非空</p>
     * <p>当返回 true 时，运行时路由到 SceneGroupExecutionEngine（不进入普通子流程执行路径），
     * 双击在设计器中以子流程方式打开 embeddedActivities 副本编辑。</p>
     */
    public boolean isActivitysSet() {
        return type == ActivityType.SUBPROCESS
                && embeddedActivities != null && !embeddedActivities.isEmpty();
    }

    /** 是否为LLM Harness模式 */
    public boolean isLlmHarness() {
        return type == ActivityType.LLM_AGENT && (llmMode == LlmMode.HARNESS || llmMode == LlmMode.PROGRESSIVE);
    }

    /** 是否为虚拟结束节点（对应bpm-web的VIRTUAL_LAST_DEF） */
    public boolean isEndNode() {
        return type != null && type.isEndNode();
    }

    // ===== ★ HUMAN自动放行便捷方法 =====

    /**
     * ★ HUMAN自动放行 — 从config.autoPass读取，默认false。
     * <p>当autoPass=true时，HUMAN节点不暂停流程，直接自动确认通过并路由到下一活动。</p>
     * <p>适用场景：designer模式下的审批/确认节点，用户不希望手动干预，让流程自动完成。</p>
     * <p>配置方式：在activity的config中设置 "autoPass": true</p>
     */
    public boolean isAutoPass() {
        if (config == null) return false;
        Object val = config.get("autoPass");
        return Boolean.TRUE.equals(val);
    }

    /**
     * ★ HUMAN自动放行延迟(ms) — 从config.autoPassDelayMs读取，默认3000ms。
     * <p>autoPass=true时，等待指定毫秒后自动通过，给前端一个短暂的展示窗口。</p>
     * <p>设为0则立即通过，不等待。</p>
     */
    public long getAutoPassDelayMs() {
        if (config == null) return 3000L;
        Object val = config.get("autoPassDelayMs");
        if (val instanceof Number) return ((Number) val).longValue();
        return 3000L;
    }

    // ===== ★ SSE推送策略便捷方法（从displayAnnotation读取） =====

    /**
     * ★ SSE推送策略：是否在plan骨架中显示
     * 从displayAnnotation.showInPlan读取，默认true（未配置时显示）
     */
    public boolean isShowInPlan() {
        Object val = displayAnnotation.get("showInPlan");
        return val == null || Boolean.TRUE.equals(val);
    }

    /**
     * ★ SSE推送策略：是否推送flow_step事件
     * 从displayAnnotation.pushStep读取，默认true（未配置时推送）
     */
    public boolean isPushStep() {
        Object val = displayAnnotation.get("pushStep");
        return val == null || Boolean.TRUE.equals(val);
    }

    /**
     * ★ SSE推送策略：自定义步骤显示名
     * 从displayAnnotation.stepLabel读取，覆盖displayName
     */
    public String getStepLabel() {
        Object val = displayAnnotation.get("stepLabel");
        return val != null ? val.toString() : null;
    }

    /**
     * ★ 子流程默认折叠：从displayAnnotation.defaultCollapsed读取
     */
    public boolean isDefaultCollapsed() {
        Object val = displayAnnotation.get("defaultCollapsed");
        return Boolean.TRUE.equals(val);
    }

    /**
     * ★ SSE推送策略：步骤图标
     * 从displayAnnotation.icon读取，供前端步骤图标渲染
     */
    public String getIcon() {
        Object val = displayAnnotation.get("icon");
        return val != null ? val.toString() : null;
    }

    /**
     * ★ SSE推送策略：步骤分类
     * 从displayAnnotation.classification读取，用于前端判断步骤类别（validation/integrate/fallback等）
     */
    public String getClassification() {
        Object val = displayAnnotation.get("classification");
        return val != null ? val.toString() : null;
    }

    /**
     * ★★★ P0(2026-08-14): 活动字幕配置 - 从 displayAnnotation.subtitles 读取。
     * <p>字幕配置结构（JSON）：</p>
     * <pre>
     * "subtitles": {
     *   "executing": "正在分析用户意图和需求...",
     *   "paused": "子流程暂停 - 等待内部人工确认节点完成",
     *   "completed": "理解完成 - 意图识别+需求分析已完成",
     *   "autoPassed": "已自动确认通过（配置为自动放行）"
     * }
     * </pre>
     * <p>各阶段活动可在 definition.json 的 displayAnnotation 中配置 subtitles，
     * 后端统一读取，避免 Java/JS 硬编码。</p>
     *
     * @param phase 阶段名称（executing/paused/completed/autoPassed）
     * @return 字幕文本，未配置时返回 null
     */
    @SuppressWarnings("unchecked")
    public String getSubtitle(String phase) {
        if (displayAnnotation == null || phase == null) return null;
        Object subtitlesObj = displayAnnotation.get("subtitles");
        if (!(subtitlesObj instanceof Map)) return null;
        Object text = ((Map<String, Object>) subtitlesObj).get(phase);
        return text != null ? text.toString() : null;
    }

    // ===== 富化描述构建 =====

    /**
     * ★ 构建富化活动描述 — 根据活动类型拼接类型特化信息，供所有消费点统一使用。
     *
     * <p>描述构建规则：</p>
     * <ul>
     *   <li>LLM_AGENT: LLM: {意图} — {description}（可用工具: {tools}）</li>
     *   <li>HUMAN: 人工({humanMode}): {handler} — {description}</li>
     *   <li>AGENT_EVENT: 事件: {eventType} — {description}</li>
     *   <li>TASK: {description}（调用: {tools}）或 场景组[{sgId}]: {description}</li>
     *   <li>SUBPROCESS / CALL_ACTIVITY: 子流程[{subFlowDefId}]: {description}</li>
     * </ul>
     */
    public static String buildRichActivityDescription(ActivityDefinition actDef) {
        if (actDef == null) return "未知活动";

        String baseDesc = sanitizeUserDescription(actDef.getDescription());
        String dispName = actDef.getDisplayName();
        ActivityType type = actDef.getType();

        String base = (baseDesc != null && !baseDesc.isEmpty()) ? baseDesc :
                      (dispName != null && !dispName.isEmpty()) ? dispName :
                      actDef.getActivityId();

        if (type == null) return base;

        StringBuilder rich = new StringBuilder();

        switch (type) {
            case LLM_AGENT:
                rich.append("LLM: ");
                String llmIntention = _extractLlmIntention(actDef);
                if (llmIntention != null && !llmIntention.isEmpty()) {
                    rich.append(llmIntention).append(" — ");
                }
                rich.append(base);
                List<String> fcTools = _extractFcToolNames(actDef);
                if (!fcTools.isEmpty()) {
                    rich.append("（可用工具: ").append(String.join(", ", fcTools)).append("）");
                }
                break;

            case HUMAN:
                rich.append("人工(").append(actDef.getHumanMode().getLabel()).append("): ");
                String handler = _extractHandlerInfo(actDef);
                if (handler != null && !handler.isEmpty()) {
                    rich.append(handler).append(" — ");
                }
                rich.append(base);
                break;

            case AGENT_EVENT:
                rich.append("事件: ");
                String eventType = _extractEventType(actDef);
                if (eventType != null && !eventType.isEmpty()) {
                    rich.append(eventType).append(" — ");
                }
                rich.append(base);
                break;

            case TASK:
                rich.append(base);
                List<String> taskTools = _extractActivityToolNames(actDef);
                if (!taskTools.isEmpty()) {
                    rich.append("（调用: ").append(String.join(", ", taskTools)).append("）");
                }
                break;

            case SUBPROCESS:
            case CALL_ACTIVITY:
                String subFlowId = _extractSubFlowDefId(actDef);
                if (subFlowId != null && !subFlowId.isEmpty()) {
                    rich.append("子流程[").append(subFlowId).append("]: ");
                } else {
                    rich.append("子流程: ");
                }
                rich.append(base);
                break;

            default:
                rich.append(base);
        }

        return rich.toString();
    }

    /**
     * ★ 构建类型标签+短描述 — 用于plan骨架和步骤预览等需简洁描述的场景。
     * ★★★ Loop#22: description经sanitizeUserDescription净化，剥离开发注释(★/Phase/P1等标记)
     */
    public static String buildTypedShortDescription(ActivityDefinition actDef) {
        if (actDef == null) return "";
        String desc = sanitizeUserDescription(actDef.getDescription());
        if (desc == null || desc.isEmpty()) desc = actDef.getDisplayName();
        if (desc == null || desc.isEmpty()) desc = actDef.getActivityId();

        ActivityType type = actDef.getType();
        if (type == null) return desc;

        String typeTag;
        switch (type) {
            case LLM_AGENT: typeTag = "LLM"; break;
            case HUMAN: typeTag = "人工"; break;
            case AGENT_EVENT: typeTag = "事件"; break;
            case TASK:
                // TASK 统一由 skillId 驱动，无类型前缀标签（原"场景组"标签随 TaskMode 移除）
                typeTag = null;
                break;
            case SUBPROCESS: case CALL_ACTIVITY: typeTag = "子流程"; break;
            default: return desc;
        }
        return typeTag != null ? "[" + typeTag + "] " + desc : desc;
    }

    // ===== ★★★ Loop#22: Description净化 — 剥离开发注释，仅保留用户可见的业务描述 =====

    /**
     * 净化ActivityDefinition.description，剥离开发注释标记，仅保留用户友好的业务描述。
     *
     * <h3>净化规则：</h3>
     * <ul>
     *   <li>剥离★/★★★等标记符号</li>
     *   <li>剥离Phase/P1/P2/US-xx/Loop#xx等开发标记</li>
     *   <li>剥离日期标记(2026-07-xx)</li>
     *   <li>剥离"根因:""修复:""对齐"等技术注释关键词</li>
     *   <li>提取Stage描述中的核心业务部分(Stage0/Stage1等前缀后的业务描述)</li>
     * </ul>
     *
     * @param rawDescription 原始description字段值
     * @return 净化后的用户可见描述；若净化后为空则返回null（由调用方降级到displayName/activityId）
     */
    public static String sanitizeUserDescription(String rawDescription) {
        if (rawDescription == null || rawDescription.isEmpty()) return rawDescription;

        String desc = rawDescription;

        // 1. 剥离★标记（★/★★/★★★等）
        desc = desc.replaceAll("[★☆※◆◇▲△▽▼]+", "").trim();

        // 2. 剥离日期标记(先剥离日期,避免日期打断开发标记前缀匹配)
        //    如 "P2-2 测试节点(2026-07-27):" 需先剥离日期再匹配开发标记
        desc = desc.replaceAll("\\(2026-\\d{2}-\\d{2}\\)", "").trim();
        desc = desc.replaceAll("2026-\\d{2}-\\d{2}", "").trim();

        // 3. 剥离Phase/P1/P2/US-xx/Loop#xx等开发标记前缀
        //    匹配: "Phase B-2: " / "P1-xxx: " / "US-08: " / "Loop#21: " / "P2-2 测试节点: " 等
        //    ★ Loop#22d: 扩展正则 - 支持P2-2后跟空格+中文、Phase在句子中间(句号后)
        desc = desc.replaceAll("^(Phase\\s+[A-Z]-\\d+|P[012]-\\d+[\\s\\u4e00-\\u9fa5A-Z0-9-]*|US-\\d+|Loop#\\d+[a-z]*)\\s*:\\s*", "").trim();
        // 剥离句子中间的Phase标记(句号/分号后跟Phase)
        desc = desc.replaceAll("[。.;；]\\s*Phase\\s+[A-Z]-\\d+\\s*:\\s*", "。").trim();

        // 4. 剥离开发注释关键词开头的分句
        //    匹配: "根因:xxx" / "修复:xxx" / "对齐xxx" / "由xxx驱动" / "由xxx消费" / "推送xxx"
        //    仅剥离句子中从关键词开始的部分（以句号/。/分隔）
        desc = desc.replaceAll("[，,;；].*?(根因|修复|对齐|由.*?(驱动|消费|执行)|推送flow_).*?(?=[，,;；。.]|$)", "").trim();

        // 5. 剥离括号内的技术实现细节
        //    匹配: "(由ChatScene的FC-Loop驱动执行)" / "(含xxx)" / "(★xxx)" 等
        //    保留包含用户可见关键词的括号内容(如适用场景描述)
        desc = desc.replaceAll("\\((?:由|含|★|调用|配置|支持|不|无|推送|前端|后端|L[0-9]|★).*?\\)", "").trim();

        // 6. Stage描述净化: "Stage0: 检测xxx意图" → "检测意图"
        //    保留Stage后的核心业务描述，去掉Stage编号前缀
        desc = desc.replaceAll("^Stage\\d+(?:\\.\\d+)?:\\s*", "").trim();

        // 7. 清理多余空格和标点
        desc = desc.replaceAll("\\s{2,}", " ").trim();
        desc = desc.replaceAll("^[,，;；]\\s*", "").trim();
        desc = desc.replaceAll("\\s*[,，;；]$", "").trim();

        // 8. 如果净化后为空或过短(≤2字符)，返回null让调用方降级
        if (desc.isEmpty() || desc.length() <= 2) return null;

        return desc;
    }

    // ===== 辅助提取方法 =====

    /** 提取LLM意图 — 从config.domainRole或systemPromptRef */
    private static String _extractLlmIntention(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return null;
        Object domainRole = cfg.get("domainRole");
        if (domainRole != null && !domainRole.toString().isEmpty()) return domainRole.toString();
        Object sysRef = cfg.get("systemPromptRef");
        if (sysRef != null && !sysRef.toString().isEmpty()) return sysRef.toString();
        return null;
    }

    /** 提取FC工具名称列表 */
    private static List<String> _extractFcToolNames(ActivityDefinition actDef) {
        List<String> tools = _extractActivityToolNames(actDef);
        if (!tools.isEmpty()) return tools;
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return Collections.emptyList();
        Object fcObj = cfg.get("fcTools");
        if (fcObj instanceof List) {
            @SuppressWarnings("unchecked")
            List<String> fcList = (List<String>) fcObj;
            return fcList;
        }
        Object capRefs = cfg.get("capabilityRefs");
        if (capRefs instanceof List) {
            @SuppressWarnings("unchecked")
            List<String> capList = (List<String>) capRefs;
            return capList;
        }
        return Collections.emptyList();
    }

    /** 提取activityToolIds（VFS流程定义标准字段） */
    @SuppressWarnings("unchecked")
    private static List<String> _extractActivityToolNames(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return Collections.emptyList();
        Object toolIds = cfg.get("activityToolIds");
        if (toolIds instanceof List) {
            return (List<String>) toolIds;
        }
        return Collections.emptyList();
    }

    /** 提取处理人信息 — 从config.performerList或config.assignee */
    @SuppressWarnings("unchecked")
    private static String _extractHandlerInfo(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return null;
        Object performers = cfg.get("performerList");
        if (performers instanceof List) {
            List<Map<String, Object>> pList = (List<Map<String, Object>>) performers;
            if (!pList.isEmpty()) {
                Object name = pList.get(0).get("performerName");
                if (name != null) return name.toString();
            }
        }
        Object assignee = cfg.get("assignee");
        if (assignee != null) return assignee.toString();
        return null;
    }

    /** 提取确认类型 */
    private static String _extractConfirmType(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return null;
        Object ct = cfg.get("confirmType");
        return ct != null ? ct.toString() : null;
    }

    /** 提取事件类型 — 从config.eventType */
    private static String _extractEventType(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg != null) {
            Object et = cfg.get("eventType");
            if (et != null) return et.toString();
        }
        return null;
    }

    /** 提取子流程定义ID */
    private static String _extractSubFlowDefId(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg == null) return actDef.getSkillId();
        Object subId = cfg.get("subFlowDefId");
        return subId != null ? subId.toString() : actDef.getSkillId();
    }

    // ===== ★ v4 子模式枚举 =====

    // 注：原 TaskMode 枚举(SKILLS/SCENE_GROUP/SERVICE/SCRIPT)已移除——
    //     TASK 统一由 skillId 驱动；场景组自驱动改由 SUBPROCESS(activitysSet) 承载。

    /** LLM_AGENT子模式 */
    public enum LlmMode {
        SINGLE("SINGLE", "独立LLM"),
        HARNESS("HARNESS", "Harness校验循环"),
        PROGRESSIVE("PROGRESSIVE", "渐进式自主驱动");

        private final String code;
        private final String label;
        LlmMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }

        public static LlmMode fromCode(String code) {
            if (code == null) return SINGLE;
            for (LlmMode m : values()) {
                if (m.code.equalsIgnoreCase(code)) return m;
            }
            return SINGLE;
        }
    }

    /** ★ Phase 5: 任务执行模式 — 控制活动由本地还是远程执行引擎驱动 */
    public enum TaskExecutionMode {
        LOCAL("LOCAL", "本地执行（默认，由SkillFlowEngine驱动FC-Loop）"),
        REMOTE("REMOTE", "远程执行（委托AiServer TaskExecutionEngine）"),
        HYBRID("HYBRID", "混合模式（本地FC-Loop + 远程TaskExecutionEngine）");

        private final String code;
        private final String label;
        TaskExecutionMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }

        public static TaskExecutionMode fromCode(String code) {
            if (code == null) return LOCAL;
            for (TaskExecutionMode m : values()) {
                if (m.code.equalsIgnoreCase(code)) return m;
            }
            return LOCAL;
        }
    }

    /** ★ Phase 5: 任务执行模式 — 默认 LOCAL */
    private TaskExecutionMode taskExecutionMode = TaskExecutionMode.LOCAL;

    /** HUMAN子模式 */
    public enum HumanMode {
        CONFIRM("CONFIRM", "确认选择", "confirm_panel"),
        FORM("FORM", "表单补充", "form_panel"),
        APPROVAL("APPROVAL", "审批", "approval_panel"),
        DELEGATE("DELEGATE", "委托", "delegate_panel"),
        /** ★ Phase B-2: 例外介入 — BACKWARD重试耗尽或loop超限时合成HUMAN活动, 由用户决策 */
        EXCEPTION_INTERVENTION("EXCEPTION_INTERVENTION", "例外介入", "exception_panel");

        private final String code;
        private final String label;
        /**
         * ★ 对齐修复(2026-09-05): humanMode→uiType 单一权威映射（bug-1 修复）。
         * 原 SseEventEmitter / HumanEscalationService / SseEventPushListener 三份 switch 复制漂移——
         * ooder-pro 版缺 EXCEPTION_INTERVENTION 分支 → 例外介入活动错发 confirm_panel。
         * 见 docs/HUMAN域方法审计与行为属性对齐方案-20260905.md §三A/§六D2。
         */
        private final String uiType;
        HumanMode(String code, String label, String uiType) {
            this.code = code; this.label = label; this.uiType = uiType;
        }
        public String getCode() { return code; }
        public String getLabel() { return label; }
        /** humanMode → 前端面板分派标识（唯一来源；事件字段名见 HumanBehaviorKeys） */
        public String getUiType() { return uiType; }

        public static HumanMode fromCode(String code) {
            if (code == null) return CONFIRM;
            for (HumanMode m : values()) {
                if (m.code.equalsIgnoreCase(code)) return m;
            }
            return CONFIRM;
        }
    }

    /** AGENT_EVENT事件合并模式 */
    public enum EventMergeMode {
        JOIN_BACK("JOIN_BACK", "回到分裂节点"),
        MERGE_JOIN("MERGE_JOIN", "到指定AND_JOIN汇聚"),
        AUTO_ADVANCE("AUTO_ADVANCE", "直接推进到下一活动");

        private final String code;
        private final String label;
        EventMergeMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }

        public static EventMergeMode fromCode(String code) {
            if (code == null) return AUTO_ADVANCE;
            for (EventMergeMode m : values()) {
                if (m.code.equalsIgnoreCase(code)) return m;
            }
            return AUTO_ADVANCE;
        }
    }

    /**
     * ★ S2/G3(2026-10-11): AGENT_EVENT 语义模式。
     * <ul>
     *   <li>{@code SYNC_PAUSE}（默认）：节点暂停等待 → 事件/HUMAN 到达后由 LLM 依上下文决定路由（经
     *       {@code _routeToActivityId} 单一决策点）；</li>
     *   <li>{@code PARALLEL_HOOK}（兼容现状）：埋点不阻断主流程 + 事件分支独立激活。</li>
     * </ul>
     */
    public enum EventMode {
        SYNC_PAUSE("SYNC_PAUSE", "暂停等待(默认)"),
        PARALLEL_HOOK("PARALLEL_HOOK", "并行触发");

        private final String code;
        private final String label;
        EventMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }

        /** 声明解析：空/未知 → {@code null}（由 {@link #resolve} 回落全局缺省）。 */
        public static EventMode fromCode(String code) {
            if (code == null) return null;
            for (EventMode m : values()) {
                if (m.code.equalsIgnoreCase(code.trim())) return m;
            }
            return null;
        }

        /**
         * 生效模式：活动声明优先；否则取全局缺省（{@code scene.flow.agent-event.default-mode}）。
         * 缺省串非法/为空时回落 {@link #SYNC_PAUSE}。
         */
        public static EventMode resolve(EventMode declared, String globalDefault) {
            if (declared != null) {
                return declared;
            }
            EventMode fromGlobal = fromCode(globalDefault);
            return fromGlobal != null ? fromGlobal : SYNC_PAUSE;
        }
    }

    // 注：原 LlmConfigInherit 枚举(PROCESS/SCENE_GROUP)已随 TaskMode 一并移除——
    //     SUBPROCESS 承载场景组时改用 activitysSetLlmSource(LlmSource: SG_OWN/PROCESS_FALLBACK)。

    // ===== 便捷方法 =====

    /**
     * 获取LLM插件引用ID
     */
    public String getLlmPluginRef() {
        Object ref = config.get("llmPluginRef");
        return ref != null ? ref.toString() : null;
    }

    /**
     * 获取能力引用列表
     */
    @SuppressWarnings("unchecked")
    public List<String> getCapabilityRefs() {
        Object refs = config.get("capabilityRefs");
        if (refs instanceof List) return (List<String>) refs;
        return new ArrayList<>();
    }

    // ===== ★ S1/G1(2026-10-11): 执行体寻址声明（role/domain）=====
    // 契约见 docs/workflow-concept-alignment.md §8.5-G1/§8.10：LLMAgent/TaskAgent 可声明 role/domain，
    // 映射为 resolve 寻址键（domain=命名空间 + role=能力段 ⇒ "{domain}.{role}"）。

    /** 执行体寻址角色（=能力段）。来源：config.agentTarget.role 或 config.role。 */
    public String getAgentRole() { return AgentTargetAddressing.role(config); }

    /** 执行体寻址域（=命名空间）。来源：config.agentTarget.domain 或 config.domain。 */
    public String getAgentDomain() { return AgentTargetAddressing.domain(config); }

    /** 显式寻址能力（config.agentTarget.capability；扁平 capabilityId/capabilityRefs 见 {@link #getCapabilityRefs()}）。 */
    public String getAgentTargetCapability() { return AgentTargetAddressing.explicitTargetCapability(config); }

    /**
     * 获取结构化扩展配置 - 对齐BPMDesigner Activity面板
     */
    public ActivityExtensionConfig getExtensionConfig() {
        return ActivityExtensionConfig.fromConfig(config);
    }

    /**
     * 设置结构化扩展配置
     */
    public void setExtensionConfig(ActivityExtensionConfig extConfig) {
        if (extConfig != null) {
            this.config = extConfig.toConfig();
        }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final ActivityDefinition instance = new ActivityDefinition();

        public Builder activityId(String activityId) { instance.activityId = activityId; return this; }
        public Builder displayName(String displayName) { instance.displayName = displayName; return this; }
        public Builder description(String description) { instance.description = description; return this; }
        public Builder type(ActivityType type) { instance.type = type; return this; }
        public Builder swimLaneId(String swimLaneId) { instance.swimLaneId = swimLaneId; return this; }
        public Builder order(int order) { instance.order = order; return this; }
        public Builder skillId(String skillId) { instance.skillId = skillId; return this; }
        public Builder joinMode(JoinMode joinMode) { instance.joinMode = joinMode; return this; }
        public Builder splitMode(SplitMode splitMode) { instance.splitMode = splitMode; return this; }
        public Builder noMatchPolicy(NoMatchPolicy noMatchPolicy) { instance.noMatchPolicy = noMatchPolicy; return this; }
        public Builder requiredInputs(List<String> requiredInputs) { instance.requiredInputs = requiredInputs != null ? requiredInputs : new ArrayList<>(); return this; }
        public Builder producedOutputs(List<String> producedOutputs) { instance.producedOutputs = producedOutputs != null ? producedOutputs : new ArrayList<>(); return this; }
        public Builder humanConfirmRequired(boolean humanConfirmRequired) { instance.humanConfirmRequired = humanConfirmRequired; return this; }
        public Builder config(Map<String, Object> config) { instance.config = config != null ? config : new HashMap<>(); return this; }
        public Builder enabled(boolean enabled) { instance.enabled = enabled; return this; }
        public Builder displayAnnotation(Map<String, Object> displayAnnotation) { instance.displayAnnotation = displayAnnotation != null ? displayAnnotation : new HashMap<>(); return this; }
        public Builder llmMode(LlmMode llmMode) { instance.llmMode = llmMode != null ? llmMode : LlmMode.SINGLE; return this; }
        public Builder humanMode(HumanMode humanMode) { instance.humanMode = humanMode != null ? humanMode : HumanMode.CONFIRM; return this; }
        public Builder eventMergeMode(EventMergeMode eventMergeMode) { instance.eventMergeMode = eventMergeMode != null ? eventMergeMode : EventMergeMode.AUTO_ADVANCE; return this; }
        public Builder eventMode(EventMode eventMode) { instance.eventMode = eventMode; return this; }
        public Builder mergeJoinNodeId(String mergeJoinNodeId) { instance.mergeJoinNodeId = mergeJoinNodeId; return this; }
        // ★ 2026-10-10（A2A 审计任务 T6-schema）：委托目标
        public Builder delegationTargetAgentId(String delegationTargetAgentId) { instance.delegationTargetAgentId = delegationTargetAgentId; return this; }
        public Builder delegationTargetNodeId(String delegationTargetNodeId) { instance.delegationTargetNodeId = delegationTargetNodeId; return this; }

        // ★ Phase C: activitysSet Builder 方法
        public Builder embeddedActivities(List<ActivityDefinition> embeddedActivities) {
            instance.embeddedActivities = embeddedActivities != null ? embeddedActivities : new ArrayList<>();
            return this;
        }
        public Builder activitysSetSceneGroupId(String activitysSetSceneGroupId) {
            instance.activitysSetSceneGroupId = activitysSetSceneGroupId; return this;
        }
        public Builder activitysSetContextInjection(Map<String, Object> injection) {
            instance.activitysSetContextInjection = injection != null ? injection : new HashMap<>(); return this;
        }
        public Builder activitysSetLlmSource(LlmSource activitysSetLlmSource) {
            instance.activitysSetLlmSource = activitysSetLlmSource; return this;
        }

        public ActivityDefinition build() { return instance; }
    }

    @Override
    public String toString() {
        return "ActivityDefinition{" +
                "activityId='" + activityId + '\'' +
                ", type=" + type +
                ", swimLaneId='" + swimLaneId + '\'' +
                ", order=" + order +
                ", joinMode=" + joinMode +
                ", splitMode=" + splitMode +
                ", noMatchPolicy=" + noMatchPolicy +
                ", enabled=" + enabled +
                '}';
    }

}
