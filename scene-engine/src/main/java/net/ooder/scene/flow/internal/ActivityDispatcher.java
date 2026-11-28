package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.definition.GuardConfig;
import net.ooder.bpm.metadata.enums.ActivityType;
// ★ P0 清理 (2026-07-26): FlowExecutionEngine 强转已移除，废 import 清理
// import net.ooder.scene.flow.FlowExecutionEngine;
import net.ooder.scene.flow.LlmAgentDelegate;
import net.ooder.scene.flow.LlmAgentDelegateImpl;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.ActivityRouteResult;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ActivityExtensionConfig;
import net.ooder.scene.flow.definition.AgentTargetAddressing;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.persistence.ContextKeyContract;
import net.ooder.scene.flow.distributed.McpAgentNode;
import net.ooder.scene.flow.event.AgentEventBridgePort;
import net.ooder.scene.flow.event.AgentEventConfig;
import net.ooder.scene.flow.execution.SceneGroupExecutionEngine;
import net.ooder.scene.flow.execution.SceneGroupOutput;
import net.ooder.scene.flow.execution.SkillExecutionContext;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.operation.HumanContextHelper;
import net.ooder.scene.flow.persistence.ContextCopyUtil;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.flow.persistence.VfsPathDef;
import net.ooder.scene.flow.RouteToEngine;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 活动派发服务 — 阶段6重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担活动派发与执行的核心职责（Group F, ~550 LOC）：</p>
 * <ul>
 *   <li>{@link #executeActivity} — 派发总入口，按 ActivityType 分派到对应执行方法</li>
 *   <li>{@link #executeTaskActivity} — TASK 节点执行（委托 {@link #executeSkillsTask}）</li>
 *   <li>{@link #executeSkillsTask} — SKILLS 模式：直接调用 ActivityExecutor 执行技能</li>
 *   <li>{@link #executeActivitysSetSceneGroup} — SUBPROCESS(activitysSet) 场景组自驱动执行</li>
 *   <li>{@link #executeLlmAgentActivity} — LLM_AGENT 节点：暂停流程等待 ChatScene FC-Loop</li>
 *   <li>{@link #executeHumanActivity} — HUMAN 节点：暂停流程等待人工交互</li>
 *   <li>{@link #executeSubProcessActivity} — SUBPROCESS 节点：启动子流程</li>
 *   <li>{@link #executeCallActivityActivity} — CALL_ACTIVITY 节点：调用外部已发布流程</li>
 *   <li>{@link #executeAgentEventActivity} — AGENT_EVENT 节点：事件埋点（不阻断主流程）</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>原 {@code SkillFlowEngine.executeActivity} 及所有 execute*Activity 方法完整迁出，方法签名与行为保持不变。</li>
 *   <li>{@code executeActivity} 完成后调用 {@code handleRouteResult} → 委托给 {@link RoutingService#handleRouteResult}。</li>
 *   <li>{@code executeActivity} 完成后调用 {@code writeExecutionSummary} → 通过 {@link SkillFlowEngineInternalApi} 回调。</li>
 *   <li>{@code executeSkillsTask} 调用 {@code mergeActivityOutput} → 委托给 {@link SplitMergeService#mergeActivityOutput}。</li>
 *   <li>{@code executeSubProcessActivity} 调用 {@code mergeChildProcessHistoryToParent} → 委托给 {@link HistoryMergeService}。</li>
 *   <li>{@code executeSubProcessActivity} 调用 {@code startExecution} → 通过 {@code (FlowExecutionEngine) engineCallback} 回调
 *       （SkillFlowEngine 运行时实现 FlowExecutionEngine 接口）。</li>
 *   <li>{@code createLlmDelegate} 调用 {@code resolveLlmProvider} → 委托给 {@link LlmDelegateFactory}。</li>
 *   <li>{@code definitions}/{@code instances} Map 访问 → 通过 {@link SkillFlowEngineInternalApi} 回调。</li>
 *   <li>{@code activityExecutors} Map 为内部注册表，通过 {@link #registerActivityExecutor} 注册，
 *       SkillFlowEngine 应委托注册到此方法。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 * @see RoutingService
 * @see SplitMergeService
 */
@Component
public class ActivityDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ActivityDispatcher.class);

    /** ★ 回调 SkillFlowEngine 核心方法 — 打破反向依赖 */
    @Autowired
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    /** ★ 路由服务 — executeActivity 完成后调用 handleRouteResult */
    @Autowired
    @Lazy
    private RoutingService routingService;

    /** ★ 分流合流服务 — executeSkillsTask 调用 mergeActivityOutput */
    @Autowired
    @Lazy
    private SplitMergeService splitMergeService;

    /** ★ 历史合并服务 — executeSubProcessActivity 调用 mergeChildProcessHistoryToParent */
    @Autowired
    private HistoryMergeService historyMergeService;

    /** ★ LLM 委托工厂 — createLlmDelegate 调用 resolveLlmProvider */
    @Autowired
    private LlmDelegateFactory llmDelegateFactory;

    /** ★ 流程事件发布器 — fireActivityStarted/Failed/Completed/Paused */
    @Autowired
    private net.ooder.scene.flow.listener.FlowEventPublisher eventPublisher;

    /** ★★★ P1 分阶段架构(2026-07-30): 阶段推进管理器 — 活动完成/暂停时检测阶段切换。
     *  与eventPublisher同属执行层，确保阶段状态由流程执行驱动。
     *  required=false 兼容未启用分阶段的旧流程。 */
    @Autowired(required = false)
    private PhaseManager phaseManager;

    /** ★ 分布式Agent节点 — Skill调用统计上报 */
    @Autowired
    @Lazy
    private McpAgentNode mcpAgentNode;

    /** 分层上下文管理器 — writeActivityLayer / readActivityLayer */
    @Autowired
    private ContextLayerManager contextLayerManager;

    /** ★ 修复(2026-09-11): 活动定义级文件读取 — 读取 activities/{activityId}/config.json 的 activityToolIds */
    @Autowired(required = false)
    private net.ooder.scene.flow.persistence.ContextAccessor contextAccessor;

    /** ★ 场景组执行引擎 — SUBPROCESS(activitysSet) 承载场景组的执行入口 */
    @Autowired(required = false)
    private SceneGroupExecutionEngine sceneGroupExecutionEngine;

    /** ★ HUMAN一等公民操作引擎 — 管理人工节点的特殊操作 */
    @Autowired(required = false)
    private net.ooder.scene.flow.operation.HumanOperationEngine humanOperationEngine;

    /** ★ Agent-Event桥接引擎 — AGENT_EVENT活动的事件注册/匹配/resume */
    @Autowired(required = false)
    private AgentEventBridgePort agentEventBridge;

    /** 统一VFS管理器 — writeActivityPauseContext 写入暂停上下文 */
    @Autowired
    private UnifiedVFSManager vfsManager;

    /** ★ HUMAN autoPass最大延迟(ms) — 防止配置过大值阻塞流程线程 */
    @Value("${bpm.timeout.human-auto-pass-max-delay-ms:5000}")
    private long humanAutoPassMaxDelayMs;

    /**
     * ★ 2026-11-08（HUMAN 门口径统一）：人工门模式，全会话/引擎共用同一开关 {@code bpm.human.gate-mode}。
     *
     * <ul>
     *   <li>{@code STRICT}（默认）：HUMAN 节点必须真等人工。{@code config.autoPass}、
     *       {@code skipWhenInputsMissing} 放行、{@code llmPredictableBranch} 预判三条自动放行入口
     *       统一在 {@link #performHumanAutoPass} 收口 → 抑制并落到挂起路径（WARN + 上下文标记，不静默）。</li>
     *   <li>{@code LEGACY}：维持历史行为（自动放行）。用于存量流程回退。</li>
     * </ul>
     *
     * <p>只有显式配置为 {@code LEGACY} 才回退；缺失/拼错一律按 STRICT 处理（fail-safe）。</p>
     */
    @Value("${bpm.human.gate-mode:STRICT}")
    private String humanGateMode;

    /** STRICT 人工门判定（缺失/非法值 → STRICT，仅显式 LEGACY 回退旧行为） */
    private boolean isHumanGateStrict() {
        return !"LEGACY".equalsIgnoreCase(humanGateMode == null ? "" : humanGateMode.trim());
    }

    /**
     * ★ 2026-11-16（回滚）：意图门**必须由用户选择**（前置分支是业务硬需求）。
     *
     * <p>背景：11-15 曾加 {@code bpm.human.intent-auto-pass} 让 {@code *_intent_disambiguate} 绕过
     * STRICT 直接放行；实测代价是用户再也看不到「从钉钉导入 / 上传数据 / 查询规则」等分支卡
     * （自动取了 upload_doc），而「外部拉取 / 报表上传 / 第三方拉取」都是必须由人选择的业务前置。
     * 现口径：**意图门恢复为人工选择**（卡内业务选项由 {@code HumanBehaviorAssembler}
     * 按定义出边合成，不再是「确认使用/重新选择」）；自动放行仅在 LEGACY 人工门模式下保持历史行为。</p>
     */

    /** ★ 统一路由引擎 — 5种Activity类型的routeTo规则，委托给WorkflowBridge */
    private final RouteToEngine routeToEngine = new RouteToEngine();

    /** ★ 2026-11-02（远端同步服务化）：前向路由 → 远端 BPM routeTo 统一同步入口 */
    @Autowired(required = false)
    private net.ooder.scene.flow.remote.RemoteRouteSyncService remoteRouteSyncService;

    /** ★ Phase 4: VFS属性索引 — 子流程路径索引写入 */
    @Autowired(required = false)
    private net.ooder.scene.flow.persistence.VfsAttributeIndex vfsAttributeIndex;

    /** ★ O2-a(2026-11-06): 快照服务 —— HUMAN 目标 routeTo 失败时把 ERROR/lastError 落盘 */
    @Autowired(required = false)
    private net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService snapshotService;

    /** ★ 2026-08-07 Loop修复: 注入WorkflowBridge，初始化RouteToEngine */
    @Autowired
    private WorkflowBridge workflowBridge;

    /**
     * ★ W5(2026-09-18) 远端 Agent 适配器 —— LLM_AGENT 远端执行分支使用（北向协议客户端）。
     *
     * <p>{@code required=false}：未装配时远端分支不参与，存量行为零变化。</p>
     */
    @Autowired(required = false)
    private net.ooder.scene.flow.remote.RemoteTaskAdapter remoteTaskAdapter;

    /**
     * ★ 2026-10-11（执行体选择接入中心寻址）：执行体选择器（可选注入）。
     *
     * <p>仅用于为**已声明远端但无显式 {@code remoteAgent}** 的活动，经中心（{@code SC_NODE}/{@code SC_AGENT}）
     * 解析承载执行体；不影响本地活动。</p>
     */
    @Autowired(required = false)
    private ExecutionTargetSelector executionTargetSelector;

    /**
     * ★ 2026-10-11（按节点寻址派发）：为 {@code true} 时，用中心解析出的**节点可达基址**（{@code SC_NODE.WEB_URL}）
     * 作为北向 base URL（替代全局 {@code ooder.northbound.base-url}）。缺省 false（回落全局，行为不变）。
     */
    @Value("${scene.flow.execution.node-addressed-dispatch:false}")
    private boolean nodeAddressedDispatch;

    /**
     * ★ S2/G3(2026-10-11)：AGENT_EVENT 全局缺省语义模式（活动级 {@code eventMode} 优先）。
     * <p>缺省 {@code SYNC_PAUSE}（暂停等待）；置为 {@code PARALLEL_HOOK} 可一键回退存量的非阻断埋点行为。</p>
     */
    @Value("${scene.flow.agent-event.default-mode:SYNC_PAUSE}")
    private String agentEventDefaultMode;

    /**
     * ★ S2/G4(2026-10-11)：执行体扁平上下文键契约的**影子比对**开关（只观测、不改写）。
     * <p>开启时在远端派发写入点比对保留键漂移并打日志；缺省 true。</p>
     */
    @Value("${scene.flow.context.key-contract.shadow:true}")
    private boolean contextKeyContractShadow;

    /**
     * ★ P1-ASYNC(2026-09-18) 远端任务看护器 —— ASYNC 模式下负责兜底轮询与回填 resume。
     *
     * <p>{@code required=false}：未装配时 ASYNC 分支**显式失败**（不留无人回填的 PAUSED）。</p>
     */
    @Autowired(required = false)
    private net.ooder.scene.flow.remote.RemoteAgentTaskWatcher remoteAgentTaskWatcher;

    /**
     * ★ 2026-08-07 Loop修复: 初始化RouteToEngine（注入WorkflowBridge）
     * 对齐SkillFlowEngine.ensureBridgeInitialized和ResumeService.init
     */
    @PostConstruct
    public void initRouteToEngine() {
        if (workflowBridge != null) {
            routeToEngine.setWorkflowBridge(workflowBridge);
            log.info("[ActivityDispatcher] RouteToEngine initialized with WorkflowBridge");
        }
        // ★ O2-a(2026-11-06): 失败态必须落盘
        if (snapshotService != null) {
            routeToEngine.setSnapshotService(snapshotService);
        }
    }

    /** 活动执行器注册表（skillId → executor） — SkillFlowEngine 应委托注册到此 */
    private final Map<String, SkillFlowEngine.ActivityExecutor> activityExecutors = new ConcurrentHashMap<>();

    /**
     * ★ 注册活动执行器 — SkillFlowEngine.registerActivityExecutor 应委托到此方法。
     *
     * @param skillId  技能 ID
     * @param executor 活动执行器
     */
    public void registerActivityExecutor(String skillId, SkillFlowEngine.ActivityExecutor executor) {
        if (skillId != null && executor != null) {
            activityExecutors.put(skillId, executor);
        }
    }

    // ===== 活动派发总入口 =====

    /**
     * ★ 执行活动 — 核心派发入口，被 ResumeService.resumeActivity / continueExecution 回调。
     *
     * <p>按 ActivityType 分派到对应执行方法：</p>
     * <ul>
     *   <li>TASK: 直接调用ActivityExecutor执行技能（taskMode=SCENE_GROUP时使用SceneGroupExecutionEngine），完成后主动routeToNext</li>
     *   <li>LLM_AGENT: 暂停流程等待LLM交互（由ChatScene驱动FC-Loop），LLM结束后调用resumeActivity</li>
     *   <li>HUMAN: 暂停流程等待人工交互，前端确认后调用resumeActivity</li>
     *   <li>SUBPROCESS: 启动子流程，等待子流程完成后routeToNext</li>
     *   <li>END: 直接归档流程</li>
     * </ul>
     */
    public void executeActivity(ProcessInstance instance, ActivityInstance actInstance,
                                 ActivityDefinition actDef) {
        // ★★★ enabled检查 (2026-07-29): 跳过disabled的活动（如已从transition链移除的孤立节点）
        if (!actDef.isEnabled()) {
            log.info("[ActivityDispatcher] Skipping disabled activity: id={}, type={}",
                actDef.getActivityId(), actDef.getType());
            actInstance.setStatus(ActivityStatus.SKIPPED);
            actInstance.setEndTime(System.currentTimeMillis());
            return;
        }

        actInstance.setStatus(ActivityStatus.RUNNING);
        actInstance.setStartTime(System.currentTimeMillis());
        actInstance.setCheckpoint(new HashMap<>(instance.getContext()));

        // ★ 活动开始事件（通过FlowEventPublisher→SseEventPushListener→SSE推送）
        ProcessDefinition procDef = engineCallback.getDefinition(instance.getDefinitionId());
        eventPublisher.fireActivityStarted(instance, actInstance, actDef, procDef);

        // ★ 记录Skill调用开始到McpAgentNode（用于分布式统计上报）
        mcpAgentNode.recordInvocationStart(actDef.getSkillId());

        ActivityType nodeType = actDef.getType();
        if (nodeType == null) {
            nodeType = ActivityType.TASK; // 默认
        }

        log.info("[ActivityDispatcher] Executing activity: id={}, skillId={}, type={}",
            actDef.getActivityId(), actDef.getSkillId(), nodeType);

        // ★ 2026-11-11（阶段门重复执行专项）：本次派发是否在"执行前"因阶段门而暂停。
        //   根因：暂停并下发 human_confirm 后，本线程还要写 VFS/事件（数百 ms），期间用户确认会由
        //   /confirm 的 resume 线程执行并完成同一活动；本线程回到 finally 时看到状态已被改成 COMPLETED，
        //   若继续 fireActivityCompleted + 路由，就会与 resume 线程重复推进（同一 TASK 执行两次、
        //   connect→usage-guide 各走两遍，最终 0 产物）。⇒ 由暂停方放弃完成/路由职责，交给 resume 线程。
        boolean pausedForPreGate = false;
        try {
            switch (nodeType) {
                case TASK:
                    pausedForPreGate = executeTaskActivity(instance, actInstance, actDef);
                    break;
                case LLM_AGENT:
                    executeLlmAgentActivity(instance, actInstance, actDef);
                    break;
                case HUMAN:
                    executeHumanActivity(instance, actInstance, actDef);
                    break;
                case SUBPROCESS:
                    executeSubProcessActivity(instance, actInstance, actDef);
                    break;
                case AGENT_EVENT:
                    executeAgentEventActivity(instance, actInstance, actDef);
                    break;
                case CALL_ACTIVITY:
                    executeCallActivityActivity(instance, actInstance, actDef);
                    break;
                case START:
                    // ★ 2026-11-02 修复：START 是边界节点，不承担技能执行。
                    //   原实现落入 default → executeTaskActivity → 定义未声明 skillId 时装载器以
                    //   activityId 兜底（VfsFlowDefinitionLoader），查无执行器即 FAILED
                    //   （NO_EXECUTOR_FOR_SKILL），主循环"失败即停"→ 后续 HUMAN 永远停在 PENDING，
                    //   表单门自然无法暂停（fin_submit 实测）。边界节点直接完成，交由路由推进下一活动。
                    actInstance.setStatus(ActivityStatus.COMPLETED);
                    break;
                case END:
                    // END节点在executeProcess中已特殊处理，此处为兜底
                    actInstance.setStatus(ActivityStatus.COMPLETED);
                    break;
                default:
                    executeTaskActivity(instance, actInstance, actDef);
                    break;
            }
        } catch (Exception e) {
            actInstance.setStatus(ActivityStatus.FAILED);
            actInstance.setError(e.getMessage() != null ? e.getMessage() : e.toString());
            log.error("[ActivityDispatcher] Activity execution failed: activity={}, type={}, error={}",
                actDef.getActivityId(), nodeType, e.toString(), e);
            // ★ 活动失败事件
            eventPublisher.fireActivityFailed(instance, actInstance, actDef, procDef, e.getMessage());
        } finally {
            log.info("[ActivityDispatcher] ★ executeActivity FINALLY: activity={}, status={}",
                actDef.getActivityId(), actInstance.getStatus());
            if (actInstance.getStatus() != ActivityStatus.PAUSED) {
                actInstance.setEndTime(System.currentTimeMillis());
            }

            // ★ S-05（2026-11-15）：必须产出产物的技能，零产物不得静默 COMPLETED。
            //   证据：form_model_build 在多轮运行中 toolCalls=0/artifacts=0 仍标 COMPLETED 并继续路由。
            //   范围：系统属性 scene.flow.artifactRequiredSkills（逗号分隔，默认 form_model_build），
            //        或活动 config.artifactsRequired=true/false 显式覆盖。
            if (!pausedForPreGate && actInstance.getStatus() == ActivityStatus.COMPLETED) {
                String artifactGap = detectArtifactGap(instance, actDef);
                if (artifactGap != null) {
                    log.error("[ActivityDispatcher] {}", artifactGap);
                    actInstance.setError(artifactGap);
                    actInstance.setStatus(ActivityStatus.FAILED);
                    try {
                        eventPublisher.fireActivityFailed(instance, actInstance, actDef,
                            engineCallback.getDefinition(instance.getDefinitionId()), artifactGap);
                    } catch (Exception e) {
                        log.debug("[ActivityDispatcher] fireActivityFailed 失败(非致命): {}", e.getMessage());
                    }
                }
            }

            // ★ 活动完成事件（COMPLETED状态才触发）
            // ★ 2026-11-11（阶段门重复执行专项）：本次派发是阶段门暂停方时，完成态由 resume 线程负责，
            //   这里不得再写摘要/发完成事件（否则同一活动出现两份 ExecutionSummary 与两次 flow_step）。
            if (!pausedForPreGate && actInstance.getStatus() == ActivityStatus.COMPLETED) {
                // ★★★ Loop修复#12 (2026-07-21): 在 writeExecutionSummary 之前先把 instance.context 写入 WORKING 层
                // 根因: executeActivity 在 finally 中调用 writeExecutionSummary，但此时
                // L2959 writeActivityLayer 还未执行，WORKING 层是旧数据，
                // 导致 writeExecutionSummary 从 WORKING 层读取 _fcLoopHistory/_artifacts 时为空。
                // 修复: 此处提前写入 WORKING 层，确保 writeExecutionSummary 能读到 NlpSkillAdapter
                // 通过 collectSkillExecutionArtifacts 写入 instance.context 顶级 key 的工具调用/产出物。
                // ★★★ P0修复(2026-07-29): 先读取现有WORKING层数据并合并，避免覆盖
                //   persistFcLoopResultToWorkflow 先前写入的 _fcLoopHistory/_artifacts 等字段
                //   根因: 直接用 instance.getContext() 覆盖 WORKING 层会丢失 BaseChatScene
                //   通过 contextLayerManager 直接写入的 _fcLoopHistory（不在 instance.context 中）
                try {
                    if (contextLayerManager != null) {
                        Map<String, Object> adExistingWorking = contextLayerManager.readActivityLayer(
                            instance.getInstanceId(), actDef.getActivityId(), ContextLayer.WORKING);
                        Map<String, Object> adMergedWorking = new java.util.LinkedHashMap<>(instance.getContext());
                        if (adExistingWorking != null) {
                            for (Map.Entry<String, Object> adEwEntry : adExistingWorking.entrySet()) {
                                String adEwKey = adEwEntry.getKey();
                                if (!adMergedWorking.containsKey(adEwKey)) {
                                    adMergedWorking.put(adEwKey, adEwEntry.getValue());
                                } else {
                                    Object adMergedVal = adMergedWorking.get(adEwKey);
                                    Object adExistingVal = adEwEntry.getValue();
                                    if (adMergedVal == null && adExistingVal != null) {
                                        adMergedWorking.put(adEwKey, adExistingVal);
                                    } else if (adMergedVal instanceof List && adExistingVal instanceof List) {
                                        List<?> adMergedList = (List<?>) adMergedVal;
                                        List<?> adExistingList = (List<?>) adExistingVal;
                                        // ★★★ ★★★ 修复(2026-08-09): 两个 List 都非空时合并(append + 按path去重)
                                        //   根因: instance.context._artifacts=[genJson,className] 覆盖了 WORKING 层
                                        //   _artifacts=[realFile1,realFile2,...], 导致真实文件产出物丢失。
                                        //   _fcLoopHistory 同样存在此问题: instance.context._fcLoopHistory 覆盖 WORKING 层。
                                        //   修复: 将 WORKING 层 List 中不存在的条目追加到 merged 结果中,并对 _artifacts 按 path 去重。
                                        if (!adExistingList.isEmpty()) {
                                            if (adMergedList.isEmpty()) {
                                                adMergedWorking.put(adEwKey, adExistingList);
                                            } else {
                                                List<Object> adCombined = new java.util.ArrayList<>(adMergedList);
                                                boolean isArtifacts = "_artifacts".equals(adEwKey);
                                                for (Object existingItem : adExistingList) {
                                                    boolean exists = false;
                                                    if (isArtifacts && existingItem instanceof Map) {
                                                        Object existingPath = ((Map<?, ?>) existingItem).get("path");
                                                        Object existingAction = ((Map<?, ?>) existingItem).get("action");
                                                        for (Object ci : adCombined) {
                                                            if (ci instanceof Map) {
                                                                // ★★★ P2/audit(2026-08-14): 统一为 (path, action) 复合去重
                                                                Object ciPath = ((Map<?, ?>) ci).get("path");
                                                                Object ciAction = ((Map<?, ?>) ci).get("action");
                                                                if (java.util.Objects.equals(existingPath, ciPath)
                                                                    && java.util.Objects.equals(existingAction, ciAction)) {
                                                                    exists = true;
                                                                    break;
                                                                }
                                                            }
                                                        }
                                                    } else {
                                                        exists = adCombined.contains(existingItem);
                                                    }
                                                    if (!exists) adCombined.add(existingItem);
                                                }
                                                // ★★★ 审计日志(2026-08-09): 追踪 _artifacts 合并前后数量
                                                if (isArtifacts) {
                                                    try {
                                                        log.info("[ActivityDispatcher-AUDIT.preWriteWorkingLayer] activity={} | "
                                                                + "instanceCtx._artifacts.size={} WORKING._artifacts.size={} merged.size={}",
                                                            actDef.getActivityId(), adMergedList.size(), adExistingList.size(), adCombined.size());
                                                    } catch (Exception logEx) {
                                                        // 日志异常不阻塞流程
                                                    }
                                                }
                                                adMergedWorking.put(adEwKey, adCombined);
                                            }
                                        }
                                    } else if (adMergedVal instanceof Map && ((Map<?, ?>) adMergedVal).isEmpty()
                                               && adExistingVal instanceof Map && !((Map<?, ?>) adExistingVal).isEmpty()) {
                                        adMergedWorking.put(adEwKey, adExistingVal);
                                    }
                                }
                            }
                        }
                        // ★★★ 审计日志(2026-08-09): 追踪 WORKING 层写入前 _artifacts 数量
                        Object adFinalArtifacts = adMergedWorking.get("_artifacts");
                        if (adFinalArtifacts instanceof List) {
                            log.info("[ActivityDispatcher-AUDIT.preWriteWorkingLayer.FINAL] activity={} | _artifacts.size={}",
                                actDef.getActivityId(), ((List<?>) adFinalArtifacts).size());
                        } else {
                            log.info("[ActivityDispatcher-AUDIT.preWriteWorkingLayer.FINAL] activity={} | _artifacts=absent",
                                actDef.getActivityId());
                        }
                        contextLayerManager.writeActivityLayer(
                            instance.getInstanceId(), actDef.getActivityId(),
                            ContextLayer.WORKING, adMergedWorking);
                    }
                } catch (Exception wex) {
                    log.warn("[ActivityDispatcher] Pre-write WORKING layer failed: {}", wex.getMessage());
                }

                // ★★★ 时序修复：先写HISTORY层，再触发事件 → SseEventPushListener.onActivityCompleted可读到摘要
                // ★ 构建更有价值的summary文本 — 使用富化活动描述替代简单displayName
                // ★ 2026-11-12（活动自述摘要）：业务活动可把自身的 Markdown 结论写入
                //   `_activityCompletionSummary_<activityId>`，这里优先采用 ⇒ flow_step(completed)
                //   的 mdContent 直接呈现业务结果（如字段对齐报告表），不再只有一句静态描述。
                Object customSummary = instance.getContext() == null ? null
                    : instance.getContext().get("_activityCompletionSummary_" + actDef.getActivityId());
                String completionSummary = customSummary != null && !String.valueOf(customSummary).trim().isEmpty()
                    ? String.valueOf(customSummary)
                    : ActivityDefinition.buildRichActivityDescription(actDef);
                long durationMs = actInstance.getStartTimeMillis() > 0 ? System.currentTimeMillis() - actInstance.getStartTimeMillis() : 0;
                // ★★★ P0(2026-08-14): SUBPROCESS活动完成后从上下文读取理解结果, 生成业务友好的摘要
                if (actDef.getType() == ActivityType.SUBPROCESS) {
                    completionSummary = buildSubProcessCompletionSummary(instance, actDef, durationMs);
                } else if (durationMs > 0) {
                    completionSummary += " (耗时 " + (durationMs / 1000) + "秒)";
                }
                // ★ 2026-11-15（收尾链优化）：摘要改为「骨架同步 + VFS 补全异步」，
                //   避免活动收尾白等数十秒（实测 ExecutionSummaryWriter 读 4 次 VFS 耗时 32s）。
                engineCallback.writeExecutionSummaryAsync(instance, actInstance, actDef, "COMPLETED", completionSummary);
                // ★ 验证HISTORY层写入是否成功
                try {
                    Map<String, Object> verifyData = contextLayerManager.readActivityLayer(
                        instance.getInstanceId(), actDef.getActivityId(), ContextLayer.HISTORY);
                    log.info("[ActivityDispatcher] ★ HISTORY verification: activity={}, dataSize={}",
                        actDef.getActivityId(), verifyData != null ? verifyData.size() : -1);
                } catch (Exception ve) {
                    log.warn("[ActivityDispatcher] ★ HISTORY verification failed: {}", ve.getMessage());
                }
                eventPublisher.fireActivityCompleted(instance, actInstance, actDef, procDef);

                // ★★★ P1 分阶段架构(2026-07-30): 活动完成后检测阶段推进(出口HUMAN完成→推进下一阶段)
                if (phaseManager != null) {
                    try {
                        boolean advanced = phaseManager.onActivityCompleted(instance, actDef, procDef);
                        if (advanced) {
                            log.info("[ActivityDispatcher] ★ 阶段已推进: instId={}, activity={}",
                                instance.getInstanceId(), actDef.getActivityId());
                        }
                    } catch (Exception pce) {
                        log.warn("[ActivityDispatcher] PhaseManager.onActivityCompleted failed (non-fatal): {}", pce.getMessage());
                    }
                }
            }

            // ★★★ V1 修复 (2026-07-23): AGENT_EVENT 走 EVENT_WAITING 状态也需写 VFS history（埋点完成摘要）
            // 根因: finally 块仅 COMPLETED 调 writeExecutionSummary，EVENT_WAITING 跳过，
            // 导致 VFS 中 AGENT_EVENT 活动目录完全不存在，SseEventAssembler historyVfsPath 永远 SKIPPED
            if (actInstance.getStatus() == ActivityStatus.EVENT_WAITING) {
                try {
                    if (contextLayerManager != null) {
                        contextLayerManager.writeActivityLayer(
                            instance.getInstanceId(), actDef.getActivityId(),
                            ContextLayer.WORKING, instance.getContext());
                    }
                } catch (Exception wex) {
                    log.debug("[ActivityDispatcher] Pre-write WORKING layer failed (EVENT_WAITING): {}", wex.getMessage());
                }
                String eventSummary = ActivityDefinition.buildRichActivityDescription(actDef) + " (事件埋点完成，等待触发)";
                engineCallback.writeExecutionSummary(instance, actInstance, actDef, "EVENT_WAITING", eventSummary);
                log.info("[ActivityDispatcher] ★ EVENT_WAITING history written: activity={}", actDef.getActivityId());
                // ★ 不调 fireActivityCompleted（AGENT_EVENT 未真正完成，避免误推 flow_step(completed)）
            }

            // ★ 活动暂停事件（PAUSED状态触发，用于推送human_confirm等SSE事件）
            // ★★★ Loop#20修复: SUBPROCESS类型的父活动PAUSED不应重复触发fireActivityPaused
            // 根因: 子流程PAUSED时已触发fireActivityPaused(子流程事件)，然后父活动也标记PAUSED并再次触发，
            // 导致SSE流中出现两次paused事件(sf_understand paused x2)
            if (actInstance.getStatus() == ActivityStatus.PAUSED) {
                boolean isSubProcessPausedPropagation = actDef.getType() == ActivityType.SUBPROCESS
                    && Boolean.TRUE.equals(instance.getContext().get("_waitingForResume"));
                if (!isSubProcessPausedPropagation) {
                    eventPublisher.fireActivityPaused(instance, actInstance, actDef, procDef);

                    // ★★★ P1 分阶段架构(2026-07-30): 活动暂停后检测是否为阶段出口HUMAN(推送phase_paused)
                    if (phaseManager != null) {
                        try {
                            phaseManager.onActivityPaused(instance, actInstance, actDef, procDef);
                        } catch (Exception ppe) {
                            log.warn("[ActivityDispatcher] PhaseManager.onActivityPaused failed (non-fatal): {}", ppe.getMessage());
                        }
                    }
                } else {
                    log.debug("[ActivityDispatcher] ★ Skip duplicate fireActivityPaused for SUBPROCESS parent (child already paused): activity={}", actDef.getActivityId());
                }
            }

            // ★ 记录Skill调用完成到McpAgentNode（含执行时长）
            // ★ 2026-11-11：阶段门暂停方不计入完成统计（完成由 resume 线程记录，避免重复计数）
            if (!pausedForPreGate
                && (actInstance.getStatus() == ActivityStatus.COMPLETED
                    || actInstance.getStatus() == ActivityStatus.FAILED)) {
                mcpAgentNode.recordInvocationComplete(actDef.getSkillId(), actInstance.getDuration());
            }

            // ★ 新模型：活动完成后调用RouteToEngine获取路由结果
            // 仅在活动COMPLETED（非PAUSED/FAILED）时解析路由
            // ★★★ Phase B-1修复: EVENT_WAITING(AGENT_EVENT自活埋点)也需调用RouteToEngine,
            //     否则 resolveAgentEventRoute → PARALLEL_TRIGGER 路径永远不会被执行,
            //     主流程会走legacy routeToNext的XOR_SPLIT兜底而非显式PARALLEL_TRIGGER
            // ★ 2026-11-11（阶段门重复执行专项）：阶段门暂停方不得路由 —— resume 线程执行完本活动后
            //   已自行推进；若此处再按被并发改写的 COMPLETED 状态路由，会把下一活动重复执行一遍。
            if (!pausedForPreGate
                && (actInstance.getStatus() == ActivityStatus.COMPLETED
                    || actInstance.getStatus() == ActivityStatus.EVENT_WAITING)) {
                ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
                if (def != null) {
                    ActivityRouteResult routeResult = routeToEngine.resolveRoute(instance, def, actDef, actInstance);
                    log.info("[RouteToEngine] Route resolved: activity={}, action={}, next={}, reason={}",
                        actDef.getActivityId(), routeResult.getAction(), routeResult.getNextActivityId(), routeResult.getReason());

                    // ★ 2026-11-02（远端同步服务化）：前向路由先同步远端 routeTo，再本地推进。
                    //   顺序必须在 handleRouteResult（会递归 continueExecution 执行下一活动）之前，
                    //   否则下一活动的远端同步会先于本跳目标映射登记而断链。
                    if (remoteRouteSyncService != null) {
                        boolean remoteSynced = remoteRouteSyncService.syncForwardRoute(
                            instance, actDef, routeResult, def, "ActivityDispatcher");
                        // ★ O2(2026-11-06)：远端 HUMAN 目标路由失败 ⇒ 实例已被置 ERROR，不得本地继续推进。
                        if (!remoteSynced && instance.getStatus() == net.ooder.bpm.enums.ProcessStatus.ERROR) {
                            log.error("[ActivityDispatcher] ★ O2 远端HUMAN路由失败(实例已置ERROR) ⇒ 中断本地推进: "
                                    + "instance={}, activity={}, next={}, lastError={}",
                                    instance.getInstanceId(), actDef.getActivityId(),
                                    routeResult.getNextActivityId(), instance.getLastError());
                            return;
                        }
                    }

                    // 根据路由动作执行后续逻辑 — 委托给 RoutingService
                    routingService.handleRouteResult(instance, actDef, actInstance, routeResult);
                }
            }
        }
    }

    // ===== TASK 节点执行 =====

    /**
     * ★ TASK节点执行 — 统一由 skillId 驱动技能绑定执行（v4 移除 TaskMode 分派）
     *
     * <p>原 taskMode=SCENE_GROUP 的场景组自驱动逻辑已并入 SUBPROCESS（activitysSet）路径：
     * 由 executeSubProcessActivity 在 isActivitysSet() 时委托 executeActivitysSetSceneGroup 处理，
     * 原 SERVICE/SCRIPT 降级为 SKILLS 执行。TASK 现仅承载技能编排。</p>
     * 完成后主动routeToNext获取下一个活动
     */
    private boolean executeTaskActivity(ProcessInstance instance, ActivityInstance actInstance,
                                      ActivityDefinition actDef) {
        return executeSkillsTask(instance, actInstance, actDef);
    }

    /**
     * ★ TASK(taskMode=SKILLS)执行 — 直接调用ActivityExecutor执行技能
     *
     * @return true = 因"执行前阶段门"暂停并已下发 human_confirm（调用方不得再完成/路由）；
     *         false = 未走阶段门暂停（正常完成/失败由调用方按状态处理）
     */
    private boolean executeSkillsTask(ProcessInstance instance, ActivityInstance actInstance,
                                    ActivityDefinition actDef) {
        // ★ 2026-11-10（阶段门 options 透传）：TASK 声明 humanConfirmRequired 时，**执行前**先暂停并下发
        //   human_confirm（选项来自定义 config.options，由 HumanBehaviorAssembler 透传），
        //   用户选择经 /confirm 写入流程 ctx 后，由 ResumeService 置 `_taskGatePassed_` 再真正执行技能。
        //   原实现是"执行完再补一张确认卡"⇒ 用户看到的选择无法影响本阶段（ConfirmHelper 无 callback 时
        //   已按默认值跑完，日志 `dbfirst_usage_guide → 默认值=REPORT_MINING`）。
        String gatePassedKey = "_taskGatePassed_" + actDef.getActivityId();
        if (actDef.isHumanConfirmRequired() && !Boolean.TRUE.equals(instance.getContext().get(gatePassedKey))) {
            instance.getContext().put("_humanConfirmRequired", true);
            instance.getContext().put("_pausedHumanActivityId", actDef.getActivityId());
            actInstance.setStatus(ActivityStatus.PAUSED);
            instance.setStatus(ProcessStatus.PAUSED);
            instance.setCurrentActivityId(actDef.getActivityId());
            instance.getContext().put("_waitingForResume", true);
            instance.getContext().put("_currentActivityType", "TASK");
            ActivityDefinition.HumanMode hm = actDef.getHumanMode() != null
                    ? actDef.getHumanMode() : ActivityDefinition.HumanMode.CONFIRM;
            // ★ 2026-11-10（阶段门 options 透传）：业务层注册的候选（skillId 维度）优先于定义 config，
            //   运行期定义来自 L2 缓存（改 definition.json 不即时生效），故以注册表下发真实选项。
            //   支持多步门：按 `_gateStep_<skillId>` 取当前步（Stage0：建模路径 → 设计强度）。
            java.util.List<net.ooder.scene.flow.definition.GateOptionsRegistry.Step> gateSteps =
                    net.ooder.scene.flow.definition.GateOptionsRegistry.stepsOf(actDef.getSkillId());
            int gateStep = 0;
            Object stepIdx = instance.getContext().get("_gateStep_" + actDef.getSkillId());
            if (stepIdx instanceof Number) {
                gateStep = ((Number) stepIdx).intValue();
            }
            java.util.List<java.util.Map<String, Object>> gateOptions = null;
            String gateMessage = null;
            if (!gateSteps.isEmpty()) {
                int safeStep = Math.max(0, Math.min(gateStep, gateSteps.size() - 1));
                net.ooder.scene.flow.definition.GateOptionsRegistry.Step step = gateSteps.get(safeStep);
                gateOptions = step.getOptions();
                gateMessage = step.getMessage();
                instance.getContext().put("_gateStepKey_" + actDef.getSkillId(), step.getKey());
            }
            if (gateOptions != null) {
                instance.getContext().put("_gateOptions", gateOptions);
            }
            if (gateMessage != null) {
                instance.getContext().put("_gateMessage", gateMessage);
            }
            engineCallback.emitHumanConfirmRequiredEvent(instance, actInstance, actDef, hm);
            writeActivityPauseContext(instance, actDef, "TASK");
            // 事件装配完成后立即清理，避免污染后续活动
            instance.getContext().remove("_gateOptions");
            instance.getContext().remove("_gateMessage");
            log.info("[ActivityDispatcher] ★ TASK(humanConfirmRequired) 执行前暂停并下发 human_confirm(带业务选项): act={}, mode={}, options={}",
                    actDef.getActivityId(), hm,
                    gateOptions == null ? gateOptionsSummary(actDef) : gateOptions.stream()
                            .map(o -> String.valueOf(o.get("value"))).collect(java.util.stream.Collectors.toList()));
            return true;
        }
        // ★ 注入LlmAgentDelegate — 让Skill可以通过ActivityInst获取LLM调用能力
        LlmAgentDelegate llmDelegate = createLlmDelegate(instance, actInstance, actDef);
        actInstance.setLlmDelegate(llmDelegate);

        // ★ 将LlmAgentDelegate注入到流程上下文 — 让LlmSkillDelegateAdapter可以获取到delegate
        // 注意：不存ActivityInstance对象本身，避免fastjson序列化时循环引用（checkpoint会复制context）
        instance.getContext().put("_llmDelegate", llmDelegate);

        // ★★★ Loop修复 (2026-07-27): 通过 engineCallback 从 SkillFlowEngine.activityExecutors 获取执行器
        // 根因：阶段6重构时 ActivityDispatcher 创建了自己的空 activityExecutors map，
        // 而 NlpSkillRegistry 注册到 SkillFlowEngine.activityExecutors，导致查找失败。
        // 修复：改用 engineCallback.getActivityExecutor() 从 SkillFlowEngine 获取已注册的执行器。
        SkillFlowEngine.ActivityExecutor executor = engineCallback.getActivityExecutor(actDef.getSkillId());
        if (executor == null) {
            // ★★ 2026-09-29（codeAgent 闭环修复）：此处原实现只 `log.warn` 然后**无条件**走到下面的
            // `setStatus(COMPLETED)` —— 于是"流程定义声明了 skillId、但没有任何执行器"时，主界面上
            // 流程照常"跑完"，实际什么都没执行（**静默假成功**，闭环断点看不见）。
            // 现改为显式失败：标 FAILED + 落错误 + 发失败事件 ⇒ 断点在 SSE/流程状态里可见，
            // 且不再参与路由（不会带着假成功继续往下走）。
            String msg = "NO_EXECUTOR_FOR_SKILL: skillId=" + actDef.getSkillId()
                + "（activity=" + actDef.getActivityId() + "）—— 该活动在流程定义里声明了，但引擎未注册对应执行器";
            log.error("[ActivityDispatcher] {}", msg);
            actInstance.setError(msg);
            actInstance.setStatus(ActivityStatus.FAILED);
            try {
                eventPublisher.fireActivityFailed(instance, actInstance, actDef,
                    engineCallback.getDefinition(instance.getDefinitionId()), msg);
            } catch (Exception e) {
                log.debug("[ActivityDispatcher] fireActivityFailed 失败(非致命): {}", e.getMessage());
            }
            return false;
        }
        // ★ 注入定义引用到活动实例（供技能通过actInstance访问定义树）
        actInstance.setActivityDefinition(actDef);
        actInstance.setProcessDefinition(engineCallback.getDefinition(instance.getDefinitionId()));
        // ★ 构造 SkillExecutionContext — 技能执行完整运行时环境
        // ★ W1-5 接线（2026-09-07，spec 第十节）：节点级 config.skillParams 传入执行上下文
        SkillExecutionContext execContext = new SkillExecutionContext(
            actDef,
            engineCallback.getDefinition(instance.getDefinitionId()),
            actInstance,
            instance,
            instance.getContext(),
            resolveSkillParams(actDef)
        );
        Map<String, Object> output = executor.execute(execContext);
        // ★ 2026-09-29：执行器**返回了失败信号**时同样如实标失败。原实现无论输出什么都标 COMPLETED，
        //   于是"执行器内部判定失败、外层却记成功"（与上面同一类假成功）。
        String failure = extractFailureReason(output);
        if (failure != null) {
            log.error("[ActivityDispatcher] 活动执行器返回失败: activity={}, skillId={}, reason={}",
                actDef.getActivityId(), actDef.getSkillId(), failure);
            actInstance.setError(failure);
            actInstance.setStatus(ActivityStatus.FAILED);
            try {
                eventPublisher.fireActivityFailed(instance, actInstance, actDef,
                    engineCallback.getDefinition(instance.getDefinitionId()), failure);
            } catch (Exception e) {
                log.debug("[ActivityDispatcher] fireActivityFailed 失败(非致命): {}", e.getMessage());
            }
            return false;
        }
        splitMergeService.mergeActivityOutput(instance, actInstance, actDef, output);
        actInstance.setStatus(ActivityStatus.COMPLETED);
        log.info("[ActivityDispatcher] TASK(SKILLS) activity completed: {}", actDef.getActivityId());
        return false;
    }

    /** 阶段门选项摘要（仅用于日志取证：值列表）。 */
    private static String gateOptionsSummary(ActivityDefinition actDef) {
        Object raw = actDef.getConfig() == null ? null : actDef.getConfig().get("options");
        if (!(raw instanceof List)) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        for (Object o : (List<?>) raw) {
            if (sb.length() > 1) {
                sb.append(',');
            }
            if (o instanceof Map) {
                Object v = ((Map<?, ?>) o).get("value");
                sb.append(v == null ? String.valueOf(o) : String.valueOf(v));
            } else {
                sb.append(String.valueOf(o));
            }
        }
        return sb.append(']').toString();
    }

    /**
     * ★ S-05（2026-11-15）：必须产出产物的技能白名单（逗号分隔，系统属性可覆盖）。
     *
     * <p>默认只含 {@code form_model_build}，避免对普通技能造成误伤；置空即可关闭本校验：
     * {@code -Dscene.flow.artifactRequiredSkills=}。</p>
     */
    private static final java.util.Set<String> ARTIFACT_REQUIRED_SKILLS =
        parseSkillSet(System.getProperty("scene.flow.artifactRequiredSkills", "form_model_build"));

    private static java.util.Set<String> parseSkillSet(String csv) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (csv == null) {
            return out;
        }
        for (String part : csv.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /** 活动是否要求产出产物：{@code config.artifactsRequired} 显式优先，否则看技能白名单。 */
    private static boolean artifactsRequired(ActivityDefinition actDef) {
        Map<String, Object> cfg = actDef.getConfig();
        if (cfg != null && cfg.get("artifactsRequired") != null) {
            return Boolean.parseBoolean(String.valueOf(cfg.get("artifactsRequired")));
        }
        String skillId = actDef.getSkillId();
        return ARTIFACT_REQUIRED_SKILLS.contains(skillId == null ? "" : skillId.trim());
    }

    /**
     * 检测「要求产物但零产物」：同时看 {@code instance.context} 与 WORKING 层的 {@code _artifacts}。
     *
     * @return 失败原因；有产物或不要求产物时返回 {@code null}
     */
    private String detectArtifactGap(ProcessInstance instance, ActivityDefinition actDef) {
        if (actDef == null || !artifactsRequired(actDef)) {
            return null;
        }
        int count = 0;
        Object ctxArtifacts = instance.getContext() == null ? null : instance.getContext().get("_artifacts");
        if (ctxArtifacts instanceof java.util.Collection) {
            count += ((java.util.Collection<?>) ctxArtifacts).size();
        } else if (ctxArtifacts instanceof Map) {
            count += ((Map<?, ?>) ctxArtifacts).size();
        }
        if (contextLayerManager != null) {
            try {
                Map<String, Object> working = contextLayerManager.readActivityLayer(
                    instance.getInstanceId(), actDef.getActivityId(), ContextLayer.WORKING);
                Object workingArtifacts = working == null ? null : working.get("_artifacts");
                if (workingArtifacts instanceof java.util.Collection) {
                    count += ((java.util.Collection<?>) workingArtifacts).size();
                } else if (workingArtifacts instanceof Map) {
                    count += ((Map<?, ?>) workingArtifacts).size();
                }
            } catch (Exception e) {
                log.debug("[ActivityDispatcher] 读取 WORKING._artifacts 失败(按无产物继续判定): {}", e.getMessage());
            }
        }
        if (count > 0) {
            return null;
        }
        return "ARTIFACT_REQUIRED_BUT_EMPTY: skillId=" + actDef.getSkillId()
            + "（activity=" + actDef.getActivityId() + "）—— 该技能必须产出产物，"
            + "但上下文与 WORKING 层 _artifacts 均为空，已判失败（禁止静默 COMPLETED）";
    }

    /**
     * 从执行器输出里提取失败原因（仅认显式的 {@code NodeResult} 失败，不做"字符串里含 error 就算失败"的猜测）。
     *
     * @return 失败原因；无失败信号返回 {@code null}
     */
    private static String extractFailureReason(Map<String, Object> output) {
        if (output == null || output.isEmpty()) {
            return null;
        }
        Object nodeResult = output.get("nodeResult");
        if (nodeResult instanceof net.ooder.scene.workflow.NodeResult) {
            net.ooder.scene.workflow.NodeResult nr = (net.ooder.scene.workflow.NodeResult) nodeResult;
            if (!nr.isSuccess()) {
                return nr.getError() == null || nr.getError().isEmpty()
                    ? ("ACTIVITY_FAILED: " + nr.getNodeId()) : nr.getError();
            }
        }
        return null;
    }

    /**
     * ★ W1-5 接线（2026-09-07，spec 第十节）：解析节点级技能参数。
     * 仅当活动定义显式配置 config.skillParams 非空时返回，否则空Map（存量零影响）。
     * 技能侧通过 {@code execContext.getSkillParams()} 读取。
     */
    private Map<String, Object> resolveSkillParams(ActivityDefinition actDef) {
        try {
            if (actDef != null && actDef.getConfig() != null
                    && actDef.getConfig().containsKey("skillParams")) {
                ActivityExtensionConfig ext = actDef.getExtensionConfig();
                if (ext != null && ext.getSkillParams() != null && !ext.getSkillParams().isEmpty()) {
                    return ext.getSkillParams();
                }
            }
        } catch (Exception e) {
            log.warn("[ActivityDispatcher] 解析skillParams失败: {}", e.getMessage());
        }
        return Collections.emptyMap();
    }

    /**
     * ★ SUBPROCESS(activitysSet) 场景组执行 — 委托 SceneGroupExecutionEngine 执行场景组自驱动
     *
     * <p>当 SUBPROCESS 活动携带 embeddedActivities(activitysSet) 时，运行时由
     * executeSubProcessActivity 委托本方法，将场景组自驱动逻辑并入子流程语义。
     * 原 TASK(taskMode=SCENE_GROUP) 路径已随 TaskMode 枚举移除，场景执行统一由此入口承载。</p>
     *
     * <p>SG vs 普通 SUBPROCESS 关键区别：</p>
     * <ul>
     *   <li>流程不可调度SG内部节点</li>
     *   <li>SG内HUMAN不阻断外部流程推进</li>
     *   <li>SG独立管理快照/进度/任务调度</li>
     *   <li>SG自驱动完成交付后整体返回</li>
     * </ul>
     */
    private void executeActivitysSetSceneGroup(ProcessInstance instance, ActivityInstance actInstance,
                                                ActivityDefinition actDef) {
        String sceneGroupId = actDef.getActivitysSetSceneGroupId();
        if (sceneGroupId == null || sceneGroupId.isEmpty()) {
            log.warn("[ActivityDispatcher] activitysSet SUBPROCESS missing activitysSetSceneGroupId, proceeding with embeddedActivities: activity={}",
                actDef.getActivityId());
        } else {
            log.info("[ActivityDispatcher] activitysSet SUBPROCESS starting: activity={}, sceneGroupId={}",
                actDef.getActivityId(), sceneGroupId);
        }

        // ★ 将 activitysSetContextInjection 注入流程上下文
        Map<String, Object> injection = actDef.getActivitysSetContextInjection();
        if (injection != null && !injection.isEmpty()) {
            instance.getContext().putAll(injection);
        }

        if (sceneGroupExecutionEngine != null) {
            try {
                SceneGroupOutput sgOutput = sceneGroupExecutionEngine.executeSceneGroup(instance, actInstance, actDef);
                // ★ 产出回写: SG输出 → 流程上下文
                if (sgOutput != null) {
                    Map<String, Object> outputMap = new HashMap<>();
                    outputMap.put("_sgStatus", sgOutput.getTaskStatus() != null ? sgOutput.getTaskStatus().getCode() : "UNKNOWN");
                    outputMap.put("_sgSummary", sgOutput.getTaskSummary());
                    if (sgOutput.getContextUpdates() != null) {
                        outputMap.put("_sgContextUpdates", sgOutput.getContextUpdates());
                        // 合并SG上下文变更到流程上下文
                        for (Map.Entry<String, Object> entry : sgOutput.getContextUpdates().entrySet()) {
                            if (!entry.getKey().startsWith("_")) {
                                instance.getContext().put(entry.getKey(), entry.getValue());
                            }
                        }
                    }
                    actInstance.setOutputContext(outputMap);
                    instance.getContext().putAll(outputMap);
                }
                actInstance.setStatus(ActivityStatus.COMPLETED);
                log.info("[ActivityDispatcher] activitysSet SUBPROCESS completed: activity={}, sgStatus={}",
                    actDef.getActivityId(), sgOutput != null ? sgOutput.getTaskStatus() : "NULL");
            } catch (Exception e) {
                log.error("[ActivityDispatcher] activitysSet SUBPROCESS execution failed: activity={}, error={}",
                    actDef.getActivityId(), e.getMessage(), e);
                actInstance.setStatus(ActivityStatus.FAILED);
                actInstance.setError("SceneGroup执行失败: " + e.getMessage());
            }
        } else {
            // SceneGroupExecutionEngine不可用 — activitysSet 无法降级为 SKILLS（场景组 SUBPROCESS 无 skillId 语义）
            log.error("[ActivityDispatcher] SceneGroupExecutionEngine not available, activitysSet SUBPROCESS cannot execute: activity={}",
                actDef.getActivityId());
            actInstance.setStatus(ActivityStatus.FAILED);
            actInstance.setError("SceneGroupExecutionEngine未注入，无法执行 activitysSet 子流程");
        }
    }

    // ===== LLM_AGENT 节点执行 =====

    /**
     * 解析活动级工具白名单（供 LLM_AGENT 的 FC-Loop 裁剪工具集）。
     *
     * <p>优先级：① 活动目录 {@code process-def/{flowId}/activities/{activityId}/config.json} 的
     * {@code activityToolIds}（活动级配置的推荐位置，可被 VFS seed 补写）；
     * ② 流程定义中活动 {@code config.activityToolIds}（历史位置）。
     * 都没有则返回 {@code null} —— FC-Loop 不裁剪，保持全量工具。</p>
     *
     * <p>注意：白名单必须使用**真实已注册工具名**；FC-Loop 在裁剪后为空时会回退保留原集（仅告警），
     * 因此配错不会导致 LLM 无工具可用。</p>
     */
    private List<String> resolveActivityToolIds(ProcessInstance instance, ActivityDefinition actDef,
                                               Map<String, Object> activityConfig) {
        List<String> ids = new ArrayList<>();
        try {
            if (contextAccessor != null && instance != null && actDef != null) {
                String json = contextAccessor.readActivityDefFile(instance.getDefinitionId(),
                    actDef.getActivityId(), "config.json");
                if (json != null && !json.trim().isEmpty()) {
                    com.alibaba.fastjson2.JSONObject cfg = com.alibaba.fastjson2.JSON.parseObject(json);
                    com.alibaba.fastjson2.JSONArray arr = cfg != null ? cfg.getJSONArray("activityToolIds") : null;
                    if (arr != null) {
                        for (int i = 0; i < arr.size(); i++) {
                            String v = arr.getString(i);
                            if (v != null && !v.trim().isEmpty()) {
                                ids.add(v.trim());
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[ActivityDispatcher] 读取活动 config.json 失败(忽略): activity={}, err={}",
                actDef != null ? actDef.getActivityId() : null, e.getMessage());
        }
        if (ids.isEmpty() && activityConfig != null && activityConfig.get("activityToolIds") instanceof List) {
            for (Object o : (List<?>) activityConfig.get("activityToolIds")) {
                if (o != null) {
                    ids.add(String.valueOf(o));
                }
            }
        }
        if (!ids.isEmpty()) {
            log.info("[ActivityDispatcher] ★ 活动工具白名单: activity={}, count={}", actDef.getActivityId(), ids.size());
            return ids;
        }
        return null;
    }

    /**
     * ★ LLM_AGENT节点执行 — 暂停流程，等待ChatScene驱动FC-Loop
     *
     * <p>执行策略：</p>
     * <ol>
     *   <li>从活动配置获取LLM提示词和可用技能（包括routeTo技能）</li>
     *   <li>将活动信息写入VFS上下文，供ChatScene读取</li>
     *   <li>暂停流程（PAUSED），等待外部resumeActivity调用</li>
     *   <li>ChatScene驱动FC-Loop完成后，调用resumeActivity恢复流程</li>
     * </ol>
     */
    private void executeLlmAgentActivity(ProcessInstance instance, ActivityInstance actInstance,
                                          ActivityDefinition actDef) {
        // 1. 从活动配置获取LLM相关参数
        Map<String, Object> activityConfig = actDef.getConfig();
        String llmPluginRef = actDef.getLlmPluginRef();
        List<String> capabilityRefs = actDef.getCapabilityRefs();

        // 2. 将LLM活动信息写入流程上下文
        Map<String, Object> llmContext = new HashMap<>();
        llmContext.put("_currentActivityType", "LLM_AGENT");
        llmContext.put("_currentActivityId", actDef.getActivityId());
        llmContext.put("_llmPluginRef", llmPluginRef);
        llmContext.put("_capabilityRefs", capabilityRefs);
        // ★ 修复(2026-09-11): 活动级工具白名单改为「活动目录优先」解析。
        //   背景：definition.json 位于 flow 根级，增量 seed 下不会被重写（远端 VFS 为唯一权威源），
        //   因此活动级配置放在 activities/{activityId}/config.json 更合适（与 prompt.md 同源，可被 seed 补写）。
        llmContext.put("_activityToolIds", resolveActivityToolIds(instance, actDef, activityConfig));
        llmContext.put("_activityDisplayName", actDef.getDisplayName());
            llmContext.put("_activityDescription", ActivityDefinition.buildRichActivityDescription(actDef));

        // ★ US-08: 传播 llmMode + HARNESS 配置到上下文（对齐 D4：复用 pause+wait FC-Loop 路径）
        // ChatScene/FC-Loop 读取 _llmMode/_harnessConfig 驱动实际多Agent编排，executeLlmAgentActivity 不新增独立执行方法
        ActivityDefinition.LlmMode llmMode = actDef.getLlmMode();
        if (llmMode == null) {
            llmMode = ActivityDefinition.LlmMode.SINGLE;
        }
        llmContext.put("_llmMode", llmMode.getCode());
        if (llmMode == ActivityDefinition.LlmMode.HARNESS) {
            Object harnessRaw = activityConfig != null ? activityConfig.get("harness") : null;
            llmContext.put("_harnessConfig", harnessRaw);
            if (harnessRaw instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> harnessMap = (Map<String, Object>) harnessRaw;
                llmContext.put("_harnessAgents", harnessMap.get("agents"));
                llmContext.put("_harnessOrchestration", harnessMap.get("orchestration"));
                llmContext.put("_harnessMaxRounds", harnessMap.get("maxRounds"));
                llmContext.put("_harnessStopOnConsensus", harnessMap.get("stopOnConsensus"));
                llmContext.put("_harnessConsensusThreshold", harnessMap.get("consensusThreshold"));
            }
            llmContext.put("_harnessRound", 0); // 初始轮次，由 FC-Loop 递增
            log.info("[ActivityDispatcher] HARNESS 上下文传播: activity={}, orchestration={}, agents={}",
                actDef.getActivityId(),
                (harnessRaw instanceof Map) ? ((Map<?, ?>) harnessRaw).get("orchestration") : "n/a",
                (harnessRaw instanceof Map) ? ((Map<?, ?>) harnessRaw).get("agents") : "n/a");
        }
        llmContext.put("_waitingForResume", true);

        // ★ C08: 消费 GRID 集合属性 (skillList/capabilityList/eventSubscribers/routeBranches/performerList)
        // 通过 ActivityExtensionConfig.getCollection(name) 统一读取, 注入到上下文供后续 ChatScene/FC-Loop 使用
        try {
            ActivityExtensionConfig extConfig = ActivityExtensionConfig.fromConfig(activityConfig);
            if (!extConfig.getSkillList().isEmpty()) {
                llmContext.put("_skillList", extConfig.getSkillList());
                log.debug("[ActivityDispatcher] LLM_AGENT 集合属性注入: skillList={} 项", extConfig.getSkillList().size());
            }
            if (!extConfig.getCapabilityList().isEmpty()) {
                llmContext.put("_capabilityList", extConfig.getCapabilityList());
                log.debug("[ActivityDispatcher] LLM_AGENT 集合属性注入: capabilityList={} 项", extConfig.getCapabilityList().size());
            }
            if (!extConfig.getEventSubscribers().isEmpty()) {
                llmContext.put("_eventSubscribers", extConfig.getEventSubscribers());
            }
            if (!extConfig.getRouteBranches().isEmpty()) {
                llmContext.put("_routeBranches", extConfig.getRouteBranches());
            }
            if (!extConfig.getPerformerList().isEmpty()) {
                llmContext.put("_performerList", extConfig.getPerformerList());
            }
        } catch (Throwable t) {
            log.debug("[ActivityDispatcher] GRID集合属性消费失败(非致命): {}", t.getMessage());
        }

        instance.getContext().putAll(llmContext);

        // ★ W5(2026-09-18): 远端 Agent 执行分支 —— 命中则委托 ooder-agent-service 执行后返回，
        //   未命中（绝大多数存量定义）继续走下面的 PAUSED 存量路径，行为零变化。
        if (tryExecuteRemoteLlmAgent(instance, actInstance, actDef, activityConfig, llmContext)) {
            return;
        }

        // 3. 暂停活动 — 等待外部resumeActivity
        actInstance.setStatus(ActivityStatus.PAUSED);
        instance.setCurrentActivityId(actDef.getActivityId());

        // ★ 2026-11-10（路线2 修复）：LLM_AGENT 声明 humanConfirmRequired 时，暂停即下发
        //   human_confirm（confirmId=processInstanceId），不再依赖 ChatScene 轮次收尾。
        //   否则流程在无人驱动时永久停在「请确认是否继续」，前端也没有确认卡。
        if (actDef.isHumanConfirmRequired()) {
            String flagKey = "_humanConfirmEmitted_" + actDef.getActivityId();
            if (!Boolean.TRUE.equals(instance.getContext().get(flagKey))) {
                instance.getContext().put(flagKey, true);
                instance.getContext().put("_humanConfirmRequired", true);
                instance.getContext().put("_pausedHumanActivityId", actDef.getActivityId());
                ActivityDefinition.HumanMode hm = actDef.getHumanMode() != null
                        ? actDef.getHumanMode() : ActivityDefinition.HumanMode.CONFIRM;
                engineCallback.emitHumanConfirmRequiredEvent(instance, actInstance, actDef, hm);
                log.info("[ActivityDispatcher] ★ LLM_AGENT(humanConfirmRequired) 已下发 human_confirm: act={}, mode={}",
                        actDef.getActivityId(), hm);
            }
        }

        // 4. 写入VFS — 供ChatScene读取当前活动信息
        writeActivityPauseContext(instance, actDef, "LLM_AGENT");

        log.info("[ActivityDispatcher] LLM_AGENT activity paused, waiting for external resume: activity={}, plugin={}",
            actDef.getActivityId(), llmPluginRef);
    }

    // ===== ★ W5(2026-09-18): LLM_AGENT 远端执行分支 =====

    /**
     * LLM_AGENT 远端执行分支 —— 把活动委托给 {@code ooder-agent-service}（北向协议）执行。
     *
     * <p><b>远端判定（按优先级，方案 §5.4）</b>：</p>
     * <ol>
     *   <li>{@code config.remoteAgent} 非空 → 远端（显式指定目标执行体）；</li>
     *   <li>{@code config.taskExecutionMode == REMOTE} → 远端；</li>
     *   <li>{@code config.performerList} 含 {@code type=REMOTE_MACHINE} → 远端；</li>
     *   <li>以上皆不满足 → 返回 false，走存量 PAUSED 路径（<b>存量定义零影响</b>）。</li>
     * </ol>
     *
     * <p><b>失败语义（方案 §5.5）</b>：远端未配置、不可达、被拒、等待超时，一律把活动置
     * {@link ActivityStatus#FAILED} 并写明原因；**绝不静默回落本地执行**
     * （仅当活动显式声明 {@code allowHybridFallback=true} 时才回落，且会打 WARN）。</p>
     *
     * @return true = 已由远端分支处理（调用方不得再走 PAUSED 存量路径）
     */
    private boolean tryExecuteRemoteLlmAgent(ProcessInstance instance, ActivityInstance actInstance,
                                             ActivityDefinition actDef, Map<String, Object> activityConfig,
                                             Map<String, Object> llmContext) {
        String remoteAgent = cfgString(activityConfig, "remoteAgent");
        boolean declaredRemote = "REMOTE".equalsIgnoreCase(cfgString(activityConfig, "taskExecutionMode"))
                || hasRemoteMachinePerformer(activityConfig);
        boolean hasAgentTarget = remoteAgent != null && !remoteAgent.isEmpty();

        // ★ S2/G2(2026-10-11): 寻址模式统一（agentTarget.mode）——FORCED 显式失败、LOCAL 强制本地、
        //   DYNAMIC/未声明 走中心解析（存量口径，逐字不变）。
        AgentTargetAddressing.Mode targetMode = AgentTargetAddressing.mode(activityConfig);
        AgentTargetAddressing.ModeDecision modeDecision =
                AgentTargetAddressing.decide(targetMode, declaredRemote, hasAgentTarget);
        if (modeDecision.getFailureReason() != null) {
            String reason = "TARGET_MODE_FORCED_UNRESOLVED: " + modeDecision.getFailureReason()
                    + "（activity=" + actDef.getActivityId() + "）";
            log.error("[ActivityDispatcher] {}", reason);
            llmContext.put("_remoteAgentError", reason);
            actInstance.getOutputContext().put("_remoteAgentError", reason);
            instance.getContext().putAll(llmContext);
            actInstance.setStatus(ActivityStatus.FAILED);
            return true;
        }
        if (modeDecision.isLocalOnly()) {
            log.info("[ActivityDispatcher] agentTarget.mode=LOCAL 强制本地执行(不走远端): activity={}",
                    actDef.getActivityId());
            return false;
        }
        if (!hasAgentTarget && !declaredRemote) {
            return false;
        }

        // ★ 2026-10-11（执行体选择接入中心寻址）：显式目标为空且活动已声明远端 ⇒ 经中心（SC_NODE/SC_AGENT）
        //   解析承载执行体。仅补全"已声明远端"活动的目标 —— 上方早退保证**绝不把本地活动改为远端**。
        String resolvedNodeUrl = null;
        if (!hasAgentTarget && declaredRemote && modeDecision.isCenterResolve() && executionTargetSelector != null) {
            // ★ S1/G1(2026-10-11): 寻址键改由定义层声明统一映射 —— 显式 capabilityId/capabilityRefs
            //   优先，其次 role/domain（domain=命名空间 + role=能力段 ⇒ "{domain}.{role}"，见
            //   AgentTargetAddressing）。零回归：无 role/domain 时与存量口径逐字一致。
            String capabilityId = AgentTargetAddressing.resolveKey(activityConfig, actDef.getCapabilityRefs());
            ExecutionTargetSelector.Decision decision = executionTargetSelector.select(
                    actDef.getSkillId(), capabilityId, llmContext, null);
            if (decision != null && decision.hasTarget()) {
                remoteAgent = decision.agentId;
                hasAgentTarget = true;
                resolvedNodeUrl = decision.nodeUrl;
                llmContext.put("_executionTargetSource", decision.source);
                if (decision.nodeId != null) {
                    llmContext.put("_executionTargetNodeId", decision.nodeId);
                }
                log.info("[ActivityDispatcher] ★ 中心寻址补全执行体: activity={}, skillId={}, agentId={}, nodeId={}, nodeUrl={}, source={}",
                        actDef.getActivityId(), actDef.getSkillId(), decision.agentId, decision.nodeId,
                        decision.nodeUrl, decision.source);
            } else {
                log.info("[ActivityDispatcher] 中心未解析到执行体(维持静态口径): activity={}, skillId={}, source={}",
                        actDef.getActivityId(), actDef.getSkillId(), decision != null ? decision.source : "null");
            }
        }

        // ★ 按节点寻址派发：仅当开关开启且解析到节点基址时，用节点地址替代全局 base（否则 null ⇒ 回落全局）。
        String dispatchBaseUrl = (nodeAddressedDispatch && resolvedNodeUrl != null
                && !resolvedNodeUrl.trim().isEmpty()) ? resolvedNodeUrl.trim() : null;
        if (dispatchBaseUrl != null) {
            llmContext.put("_dispatchBaseUrl", dispatchBaseUrl);
        }

        String activityId = actDef.getActivityId();
        long timeoutMs = cfgLong(activityConfig, "remoteTimeout", 0L);

        // 远端未装配/未配置
        if (remoteTaskAdapter == null || !remoteTaskAdapter.isRemoteConfigured()) {
            boolean allowHybrid = "true".equalsIgnoreCase(cfgString(activityConfig, "allowHybridFallback"));
            if (allowHybrid) {
                log.warn("[ActivityDispatcher] 活动声明远端执行但远端未配置，已显式允许回落本地: activity={}", activityId);
                return false;
            }
            String reason = "REMOTE_NOT_CONFIGURED: 活动声明远端执行（remoteAgent=" + remoteAgent
                    + ", taskExecutionMode=" + cfgString(activityConfig, "taskExecutionMode")
                    + "）但 ooder.northbound.base-url / ooder.agent.service.url 未配置";
            log.warn("[ActivityDispatcher] {}: activity={}", reason, activityId);
            llmContext.put("_remoteAgentError", reason);
            actInstance.getOutputContext().put("_remoteAgentError", reason);
            instance.getContext().putAll(llmContext);
            actInstance.setStatus(ActivityStatus.FAILED);
            return true;
        }

        // 组装北向请求三段（input / metadata / taskContext）
        Map<String, Object> remoteInput = buildRemoteInput(instance, actDef, activityConfig);
        Map<String, Object> remoteMetadata = buildRemoteMetadata(instance, actDef, activityConfig, remoteAgent);
        Map<String, Object> remoteTaskContext = buildRemoteTaskContext(instance, actInstance, actDef);
        String capabilityId = cfgString(activityConfig, "capabilityId");
        if (capabilityId == null || capabilityId.isEmpty()) {
            List<String> refs = actDef.getCapabilityRefs();
            capabilityId = (refs != null && !refs.isEmpty()) ? refs.get(0) : null;
        }

        long startedAt = System.currentTimeMillis();
        try {
            net.ooder.scene.flow.remote.RemoteTaskAdapter.Handle handle = remoteTaskAdapter.submit(
                    activityId, remoteAgent, capabilityId, remoteInput, remoteMetadata, remoteTaskContext,
                    timeoutMs, dispatchBaseUrl);
            llmContext.put("_remoteAgentTaskId", handle.getTaskId());
            llmContext.put("_remoteAgentSubmittedAt", startedAt);
            instance.getContext().putAll(llmContext);
            shadowContextKeys(llmContext, activityId);

            // ★ P1-ASYNC：异步模式 —— 置 PAUSED 并由看护器兜底轮询回填，不占用流程线程
            if ("ASYNC".equalsIgnoreCase(cfgString(activityConfig, "remoteWaitMode"))) {
                return pauseForAsyncRemote(instance, actInstance, actDef, llmContext, handle.getTaskId(),
                        activityId, remoteAgent, timeoutMs, dispatchBaseUrl);
            }

            // 同步等待（与 SUBPROCESS join 同款语义；见 RemoteTaskAdapter 类注释 D6）
            net.ooder.scene.flow.remote.RemoteTaskAdapter.Result result =
                    remoteTaskAdapter.waitForCompletion(handle.getTaskId(),
                            timeoutMs > 0 ? timeoutMs : remoteTaskAdapter.getDefaultTimeoutMs(),
                            dispatchBaseUrl);
            long elapsed = System.currentTimeMillis() - startedAt;

            Map<String, Object> remoteView = result.asContextView();
            remoteView.put("elapsedMs", elapsed);
            llmContext.put("_remoteAgentResult", remoteView);
            instance.getContext().putAll(llmContext);
            actInstance.getOutputContext().put("_remoteAgentResult", remoteView);

            if (result.isSuccess()) {
                // 产物写入流程上下文与活动输出，供后续节点消费
                if (result.getOutput() != null) {
                    instance.getContext().put("_remoteAgentOutput", result.getOutput());
                    actInstance.getOutputContext().put("_remoteAgentOutput", result.getOutput());
                }
                actInstance.setStatus(ActivityStatus.COMPLETED);
                log.info("[ActivityDispatcher] LLM_AGENT 远端执行成功: activity={}, agentId={}, taskId={}, elapsedMs={}",
                        activityId, remoteAgent, handle.getTaskId(), elapsed);
                return true;
            }

            String err = (result.getErrorCode() != null ? result.getErrorCode() + ": " : "")
                    + (result.getErrorMessage() != null ? result.getErrorMessage() : "远端执行失败");
            llmContext.put("_remoteAgentError", err);
            instance.getContext().putAll(llmContext);
            actInstance.getOutputContext().put("_remoteAgentError", err);
            actInstance.setStatus(ActivityStatus.FAILED);
            log.warn("[ActivityDispatcher] LLM_AGENT 远端执行失败: activity={}, agentId={}, taskId={}, elapsedMs={}, err={}",
                    activityId, remoteAgent, handle.getTaskId(), elapsed, err);
            return true;
        } catch (net.ooder.scene.flow.remote.RemoteTaskAdapter.RemoteCallException e) {
            String err = e.getCode() + ": " + e.getMessage();
            llmContext.put("_remoteAgentError", err);
            instance.getContext().putAll(llmContext);
            actInstance.getOutputContext().put("_remoteAgentError", err);
            actInstance.setStatus(ActivityStatus.FAILED);
            log.warn("[ActivityDispatcher] LLM_AGENT 远端提交失败: activity={}, agentId={}, err={}",
                    activityId, remoteAgent, err);
            return true;
        } catch (Throwable t) {
            String err = "REMOTE_EXECUTION_ERROR: " + t.getClass().getSimpleName() + ": " + t.getMessage();
            llmContext.put("_remoteAgentError", err);
            instance.getContext().putAll(llmContext);
            actInstance.getOutputContext().put("_remoteAgentError", err);
            actInstance.setStatus(ActivityStatus.FAILED);
            log.warn("[ActivityDispatcher] LLM_AGENT 远端执行异常: activity={}, agentId={}, err={}",
                    activityId, remoteAgent, err, t);
            return true;
        }
    }

    /**
     * ★ P1-ASYNC：异步分支 —— 活动置 PAUSED 并登记看护，立即释放流程线程。
     *
     * <p><b>与同步分支的区别</b>：同步分支（默认）在本方法返回前拿到远端结果；
     * 异步分支只负责"提交 + 暂停 + 登记"，结果由 {@code RemoteAgentTaskWatcher}
     * 通过兜底轮询写回上下文并调用 {@code ResumeService.resumeActivity} 恢复流程。</p>
     *
     * <p><b>关键防御</b>：若看护器未装配，则**显式 FAILED** —— 绝不允许出现"活动 PAUSED 但无人回填"
     * 这一最高风险状态（活动将永久挂起，只能人工介入）。</p>
     *
     * @return 恒为 true（调用方不得再走存量 PAUSED 路径）
     */
    private boolean pauseForAsyncRemote(ProcessInstance instance, ActivityInstance actInstance,
                                        ActivityDefinition actDef, Map<String, Object> llmContext,
                                        String taskId, String activityId, String remoteAgent, long timeoutMs,
                                        String dispatchBaseUrl) {
        llmContext.put("_remoteAgentWaitMode", "ASYNC");
        instance.getContext().putAll(llmContext);
        actInstance.getOutputContext().put("_remoteAgentTaskId", taskId);

        if (remoteAgentTaskWatcher == null) {
            String err = "REMOTE_WATCHER_UNAVAILABLE: ASYNC 模式需要 RemoteAgentTaskWatcher 兜底回填，但未装配"
                    + "（若无法提供看护，请改回 remoteWaitMode=SYNC）";
            llmContext.put("_remoteAgentError", err);
            instance.getContext().putAll(llmContext);
            actInstance.getOutputContext().put("_remoteAgentError", err);
            actInstance.setStatus(ActivityStatus.FAILED);
            log.warn("[ActivityDispatcher] {}: activity={}, taskId={}", err, activityId, taskId);
            return true;
        }

        actInstance.setStatus(ActivityStatus.PAUSED);
        instance.setCurrentActivityId(activityId);
        remoteAgentTaskWatcher.register(taskId, instance.getInstanceId(), activityId, timeoutMs, dispatchBaseUrl);
        writeActivityPauseContext(instance, actDef, "LLM_AGENT_REMOTE_ASYNC");
        log.info("[ActivityDispatcher] LLM_AGENT 远端执行(ASYNC): 已暂停等待回填: "
                        + "activity={}, agentId={}, taskId={}, timeoutMs={}",
                activityId, remoteAgent, taskId, timeoutMs);
        return true;
    }

    /** 组装远端任务输入：显式 prompt 优先，回落活动富描述（保证远端必得可用提示词）。 */
    private Map<String, Object> buildRemoteInput(ProcessInstance instance, ActivityDefinition actDef,
                                                 Map<String, Object> activityConfig) {
        Map<String, Object> input = new LinkedHashMap<>();
        String prompt = cfgString(activityConfig, "prompt");
        if (prompt == null || prompt.isEmpty()) {
            prompt = cfgString(activityConfig, "userPrompt");
        }
        if (prompt == null || prompt.isEmpty()) {
            prompt = cfgString(activityConfig, "promptRef");
        }
        if (prompt == null || prompt.isEmpty()) {
            prompt = ActivityDefinition.buildRichActivityDescription(actDef);
        }
        input.put("prompt", prompt);
        String systemPrompt = cfgString(activityConfig, "systemPrompt");
        if (systemPrompt == null || systemPrompt.isEmpty()) {
            // 与 LlmAgentDelegateImpl 同口径：systemPromptRef 作为内联 system 文本使用
            // （注意 ActivityDefinition 无 getSystemPromptRef()，该值仅存在于 config）
            systemPrompt = cfgString(activityConfig, "systemPromptRef");
        }
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            input.put("systemPrompt", systemPrompt);
        }
        // ★ 2026-11-14（全局感知）：流程自动指派到 Agent 时，把实例上下文里的事实包
        //   渲染进 systemPrompt（AgentTaskService/LlmAgentTaskExecutor 优先读 input.systemPrompt）。
        String contextPacket = contextPacketOf(instance);
        if (contextPacket != null) {
            Object existing = input.get("systemPrompt");
            input.put("systemPrompt", A2aContextSupport.appendToSystemPrompt(
                    existing == null ? null : String.valueOf(existing), contextPacket));
            log.info("[ActivityDispatcher] 全局事实包已注入远端 LLM_AGENT: activity={}, chars={}",
                    actDef.getActivityId(), contextPacket.length());
        }
        input.put("activityId", actDef.getActivityId());
        input.put("processInstanceId", instance.getInstanceId());
        return input;
    }

    /** 读取流程实例上的 A2A 事实包（A2A 启动/上游链路写入；缺失返回 null）。 */
    private static String contextPacketOf(ProcessInstance instance) {
        if (instance == null || instance.getContext() == null) {
            return null;
        }
        Object v = instance.getContext().get(A2aContextSupport.CONTEXT_VARIABLE);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    /** 组装远端任务元数据（用于远端落库可查询与回填定位）。 */
    private Map<String, Object> buildRemoteMetadata(ProcessInstance instance, ActivityDefinition actDef,
                                                    Map<String, Object> activityConfig, String remoteAgent) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("flowId", instance.getDefinitionId());
        metadata.put("activityId", actDef.getActivityId());
        if (instance.getSceneGroupId() != null) {
            metadata.put("sceneGroupId", instance.getSceneGroupId());
        }
        String conversationId = cfgString(activityConfig, "conversationId");
        if (conversationId == null || conversationId.isEmpty()) {
            Object ctxConversation = instance.getContext().get("conversationId");
            if (ctxConversation != null) {
                conversationId = String.valueOf(ctxConversation);
            }
        }
        if (conversationId != null && !conversationId.isEmpty()) {
            metadata.put("conversationId", conversationId);
        }
        metadata.put("remoteAgent", remoteAgent);
        metadata.put("source", "scene-engine");
        // ★ 2026-11-14（全局感知）：事实包同时进 metadata，供非 LLM 执行端/A2A 桥接读取。
        String contextPacket = contextPacketOf(instance);
        if (contextPacket != null) {
            metadata.put(A2aContextSupport.PARAM, contextPacket);
        }
        return metadata;
    }

    /** 组装远端流程上下文 —— 远端据此回写流程（方案 §3.2 N4）。 */
    private Map<String, Object> buildRemoteTaskContext(ProcessInstance instance, ActivityInstance actInstance,
                                                       ActivityDefinition actDef) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("processInstId", instance.getInstanceId());
        ctx.put("activityInstId", actInstance.getInstanceId());
        ctx.put("activityDefId", actDef.getActivityId());
        if (instance.getUserId() != null) {
            ctx.put("userId", instance.getUserId());
        }
        Object orgId = instance.getContext().get("orgId");
        if (orgId != null) {
            ctx.put("orgId", String.valueOf(orgId));
        }
        // ★ 2026-11-14（全局感知）：变量层同样可读（非 LLM 执行器/工具）。
        String contextPacket = contextPacketOf(instance);
        if (contextPacket != null) {
            Map<String, Object> vars = new LinkedHashMap<>();
            vars.put(A2aContextSupport.CONTEXT_VARIABLE, contextPacket);
            ctx.put("variables", vars);
        }
        return ctx;
    }

    /** 活动 config 中的 performerList 是否含 REMOTE_MACHINE 类型（方案 §5.4 判定③）。 */
    private boolean hasRemoteMachinePerformer(Map<String, Object> activityConfig) {
        if (activityConfig == null) {
            return false;
        }
        Object raw = activityConfig.get("performerList");
        if (!(raw instanceof List)) {
            return false;
        }
        for (Object item : (List<?>) raw) {
            if (!(item instanceof Map)) {
                continue;
            }
            Object type = ((Map<?, ?>) item).get("type");
            if (type != null && "REMOTE_MACHINE".equalsIgnoreCase(String.valueOf(type))) {
                return true;
            }
        }
        return false;
    }

    /** 活动 config 字符串读取（仅显式配置才返回值）。 */
    private static String cfgString(Map<String, Object> activityConfig, String key) {
        if (activityConfig == null || key == null) {
            return null;
        }
        Object v = activityConfig.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    /** 活动 config 长整型读取（缺省/非法返回 defaultValue）。 */
    private static long cfgLong(Map<String, Object> activityConfig, String key, long defaultValue) {
        String s = cfgString(activityConfig, key);
        if (s == null) {
            return defaultValue;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    // ===== ★★★ P0(2026-08-14): SUBPROCESS 完成摘要生成 =====

    /**
     * 为 SUBPROCESS 活动生成业务友好的完成摘要。
     * 从流程上下文读取理解结果（意图、组件类型等），拼装成用户可读的摘要文本。
     *
     * @param instance   流程实例
     * @param actDef     活动定义
     * @param durationMs 执行耗时(毫秒)
     * @return 业务友好的摘要文本
     */
    private String buildSubProcessCompletionSummary(ProcessInstance instance, ActivityDefinition actDef, long durationMs) {
        StringBuilder sb = new StringBuilder();
        String displayName = actDef.getDisplayName() != null ? actDef.getDisplayName() : actDef.getActivityId();

        // ★★★ P0(2026-08-14): 优先从活动定义读取 completed 字幕作为基础文本
        String subtitle = actDef.getSubtitle("completed");

        // 从上下文读取理解结果
        Map<String, Object> ctx = instance.getContext();
        java.util.List<String> resultParts = new java.util.ArrayList<>();

        if (ctx != null) {
            // 读取意图识别结果
            Object intent = ctx.get("intent");
            if (intent != null && !intent.toString().isEmpty()) {
                resultParts.add("意图: " + intent);
            }
            // 读取组件类型
            Object componentType = ctx.get("componentType");
            if (componentType != null && !componentType.toString().isEmpty()) {
                resultParts.add("组件类型: " + componentType);
            }
            // 读取构建级别
            Object buildLevel = ctx.get("buildLevel");
            if (buildLevel != null && !buildLevel.toString().isEmpty()) {
                resultParts.add("构建级别: " + buildLevel);
            }
            // 读取匹配的流程ID
            Object matchedFlowId = ctx.get("matchedFlowId");
            if (matchedFlowId != null && !matchedFlowId.toString().isEmpty()) {
                resultParts.add("匹配流程: " + matchedFlowId);
            }
        }

        if (!resultParts.isEmpty()) {
            sb.append(displayName).append("完成 - ");
            sb.append(String.join(", ", resultParts));
        } else if (subtitle != null) {
            // 有字幕配置但无上下文结果 -> 使用字幕
            sb.append(subtitle);
        } else {
            // 兜底: 使用富化描述
            sb.append(ActivityDefinition.buildRichActivityDescription(actDef));
        }

        if (durationMs > 0) {
            sb.append(" (耗时 ").append(durationMs / 1000).append("秒)");
        }
        return sb.toString();
    }

    // ===== HUMAN 节点执行 =====

    /**
     * ★ HUMAN节点执行 — 暂停流程，等待人工交互
     *
     * <p>执行策略（按humanMode分派）：</p>
     * <ul>
     *   <li>CONFIRM: 确认/选择，等待前端确认事件</li>
     *   <li>FORM: 表单补充，等待前端提交表单数据</li>
     *   <li>APPROVAL: 审批，等待审批人操作</li>
     *   <li>DELEGATE: 委托，H2H/H2A/H2T分发</li>
     * </ul>
     */
    /** ★ 2026-11-15（方案①）：是否为 6 财务流程同构的"意图歧义消解"人工门。 */
    private static boolean isIntentDisambiguateActivity(String activityId) {
        return activityId != null && activityId.endsWith("_intent_disambiguate");
    }

    /**
     * ★ 2026-11-15（方案①）：解析意图消解门应走的分支值（取不到返回 null，保持人工挂起）。
     *
     * <p>优先级：① 上下文 {@code selectedBranch}（路由/自动链已判定）
     * → ② 定义 {@code config.timeoutFallbackOption}（6 个财务流程均为 {@code upload_doc}）
     * → ③ {@code config.options} 中 {@code recommended=true} 的 value。</p>
     */
    @SuppressWarnings("unchecked")
    private String resolveIntentBranch(ProcessInstance instance, ActivityDefinition actDef) {
        java.util.List<String> candidates = new java.util.ArrayList<>();
        try {
            Map<String, Object> ctx = instance == null ? null : instance.getContext();
            if (ctx != null) {
                Object sb = ctx.get("selectedBranch");
                if (sb != null && !String.valueOf(sb).trim().isEmpty()) {
                    candidates.add(String.valueOf(sb).trim());
                }
            }
        } catch (Exception ignore) { /* 落到定义兜底 */ }
        Map<String, Object> cfg = actDef == null ? null : actDef.getConfig();
        if (cfg != null) {
            Object fb = cfg.get("timeoutFallbackOption");
            if (fb != null && !String.valueOf(fb).trim().isEmpty()) {
                candidates.add(String.valueOf(fb).trim());
            }
            Object opts = cfg.get("options");
            if (opts instanceof List) {
                for (Object o : (List<Object>) opts) {
                    if (o instanceof Map) {
                        Map<String, Object> m = (Map<String, Object>) o;
                        Object rec = m.get("recommended");
                        boolean isRec = Boolean.TRUE.equals(rec) || "true".equalsIgnoreCase(String.valueOf(rec));
                        Object v = m.get("value");
                        if (isRec && v != null && !String.valueOf(v).trim().isEmpty()) {
                            candidates.add(String.valueOf(v).trim());
                        }
                    }
                }
            }
        }
        // 最后兜底：6 个财务流程的意图门都定义了 upload_doc 分支
        candidates.add("upload_doc");
        // ★ 必须校验该分支在定义出边里真实存在，否则宁可挂起也不瞎路由（noMatchPolicy=RETRY 会打转）
        java.util.Set<String> valid = branchValuesOf(instance, actDef);
        for (String c : candidates) {
            if (valid.isEmpty() || valid.contains(c)) {
                return c;
            }
        }
        return null;
    }

    /** 从定义出边的 {@code selectedBranch == 'x'} 条件里抽取合法分支值。 */
    private java.util.Set<String> branchValuesOf(ProcessInstance instance, ActivityDefinition actDef) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
            if (def == null || actDef == null) {
                return out;
            }
            java.util.List<?> transitions = def.getTransitionsFrom(actDef.getActivityId());
            if (transitions == null) {
                return out;
            }
            for (Object t : transitions) {
                String cond = null;
                try {
                    cond = (String) t.getClass().getMethod("getCondition").invoke(t);
                } catch (Exception ignore) {
                    continue;
                }
                if (cond == null || !cond.contains("selectedBranch")) {
                    continue;
                }
                int i = cond.indexOf("selectedBranch");
                int q1 = cond.indexOf('\'', i);
                int q2 = q1 > 0 ? cond.indexOf('\'', q1 + 1) : -1;
                if (q2 > q1) {
                    out.add(cond.substring(q1 + 1, q2).trim());
                }
            }
        } catch (Exception ignore) { /* 取不到就不做白名单校验 */ }
        return out;
    }

    private void executeHumanActivity(ProcessInstance instance, ActivityInstance actInstance,
                                       ActivityDefinition actDef) {
        ActivityDefinition.HumanMode humanMode = actDef.getHumanMode();
        if (humanMode == null) humanMode = ActivityDefinition.HumanMode.CONFIRM;

        // ★★★ 清理说明 (2026-07-29): 原 human_intent_confirm 自动跳过逻辑已移除
        // 原因: human_intent_confirm 活动已从 architect-pipeline/definition.json 移除（无业务价值），
        //       流程定义中不再包含此活动，相关 CRUD 自动跳过逻辑随之失效，故清理。
        //       死循环根因（autoResume vs /confirm 状态竞争）已由 ResumeService P0 修复 + 循环检测器共同保障。

        // ★ 裁决修正(2026-09-05, 浏览器E2E T4发现): requiredInputs 隐式守卫收敛为显式声明。
        //   原逻辑: requiredInputs 缺失即静默 auto-pass —— 把「路径选择型」HUMAN
        //   (如 ir_intent_disambiguate 的 1.上传 2.钉钉导入 3.查询) 静默直通，用户失去选择权
        //   (违反 9.2 裁决「HUMAN 必须强制人工处理」)。
        //   新语义: 仅当 DESIGNER 显式声明 config.skipWhenInputsMissing=true 时才自动放行；
        //   否则一律挂起等人工（挂起信息中提示缺失的 requiredInputs）。
        boolean inputsMissing = !meetsRequiredInputs(instance, actDef);
        Map<String, Object> humanActConfig = actDef.getConfig();
        boolean skipDeclared = humanActConfig != null
            && Boolean.TRUE.equals(humanActConfig.get("skipWhenInputsMissing"));
        if (inputsMissing && skipDeclared) {
            String reason = "requiredInputs not satisfied (skipWhenInputsMissing=true): " + actDef.getRequiredInputs();
            log.info("[ActivityDispatcher] HUMAN requiredInputs not satisfied, auto-pass: activity={}, {}",
                actDef.getActivityId(), reason);
            if (performHumanAutoPass(instance, actInstance, actDef, humanMode, reason, 0)) {
                return; // executeHumanActivity返回后，由handleRouteResult路由到下一活动
            }
            // ★ STRICT：抑制自动放行 → 继续走下方挂起路径（等人工）
        }
        // inputsMissing && !skipDeclared → 继续挂起（人工裁决是否继续）

        // ★★★ HUMAN autoPass支持 (2026-07-29): 当config.autoPass=true时，HUMAN节点自动确认通过
        // 不暂停流程，直接路由到下一活动。适用于designer模式下的审批/确认节点。
        // 设计原则：HUMAN节点本身是自驱动的，autoPass是对齐designer与运行期的一等公民配置。
        // ★ 裁决修正(2026-09-05, 9.2裁决3): FLASH强度强制autoPass分支移除——
        //   自动放行仅限 config.autoPass=true 显式声明，其余一律挂起等人工（强制人工处理裁决）。
        if (actDef.isAutoPass()) {
            String autoPassReason = "config.autoPass=true";
            long delayMs = actDef.getAutoPassDelayMs();
            log.info("[ActivityDispatcher] HUMAN autoPass: activity={}, humanMode={}, delayMs={}, reason={}",
                actDef.getActivityId(), humanMode, delayMs, autoPassReason);
            if (performHumanAutoPass(instance, actInstance, actDef, humanMode, autoPassReason, delayMs)) {
                return; // executeHumanActivity返回后，由handleRouteResult路由到下一活动
            }
            // ★ STRICT：抑制自动放行 → 继续走下方挂起路径（等人工）
        }

        // ★★★ 2026-09-27 第三放行口：LLM 可预测分支（config.llmPredictableBranch=true）。
        //   背景：意图消解类 HUMAN（如 bs_intent_disambiguate）的 description 声明「意图不明确时
        //   才让用户选择」（条件性语义），但 humanConfirmRequired=true 使实现无条件挂起——
        //   用户消息已明确表达分支（如"帮我转换这份文件"）时仍必弹意图卡。
        //   机制：LLM 从 userMessage + config.options 预判业务分支键（producedOutputs[0]），
        //   输出与某选项 value 精确匹配 → 写键后 performHumanAutoPass 直通
        //   （后续路由正常匹配边：如 attachmentsDelivered 直通边 / 分支边）；
        //   输出 NONE / 无法匹配 / 无 options / userMessage 缺失 / LLM 不可用或超时
        //   → 一律照旧挂起等人工，9.2 裁决「强制人工处理」语义不变。
        //   「是否允许代答」由 designer 显式声明（对齐 autoPass/skipWhenInputsMissing 的显式化精神）。
        Map<String, Object> llmPredictCfg = actDef.getConfig();
        Object llmPredictVal = llmPredictCfg != null ? llmPredictCfg.get("llmPredictableBranch") : null;
        boolean llmPredictEnabled = Boolean.TRUE.equals(llmPredictVal)
            || "true".equalsIgnoreCase(String.valueOf(llmPredictVal));
        if (llmPredictVal != null && !llmPredictEnabled) {
            log.warn("[ActivityDispatcher] llmPredictableBranch present but unparseable: activity={}, value={}",
                actDef.getActivityId(), llmPredictVal);
        }
        if (llmPredictCfg != null && llmPredictCfg.containsKey("llmPredictableBranch")) {
            log.info("[ActivityDispatcher] llmPredictableBranch check: activity={}, enabled={}, rawValue={}",
                actDef.getActivityId(), llmPredictEnabled, llmPredictVal);
        } else if (llmPredictCfg != null) {
            log.info("[ActivityDispatcher] llmPredictableBranch ABSENT in config: activity={}, configKeys={}",
                actDef.getActivityId(), llmPredictCfg.keySet());
        }
        if (llmPredictEnabled) {
            String predicted = tryLlmPredictBranch(instance, actDef);
            if (predicted != null) {
                String branchKey = firstProducedOutput(actDef);
                String reason = "config.llmPredictableBranch=true, LLM predicted "
                    + (branchKey != null ? branchKey + "=" : "branch=") + predicted;
                log.info("[ActivityDispatcher] HUMAN llm-predicted autoPass: activity={}, {}",
                    actDef.getActivityId(), reason);
                if (performHumanAutoPass(instance, actInstance, actDef, humanMode, reason, 0)) {
                    // ★ 分支键只在真正放行后写入，避免 STRICT 抑制时污染上下文
                    if (branchKey != null) {
                        instance.getContext().put(branchKey, predicted);
                    }
                    return; // 预判成功 → 路由到下一活动
                }
                // ★ STRICT：抑制自动放行 → 不写预判分支键，继续走下方挂起路径（等人工）
            }
        }

        // ★★ 2026-11-15（意图消解自动推进 · 方案①）：**意图已明确（或定义给了兜底分支）→ 不再停 HUMAN**。
        //
        //   背景：`StudioChatRouter` 在**本地引擎启动**路径会写 `selectedBranch + confirmed=true`
        //   （StudioChatRouter:900-902），但**执行体委派**路径
        //   （A2aWorkerDispatchAdapter → FinanceTaskRequestHandler → FinanceSceneLauncher）
        //   不写这两个键；且引擎此前只认 `config.autoPass / llmPredictableBranch`，
        //   所以每一单都停在「意图歧义消解」（客户环境实测：1707s 倒计时、连发消息全进待发队列）。
        //
        //   分支取值优先级：① 上下文 `selectedBranch`（路由已判定）
        //                  ② 定义 `config.timeoutFallbackOption`（6 个财务流程均为 upload_doc）
        //                  ③ `config.options` 中 recommended=true 的 value
        //   取不到 → 保持原语义挂起等人工（绝不瞎猜）。
        // ★ 2026-11-16（回滚）：意图门不再绕过 STRICT 自动放行 —— 「从钉钉导入 / 上传数据 /
        //   查询规则 / 重新描述」是必须由人选择的前置分支，不能被系统替选。
        //   本块保留为 LEGACY 人工门模式下的历史行为（STRICT 下 performHumanAutoPass 会抑制并挂起）。
        if (isIntentDisambiguateActivity(actDef.getActivityId())) {
            String presetBranch = resolveIntentBranch(instance, actDef);
            if (presetBranch != null) {
                String branchKey = firstProducedOutput(actDef);
                String presetReason = "intent 已明确(branch=" + presetBranch + ")";
                log.info("[ActivityDispatcher] HUMAN 意图消解自动放行: activity={}, {}", actDef.getActivityId(), presetReason);
                if (performHumanAutoPass(instance, actInstance, actDef, humanMode, presetReason, 0)) {
                    if (branchKey != null) {
                        instance.getContext().put(branchKey, presetBranch);
                    }
                    return; // 已放行 → 由 handleRouteResult 沿 selectedBranch 条件边推进
                }
                // STRICT 抑制时保持原语义：继续走下方挂起路径
            }
        }

        Map<String, Object> humanContext = new HashMap<>();
        humanContext.put("_currentActivityType", "HUMAN");
        humanContext.put("_currentActivityId", actDef.getActivityId());
        humanContext.put("_activityDisplayName", actDef.getDisplayName());
        humanContext.put("_activityDescription", ActivityDefinition.buildRichActivityDescription(actDef));
        humanContext.put("_humanMode", humanMode.getCode());
        humanContext.put("_humanConfirmRequired", true);
        humanContext.put("_waitingForResume", true);
        instance.getContext().putAll(humanContext);

        // ★★★ T3-2 补丁(2026-09-15): HUMAN 暂停前回填活动定义引用。
        //   HumanOperationEngine.getAvailableOperations 与 HumanBehaviorAssembler 都以
        //   actInstance.getActivityDefinition() 为真源，此前仅 executeSkillsTask(TASK) 回填，
        //   HUMAN 节点恒为 null → 暂停事件里 availableOperations=[] → 前端操作栏无「认可/通过」按钮，
        //   审批只能靠会话文本表态（实测 kb-maintain / expense 审批节点）。
        actInstance.setActivityDefinition(actDef);
        actInstance.setProcessDefinition(engineCallback.getDefinition(instance.getDefinitionId()));

        // ★★★ Phase A-1: 集成HumanOperationEngine — 计算可用操作列表(根据DESIGNER定义+当前状态动态计算)
        // HUMAN操作的"显示生命": 未在DESIGNER定义的操作在前端不可见、不可操作
        if (humanOperationEngine != null) {
            try {
                // ★ 2026-08-12 轻量化: 替换存储完整ProcessDefinition为仅存储definitionId，
                //   避免向实例扩展属性写入过大对象。HumanOperationEngine通过actInstance.getActivityDefinition()获取活动定义。
                ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
                if (def != null) {
                    instance.setExtension("_processDefinitionId", def.getDefinitionId());
                }
                List<net.ooder.scene.flow.operation.HumanOperationEngine.HumanOperation> ops =
                    humanOperationEngine.getAvailableOperations(instance, actDef.getActivityId());
                List<String> opCodes = new ArrayList<>();
                List<Map<String, Object>> opDetails = new ArrayList<>();
                for (net.ooder.scene.flow.operation.HumanOperationEngine.HumanOperation op : ops) {
                    opCodes.add(op.getCode());
                    Map<String, Object> detail = new LinkedHashMap<>();
                    detail.put("code", op.getCode());
                    detail.put("label", op.getLabel());
                    detail.put("icon", op.getIcon());
                    detail.put("requiresDesignerDefinition", op.isRequiresDesignerDefinition());
                    opDetails.add(detail);
                }
                instance.getContext().put("_availableOperations_" + actDef.getActivityId(), opCodes);
                instance.getContext().put("_availableOperationsDetail_" + actDef.getActivityId(), opDetails);
                log.info("[ActivityDispatcher] HUMAN可用操作(显示生命): activity={}, ops={}",
                    actDef.getActivityId(), opCodes);
            } catch (Exception e) {
                log.warn("[ActivityDispatcher] HUMAN操作计算失败: activity={}, error={}",
                    actDef.getActivityId(), e.getMessage());
            }
        }

        actInstance.setStatus(ActivityStatus.PAUSED);
        instance.setCurrentActivityId(actDef.getActivityId());

        // ★★★ Phase B标记: 标记 _pausedByHuman 让 ScenarioOrchestratorImpl 区分 PAUSED 原因
        // HUMAN 活动暂停不应被自动恢复, 需等待前端 human_confirm 交互
        instance.getContext().put("_pausedByHuman", true);
        instance.getContext().put("_currentActivityType", "HUMAN");
        // ★★★ 修复(2026-08-15): 显式记录暂停的HUMAN活动ID — 供父流程定位子流程内真实暂停节点
        // 根因: child.getActiveActivityId()/getCurrentActivityId() 可能返回已完成的旧活动(如TASK),
        //       导致 SseEventAssembler 文案错位(如"流程已暂停-【消费Agent路由】")。
        // 语义: 该标记由 HUMAN 暂停写入, 恢复/autoPass 时清理, 是暂停节点定位的权威来源。
        instance.getContext().put("_pausedHumanActivityId", actDef.getActivityId());

        // ★★ P2-b: 按 humanMode 写入模式专属上下文标记，供前端UI分派与HumanOperationEngine校验
        // ★★★ P2-4 重构(2026-07-27): 原 private writeHumanModeContext/copyIfPresent 已合并至 HumanContextHelper
        HumanContextHelper.writeHumanModeContext(instance, actDef, humanMode);

        // ★ 发射HUMAN_CONFIRM_REQUIRED事件 — 供SSE桥接转发human_confirm到前端
        // ★★★ 参数强制(2026-07-24): 传入 actInstance，使事件携带 activityInstId（前端按此渲染到对应 activityInst 层内）
        engineCallback.emitHumanConfirmRequiredEvent(instance, actInstance, actDef, humanMode);

        log.info("[ActivityDispatcher] HUMAN activity paused, humanMode={}, waiting for human interaction: activity={}",
            humanMode, actDef.getActivityId());

        // ★★★ 2026-09-26（启动/出卡提速 · 用户实测 3–6s 等待）：**先发事件、后落 VFS**。
        //   根因：`writeActivityPauseContext` 是单次 VFS 写，线上实测单次 0.3~3.0s（本地实例 取证
        //   2026-09-26 08:37:52.215→55.224 = 3.01s），而原顺序把它排在 `emitHumanConfirmRequiredEvent`
        //   之前 ⇒ 用户对话框被这次落盘硬生生推迟 3s。
        //   为何可安全后移：该文件（`flow/current-activity.json`）记录的是**活动定义元信息**
        //   （activityId/type/config/requiredInputs/producedOutputs），**全仓无读取方**——
        //   恢复入口 `resumeActivity` 从**内存实例**取 ProcessInstance，不从该文件重建上下文
        //   （见 docs/context-iteration-layering-audit-20260912.md F9/F11 结论）。
        //   故本方法内"内存态上下文 → 事件"先行，落盘最后执行，语义等价、出卡提前。
        writeActivityPauseContext(instance, actDef, "HUMAN");
    }

    // ===== ★★★ 修复(2026-08-15): HUMAN自动放行统一执行 + requiredInputs守卫 + FLASH强度 =====

    /**
     * ★ 2026-09-27 LLM 可预测分支 — 从 userMessage + config.options 预判业务分支键。
     *
     * <p>保守策略：仅当 LLM 输出与某选项 {@code value} 忽略大小写精确匹配时才返回该值；
     * 输出 NONE、无法匹配、无 options、userMessage 缺失、LLM 不可用/超时(6s)均返回 null
     * （调用方回落到人工挂起）。任何内部异常都不允许中断流程。</p>
     *
     * @return 预判命中的选项 value；null = 低置信，照旧挂起等人工
     */
    private String tryLlmPredictBranch(ProcessInstance instance, ActivityDefinition actDef) {
        try {
            Map<String, Object> cfg = actDef.getConfig();
            Object optionsObj = cfg != null ? cfg.get("options") : null;
            if (!(optionsObj instanceof List) || ((List<?>) optionsObj).isEmpty()) {
                return null;
            }
            List<Map<String, Object>> options = new ArrayList<>();
            for (Object o : (List<?>) optionsObj) {
                if (o instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> op = (Map<String, Object>) o;
                    if (op.get("value") != null) {
                        options.add(op);
                    }
                }
            }
            if (options.isEmpty()) {
                return null;
            }
            // ★ 用户消息键兼容：scene/start 写 query/originalQuery（SceneFlowStartController L120-122），
            //   对话链路（SwitchSceneFlowTool）写 userMessage——多键取首个非空。
            String userMessage = null;
            for (String key : new String[]{"userMessage", "query", "originalQuery"}) {
                Object um = instance.getContext().get(key);
                if (um != null && !String.valueOf(um).trim().isEmpty()) {
                    userMessage = String.valueOf(um);
                    break;
                }
            }
            if (userMessage == null || userMessage.trim().isEmpty()) {
                return null;
            }

            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> op : options) {
                sb.append("- value=").append(op.get("value")).append(" | label=").append(op.get("label"));
                Object desc = op.get("description");
                if (desc != null && !String.valueOf(desc).isEmpty()) {
                    sb.append(" | 说明=").append(desc);
                }
                sb.append('\n');
            }
            // ★ prompt 设计（2026-09-27 实测校准）：裸「明确唯一」判定对执行性诉求偏保守
            //   （"帮我转换这份业务流水文件"字面同时沾边 upload_doc 与 query_rule → 误判 NONE），
            //   以「执行性/求知性诉求 + 动作承接判定」双锚消除词重叠歧义，fail-safe 语义不变。
            String prompt = "你是流程意图判定器。用户消息：\n「" + userMessage.trim() + "」\n\n"
                + "当前流程节点「" + actDef.getDisplayName() + "」的候选分支：\n" + sb
                + "\n判定规则：\n"
                + "1. 用户消息是执行性诉求（要求办理/处理/转换/提交某项业务）时，"
                + "选择承接该执行动作的分支（通常是接收文件或数据后执行的分支）；\n"
                + "2. 用户消息是求知性诉求（想了解/解释/查询信息）时，选择对应的信息类分支；\n"
                + "3. 以动作承接关系判定归属，不要因字面词重叠误判"
                + "（如「了解转换规则」是求知≠「执行转换」）；\n"
                + "4. 仅当恰好一个分支明确承接用户诉求时，输出该分支的 value 原文"
                + "（单个单词，不加任何其他内容）；无法唯一确定时只输出 NONE。";

            String out = llmDelegateFactory.resolveLlmProvider()
                .chatAsync(prompt, new HashMap<>()).get(6, java.util.concurrent.TimeUnit.SECONDS);
            if (out == null || out.trim().isEmpty()) {
                return null;
            }
            String v = out.trim();
            for (Map<String, Object> op : options) {
                String val = String.valueOf(op.get("value"));
                if (v.equalsIgnoreCase(val)) {
                    return val;
                }
            }
            log.info("[ActivityDispatcher] LLM branch predict: low-confidence output='{}' (activity={}), fallback to human pause",
                v, actDef.getActivityId());
            return null;
        } catch (Throwable t) {
            log.warn("[ActivityDispatcher] LLM branch predict failed (fallback to human pause), activity={}: {}",
                actDef.getActivityId(), t.getMessage());
            return null;
        }
    }

    /** ★ LLM 可预测分支的分支键 — 取活动声明 producedOutputs 的第一项（如 selectedBranch）。 */
    private String firstProducedOutput(ActivityDefinition actDef) {
        List<String> outs = actDef.getProducedOutputs();
        return (outs != null && !outs.isEmpty()) ? outs.get(0) : null;
    }

    /**
     * ★ HUMAN自动放行执行 — 不暂停流程，写入默认确认输出并标记活动完成。
     * <p>供四路复用：config.autoPass / requiredInputs守卫不满足 / llmPredictableBranch预测命中 / FLASH强度强制。</p>
     *
     * <p>★ 2026-11-08（STRICT 人工门）：本方法是 HUMAN 自动放行的**唯一收口点**。
     * {@code bpm.human.gate-mode=STRICT}（默认）时一律不放行，返回 {@code false} 并落下
     * WARN 日志 + 上下文标记（{@code _humanGateStrictSuppressed*}），调用方据此继续走挂起等人工；
     * 显式 {@code LEGACY} 才保持历史自动放行行为。</p>
     *
     * @param instance  流程实例
     * @param actInstance 活动实例
     * @param actDef    活动定义
     * @param humanMode HUMAN模式(CONFIRM/FORM/APPROVAL/DELEGATE)
     * @param reason    自动放行原因(写入_autoPassedReason供前端展示)
     * @param delayMs   放行前展示延迟(ms)
     * @return true=已自动放行（活动已 COMPLETED）；false=STRICT 抑制，调用方应继续挂起等人工
     */
    private boolean performHumanAutoPass(ProcessInstance instance, ActivityInstance actInstance,
                                       ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode,
                                       String reason, long delayMs) {
        // ★ 2026-11-08 STRICT 人工门：唯一收口点 —— 三处自动放行入口（autoPass / requiredInputs /
        //   llmPredictableBranch）全部经此拦截。抑制必须留痕：WARN + 上下文标记，不静默放行。
        if (isHumanGateStrict()) {
            instance.getContext().put("_humanGateStrictSuppressed", Boolean.TRUE);
            instance.getContext().put("_humanGateStrictSuppressedActivityId", actDef.getActivityId());
            instance.getContext().put("_humanGateStrictSuppressedReason", reason);
            instance.getContext().put("_humanGateStrictSuppressedAt", System.currentTimeMillis());
            log.warn("[ActivityDispatcher] STRICT 人工门抑制自动放行 → 转挂起等人工: activity={}, humanMode={}, reason={}, gateMode={}",
                actDef.getActivityId(), humanMode, reason, humanGateMode);
            return false;
        }

        // 写入自动确认上下文
        Map<String, Object> autoPassContext = new HashMap<>();
        autoPassContext.put("_currentActivityType", "HUMAN");
        autoPassContext.put("_currentActivityId", actDef.getActivityId());
        autoPassContext.put("_activityDisplayName", actDef.getDisplayName());
        autoPassContext.put("_humanMode", humanMode.getCode());
        autoPassContext.put("_autoPassed", true);
        autoPassContext.put("_autoPassedReason", reason);
        autoPassContext.put("_humanConfirmRequired", false);
        instance.getContext().putAll(autoPassContext);

        // 写入humanMode对应的默认输出
        // ★★★ KB对齐修复(2026-09-06): 同步写入 producedOutputs 声明的动作键（userAction/approvalAction），
        //   路由条件(如 human-interaction 的 userAction=='confirmed'/approvalAction=='approved')以此为准；
        //   否则条件不匹配落入 priority=1999 默认兜底路由直达 END，跳过后续人工节点。
        switch (humanMode) {
            case APPROVAL:
                instance.getContext().put("approvalResult", "APPROVED");
                instance.getContext().put("approvalAction", "approved");
                instance.getContext().put("approvedForDeploy", true);
                instance.getContext().put("approved", true);
                break;
            case CONFIRM:
                instance.getContext().put("confirmed", true);
                instance.getContext().put("userAction", "confirmed");
                instance.getContext().put("confirmResult", "confirmed");
                instance.getContext().put("confirmedIntent", instance.getContext().get("intent"));
                // ★★★ 修复(2026-08-15): 若定义了actions(分支选项)，按primary动作写入user_confirm，
                //     保证后续Transition条件(如 hc_field_confirm 的 user_confirm=='confirmed')命中，
                //     避免 autoPass 后因条件不匹配触发 no_route_matched。
                Object actionsObj = actDef.getConfig() != null ? actDef.getConfig().get("actions") : null;
                if (actionsObj instanceof List && !((List<?>) actionsObj).isEmpty()) {
                    Object primaryId = null;
                    for (Object a : (List<?>) actionsObj) {
                        if (a instanceof Map) {
                            Map<?, ?> am = (Map<?, ?>) a;
                            if (Boolean.TRUE.equals(am.get("primary"))) {
                                primaryId = am.get("id");
                                break;
                            }
                        }
                    }
                    if (primaryId == null && ((List<?>) actionsObj).get(0) instanceof Map) {
                        primaryId = ((Map<?, ?>) ((List<?>) actionsObj).get(0)).get("id");
                    }
                    if (primaryId != null) {
                        instance.getContext().put("user_confirm", primaryId.toString());
                    }
                }
                break;
            case FORM:
                // FORM模式autoPass: 使用表单默认值
                instance.getContext().put("formSupplementData", new HashMap<>());
                instance.getContext().put("projectName", "default_project");
                instance.getContext().put("buildLevel", "module");
                break;
            case DELEGATE:
                instance.getContext().put("delegateResult", "AUTO_DELEGATED");
                instance.getContext().put("delegateTarget", "auto");
                break;
            default:
                instance.getContext().put("confirmed", true);
        }

        // 标记活动完成（不PAUSED）
        actInstance.setStatus(ActivityStatus.COMPLETED);
        instance.getContext().remove("_waitingForResume");
        instance.getContext().remove("_pausedByHuman");
        instance.getContext().remove("_pausedHumanActivityId");

        // 发射HUMAN_AUTO_PASSED事件（供SSE推送，告知前端此节点已自动通过）
        engineCallback.emitHumanAutoPassedEvent(instance, actInstance, actDef, humanMode);

        log.info("[ActivityDispatcher] HUMAN autoPass completed: activity={}, humanMode={}, reason={}",
            actDef.getActivityId(), humanMode, reason);

        // 延迟后路由到下一活动（给前端展示窗口）— 使用 ScheduledExecutor 替代 Thread.sleep
        if (delayMs > 0) {
            try {
                long actualDelay = Math.min(delayMs, humanAutoPassMaxDelayMs);
                net.ooder.scene.config.SceneScheduledExecutorManager mgr =
                    net.ooder.scene.config.SceneScheduledExecutorManagerHolder.getInstance();
                if (mgr != null) {
                    mgr.sleep(actualDelay);
                } else {
                    Thread.sleep(actualDelay);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return true;
    }

    /**
     * ★★★ 修复(2026-08-15): requiredInputs 满足性检查。
     * <p>requiredInputs 中任一 key 在 context 中缺失、为 null、空字符串、空集合或空Map
     * 均视为"不满足" → 该 HUMAN 节点无需人工确认，自动放行走默认分支。</p>
     */
    private boolean meetsRequiredInputs(ProcessInstance instance, ActivityDefinition actDef) {
        List<String> required = actDef.getRequiredInputs();
        if (required == null || required.isEmpty()) return true;
        Map<String, Object> ctx = instance.getContext();
        if (ctx == null) return false;
        for (String key : required) {
            Object val = ctx.get(key);
            if (val == null) return false;
            if (val instanceof String && ((String) val).trim().isEmpty()) return false;
            if (val instanceof java.util.Collection && ((java.util.Collection<?>) val).isEmpty()) return false;
            if (val instanceof Map && ((Map<?, ?>) val).isEmpty()) return false;
        }
        return true;
    }

    // ===== SUBPROCESS 节点执行 =====

    /**
     * ★ SUBPROCESS节点执行 — 启动子流程，等待子流程完成后routeToNext
     * 子流程通过SwitchSceneFlowTool启动，完成后回调resumeActivity
     *
     * <p>★★★ Loop修复(2026-07-21):</p>
     * <p><b>根因:</b> 之前使用 {@code actDef.getSkillId()} 作为子流程定义ID，
     * 但 architect-pipeline 中 sf_understand 活动的 skillId="sf_understand"，
     * 而真正的子流程定义ID在 {@code config.subFlowDefId="understand-subflow"}。
     * 导致 {@code definitions.containsKey("sf_understand")} 返回 false，
     * 走入 VFS 降级路径直接 PAUSED，子流程实际未执行。</p>
     *
     * <p><b>修复:</b> 优先从 {@code config.subFlowDefId} 读取子流程定义ID，
     * 缺失时回退到 {@code skillId}。同时修复子流程 join() 返回后未检查状态的BUG
     * （之前无论子流程是 COMPLETED 还是 PAUSED 都标记父活动为 COMPLETED）。</p>
     */
    private void executeSubProcessActivity(ProcessInstance instance, ActivityInstance actInstance,
                                            ActivityDefinition actDef) {
        // ★ v4: SUBPROCESS 承载场景组(activitysSet) — 委托 SceneGroupExecutionEngine 自驱动
        // 原 TASK(taskMode=SCENE_GROUP) 路径已移除，场景执行统一由此入口承载。
        if (actDef.isActivitysSet()) {
            executeActivitysSetSceneGroup(instance, actInstance, actDef);
            return;
        }

        // ★★★ Loop修复: 优先使用 config.subFlowDefId（真正的子流程定义ID）
        String subProcessDefId = null;
        Map<String, Object> actConfig = actDef.getConfig();
        if (actConfig != null) {
            Object subFlowDefIdObj = actConfig.get("subFlowDefId");
            if (subFlowDefIdObj != null && !subFlowDefIdObj.toString().isEmpty()) {
                subProcessDefId = subFlowDefIdObj.toString();
            }
        }
        // 回退到 skillId
        if (subProcessDefId == null || subProcessDefId.isEmpty()) {
            subProcessDefId = actDef.getSkillId();
            log.info("[ActivityDispatcher] SUBPROCESS config.subFlowDefId missing, fallback to skillId: activity={}, skillId={}",
                actDef.getActivityId(), subProcessDefId);
        }

        if (subProcessDefId != null && engineCallback.getDefinition(subProcessDefId) != null) {
            // 本地有子流程定义，启动子流程
            // ★★★ B3修复(2026-09-13): 子上下文由"浅拷贝"改为"容器深拷贝"。
            // 根因: new HashMap<>(parentContext) 仅复制顶层键，嵌套 Map/List 仍与父流程共享同一实例；
            //      子流程技能若对嵌套结构就地 put/add（而非替换顶层键），父流程原有嵌套结构被静默污染
            //      （审计 B3 残余风险："浅拷贝共享引用"）。
            // 修复: 逐层复刻容器（Map/List/Set/数组），非容器对象（运行时句柄/不可变值）保持引用，
            //      既保证任意深度的隔离，又不破坏 _llmDelegate 一类句柄的身份语义。
            Map<String, Object> parentContext = instance.getContext();
            Map<String, Object> subContext = parentContext != null
                    ? ContextCopyUtil.deepCopy(parentContext)
                    : new HashMap<>();
            subContext.put("_parentProcessInstId", instance.getInstanceId());
            subContext.put("_parentActivityId", actDef.getActivityId());
            // ★★★ D2修复 (2026-07-28): 传播NlpResolutionContext VFS路径到子流程
            // 根因: accumulatedData中的fieldEnglishNames等在子流程启动时不在顶级context key中
            // 导致子流程内NlpSkillContextHelper.toPipelineResult()读取为null
            // 修复: 子流程通过VFS路径引用原始解析数据，不依赖Map顶级key传播
            if (!subContext.containsKey("_resolutionContextVfsPath")) {
                Object vfsPath = instance.getContext().get("_resolutionContextVfsPath");
                if (vfsPath != null) {
                    subContext.put("_resolutionContextVfsPath", vfsPath);
                    log.info("[ActivityDispatcher] D2修复: 传播_resolutionContextVfsPath={}", vfsPath);
                }
            }
            // ★★★ 修复(2026-07-25): 透传父活动 displayName, 供 SseEventPushListener.onProcessStarted
            //   作为子流程 flowName 推送给前端(避免时间线标题显示技术ID "understand-subflow")
            subContext.put("_parentActivityDisplayName", actDef.getDisplayName());

            try {
                // ★ P0 修复(2026-07-26): startExecution 已加入 SkillFlowEngineInternalApi, 无需强转
                // 原代码: ((FlowExecutionEngine) engineCallback).startExecution(...) 导致 ClassCastException
                // 原因: Spring JDK 代理仅实现 SkillFlowEngineInternalApi, 不实现 FlowExecutionEngine
                String subInstId = engineCallback.startExecution(subProcessDefId, subContext).join();
                instance.getContext().put("_subProcessInstId", subInstId);
                instance.getContext().put("_subProcessDefId", subProcessDefId);

                // ★ Phase 4: 子流程启动后写入VFS属性索引（predecessor-ref + 子流程路径）
                try {
                    if (vfsAttributeIndex != null) {
                        vfsAttributeIndex.saveAttribute(instance.getInstanceId(),
                            net.ooder.scene.flow.persistence.VfsAttributeIndex.ATTR_VFS_PREDECESSOR_REF,
                            VfsPathDef.PREDECESSOR_REF.vfsPath(instance.getInstanceId()));
                        // 写入子流程实例ID到父流程索引
                        vfsAttributeIndex.saveAttribute(instance.getInstanceId(),
                            "vfsSubProcessInstId_" + subInstId, subProcessDefId);
                    }
                } catch (Exception vfsEx) {
                    log.debug("[ActivityDispatcher] VFS属性索引写入失败(非致命): {}", vfsEx.getMessage());
                }

                // ★★★ Loop修复: 检查子流程实际状态（之前未检查，PAUSED 也被标记为 COMPLETED）
                ProcessInstance subInst = engineCallback.getProcessInstance(subInstId);
                // ★ 2026-11-10（子流程终态竞态）：子流程"暂停门超时归档"后，父线程读回的子实例可能仍是 PAUSED
                //   （实测 understand-subflow 19:32 归档，父流程 19:32:43 仍读到 PAUSED ⇒ 父永久暂停，
                //   需人工/重启才恢复）。以 VFS 归档目录为**终态铁证**：存在即按归档收口。
                boolean subArchived = subInst != null && (subInst.getStatus() == ProcessStatus.ARCHIVED
                        || (subInst.getStatus() == ProcessStatus.PAUSED && isSubProcessArchivedOnVfs(subInstId)));
                if (subInst != null && subInst.getStatus() == ProcessStatus.PAUSED && !subArchived) {
                    // 子流程包含LLM/HUMAN节点已暂停 — 父活动也暂停等待
                    actInstance.setStatus(ActivityStatus.PAUSED);
                    instance.setStatus(ProcessStatus.PAUSED);
                    instance.getContext().put("_waitingForResume", true);
                    instance.getContext().put("_currentActivityType", "SUBPROCESS");
                    instance.getContext().put("_childProcessInstId", subInstId);
                    log.info("[ActivityDispatcher] ★ SUBPROCESS paused (child PAUSED): activity={}, subInst={}, subStatus={}",
                        actDef.getActivityId(), subInstId, subInst.getStatus());
                } else if (subInst != null && (subInst.getStatus() == ProcessStatus.COMPLETED || subArchived)) {
                    // ★★★ A-2 修复 (2026-07-23): SUBPROCESS 完成前检测分裂，存在则设 SUSPENDED 等待汇聚
                    boolean splitDetected = hasSplit(instance, actDef.getActivityId());
                    if (splitDetected) {
                        actInstance.setStatus(ActivityStatus.SUSPENDED);
                        instance.getContext().put("_splitPending_" + actDef.getActivityId(), true);
                        log.info("[ActivityDispatcher] ★ SUBPROCESS SUSPENDED (split detected): activity={}, waiting for merge",
                            actDef.getActivityId());
                    } else {
                        actInstance.setStatus(ActivityStatus.COMPLETED);
                    }
                    // 合并子流程上下文到父流程（无论 SUSPENDED 还是 COMPLETED 都合并）
                    Map<String, Object> subCtx = subInst.getContext();
                    if (subCtx != null) {
                        for (Map.Entry<String, Object> e : subCtx.entrySet()) {
                            if (!e.getKey().startsWith("_")) {
                                Object existingVal = instance.getContext().get(e.getKey());
                                // ★★★ D2修复 (2026-07-28): 允许覆盖null值
                                // 原逻辑: !instance.getContext().containsKey(e.getKey()) — 不覆盖已有key
                                // 问题: 如果父流程中key存在但值为null，子流程的有效值无法覆盖
                                // 修复: 父流程无该key 或 该key值为null且子流程有有效值时，允许覆盖
                                if (!instance.getContext().containsKey(e.getKey())
                                    || (existingVal == null && e.getValue() != null)) {
                                    // ★★★ B3修复(2026-09-13): 回写值复刻容器，避免父流程直接挂上子流程的可变结构
                                    instance.getContext().put(e.getKey(), ContextCopyUtil.deepCopyValue(e.getValue()));
                                }
                            }
                        }
                    }
                    // ★★★ Loop修复(2026-07-21): 合并子流程所有活动HISTORY到父活动HISTORY
                    // 根因: 子流程的toolCalls/artifacts/llmCalls写入子流程实例HISTORY层,
                    // 父流程 SUBPROCESS 活动的 HISTORY 只有简单摘要。
                    // 导致前端 flow_step(completed) 推送的 toolCalls/artifacts 为空,
                    // flow_complete 的 stageResults 也缺失子流程细节。
                    // 修复: 聚合子流程所有活动的 SkillExecutionSummary, 合并到父活动 HISTORY 层。
                    ProcessDefinition childDef = engineCallback.getDefinition(subInst.getDefinitionId());
                    historyMergeService.mergeChildProcessHistoryToParent(instance, actInstance, actDef, subInstId, subInst, childDef);
                    if (splitDetected) {
                        log.info("[ActivityDispatcher] ★ SUBPROCESS SUSPENDED history merged: activity={}, subInst={}",
                            actDef.getActivityId(), subInstId);
                    } else {
                        log.info("[ActivityDispatcher] ★ SUBPROCESS completed (child status={}, archivedOnVfs={}): activity={}, subInst={}",
                            subInst.getStatus(), subArchived, actDef.getActivityId(), subInstId);
                    }
                } else {
                    // 其他状态（FAILED/CANCELLED/ARCHIVED 等）
                    if (subInst != null && subInst.getStatus() == ProcessStatus.FAILED) {
                        // ★★★ B1修复(2026-09-13): 子流程失败必须传播到父流程 —— 失败不得静默。
                        // 原逻辑将 FAILED/CANCELLED/ARCHIVED 一视同仁标记父活动 COMPLETED，
                        // 导致子流程失败时父流程仍沿正常路由推进至 END 归档（审计 G5/B1 "失败静默"）。
                        // 修复: 子流程 FAILED → 父 SUB_PROCESS 活动与父流程同时置 FAILED，
                        //       executeProcess 分支循环检测到 FAILED 即停止，不再路由推进。
                        String childErr = subInst.getLastError();
                        String errMsg = "子流程[" + subProcessDefId + "]执行失败: "
                                + (childErr != null && !childErr.isEmpty() ? childErr : subInst.getStatus());
                        actInstance.setStatus(ActivityStatus.FAILED);
                        actInstance.setError(errMsg);
                        instance.setStatus(ProcessStatus.FAILED);
                        instance.setLastError(errMsg);
                        instance.getContext().put("_subProcessFailed", Boolean.TRUE);
                        instance.getContext().put("_subProcessError", errMsg);
                        try {
                            ProcessDefinition parentDef = engineCallback.getDefinition(instance.getDefinitionId());
                            eventPublisher.fireActivityFailed(instance, actInstance, actDef, parentDef, errMsg);
                        } catch (Exception evEx) {
                            log.warn("[ActivityDispatcher] SUBPROCESS failed event publish error: {}", evEx.getMessage());
                        }
                        log.error("[ActivityDispatcher] ★ SUBPROCESS FAILED propagated: activity={}, subInst={}, subStatus={}, err={}",
                                actDef.getActivityId(), subInstId, subInst.getStatus(), errMsg);
                    } else {
                        // 子流程正常终止（ARCHIVED=到达END）或 CANCELLED — 标记完成，让路由推进
                        actInstance.setStatus(ActivityStatus.COMPLETED);
                        // ★★★ B2修复(2026-09-13): ARCHIVED 终态的子流程同样须回写上下文键（子→父回写）。
                        // 原逻辑上下文合并(putAll 非 _ 键)仅存在于 child COMPLETED 分支；而本引擎子流程
                        // 正常到达 END 后终态为 ARCHIVED → 子流程产出的上下文键（如 childProbeValue）
                        // 从未回写父流程，父流程后续活动读不到子流程新值（B2 审计项"陈旧优先"）。
                        // 修复: 与 COMPLETED 分支同口径合并（父无该键或父值为 null 且子值有效时覆盖）。
                        if (subInst != null && subInst.getContext() != null
                                && subInst.getStatus() == ProcessStatus.ARCHIVED) {
                            for (Map.Entry<String, Object> e : subInst.getContext().entrySet()) {
                                if (!e.getKey().startsWith("_")) {
                                    Object existingVal = instance.getContext().get(e.getKey());
                                    if (!instance.getContext().containsKey(e.getKey())
                                            || (existingVal == null && e.getValue() != null)) {
                                        // ★★★ B3修复(2026-09-13): ARCHIVED 回写同样复刻容器（与 COMPLETED 同口径）
                                        instance.getContext().put(e.getKey(), ContextCopyUtil.deepCopyValue(e.getValue()));
                                    }
                                }
                            }
                        }
                        // ★★★ Loop修复#22(2026-07-21): ARCHIVED 状态也需要合并子流程 HISTORY 到父活动
                        // 根因: 子流程正常执行完成后会被归档(ARCHIVED)，但原代码只在 COMPLETED 状态调用
                        // mergeChildProcessHistoryToParent，ARCHIVED 状态走"其他状态"分支跳过合并。
                        // 导致父流程 SUBPROCESS 活动的 HISTORY 层只有 writeExecutionSummary 写入的空数据
                        // (WORKING._fcLoopHistory.size=0)，子流程的 toolCalls/artifacts/llmCalls 全部丢失。
                        // 用户看到的现象: "工具调用: 0次 | 知识库调用: 0次"(子流程实际有 6 次 toolCall)
                        // 修复: ARCHIVED 状态也调用 mergeChildProcessHistoryToParent，确保子流程数据合并。
                        if (subInst != null && (subInst.getStatus() == ProcessStatus.ARCHIVED
                                || subInst.getStatus() == ProcessStatus.COMPLETED)) {
                            try {
                                ProcessDefinition archivedChildDef = engineCallback.getDefinition(subInst.getDefinitionId());
                                historyMergeService.mergeChildProcessHistoryToParent(instance, actInstance, actDef, subInstId, subInst, archivedChildDef);
                                log.info("[ActivityDispatcher] ★ SUBPROCESS merged (child ARCHIVED): activity={}, subInst={}",
                                        actDef.getActivityId(), subInstId);
                            } catch (Exception mergeEx) {
                                log.warn("[ActivityDispatcher] SUBPROCESS merge failed for ARCHIVED child: activity={}, error={}",
                                        actDef.getActivityId(), mergeEx.getMessage());
                            }
                        }
                        log.info("[ActivityDispatcher] ★ SUBPROCESS completed (child status={}): activity={}, subInst={}",
                                subInst != null ? subInst.getStatus() : "NULL", actDef.getActivityId(), subInstId);
                    }
                }
            } catch (Exception e) {
                // 子流程执行抛出异常 — 原逻辑一律 PAUSED 等待恢复；
                // ★ B1修复(2026-09-13): 若为「子流程执行失败」(startExecution 对 FAILED 终态抛 RuntimeException)，
                //   父流程应传播为 FAILED（失败不得静默、不得停留"待恢复"的 PAUSED 造成歧义）。
                ProcessInstance failedChild = null;
                String childInstId = null;
                try {
                    // ★ join() 抛异常时 _subProcessInstId 尚未写入（write 在 join 之后）→ 先取上下文，再从异常消息兜底解析
                    Object subIdRef = instance.getContext().get("_subProcessInstId");
                    if (subIdRef != null) {
                        childInstId = subIdRef.toString();
                    }
                    if (childInstId == null && e.getMessage() != null) {
                        // startExecution 失败异常格式: "流程执行失败: {instanceId} — {error}"
                        java.util.regex.Matcher m = java.util.regex.Pattern
                                .compile("流程执行失败:\\s*([0-9a-fA-F-]{36})").matcher(e.getMessage());
                        if (m.find()) {
                            childInstId = m.group(1);
                        }
                    }
                    if (childInstId != null) {
                        failedChild = engineCallback.getProcessInstance(childInstId);
                    }
                } catch (Exception lookupEx) {
                    log.debug("[ActivityDispatcher] SUBPROCESS failed-child lookup error: {}", lookupEx.getMessage());
                }
                if (failedChild != null && failedChild.getStatus() == ProcessStatus.FAILED) {
                    String childErr = failedChild.getLastError();
                    String errMsg = "子流程[" + subProcessDefId + "]执行失败: "
                            + (childErr != null && !childErr.isEmpty() ? childErr : e.getMessage());
                    actInstance.setStatus(ActivityStatus.FAILED);
                    actInstance.setError(errMsg);
                    instance.setStatus(ProcessStatus.FAILED);
                    instance.setLastError(errMsg);
                    instance.getContext().put("_subProcessFailed", Boolean.TRUE);
                    instance.getContext().put("_subProcessError", errMsg);
                    try {
                        ProcessDefinition parentDef = engineCallback.getDefinition(instance.getDefinitionId());
                        eventPublisher.fireActivityFailed(instance, actInstance, actDef, parentDef, errMsg);
                    } catch (Exception evEx) {
                        log.warn("[ActivityDispatcher] SUBPROCESS failed event publish error: {}", evEx.getMessage());
                    }
                    log.error("[ActivityDispatcher] ★ SUBPROCESS FAILED propagated (exception path): activity={}, subInst={}, err={}",
                            actDef.getActivityId(), childInstId, errMsg);
                } else {
                    // 其他异常 — 保持暂停等待恢复
                    actInstance.setStatus(ActivityStatus.PAUSED);
                    instance.setStatus(ProcessStatus.PAUSED);
                    instance.getContext().put("_waitingForResume", true);
                    instance.getContext().put("_currentActivityType", "SUBPROCESS");
                    log.warn("[ActivityDispatcher] SUBPROCESS paused (child exception): activity={}, error={}",
                        actDef.getActivityId(), e.getMessage());
                }
            }
        } else {
            // 子流程定义不在本地，使用VFS降级路径
            log.info("[ActivityDispatcher] SUBPROCESS definition not local, using VFS fallback: activity={}, subProcessDefId={}",
                actDef.getActivityId(), subProcessDefId);
            actInstance.setStatus(ActivityStatus.PAUSED);
            instance.setStatus(ProcessStatus.PAUSED);
            instance.getContext().put("_currentActivityType", "SUBPROCESS");
            instance.getContext().put("_waitingForResume", true);
            writeActivityPauseContext(instance, actDef, "SUBPROCESS");
        }
    }

    // ===== CALL_ACTIVITY 节点执行 =====

    /**
     * ★ CALL_ACTIVITY节点执行 — 调用外部已发布流程
     *
     * <p>CALL_ACTIVITY vs SUBPROCESS 关键区别：</p>
     * <ul>
     *   <li>CALL_ACTIVITY: 调用外部已发布流程，同类型可跳转</li>
     *   <li>SUBPROCESS: 嵌入式子流程，父流程可调度内部节点</li>
     * </ul>
     *
     * <p>当前实现: 复用SUBPROCESS的执行逻辑，区别在于流程定义查找策略。</p>
     */
    private void executeCallActivityActivity(ProcessInstance instance, ActivityInstance actInstance,
                                              ActivityDefinition actDef) {
        // CALL_ACTIVITY 当前复用 SUBPROCESS 逻辑，后续可按需分化
        log.info("[ActivityDispatcher] CALL_ACTIVITY activity, delegating to SUBPROCESS logic: activity={}",
            actDef.getActivityId());
        executeSubProcessActivity(instance, actInstance, actDef);
    }

    // ===== AGENT_EVENT 节点执行 =====

    /**
     * ★ AGENT_EVENT节点执行 — 暂停流程，等待外部事件(A2A/harness校验等)触发
     *
     * <p>执行策略：</p>
     * <ol>
     *   <li>将事件等待信息写入流程上下文</li>
     *   <li>写入eventMergeMode — 事件满足条件后如何回归主流程</li>
     *   <li>暂停流程（PAUSED），等待外部事件触发resumeActivity</li>
     *   <li>外部事件触发后调用resumeActivity恢复流程</li>
     * </ol>
     *
     * <p>eventMergeMode 逻辑（事件满足后如何回归主流程）：</p>
     * <ul>
     *   <li>JOIN_BACK: 回到分裂节点（当前活动完成→路由回到触发分裂的活动）</li>
     *   <li>MERGE_JOIN: 到指定AND_JOIN汇聚点</li>
     *   <li>AUTO_ADVANCE: 直接推进到下一活动（默认）</li>
     * </ul>
     */
    /**
     * ★ S2/G4(2026-10-11)：上下文键契约**影子比对**（只观测，绝不改写入行为）。
     * 比对本次派发写入的保留键是否落在 {@link ContextKeyContract} 白名单内，登记漂移并打日志。
     */
    private void shadowContextKeys(Map<String, Object> written, String activityId) {
        if (!contextKeyContractShadow || written == null || written.isEmpty()) {
            return;
        }
        try {
            ContextKeyContract.ShadowReport report =
                    ContextKeyContract.shadowCompare(Collections.emptyMap(), written);
            if (report.hasViolations()) {
                log.warn("[ActivityDispatcher] 上下文键契约漂移(仅观测,不影响执行): activity={}, {}",
                        activityId, report.summary());
            } else {
                log.debug("[ActivityDispatcher] 上下文键契约影子比对: activity={}, {}", activityId, report.summary());
            }
        } catch (Exception e) {
            log.debug("[ActivityDispatcher] 上下文键影子比对异常(忽略): {}", e.getMessage());
        }
    }

    private void executeAgentEventActivity(ProcessInstance instance, ActivityInstance actInstance,
                                            ActivityDefinition actDef) {
        ActivityDefinition.EventMergeMode eventMergeMode = actDef.getEventMergeMode();
        if (eventMergeMode == null) eventMergeMode = ActivityDefinition.EventMergeMode.AUTO_ADVANCE;

        // ★ S2/G3(2026-10-11): 生效语义模式 —— 活动声明优先，否则取全局缺省（可一键回退 PARALLEL_HOOK）。
        ActivityDefinition.EventMode effectiveEventMode =
                ActivityDefinition.EventMode.resolve(actDef.getEventMode(), agentEventDefaultMode);
        boolean syncPause = effectiveEventMode == ActivityDefinition.EventMode.SYNC_PAUSE;

        // 从活动配置获取事件类型（A2A/harness/其他）
        Map<String, Object> activityConfig = actDef.getConfig();
        String eventType = activityConfig != null ? (String) activityConfig.getOrDefault("eventType", "any") : "any";

        // ★★★ 自活钩子设计: AGENT_EVENT初始为埋点标记，不阻断主流程推进。
        // 当事件触发(自活)后，产生与主流程平级的一级图层activityInstId。
        //
        // 设计原则(对齐workflow-concept-alignment.md A-03):
        //   1. 普通情况下event埋点时只是标记 — 主流程继续推进
        //   2. 一旦触发己活，形成独立的流程(分裂)分支(全新的activityInstId)
        //   3. 新分支直接升级为一级图层，与原有主流程平级
        //   4. 后续内容(工具调用/产出物)安全渲染到该activityInstId下

        // ★ Step 1: AgentEventBridge集成 — 注册事件订阅(自活钩子)
        if (agentEventBridge != null && activityConfig != null && !activityConfig.isEmpty()) {
            AgentEventConfig eventConfig = AgentEventConfig.fromConfig(activityConfig);
            if (eventConfig.getEventType() != null && !eventConfig.getEventType().isEmpty()) {
                agentEventBridge.registerSubscription(instance.getInstanceId(), actDef.getActivityId(), eventConfig);
                log.info("[ActivityDispatcher] AGENT_EVENT自活钩子已注册(埋点): activity={}, eventType={}, audience={}, mergeMode={}",
                    actDef.getActivityId(), eventConfig.getEventType(), eventConfig.getAudienceType(), eventMergeMode);

                // ★★★ Phase C-1: 注入hookLifecycle生命周期时间戳 — 供SSE推送到前端渲染hookTimeline
                // 钩子生命周期: onRegistered → onMatched → onEvent → onComplete (异常分支: onTimeout/onError)
                Map<String, Long> hookLifecycle = new LinkedHashMap<>();
                hookLifecycle.put("onRegistered", System.currentTimeMillis());
                instance.getContext().put("_hookLifecycle_" + actDef.getActivityId(), hookLifecycle);
                log.debug("[ActivityDispatcher] hookLifecycle已注入(阶段=onRegistered): activity={}",
                    actDef.getActivityId());
            }
            // ★ 2026-09-11 接线(泛活动属性消费闭环): 注册 GRID 集合属性声明的附加事件订阅。
            //   config.eventSubscribers[{eventType,subscriber,callback,filter}] 此前仅注入
            //   _eventSubscribers 上下文，无任何消费方（死信）。
            registerDeclaredSubscribers(instance, actDef, activityConfig);
        }

        // ★ Step 2: 状态与模式标记 ——
        //   PARALLEL_HOOK: EVENT_WAITING(非 PAUSED)，主流程不因此暂停；
        //   SYNC_PAUSE(默认): PAUSED(等待型)，与 HUMAN 同族，等事件/HUMAN 到达后由 LLM 决定路由。
        if (syncPause) {
            actInstance.setStatus(ActivityStatus.PAUSED);
        } else {
            actInstance.setStatus(ActivityStatus.EVENT_WAITING);
        }
        instance.setCurrentActivityId(actDef.getActivityId());

        // 保存事件上下文信息(供SSE推送 + 事件触发时使用)
        Map<String, Object> eventContext = new HashMap<>();
        eventContext.put("_currentActivityType", "AGENT_EVENT");
        eventContext.put("_currentActivityId", actDef.getActivityId());
        eventContext.put("_activityDisplayName", actDef.getDisplayName());
        eventContext.put("_activityDescription", ActivityDefinition.buildRichActivityDescription(actDef));
        eventContext.put("_eventMergeMode", eventMergeMode.getCode());
        eventContext.put("_expectedEventType", eventType);
        eventContext.put("_eventMode", effectiveEventMode.getCode());
        if (syncPause) {
            eventContext.put("_eventPauseMode", true);      // ★ 暂停等待：不设 _eventSelfLive ⇒ 路由走 EVENT_WAIT
            eventContext.put("_waitingForExternalEvent", true);
        } else {
            eventContext.put("_eventSelfLive", true);       // ★ 自活钩子(兼容现状)：主流程继续推进
        }
        instance.getContext().putAll(eventContext);

        writeActivityPauseContext(instance, actDef, "AGENT_EVENT");

        // ★ Step 3: 在ProcessInstance中预注册事件分支关系
        // 事件触发后，AgentEventBridge会调用activateEventBranch创建完整的一级图层
        String pendingEventInstId = "ev-" + actDef.getActivityId() + "-" + System.currentTimeMillis();
        instance.registerEventBranch(
            instance.getCurrentActivityId() + ":" + actInstance.getInstanceId(),
            "pending",  // 事件Token尚未创建，触发时由activateEventBranch填充
            actDef.getActivityId(),
            pendingEventInstId  // 预分配的activityInstId，触发时激活
        );
        instance.getContext().put("_pendingEventInstId_" + actDef.getActivityId(), pendingEventInstId);

        log.info("[ActivityDispatcher] AGENT_EVENT处理完成: activity={}, eventType={}, mergeMode={}, eventMode={}, syncPause={}, pendingInstId={}",
            actDef.getActivityId(), eventType, eventMergeMode, effectiveEventMode.getCode(), syncPause, pendingEventInstId);
    }

    /**
     * ★ 2026-09-11 接线(泛活动属性消费闭环): 注册 {@code config.eventSubscribers} 声明的附加事件订阅。
     *
     * <p>集合项结构：{@code {eventType, subscriber, callback, filter}}（见 ActivityExtensionConfig）。
     * 每项转成一条独立订阅，Key 以 {@code #<eventType>-<idx>} 区分（同活动多订阅）；
     * 未配置/空集合时静默跳过（零副作用）。</p>
     *
     * <p>字段映射：{@code filter → matchCondition}；{@code callback} 命中
     * RESUME/SKIP/RETRY_WAIT/FAIL 时映射为 {@code onEvent} 钩子动作；{@code subscriber} 按前缀
     * 决定受众（{@code agent:<id>}→AGENT / {@code capability:<id>}→CAPABILITY /
     * {@code group:<id>}→SCENE_GROUP / 其余→SAME_PROCESS 默认）。</p>
     */
    @SuppressWarnings("unchecked")
    private void registerDeclaredSubscribers(ProcessInstance instance, ActivityDefinition actDef,
                                             Map<String, Object> activityConfig) {
        Object raw = activityConfig.get("eventSubscribers");
        if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) {
            return;
        }
        int idx = 0;
        for (Object o : (List<?>) raw) {
            idx++;
            if (!(o instanceof Map)) continue;
            Map<String, Object> item = (Map<String, Object>) o;
            String eventType = asTrimmed(item.get("eventType"));
            if (eventType == null) continue;

            AgentEventConfig cfg = new AgentEventConfig();
            cfg.setEventType(eventType);
            String filter = asTrimmed(item.get("filter"));
            if (filter != null) cfg.setMatchCondition(filter);
            String callback = asTrimmed(item.get("callback"));
            if (callback != null) {
                try {
                    cfg.setOnEvent(AgentEventConfig.HookAction.valueOf(callback.toUpperCase()));
                } catch (Exception ignored) {
                    log.debug("[ActivityDispatcher] eventSubscribers.callback 非钩子动作,忽略: {}", callback);
                }
            }
            applySubscriberAudience(cfg, asTrimmed(item.get("subscriber")));

            try {
                agentEventBridge.registerSubscription(instance.getInstanceId(), actDef.getActivityId(),
                    eventType + "-" + idx, cfg);
                log.info("[ActivityDispatcher] 声明式事件订阅已注册: activity={}, eventType={}, subscriber={}, filter={}",
                    actDef.getActivityId(), eventType, item.get("subscriber"), filter);
            } catch (Exception e) {
                log.warn("[ActivityDispatcher] 声明式事件订阅注册失败(非致命): activity={}, eventType={}, err={}",
                    actDef.getActivityId(), eventType, e.getMessage());
            }
        }
    }

    /** subscriber 前缀 → 受众类型（无法识别时保持默认 SAME_PROCESS） */
    private void applySubscriberAudience(AgentEventConfig cfg, String subscriber) {
        if (subscriber == null) return;
        int i = subscriber.indexOf(':');
        String kind = i > 0 ? subscriber.substring(0, i) : "";
        String id = i > 0 ? subscriber.substring(i + 1).trim() : subscriber;
        if (id.isEmpty()) return;
        if ("agent".equalsIgnoreCase(kind)) {
            cfg.setAudienceType(AgentEventConfig.AudienceType.AGENT);
            cfg.setAgentId(id);
        } else if ("capability".equalsIgnoreCase(kind)) {
            cfg.setAudienceType(AgentEventConfig.AudienceType.CAPABILITY);
            cfg.setCapabilityId(id);
        } else if ("group".equalsIgnoreCase(kind) || "scenegroup".equalsIgnoreCase(kind)) {
            cfg.setAudienceType(AgentEventConfig.AudienceType.SCENE_GROUP);
            cfg.setSceneGroupId(id);
        }
    }

    private static String asTrimmed(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return (!s.isEmpty() && !"null".equalsIgnoreCase(s)) ? s : null;
    }

    // ===== 辅助方法（从 SkillFlowEngine 完整复制）=====

    /**
     * 将暂停的活动信息写入VFS，供ChatScene读取
     */
    private void writeActivityPauseContext(ProcessInstance instance, ActivityDefinition actDef, String activityType) {
        try {
            String instId = instance.getInstanceId();
            Map<String, Object> pauseInfo = new LinkedHashMap<>();
            pauseInfo.put("activityId", actDef.getActivityId());
            pauseInfo.put("activityType", activityType);
            pauseInfo.put("displayName", actDef.getDisplayName());
            pauseInfo.put("description", actDef.getDescription());
            pauseInfo.put("skillId", actDef.getSkillId());
            pauseInfo.put("llmPluginRef", actDef.getLlmPluginRef());
            pauseInfo.put("capabilityRefs", actDef.getCapabilityRefs());
            pauseInfo.put("humanConfirmRequired", actDef.isHumanConfirmRequired());
            pauseInfo.put("config", actDef.getConfig());
            pauseInfo.put("requiredInputs", actDef.getRequiredInputs());
            pauseInfo.put("producedOutputs", actDef.getProducedOutputs());

            // ★ 通过VfsFolder写入当前活动上下文
            VfsFolder knowledgeFolder = instance.getKnowledgeFolder();
            String json = com.alibaba.fastjson2.JSON.toJSONString(pauseInfo);
            vfsManager.writeFileString(knowledgeFolder, "flow/current-activity.json", json);

            log.info("[ActivityDispatcher] Activity pause context written to VFS: inst={}, activity={}", instId, actDef.getActivityId());
        } catch (Exception e) {
            log.warn("[ActivityDispatcher] Failed to write activity pause context: {}", e.getMessage());
        }
    }

    /**
     * ★ 2026-11-10（子流程终态竞态）：子流程是否已归档到 VFS。
     *
     * <p>引擎内存里的子实例可能因"跨引擎视图/异步归档"仍是 PAUSED，而 VFS 的
     * {@code process-inst/<childId>/archive} 目录已经存在 ⇒ 归档是终态铁证，直接据此收口，
     * 避免父流程 SUBPROCESS 永久暂停。</p>
     */
    private boolean isSubProcessArchivedOnVfs(String subInstId) {
        if (subInstId == null || subInstId.isEmpty() || vfsManager == null) {
            return false;
        }
        try {
            VfsFolder archiveFolder = VfsFolder.archive(subInstId);
            // 归档落盘物：process-inst/<id>/archive/context.json（见 UnifiedVFSManager.archiveProcess）
            return archiveFolder != null && vfsManager.exists(archiveFolder, "context.json");
        } catch (Exception e) {
            log.debug("[ActivityDispatcher] 子流程归档目录探测失败(按未归档处理): subInst={}, err={}",
                    subInstId, e.getMessage());
            return false;
        }
    }

    /**
     * ★★★ A-2 修复 (2026-07-23): 检查实例是否存在分裂
     *
     * <p>分裂定义：除指定活动外，还有其他 RUNNING/PAUSED/EVENT_WAITING/WAITING_MERGE 活动实例。
     * 用于 SUBPROCESS 完成时判断是否需要等待汇聚。</p>
     *
     * @param instance 流程实例
     * @param excludeActivityId 排除的活动ID（通常是刚完成的SUBPROCESS活动）
     * @return true=存在分裂（有其他活跃活动）
     */
    private boolean hasSplit(ProcessInstance instance, String excludeActivityId) {
        int activeCount = 0;
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai.getActivityId().equals(excludeActivityId)) continue;
                ActivityStatus st = ai.getStatus();
                if (st == ActivityStatus.RUNNING
                    || st == ActivityStatus.PAUSED
                    || st == ActivityStatus.EVENT_WAITING
                    || st == ActivityStatus.WAITING_MERGE) {
                    activeCount++;
                }
            }
        }
        return activeCount > 0;
    }

    /**
     * ★ 创建LlmAgentDelegate — Step通过ActivityInst获取LLM的统一通道
     *
     * <p>委托从ProcessDef获取LlmProvider，注入守卫配置和上下文访问器，
     * 让Skill可以通过actInstance.getLlmDelegate()统一调用LLM。</p>
     */
    private LlmAgentDelegate createLlmDelegate(ProcessInstance instance, ActivityInstance actInstance,
                                                 ActivityDefinition actDef) {
        // 从LlmDelegateFactory获取LlmProvider（阶段8已迁出）
        net.ooder.scene.spi.LlmProvider llmProvider = llmDelegateFactory.resolveLlmProvider();
        // 从流程定义获取守卫配置
        ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
        GuardConfig.ActivityGuard activityGuard = null;
        if (def != null && def.getGuardConfig() != null) {
            activityGuard = def.getGuardConfig().getActivityLevel();
        }
        // ★ P0 修复(2026-07-26): startSubProcess 已加入 SkillFlowEngineInternalApi, 无需强转 SkillFlowEngine
        // 原代码: (SkillFlowEngine) engineCallback 导致 ClassCastException (同 startExecution 问题)
        return new LlmAgentDelegateImpl(llmProvider, actInstance, actDef,
            instance.getContext(), null, activityGuard, engineCallback);
    }
}
