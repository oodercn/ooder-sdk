package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.AgentCategory;
import net.ooder.scene.flow.ActivityRouteResult;
import net.ooder.scene.flow.RouteToEngine;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.event.AgentEventBridgePort;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.instance.Token;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.listener.FlowEventPublisher;
import net.ooder.scene.flow.persistence.ContextCopyUtil;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 活动恢复服务 — 阶段5重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担流程暂停后的"恢复执行"与"事件分支激活"职责：</p>
 * <ul>
 *   <li>{@link #resumeActivity} — 恢复暂停的流程实例（被 28+ 处外部调用：StudioChatController、
 *       HumanOperationTool、SwitchSceneFlowTool 等），合并外部输入、完成当前活动、沿路由推进</li>
 *   <li>{@link #activateEventBranch} — AGENT_EVENT 活动的事件分支激活，创建一级图层 ActivityInstance</li>
 *   <li>{@link #writeActivityPauseContext} — 将暂停活动信息写入 VFS（flow/current-activity.json），供 ChatScene 读取</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>{@code definitions}/{@code instances} Map 访问改为通过 {@link SkillFlowEngineInternalApi#getDefinition} /
 *       {@link SkillFlowEngineInternalApi#getProcessInstance} 回调，避免直接持有 Map 引用。</li>
 *   <li>{@code findActivityInstance} / {@code executeActivity} / {@code continueExecution} /
 *       {@code handleRouteResult} / {@code writeExecutionSummary} / {@code routeToNext} 等核心方法
 *       通过 {@link SkillFlowEngineInternalApi} 回调 SkillFlowEngine 主类。</li>
 *   <li>{@code delegateVfsSave} 改为委托已抽取的 {@link RemotePersistenceDelegator#delegateVfsSave}。</li>
 *   <li>{@code routeToEngine} 保持 {@code new RouteToEngine()} 实例化模式，通过 @PostConstruct 注入
 *       {@link WorkflowBridge}（与 SkillFlowEngine.ensureBridgeInitialized 对齐）。</li>
 *   <li>{@code contextLayerManager} / {@code vfsManager} / {@code eventPublisher} /
 *       {@code agentEventBridge} 改为 @Autowired 字段注入。</li>
 *   <li>{@code findSwimLaneForActivity} 为简单遍历辅助方法，内联为本类私有方法。</li>
 * </ul>
 *
 * <p><b>循环依赖处理</b>：{@code @Lazy} 注入 {@link SkillFlowEngineInternalApi} 避免
 * SkillFlowEngine → ResumeService → SkillFlowEngineInternalApi(SkillFlowEngine) 的启动期循环。</p>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngineInternalApi
 * @see RemotePersistenceDelegator
 */
@Component
public class ResumeService {

    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);

    /** ★ SkillFlowEngine 回调句柄 — 回调 executeActivity/continueExecution/handleRouteResult/writeExecutionSummary/findActivityInstance/routeToNext/getDefinition/getProcessInstance */
    @Autowired
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    /** ★ 分层上下文管理器 — 写入/读取 WORKING/HISTORY 层 */
    @Autowired
    private ContextLayerManager contextLayerManager;

    /** ★ 统一VFS管理器 — writeActivityPauseContext 写入 flow/current-activity.json */
    @Autowired
    private UnifiedVFSManager vfsManager;

    /**
     * ★★★ B5（2026-09-13）：流程实例快照服务 — 内存缺失时再水化恢复源。
     */
    @Autowired(required = false)
    private ProcessInstanceSnapshotService snapshotService;

    /** ★ 流程事件发布器 — fireProcessResumed/fireActivityCompleted 事件推送 */
    @Autowired
    private FlowEventPublisher eventPublisher;

    /** ★ Agent-Event桥接 — resumeActivity 时清理 AgentEventBridge 订阅 */
    @Autowired(required = false)
    private AgentEventBridgePort agentEventBridge;

    /** ★★★ P1 分阶段架构(2026-07-30): 阶段推进管理器 — HUMAN确认/LLM恢复后检测阶段推进或回滚 */
    @Autowired(required = false)
    private PhaseManager phaseManager;

    /** ★ 阶段1: 远端持久化委托器 — delegateVfsSave（替代 SkillFlowEngine.private delegateVfsSave） */
    @Autowired
    private RemotePersistenceDelegator remoteDelegator;

    /** ★ 远程BPM服务桥接 — 用于初始化 RouteToEngine */
    @Autowired
    private WorkflowBridge workflowBridge;

    /** ★ 统一路由引擎 — 5种Activity类型的routeTo规则（与 SkillFlowEngine 一致，new 实例 + setWorkflowBridge） */
    private final RouteToEngine routeToEngine = new RouteToEngine();

    /** ★ 2026-11-02（远端同步服务化）：前向路由 → 远端 BPM routeTo 统一同步入口 */
    @Autowired(required = false)
    private net.ooder.scene.flow.remote.RemoteRouteSyncService remoteRouteSyncService;

    /** ★ 修复(2026-09-11) ④: resume 幂等窗口 — key=(instanceId:activityId) → 最近一次 resume 时间戳 */
    private final java.util.concurrent.ConcurrentHashMap<String, Long> recentResumes =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final long RESUME_DEDUP_WINDOW_MS = 2_000L;

    /** ★ 修复(2026-09-11) ⑤: LLM_AGENT PAUSED 超时看门狗 — 暂停起始时间 key=(instanceId:activityId) */
    private final java.util.concurrent.ConcurrentHashMap<String, Long> pausedSinceMs =
        new java.util.concurrent.ConcurrentHashMap<>();
    private static final long LLM_AGENT_PAUSE_WATCHDOG_MS = 10 * 60 * 1000L;
    private static final long WATCHDOG_SCAN_INTERVAL_MS = 60 * 1000L;
    private volatile boolean watchdogStarted = false;
    private java.util.concurrent.ScheduledExecutorService watchdogExecutor;

    /**
     * ★ 初始化 RouteToEngine — 注入 WorkflowBridge（对齐 SkillFlowEngine.ensureBridgeInitialized）。
     *
     * <p>RouteToEngine 非 Spring bean，需手动 setWorkflowBridge 才能委托远程路由。
     * SkillFlowEngine 在 startExecution 中懒初始化，此处改为 @PostConstruct 提前初始化。</p>
     */
    @PostConstruct
    public void init() {
        if (workflowBridge != null) {
            routeToEngine.setWorkflowBridge(workflowBridge);
        }
        // ★ O2-a(2026-11-06): 失败态必须落盘
        if (snapshotService != null) {
            routeToEngine.setSnapshotService(snapshotService);
        }
        // ★ 修复(2026-09-11) ⑤: 启动 LLM_AGENT PAUSED 超时看门狗（仅检测告警，不自动失败/不自动 resume）
        ensureWatchdogStarted();
    }

    /**
     * 确保 LLM_AGENT PAUSED 超时看门狗已启动（幂等）。
     *
     * <p>不使用 {@code SceneScheduledExecutorManagerHolder}：该 Holder 是 scene-engine 侧 @Component，
     * 在 ooder-pro 宿主中未被组件扫描（其 @PostConstruct 从未执行，静态实例恒为 null），
     * 故这里自建守护线程调度器，避免对宿主扫描范围产生依赖。</p>
     */
    private synchronized void ensureWatchdogStarted() {
        if (watchdogStarted) return;
        try {
            if (watchdogExecutor == null) {
                watchdogExecutor = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
                    Thread t = new Thread(r, "llm-agent-pause-watchdog");
                    t.setDaemon(true);
                    return t;
                });
            }
            watchdogExecutor.scheduleWithFixedDelay(this::checkLlmAgentPauseTimeouts,
                WATCHDOG_SCAN_INTERVAL_MS, WATCHDOG_SCAN_INTERVAL_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
            watchdogStarted = true;
            log.info("[ResumeService] ★ LLM_AGENT PAUSED 超时看门狗已启动: 扫描间隔={}s, 超时阈值={}s",
                WATCHDOG_SCAN_INTERVAL_MS / 1000, LLM_AGENT_PAUSE_WATCHDOG_MS / 1000);
        } catch (Exception e) {
            log.warn("[ResumeService] LLM_AGENT 看门狗启动失败(将在下次 resume 时重试): {}", e.getMessage());
        }
    }

    /**
     * ★ 修复(2026-09-11) ⑤: LLM_AGENT PAUSED 超时看门狗。
     *
     * <p>根因：`executeLlmAgentActivity` 置 PAUSED 后引擎侧无任何超时兜底，外部驱动
     * （ChatScene/FC-Loop）若不 resume，活动会永久挂起（此前仅靠 RadChatScene 的接力上限暴露，且暴露方式为误报失败）。</p>
     *
     * <p>本方法只做**检测与告警**：对「停在 LLM_AGENT 且 PAUSED 超过阈值」的实例按周期打 WARN，
     * 不自动置失败、不自动 resume —— 避免在无执行证据时制造伪闭环，也避免误杀正常的长流程。</p>
     */
    private void checkLlmAgentPauseTimeouts() {
        try {
            java.util.Collection<ProcessInstance> all = engineCallback.getAllInstances();
            if (all == null || all.isEmpty()) return;
            long now = System.currentTimeMillis();
            for (ProcessInstance inst : all) {
                if (inst == null) continue;
                String instId = inst.getInstanceId();
                if (inst.getStatus() != ProcessStatus.PAUSED) {
                    pausedSinceMs.keySet().removeIf(k -> k.startsWith(instId + ":"));
                    continue;
                }
                String actId = inst.getCurrentActivityId();
                if (actId == null) continue;
                ProcessDefinition def = engineCallback.getDefinition(inst.getDefinitionId());
                if (def == null) continue;
                ActivityDefinition actDef = def.findActivity(actId).orElse(null);
                if (actDef == null) continue;

                String key = instId + ":" + actId;
                long since = pausedSinceMs.computeIfAbsent(key, k -> now);
                long pausedMs = now - since;

                if (actDef.getType() == ActivityType.LLM_AGENT) {
                    if (pausedMs >= LLM_AGENT_PAUSE_WATCHDOG_MS) {
                        log.warn("[ResumeService] ★ LLM_AGENT PAUSED 超时看门狗: 实例已暂停 {}s 未推进 — instId={}, activity={}; "
                            + "外部驱动(FC-Loop/ChatScene)未在预期时间内 resume, 请检查该活动是否卡死",
                            pausedMs / 1000, instId, actId);
                        pausedSinceMs.put(key, now); // 每阈值周期告警一次，避免刷屏
                    }
                    continue;
                }

                // ★ 2026-10-17（属性消费接线 #2）：HUMAN 族超时消费 —— 读取面板「交互」Tab 配置的
                //   limit + durationUnit（此前模型无字段，配置根本存不下来），超时后按 deadlineOperation
                //   给出运维建议。**只告警不自动执行**（与 LLM_AGENT 看门狗同口径，避免伪闭环/误杀）。
                if (isHumanActivity(actDef.getType())) {
                    long limitMs = resolveTimeoutMs(actDef);
                    if (limitMs <= 0) continue;                     // 未配置超时 ⇒ 不参与判定
                    if (pausedMs >= limitMs) {
                        log.warn("[ResumeService] ★ HUMAN 活动超时: instId={}, activity={}, type={}, 已等待 {}s, "
                                + "配置超时={}{} , 策略={} — {}",
                            instId, actId, actDef.getType(), pausedMs / 1000,
                            actDef.getLimit(), actDef.getDurationUnit(),
                            actDef.getDeadlineOperation(),
                            suggestDeadlineAction(actDef.getDeadlineOperation()));
                        pausedSinceMs.put(key, now);                // 每个超时周期告警一次
                    }
                }
            }
        } catch (Exception e) {
            log.debug("[ResumeService] LLM_AGENT 看门狗扫描异常(忽略): {}", e.getMessage());
        }
    }

    /** ★ 2026-10-17：是否为人工类活动（HUMAN / HUMAN_AGENT / HUMAN_APPROVAL / HUMAN_FORM / HUMAN_CONFIRM） */
    private boolean isHumanActivity(ActivityType t) {
        return t != null && t.name() != null && t.name().startsWith("HUMAN");
    }

    /**
     * ★ 2026-10-17：把面板配置的 {@code limit + durationUnit} 换算为毫秒。
     *
     * @return {@code <= 0} 表示未配置/不限（不参与超时判定）
     */
    private long resolveTimeoutMs(ActivityDefinition actDef) {
        Integer lim = actDef.getLimit();
        if (lim == null || lim <= 0) return 0L;
        String unit = actDef.getDurationUnit();
        long factor = 60_000L;                       // 缺省按分钟
        if ("HOUR".equalsIgnoreCase(unit)) factor = 3_600_000L;
        else if ("DAY".equalsIgnoreCase(unit)) factor = 86_400_000L;
        return lim * factor;
    }

    /**
     * ★ 2026-10-17：到期处理办法 → 运维建议文案。
     * 取值与旧引擎 {@code ActivityDefDeadLineOperation} 对齐（DEFAULT/DELAY/TAKEBACK/SURROGATE），
     * 当前只输出建议、不自动执行（避免在无执行证据时制造伪闭环）。
     */
    private String suggestDeadlineAction(String op) {
        if (op == null || op.isEmpty()) return "建议人工检查（未配置超时策略）";
        switch (op.trim().toUpperCase()) {
            case "DELAY":
                return "建议延期处理（DELAY）";
            case "TAKEBACK":
                return "建议自动收回后重新分配（TAKEBACK）";
            case "SURROGATE":
                return "建议由代办人接收（SURROGATE）";
            default:
                return "仅告警（DEFAULT）；可在节点属性-交互页调整超时策略";
        }
    }

    /**
     * ★ 修复(2026-09-11) ③: LLM_AGENT 是否具备"真的执行过"的证据。
     *
     * <p>判定来源：活动 WORKING 层中的 {@code _fcLoopHistory}（FC-Loop 工具调用历史）或
     * {@code _artifacts}（活动产物）任一非空。resumeInput 的证据校验在调用方完成
     * （空输入才会走到本方法）。</p>
     */
    private boolean hasLlmAgentExecutionEvidence(ProcessInstance instance, String activityId) {
        try {
            Map<String, Object> working = contextLayerManager.readActivityLayer(
                instance.getInstanceId(), activityId, ContextLayer.WORKING);
            if (working != null) {
                Object fcLoopHistory = working.get("_fcLoopHistory");
                if (fcLoopHistory instanceof java.util.Collection && !((java.util.Collection<?>) fcLoopHistory).isEmpty()) {
                    return true;
                }
                Object artifacts = working.get("_artifacts");
                if (artifacts instanceof java.util.Collection && !((java.util.Collection<?>) artifacts).isEmpty()) {
                    return true;
                }
            }
        } catch (Exception e) {
            log.debug("[ResumeService] 读取活动执行证据失败: instId={}, activity={}, err={}",
                instance.getInstanceId(), activityId, e.getMessage());
        }
        return false;
    }

    /**
     * ★★★ B5（2026-09-13）：从持久化快照再水化实例并**显式**回填引擎。
     *
     * <p><b>只读用途约束</b>：</p>
     * <ul>
     *   <li>再水化结果由 {@code ProcessInstanceSnapshotService} 标记
     *       （{@code _rehydrated/_rehydratedAt/_snapshotSavedAt/_snapshotAgeMs}），可被审计区分；</li>
     *   <li>回填走 {@link SkillFlowEngineInternalApi#registerProcessInstance} ——
     *       若运行表已有同名实例（活跃），引擎**拒绝覆盖**并返回现有实例，绝不静默接管；</li>
     *   <li>本方法不做任何"自动推进"，恢复语义仍由后续既有分支决定。</li>
     * </ul>
     *
     * @return 可用的实例；无快照或回填失败返回 null
     */
    private ProcessInstance rehydrateFromSnapshot(String instanceId) {
        if (snapshotService == null || instanceId == null) {
            return null;
        }
        try {
            if (!snapshotService.hasSnapshot(instanceId)) {
                log.info("[ResumeService] ★ B5: 无持久化快照, 无法再水化: instId={}", instanceId);
                return null;
            }
            ProcessInstance rehydrated = snapshotService.rehydrate(instanceId);
            if (rehydrated == null) {
                log.warn("[ResumeService] ★ B5: 快照存在但再水化失败: instId={}", instanceId);
                return null;
            }
            boolean registered = engineCallback.registerProcessInstance(rehydrated);
            if (!registered) {
                // 引擎拒绝注册（已有活跃实例）→ 复用现有实例
                ProcessInstance existing = engineCallback.getProcessInstance(instanceId);
                log.info("[ResumeService] ★ B5: 再水化实例未回填(引擎已有活跃实例), 改用现有实例: instId={}, existing={}",
                    instanceId, existing != null);
                return existing;
            }
            // ★★★ #16（2026-09-13）：回填成功后必须恢复**本地→远端实例映射**。
            //   该映射（RemotePersistenceDelegator.localToRemoteInstId）是进程内内存表，随重启丢失；
            //   不恢复则后续 delegate*（delegateVfsSave/routeTo/complete）全部抛"远程实例不存在"，
            //   重启恢复止步于起步阶段（实测）。策略：**存在性探测优先**，命中即恢复自映射（零远端写），
            //   未命中绝不补建（防重复远端实例）。
            try {
                String remoteId = remoteDelegator.ensureRemoteMappingForRehydrated(
                    rehydrated, engineCallback.getDefinition(rehydrated.getDefinitionId()));
                log.info("[#16] 再水化实例远端映射恢复结果: instId={}, remoteId={}",
                    instanceId, remoteId != null ? remoteId : "(未确认, 后续按远端不可用降级)");
            } catch (Exception me) {
                log.warn("[#16] 再水化实例远端映射恢复失败(非致命): instId={}, err={}", instanceId, me.getMessage());
            }
            return rehydrated;
        } catch (Exception e) {
            log.warn("[ResumeService] ★ B5: 再水化恢复异常(非致命, 保持原失败语义): instId={}, err={}",
                instanceId, e.getMessage());
            return null;
        }
    }

    /**
     * ★★★ P1 分阶段架构(2026-07-30): 提取 HUMAN 确认动作，供 PhaseManager 判断阶段推进或回滚。
     *
     * <p>提取优先级:</p>
     * <ol>
     *   <li>context.confirmed == false → REJECT (用户拒绝, 触发阶段回滚)</li>
     *   <li>context.confirmed == true  → CONFIRM (用户确认, 触发阶段推进)</li>
     *   <li>resumeInput.user_confirm 字符串匹配 (reject/false/cancel → REJECT, 否则 CONFIRM)</li>
     *   <li>存在 _returnFrom 标记 → RETURN (回退操作, 按回滚处理)</li>
     *   <li>默认 → CONFIRM (HUMAN autoPass/AUTO_CONFIRM 场景默认推进)</li>
     * </ol>
     */
    private String extractHumanConfirmAction(ProcessInstance instance, Map<String, Object> resumeInput) {
        try {
            Map<String, Object> ctx = instance.getContext();
            if (ctx != null) {
                Object confirmed = ctx.get("confirmed");
                if (Boolean.FALSE.equals(confirmed)) return "REJECT";
                if (Boolean.TRUE.equals(confirmed)) return "CONFIRM";
                if (ctx.containsKey("_returnFrom")) return "RETURN";
            }
            if (resumeInput != null) {
                Object uc = resumeInput.get("user_confirm");
                if (uc != null) {
                    String s = uc.toString().toLowerCase();
                    if (s.contains("reject") || s.contains("false") || s.contains("cancel") || s.contains("return")) {
                        return "REJECT";
                    }
                    return "CONFIRM";
                }
                // 兼容 confirmAction / action 字段
                Object action = resumeInput.get("confirmAction");
                if (action == null) action = resumeInput.get("action");
                if (action != null) return action.toString().toUpperCase();
            }
        } catch (Exception e) {
            log.debug("[ResumeService] extractHumanConfirmAction failed, default CONFIRM: {}", e.getMessage());
        }
        return "CONFIRM"; // 默认确认(兼容 AUTO_CONFIRM/autoPass)
    }

    // ==================== ★★★ 决策值域归一(2026-09-15): UI 操作码 → 流程条件语义值 ====================

    /** 肯定类决策值（UI 操作码/中文表态/历史值域，全部小写比对） */
    private static final Set<String> AFFIRMATIVE_ACTIONS = Set.of(
        "approve", "approved", "agree", "agreed", "accept", "accepted", "pass", "passed",
        "ok", "okay", "yes", "y", "true", "confirm", "confirmed",
        "同意", "批准", "通过", "认可", "确认", "可以");

    /** 否定类决策值 */
    private static final Set<String> NEGATIVE_ACTIONS = Set.of(
        "reject", "rejected", "refuse", "refused", "deny", "denied", "decline", "declined",
        "no", "n", "false", "cancel", "cancelled", "canceled", "disagree", "return", "returned",
        "不同", "不同意", "驳回", "拒绝", "不通过", "取消", "退回");

    /**
     * HUMAN 决策值域归一 —— 把「UI 操作码」映射为「流程定义转移条件使用的语义值」。
     *
     * <p><b>为什么需要</b>：前端操作栏提交的是**操作码**（`APPROVE`/`REJECT`/`CONFIRM`），
     * 而流程定义的转移条件写的是**业务语义值**（`approvalAction == 'approved'/'rejected'`、
     * `userAction == 'confirmed'`）。旧实现仅做 {@code toLowerCase()}，得到 {@code approve/reject/confirm}
     * 与条件永不相等 → 审批/确认一律落默认兜底转移（实测：KB 维护审核节点、月结阶段门、
     * 报销审批节点），表现为「点了通过却按默认分支走」。</p>
     *
     * <p><b>口径</b>：</p>
     * <ul>
     *   <li>APPROVAL：肯定 → {@code approved}；否定 → {@code rejected}；其余（如 {@code delegate}）原样保留</li>
     *   <li>CONFIRM：肯定 → {@code confirmed}；否定 → {@code rejected}；其余（如 {@code skip_form}）原样保留</li>
     *   <li>其它模式（FORM/DELEGATE/EXCEPTION_INTERVENTION）：仅小写化，不改语义</li>
     * </ul>
     * <p>未知值一律原样透传（fail-open），保证既有自定义决策码零回归。</p>
     */
    private static String canonicalHumanAction(ActivityDefinition.HumanMode mode, String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim().toLowerCase();
        if (v.isEmpty()) {
            return v;
        }
        switch (mode) {
            case APPROVAL:
                if (AFFIRMATIVE_ACTIONS.contains(v)) return "approved";
                if (NEGATIVE_ACTIONS.contains(v)) return "rejected";
                return v;
            case CONFIRM:
                if (AFFIRMATIVE_ACTIONS.contains(v)) return "confirmed";
                if (NEGATIVE_ACTIONS.contains(v)) return "rejected";
                return v;
            default:
                return v;
        }
    }

    /**
     * ★ 恢复暂停的流程实例 — 合并外部输入、完成当前活动、沿路由推进到下一活动。
     *
     * <p><b>核心入口</b>：被 28+ 处外部调用（StudioChatController.confirm、HumanOperationTool、
     * SwitchSceneFlowTool.resumeUntilCompleted、AgentEventBridge 事件回调等）。</p>
     *
     * <p><b>执行步骤</b>：</p>
     * <ol>
     *   <li>解析复合 confirmId（processInstanceId_activityId 格式）→ 提取 processInstanceId</li>
     *   <li>FAILED 实例尝试重启（重置到首个活动）</li>
     *   <li>查找当前活动实例与定义（含 B-5 兜底：currentActivityId 未更新时遍历 PAUSED 活动）</li>
     *   <li>阻止 autoResume 自动恢复等待用户确认的 HUMAN 活动（P0 根因修复）</li>
     *   <li>合并外部输入到流程上下文，清除暂停标记</li>
     *   <li>完成当前活动（COMPLETED），持久化 WORKING/HISTORY 层</li>
     *   <li>检测 human operation 标记 → RouteToEngine 或 legacy routeToNext 推进后续活动</li>
     * </ol>
     *
     * <p><b>关键修复标记</b>（保留原注释）：</p>
     * <ul>
     *   <li>★★★ Phase B修复: 复合 confirmId 截取</li>
     *   <li>★★★ A-2 修复 (2026-07-23): getActiveActivityId 过滤 SUSPENDED/WAITING_MERGE</li>
     *   <li>★★★ Fix (2026-07-23): 允许 RETURNED 状态通过</li>
     *   <li>★★★ B-5 修复 + A-2 加固 (2026-07-23): PAUSED 活动兜底</li>
     *   <li>★★★ P0 根因修复 (2026-07-23): 阻止 autoResume 恢复 HUMAN 活动</li>
     *   <li>★★★ Fix (2026-07-23): human operation 标记检测 → RouteToEngine</li>
     * </ul>
     *
     * @param instanceId  流程实例ID（支持复合 confirmId 格式 processInstanceId_activityId）
     * @param resumeInput 恢复时的输入数据（如LLM输出、人工确认结果等）
     * @return true=恢复成功并已推进到下一活动
     */

    public boolean resumeActivity(String instanceId, Map<String, Object> resumeInput) {
        log.debug("[ResumeService] resumeActivity called: instanceId={}, hasUserConfirm={}", instanceId, resumeInput != null && resumeInput.containsKey("user_confirm"));
        // ★ 修复(2026-09-11) ⑤: 首次 resume 时兜底启动看门狗（holder 的 @PostConstruct 可能晚于本类）
        if (!watchdogStarted) {
            ensureWatchdogStarted();
        }
        // ★★★ Phase B修复: 前端confirmId格式为 processInstanceId_activityId,
        // 需提取processInstanceId部分才能在instances map中找到实例
        String lookupId = instanceId;
        if (instanceId != null && instanceId.contains("_")) {
            // 尝试: 先用完整ID查找, 失败则截取第一个下划线之前的部分
            // ★ 阶段5重构: instances.containsKey → engineCallback.getProcessInstance(id) != null
            if (engineCallback.getProcessInstance(instanceId) == null) {
                // 截取策略: pi-xxx-1_activityId → pi-xxx-1
                // 即: 取最后一个 "_" 之前的所有内容中, 以 "pi-" 开头的最长前缀
                int lastUnderscore = instanceId.lastIndexOf('_');
                if (lastUnderscore > 0) {
                    String candidate = instanceId.substring(0, lastUnderscore);
                    if (engineCallback.getProcessInstance(candidate) != null) {
                        lookupId = candidate;
                        log.info("[ResumeService] resumeActivity: 复合confirmId截取成功: {} → {}", instanceId, lookupId);
                    } else {
                        // 二次尝试: pi-xxx-1_human_intent_confirm → pi-xxx-1 (去掉activityId部分)
                        // 匹配 pi-数字-数字 模式
                        Pattern p = Pattern.compile("^(pi-\\d+-\\d+)");
                        Matcher m = p.matcher(instanceId);
                        if (m.find()) {
                            String extracted = m.group(1);
                            if (engineCallback.getProcessInstance(extracted) != null) {
                                lookupId = extracted;
                                log.info("[ResumeService] resumeActivity: 正则提取processInstanceId: {} → {}", instanceId, lookupId);
                            }
                        }
                    }
                }
            }
        }

        ProcessInstance instance = engineCallback.getProcessInstance(lookupId);
        if (instance == null) {
            // ★★★ B5 修复(2026-09-13)：审计原文"制造中断 → resumeActivity → 从持久化快照恢复
            //  （发现仅认内存，snapshot 从未回填）"。原实现此处直接 return false，
            //  持久化快照存在也永不使用 → 恢复能力退化为"进程内内存还在才行"。
            //  现在：先尝试从持久化快照再水化并**显式**回填引擎，再按常规路径恢复。
            instance = rehydrateFromSnapshot(lookupId);
            if (instance == null) {
                log.warn("[ResumeService] resumeActivity: instance not found 且无可用持久化快照: "
                    + "instanceId={}, lookupId={}, snapshotExists={}",
                    instanceId, lookupId, snapshotService != null && snapshotService.hasSnapshot(lookupId));
                return false;
            }
            log.info("[ResumeService] ★ B5 中断恢复：实例由持久化快照再水化并回填: instId={}, status={}, activity={}",
                lookupId, instance.getStatus(), instance.getCurrentActivityId());
        }

        // ★ 流程实例已FAILED → 尝试重新启动（从失败点恢复）
        boolean restartedFromFailed = false;
        if (instance.getStatus() == ProcessStatus.FAILED) {
            log.warn("[ResumeService] resumeActivity: instance FAILED, attempting restart: instId={}, error={}",
                instanceId, instance.getLastError());
            // 重置状态为PAUSED，允许resume
            instance.setStatus(ProcessStatus.PAUSED);
            restartedFromFailed = true;
            // ★ 恢复到首个活动的ID（从流程定义中获取起始活动）
            ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
            if (def != null && !def.getAllActivities().isEmpty()) {
                String firstActivityId = def.getAllActivities().get(0).getActivityId();
                instance.setCurrentActivityId(firstActivityId);
                log.info("[ResumeService] resumeActivity: 重置到首个活动: {}", firstActivityId);
            } else {
                // ★ 修复(2026-10-15)：无法重启 ⇒ **回滚状态为 FAILED**（勿留 PAUSED，见下方说明）
                instance.setStatus(ProcessStatus.FAILED);
                log.warn("[ResumeService] resumeActivity: 无法获取流程定义，无法恢复(状态回滚 FAILED): {}", instanceId);
                return false;
            }
        }

        // ★★★ 修复(2026-10-15)：FAILED 重启**无可用恢复目标时回滚实例状态**（消除"伪 PAUSED"）。
        //   根因（实测）：上面 FAILED 分支把实例改成 PAUSED 并重置到首个活动后，若该活动实例并非可恢复
        //   状态（典型 actStatus=FAILED，且全泳道无任何 PAUSED 活动），后续必然 return false —— 但实例
        //   已被留成 PAUSED。调用方 RadChatScene 据此把"流程已 FAILED"误判为"resume 失败且仍 PAUSED"，
        //   抛 IllegalStateException → SSE event:error，**掩盖真因**（子流程失败），前端表现为 llm_error。
        //   修法：此处显式判定"无可用恢复目标"⇒ 回滚为 FAILED 并短路返回；调用方据 FAILED 走"流程已结束"
        //   分支（RadChatScene L883）发 flow_complete，错误可解释、不误导。（FAILED 重启**成功**的路径不受影响）
        if (restartedFromFailed) {
            ActivityInstance resetAct = engineCallback.findActivityInstance(instance, instance.getActiveActivityId());
            boolean resetResumable = resetAct != null
                && (resetAct.getStatus() == ActivityStatus.PAUSED || resetAct.getStatus() == ActivityStatus.RETURNED);
            if (!resetResumable) {
                boolean hasPausedFallback = false;
                for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                    for (ActivityInstance ai : lane.getActivities()) {
                        if (ai.getStatus() == ActivityStatus.PAUSED || ai.getStatus() == ActivityStatus.RETURNED) {
                            hasPausedFallback = true;
                            break;
                        }
                    }
                    if (hasPausedFallback) {
                        break;
                    }
                }
                if (!hasPausedFallback) {
                    instance.setStatus(ProcessStatus.FAILED);
                    log.warn("[ResumeService] resumeActivity: FAILED 重启无可用恢复目标(act={}, actStatus={}) "
                            + "⇒ 回滚实例状态为 FAILED 并放弃(避免伪 PAUSED 误导调用方): instId={}",
                        instance.getActiveActivityId(),
                        resetAct == null ? "null" : resetAct.getStatus(), instanceId);
                    return false;
                }
            }
        }

        ProcessDefinition definition = engineCallback.getDefinition(instance.getDefinitionId());
        if (definition == null) {
            log.warn("[ResumeService] resumeActivity: definition not found: {}", instance.getDefinitionId());
            return false;
        }

        // ★★★ A-2 修复 (2026-07-23): 改用 getActiveActivityId 过滤 SUSPENDED/WAITING_MERGE 中止状态
        String currentActivityId = instance.getActiveActivityId();
        if (currentActivityId == null) {
            log.warn("[ResumeService] resumeActivity: no current activity (instanceId={}, status={}, lastError={})",
                instanceId, instance.getStatus(), instance.getLastError());
            return false;
        }

        ActivityInstance actInstance = engineCallback.findActivityInstance(instance, currentActivityId);
        ActivityDefinition actDef = definition.findActivity(currentActivityId).orElse(null);
        if (actInstance == null || actDef == null) {
            log.warn("[ResumeService] resumeActivity: activity not found: {}", currentActivityId);
            return false;
        }

        // ★ 修复(2026-09-11) ④: resume 幂等/去重。
        //   resumeActivity 有 30+ 个调用入口（BaseChatScene/RadChatScene/SwitchSceneFlowTool/HumanConfirmTool/
        //   SVGDeepDesignChatScene/StudioChatSseController/AgentEventBridge/ScenarioOrchestratorImpl …），
        //   此前既无幂等键也无锁，同一 PAUSED 活动可能被并发/重复 resume（重复执行 FC-Loop、重复写 HISTORY）。
        //   此处以 (instanceId, activityId) 在短窗口内的重复调用做幂等吸收：视为已恢复，返回 true（幂等语义）。
        String resumeKey = instanceId + ":" + currentActivityId;
        // ★ 2026-11-10（多步门）：同一活动会连续下发多道门（path → intensity），第二道门的确认
        //   与第一道相隔仅数十毫秒，会被上面的 (instanceId:activityId) 幂等键吸收 ⇒ 第二道门永不生效。
        //   该活动为"执行前阶段门"时，把当前门步骤并入幂等键。
        if (actDef.getType() == ActivityType.TASK && actDef.isHumanConfirmRequired()
                && instance.getContext() != null) {
            Object gateStep = instance.getContext().get("_gateStep_" + actDef.getSkillId());
            if (gateStep != null) {
                resumeKey = resumeKey + ":gate" + gateStep;
            }
        }
        long resumeNowMs = System.currentTimeMillis();
        Long lastResumeMs = recentResumes.put(resumeKey, resumeNowMs);
        if (lastResumeMs != null && (resumeNowMs - lastResumeMs) < RESUME_DEDUP_WINDOW_MS) {
            log.warn("[ResumeService] ★ 重复 resume 已在 {}ms 内处理过, 幂等忽略: key={}", resumeNowMs - lastResumeMs, resumeKey);
            return true;
        }
        if (recentResumes.size() > 512) {
            recentResumes.entrySet().removeIf(e -> (resumeNowMs - e.getValue()) > RESUME_DEDUP_WINDOW_MS);
        }

        // ★ 修复(2026-09-11) ③: LLM_AGENT 完成条件校验 —— 拒绝「无执行证据」的空输入 resume。
        //   根因: 原实现 resume 后无条件 actInstance.setStatus(COMPLETED)（见本方法后段），
        //   而 ScenarioOrchestratorImpl:801/865 以 resumeActivity(instanceId, new HashMap<>()) 空输入调用：
        //   既无 FC-Loop 回灌结果(fcLoopCompleted/responseContent)，活动 WORKING 层也无 _fcLoopHistory/_artifacts，
        //   等于"未执行也闭环"（伪闭环/漏执行）。此处只对 LLM_AGENT + 空输入做拦截；
        //   其余 30+ 个入口均携带非空 resumeInput，不受影响。
        boolean emptyResumeInput = resumeInput == null || resumeInput.isEmpty();
        if (emptyResumeInput && actDef.getType() == ActivityType.LLM_AGENT
            && !hasLlmAgentExecutionEvidence(instance, currentActivityId)) {
            log.warn("[ResumeService] ★ 拒绝 LLM_AGENT 空输入 resume — 无执行证据"
                + "(fcLoopCompleted/responseContent/_fcLoopHistory/_artifacts 均缺失), 不置 COMPLETED: instId={}, activity={}",
                instanceId, currentActivityId);
            return false;
        }

        // ★★★ Fix (2026-07-23): 也允许 RETURNED 状态通过（HUMAN RETURN 操作将状态设为 RETURNED）
        // 根因: executeReturn 设置 status=RETURNED 后 resumeActivity 检查 status != PAUSED 进入 B-5 兜底，
        // 找不到 PAUSED 活动 → 返回 false → 无法到达 RouteToEngine 消费 _returnFrom 标记
        if (actInstance.getStatus() != ActivityStatus.PAUSED
            && actInstance.getStatus() != ActivityStatus.RETURNED) {
            // ★★★ B-5 修复 + A-2 加固 (2026-07-23): currentActivityId 未更新为 HUMAN 活动时的兜底 —
            // SUBPROCESS 异步执行后 instance.getCurrentActivityId() 可能停在旧活动（如 sf_understand），
            // 此时遍历 instance 所有泳道找 PAUSED 活动作为恢复目标
            // ★ A-2 加固: 优先取 HUMAN 类型 PAUSED 活动（避免多 PAUSED 时取错）
            ActivityInstance pausedFallback = null;
            String fallbackActivityId = null;
            // 第一轮：优先找 HUMAN 类型 PAUSED 活动
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                for (ActivityInstance ai : lane.getActivities()) {
                    if (ai.getStatus() == ActivityStatus.PAUSED || ai.getStatus() == ActivityStatus.RETURNED) {
                        // ★★★ A-2 Bug 修复 (2026-07-23): 检查候选活动 ai 的定义类型，而非 actDef（当前活动定义，本就非PAUSED）
                        ActivityDefinition aiDef = definition.findActivity(ai.getActivityId()).orElse(null);
                        if (aiDef != null && AgentCategory.HUMAN.matches(String.valueOf(aiDef.getType()))) {
                            pausedFallback = ai;
                            fallbackActivityId = ai.getActivityId();
                            break;
                        }
                    }
                }
                if (pausedFallback != null) break;
            }
            // 第二轮：若无 HUMAN 类型，取任意 PAUSED 活动（原逻辑）
            if (pausedFallback == null) {
                for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                    for (ActivityInstance ai : lane.getActivities()) {
                        if (ai.getStatus() == ActivityStatus.PAUSED || ai.getStatus() == ActivityStatus.RETURNED) {
                            pausedFallback = ai;
                            fallbackActivityId = ai.getActivityId();
                            break;
                        }
                    }
                    if (pausedFallback != null) break;
                }
            }
            if (pausedFallback != null) {
                ActivityDefinition fallbackDef = definition.findActivity(fallbackActivityId).orElse(null);
                if (fallbackDef != null) {
                    log.info("[ResumeService] resumeActivity: ★ B-5 兜底命中 PAUSED 活动 {} (currentActivityId={} 未更新, actStatus={}), 切换恢复目标",
                        fallbackActivityId, currentActivityId, actInstance.getStatus());
                    actInstance = pausedFallback;
                    currentActivityId = fallbackActivityId;
                    actDef = fallbackDef;
                } else {
                    log.warn("[ResumeService] resumeActivity: B-5 兜底找到 PAUSED 活动 {} 但定义不存在, 放弃", fallbackActivityId);
                    return false;
                }
            } else {
                // ★★★ Loop#23修复: actStatus=COMPLETED + instanceStatus=PAUSED 状态不一致修复
                // 根因: /confirm完成HUMAN活动后，routeToNext可能因条件不匹配未推进到下一活动，
                // 导致活动COMPLETED但实例仍PAUSED。ScenarioOrchestratorImpl.resumeUntilCompleted
                // 再次调用resumeActivity时命中此分支返回false → SkillFlow路径降级。
                // 修复: 当活动已COMPLETED且实例PAUSED时，尝试从已完成活动路由到下一活动，
                // 推进实例状态而非直接放弃。
                if (actInstance.getStatus() == ActivityStatus.COMPLETED
                    && instance.getStatus() == ProcessStatus.PAUSED) {
                    log.warn("[ResumeService] ★ Loop#23: actStatus=COMPLETED + instanceStatus=PAUSED, attempting route advance: instanceId={}, activityId={}",
                        instanceId, currentActivityId);
                    // 尝试从已完成活动路由到下一活动
                    instance.setStatus(ProcessStatus.RUNNING);
                    Deque<String> activityQueue = new ArrayDeque<>();
                    boolean archived = engineCallback.routeToNext(instance, definition, actDef, actInstance, activityQueue);
                    if (archived) {
                        log.info("[ResumeService] ★ Loop#23: route advance succeeded (archived): instanceId={}, activityId={}", instanceId, currentActivityId);
                        return true;
                    }
                    if (!activityQueue.isEmpty()) {
                        engineCallback.continueExecution(instance, definition, activityQueue);
                        log.info("[ResumeService] ★ Loop#23: route advance succeeded (continueExecution): instanceId={}, nextActivities={}",
                            instanceId, activityQueue);
                        return true;
                    }
                    // 路由未找到下一活动，检查实例是否已自然完成
                    if (instance.getStatus() == ProcessStatus.COMPLETED) {
                        log.info("[ResumeService] ★ Loop#23: instance completed after route advance: instanceId={}", instanceId);
                        return true;
                    }
                    // ★★★ Loop#23b修复: route advance失败时，尝试force advance到流程定义中的下一个活动
                    // 根因: human_intent_confirm等活动完成后，路由条件可能不匹配(如"confirmed"变量未设置)，
                    // 导致routeToNext返回空。此时guard_escalation会创建intervene活动，但intervene活动
                    // 无法被自动确认，导致流程卡住。force advance作为最后兜底，按流程定义顺序推进到下一活动。
                    List<ActivityDefinition> allActivities = definition.getAllActivities();
                    int currentIndex = -1;
                    for (int i = 0; i < allActivities.size(); i++) {
                        if (currentActivityId.equals(allActivities.get(i).getActivityId())) {
                            currentIndex = i;
                            break;
                        }
                    }
                    if (currentIndex >= 0 && currentIndex < allActivities.size() - 1) {
                        ActivityDefinition nextActDef = allActivities.get(currentIndex + 1);
                        String nextActivityId = nextActDef.getActivityId();
                        log.warn("[ResumeService] ★ Loop#23b: force advance to next activity: from={}, to={}, instanceId={}",
                            currentActivityId, nextActivityId, instanceId);
                        instance.setCurrentActivityId(nextActivityId);
                        Deque<String> forceQueue = new ArrayDeque<>();
                        forceQueue.add(nextActivityId);
                        engineCallback.continueExecution(instance, definition, forceQueue);
                        log.info("[ResumeService] ★ Loop#23b: force advance succeeded: instanceId={}, nextActivity={}",
                            instanceId, nextActivityId);
                        return true;
                    }
                    log.warn("[ResumeService] ★ Loop#23: route advance found no next activity, instance still PAUSED: instanceId={}", instanceId);
                    return false;
                }
                // ★★★ B-2 修复: 改进诊断日志，记录实例+活动状态，便于 /confirm 失败时定位根因
                log.warn("[ResumeService] resumeActivity: activity not paused and no PAUSED fallback: instanceId={}, activityId={}, actStatus={}, instanceStatus={}",
                    instanceId, currentActivityId, actInstance.getStatus(), instance.getStatus());
                return false;
            }
        }

        // ★★★ P0 根因修复 (2026-07-23) + ★★★ 调试修复 (2026-07-29): 阻止 autoResume 自动恢复 HUMAN 活动
        // 原根因: SwitchSceneFlowTool.resumeUntilCompleted 调用 resumeActivity(autoResume=true) 时，
        // B-5 兜底会找到 PAUSED 的 HUMAN CONFIRM 活动并自动恢复（无 user_confirm），
        // 导致活动被标记 COMPLETED 但路由条件 "confirmed" 不匹配 → no_route_matched → guard_escalation → 死循环
        // 原修复: 仅当 _pausedByHuman=true 时拦截。但调试证据(log dup-process-instance)证明
        //         _pausedByHuman 标记在某些路径下未设置，导致 P0 修复失效，autoResume 仍推进 HUMAN 活动。
        // 新修复: 移除 _pausedByHuman 依赖，只要 actDef 类型是 HUMAN 且 autoResume 无 user_confirm 就返回 false。
        //         HUMAN 活动本应等待用户交互，autoResume 不应自动推进。/confirm 端点走 user_confirm 路径不受影响。
        if (actDef.getType() == ActivityType.HUMAN) {
            boolean hasUserConfirm = resumeInput != null && resumeInput.containsKey("user_confirm");
            boolean isAutoResume = resumeInput != null && Boolean.TRUE.equals(resumeInput.get("autoResume"));
            if (isAutoResume && !hasUserConfirm) {
                log.info("[ResumeService] ★ HUMAN activity, skip auto-resume (no user_confirm): activity={}, instanceId={}",
                    currentActivityId, instanceId);
                return false;
            }
        }

        log.info("[ResumeService] Resuming activity: instanceId={}, activity={}, type={}",
            instanceId, currentActivityId, actDef.getType());

        // 1. 合并外部输入到流程上下文
        if (resumeInput != null && !resumeInput.isEmpty()) {
            instance.getContext().putAll(resumeInput);
            actInstance.setOutputContext(resumeInput);

            // ★★★ 2026-09-26（用户确认"在途"标记）：本方法的恢复段（阶段检测→路由→续跑）实测耗时
            //   约 2s（8014 取证：30.972 进入 → 33.062 才出 XOR 路由），期间**并发**的
            //   `SkillFlowEngine.continueExecution` 会按"活动仍是 PAUSED"把整个实例置 PAUSED
            //   （日志 `Process paused at async node: activity=<本活动>`，无 type= 字段即该分支），
            //   从而**覆盖掉紧随其后的路由推进** → 目标活动（bs_parse）永不派发，流程永久停在歧义门。
            //   故在恢复窗口内置入短期标记，供引擎侧抑制这次竞态误暂停（见 SkillFlowEngine 的
            //   `isHumanResumeInFlight`，TTL 20s 自清，不依赖清理路径）。
            instance.getContext().put("_humanResumeInFlight",
                currentActivityId + "@" + System.currentTimeMillis());

            // ★★★ KB对齐修复(2026-09-06): HUMAN恢复时按 humanMode 归一化写入 producedOutputs 声明的动作键
            //   （CONFIRM→userAction/confirmResult, APPROVAL→approvalAction/approvalResult）。
            //   外部传入的 action/confirmAction/user_confirm 值统一小写，保证与知识库路由条件
            //   （如 userAction=='confirmed' / approvalAction=='approved'）精确匹配，
            //   否则落入默认兜底路由直达 END，跳过后续人工节点。
            // ★★★ 决策值域归一(2026-09-15, T3-2 补丁): 见 canonicalHumanAction —— UI 操作码
            //   （APPROVE/REJECT/CONFIRM…）与流程条件语义值（approved/rejected/confirmed）对齐。
            if (actDef.getType() == ActivityType.HUMAN) {
                Object actionObj = resumeInput.get("action");
                if (actionObj == null) actionObj = resumeInput.get("confirmAction");
                if (actionObj == null) actionObj = resumeInput.get("user_confirm");
                if (actionObj != null) {
                    ActivityDefinition.HumanMode resumeMode = actDef.getHumanMode();
                    if (resumeMode == null) resumeMode = ActivityDefinition.HumanMode.CONFIRM;
                    String actionVal = canonicalHumanAction(resumeMode, String.valueOf(actionObj));
                    switch (resumeMode) {
                        case CONFIRM:
                            instance.getContext().put("userAction", actionVal);
                            instance.getContext().put("confirmResult", actionVal);
                            // ★ A1 修复(2026-11-16)：CONFIRM 门统一补写 humanConfirmed。
                            //   根因：module-build 的 t_gate_to_end 条件是 `humanConfirmed == true`，
                            //   而确认入口有多条（/confirm、卡片回传、/human-op、relay），部分路径只写
                            //   user_confirm/action，未写 humanConfirmed ⇒ 路由判 false 落 t_gate_to_build，
                            //   重建时上下文已无 formSchema/_artifacts ⇒ ARTIFACT_REQUIRED_BUT_EMPTY。
                            //   口径：仅在上下文缺失该键时补写（不覆盖上游显式传入的裁决）。
                            if (!instance.getContext().containsKey("humanConfirmed")) {
                                boolean approved = "confirmed".equals(actionVal);
                                instance.getContext().put("humanConfirmed", approved);
                                instance.getContext().put("confirmed", approved);
                                log.info("[ResumeService] ★ A1: CONFIRM 门补写 humanConfirmed={}, activity={}, instanceId={}",
                                    approved, currentActivityId, instanceId);
                            }
                            break;
                        case APPROVAL:
                            instance.getContext().put("approvalAction", actionVal);
                            instance.getContext().put("approvalResult", actionVal.toUpperCase());
                            break;
                        case FORM:
                            if (resumeInput.containsKey("formData")) {
                                instance.getContext().put("formSupplementData", resumeInput.get("formData"));
                            }
                            instance.getContext().put("formCompleted", true);
                            break;
                        case DELEGATE:
                            instance.getContext().put("delegateResult", actionVal);
                            break;
                        default:
                            break;
                    }
                }
            }
        }

        // 2. 清除暂停标记
        instance.getContext().remove("_waitingForResume");
        instance.getContext().remove("_currentActivityType");
        instance.getContext().remove("_currentActivityId");
        instance.getContext().remove("_pausedByHuman");  // ★★★ Phase B: 清除HUMAN暂停标记
        // ★★★ 修复(2026-08-15): HUMAN恢复确认时清除暂停HUMAN活动ID标记（与_activityDispatcher写入配对）
        instance.getContext().remove("_pausedHumanActivityId");

        // ★★★ Loop#24b修复 (2026-07-29): SUBPROCESS恢复时合并子流程context到父流程
        // 根因: understand-subflow因HUMAN活动PAUSED后恢复，恢复时只合并了resumeInput，
        // 没有合并子流程的context（含intent/componentType/query等业务数据），
        // 导致后续component-generate-subflow复制父流程context时intent=null,
        // T1:ComponentTypeFallback无法从intent推断componentType，cg_config_generate skip。
        // 修复: SUBPROCESS活动恢复时，合并子流程context到父流程（与executeSubProcessActivity相同逻辑）
        if (actDef.getType() == ActivityType.SUBPROCESS) {
            String childInstId = (String) instance.getContext().get("_childProcessInstId");
            if (childInstId != null) {
                ProcessInstance childInst = engineCallback.getProcessInstance(childInstId);
                if (childInst != null && childInst.getContext() != null) {
                    int mergedCount = 0;
                    for (Map.Entry<String, Object> e : childInst.getContext().entrySet()) {
                        if (!e.getKey().startsWith("_")) {
                            Object existingVal = instance.getContext().get(e.getKey());
                            if (!instance.getContext().containsKey(e.getKey())
                                || (existingVal == null && e.getValue() != null)) {
                                // ★★★ B3修复(2026-09-13): 子→父回写复刻容器，避免父上下文与子实例共享可变结构
                                instance.getContext().put(e.getKey(), ContextCopyUtil.deepCopyValue(e.getValue()));
                                mergedCount++;
                            }
                        }
                    }
                    log.info("[ResumeService] ★ Loop#24b: SUBPROCESS context merged: parent={}, child={}, mergedKeys={}",
                        instanceId, childInstId, mergedCount);
                }
            }
        }

        // ★ 清理AgentEventBridge订阅
        if (agentEventBridge != null) {
            agentEventBridge.unregisterSubscription(instanceId, currentActivityId);
        }

        // ★ 2026-11-10（阶段门 options 透传）：TASK + humanConfirmRequired 的门是"**执行前**确认"，
        //   resume 到这里才真正执行技能（用户选择已在步骤1合并进实例 ctx，供技能读取）。
        //   执行完按真实状态继续完成/路由；失败则终止路由，不伪装成功。
        if (actDef.getType() == ActivityType.TASK && actDef.isHumanConfirmRequired()
                && !Boolean.TRUE.equals(instance.getContext().get("_taskGatePassed_" + currentActivityId))) {
            // ★ 2026-11-10（Stage0 多步门）：同一活动可注册多道门（建模路径 → 设计强度）。
            //   本步选择先落到 `_gateChoice_<skillId>_<stepKey>`；若仍有下一步，则只下发下一道门、不执行技能。
            String gateSkillId = actDef.getSkillId();
            java.util.List<net.ooder.scene.flow.definition.GateOptionsRegistry.Step> gateSteps =
                    net.ooder.scene.flow.definition.GateOptionsRegistry.stepsOf(gateSkillId);
            int gateStep = 0;
            Object gateStepIdx = instance.getContext().get("_gateStep_" + gateSkillId);
            if (gateStepIdx instanceof Number) {
                gateStep = ((Number) gateStepIdx).intValue();
            }
            if (!gateSteps.isEmpty()) {
                int safeStep = Math.max(0, Math.min(gateStep, gateSteps.size() - 1));
                String stepKey = gateSteps.get(safeStep).getKey();
                Object choice = instance.getContext().get("selectedOption");
                if (choice != null) {
                    instance.getContext().put("_gateChoice_" + gateSkillId + "_" + stepKey,
                            String.valueOf(choice));
                    log.info("[ResumeService] ★ 阶段门选择已记录: skill={}, step={}, value={}",
                            gateSkillId, stepKey, choice);
                }
                if (gateStep + 1 < gateSteps.size()) {
                    net.ooder.scene.flow.definition.GateOptionsRegistry.Step nextStep = gateSteps.get(gateStep + 1);
                    instance.getContext().put("_gateStep_" + gateSkillId, gateStep + 1);
                    instance.getContext().put("_gateStepKey_" + gateSkillId, nextStep.getKey());
                    actInstance.setStatus(ActivityStatus.PAUSED);
                    instance.setStatus(ProcessStatus.PAUSED);
                    instance.setCurrentActivityId(currentActivityId);
                    instance.getContext().put("_waitingForResume", true);
                    instance.getContext().put("_currentActivityType", "TASK");
                    instance.getContext().put("_humanConfirmRequired", true);
                    instance.getContext().put("_pausedHumanActivityId", currentActivityId);
                    if (nextStep.getOptions() != null) {
                        instance.getContext().put("_gateOptions", nextStep.getOptions());
                    }
                    if (nextStep.getMessage() != null) {
                        instance.getContext().put("_gateMessage", nextStep.getMessage());
                    }
                    ActivityDefinition.HumanMode nextMode = actDef.getHumanMode() != null
                            ? actDef.getHumanMode() : ActivityDefinition.HumanMode.CONFIRM;
                    engineCallback.emitHumanConfirmRequiredEvent(instance, actInstance, actDef, nextMode);
                    instance.getContext().remove("_gateOptions");
                    instance.getContext().remove("_gateMessage");
                    log.info("[ResumeService] ★ 阶段门多步: skill={}, 已确认 step={} → 下发下一步 step={}",
                            gateSkillId, stepKey, nextStep.getKey());
                    return true;
                }
            }
            instance.getContext().put("_taskGatePassed_" + currentActivityId, true);
            instance.setStatus(ProcessStatus.RUNNING);
            try {
                engineCallback.executeActivity(instance, actInstance, actDef);
            } catch (Exception taskEx) {
                log.warn("[ResumeService] 阶段门后执行 TASK 异常: activity={}, err={}",
                        currentActivityId, taskEx.getMessage(), taskEx);
            }
            ActivityStatus afterTask = actInstance.getStatus();
            if (afterTask == ActivityStatus.FAILED) {
                instance.setStatus(ProcessStatus.FAILED);
                log.error("[ResumeService] ★ 阶段门后 TASK 执行失败, 终止路由: activity={}, err={}",
                        currentActivityId, actInstance.getError());
                return false;
            }
            if (afterTask == ActivityStatus.PAUSED) {
                // 技能内部再次暂停（如嵌套人工门）：保持 PAUSED，等待下一次 resume
                log.info("[ResumeService] ★ 阶段门后 TASK 执行内部暂停, 保持 PAUSED: activity={}", currentActivityId);
                return true;
            }
            log.info("[ResumeService] ★ 阶段门后 TASK 执行完成: activity={}, status={}",
                    currentActivityId, afterTask);
            // ★ 2026-11-11（阶段门重复执行专项）：engineCallback.executeActivity 内部已按正常路径完成
            //   WORKING/HISTORY 持久化、摘要与路由推进；若继续落到下方 3/4/6，会对同一活动再 COMPLETED
            //   一次并再次路由 ⇒ 下一活动被重复派发（实测 connect/usage-guide 各执行两遍）。
            instance.getContext().remove("_humanResumeInFlight");
            return true;
        }

        // 3. 完成当前活动
        actInstance.setStatus(ActivityStatus.COMPLETED);
        actInstance.setEndTime(System.currentTimeMillis());

        // 4. 持久化活动上下文
        // ★★★ P0修复(2026-07-29): 先读取现有WORKING层数据并合并，避免覆盖
        //   persistFcLoopResultToWorkflow 先前写入的 _fcLoopHistory/_artifacts 等字段
        //   根因: 此处直接用 instance.getContext() 覆盖 WORKING 层，
        //   但 instance.context 不包含 _fcLoopHistory（由 BaseChatScene 通过 contextLayerManager 直接写入 WORKING 层），
        //   导致覆盖后 _fcLoopHistory 丢失，writeExecutionSummary 读到空数据，统计数据 Token:0/工具调用:0
        Map<String, Object> existingWorking = null;
        try {
            existingWorking = contextLayerManager.readActivityLayer(instanceId, currentActivityId, ContextLayer.WORKING);
        } catch (Exception ewex) {
            log.debug("[ResumeService] Read existing WORKING layer failed: {}", ewex.getMessage());
        }
        Map<String, Object> mergedWorking = new java.util.LinkedHashMap<>(instance.getContext());
        if (existingWorking != null) {
            // 保留 WORKING 层中已有但 instance.context 中不存在的 key（如 _fcLoopHistory, _artifacts）
            for (Map.Entry<String, Object> ewEntry : existingWorking.entrySet()) {
                String ewKey = ewEntry.getKey();
                if (!mergedWorking.containsKey(ewKey)) {
                    mergedWorking.put(ewKey, ewEntry.getValue());
                } else {
                    // 对于列表类型字段，如果 instance.context 中的值为空但 WORKING 层有值，保留 WORKING 层的值
                    Object mergedVal = mergedWorking.get(ewKey);
                    Object existingVal = ewEntry.getValue();
                    if (mergedVal == null && existingVal != null) {
                        mergedWorking.put(ewKey, existingVal);
                    } else if (mergedVal instanceof List && ((List<?>) mergedVal).isEmpty()
                               && existingVal instanceof List && !((List<?>) existingVal).isEmpty()) {
                        mergedWorking.put(ewKey, existingVal);
                    } else if (mergedVal instanceof Map && ((Map<?, ?>) mergedVal).isEmpty()
                               && existingVal instanceof Map && !((Map<?, ?>) existingVal).isEmpty()) {
                        mergedWorking.put(ewKey, existingVal);
                    }
                }
            }
        }
        // ★ 修复(2026-09-11): WORKING 层持久化失败不再中断 resume。
        //   writeActivityLayer 已先写入内存 layerCache（ContextLayerManager:82-84）再落 VFS，
        //   远端 VFS 瞬时不可用时（mkDir 返回 null → CtCacheManager 抛 "server error path is not valid!"，
        //   如活动目录 activities/<aid>/ 首次创建命中远端抖动）此前会一路上抛到 RadChatScene →
        //   被包装成 IllegalStateException → SSE error，把一次实际成功的 resume 误判为失败。
        //   处置对齐 ActivityDispatcher 的 Pre-write WORKING layer（ActivityDispatcher:373-375）：记录 WARN 并继续；
        //   后续 remoteDelegator.delegateVfsSave 仍会向远端持久化活动上下文。
        try {
            contextLayerManager.writeActivityLayer(instanceId, currentActivityId, ContextLayer.WORKING, mergedWorking);
        } catch (Exception wex) {
            log.warn("[ResumeService] ★ WORKING 层持久化失败(非致命, 内存 layerCache 已生效, resume 继续): activity={}, err={}",
                currentActivityId, wex.getMessage());
        }
        // ★ 阶段5重构: delegateVfsSave → remoteDelegator.delegateVfsSave（阶段1已抽取）
        // ★★★ #16（2026-09-13）：**再水化实例**（重启后由持久化快照重建）的远端映射无法保证存在
        //   （探测未命中时明确不补建，以免重复远端实例）→ 此时远端 VFS 保存失败**不得中断本地恢复**：
        //   本地实例图才是恢复权威，远端在后续可写时自然对齐。非再水化实例保持原有失败语义（抛）。
        try {
            remoteDelegator.delegateVfsSave(instance, currentActivityId, instance.getContext());
        } catch (Exception dve) {
            if (ProcessInstanceSnapshotService.isRehydrated(instance)) {
                log.warn("[#16] 再水化实例的远端 VFS 保存失败(非致命, 本地恢复继续): activity={}, err={}",
                    currentActivityId, dve.getMessage());
            } else {
                throw dve;
            }
        }

        // ★★★ 时序修复：先写HISTORY层（含完整执行摘要），再触发fireActivityCompleted
        // resumeActivity路径是LLM_AGENT/HUMAN恢复的关键路径，之前缺少writeExecutionSummary
        // 导致enrichWithHistorySummary读到的是PAUSED时的旧摘要（缺少artifacts/toolCalls等）
        // ★ 阶段5重构: writeExecutionSummary → engineCallback.writeExecutionSummary
        engineCallback.writeExecutionSummary(instance, actInstance, actDef, "COMPLETED",
            "活动 " + actDef.getDisplayName() + " 执行完成");
        // ★ 验证HISTORY层写入
        try {
            Map<String, Object> verifyData = contextLayerManager.readActivityLayer(
                instanceId, currentActivityId, ContextLayer.HISTORY);
            log.info("[ResumeService] ★ resumeActivity HISTORY verification: activity={}, dataSize={}",
                currentActivityId, verifyData != null ? verifyData.size() : -1);
        } catch (Exception ve) {
            log.warn("[ResumeService] ★ resumeActivity HISTORY verification failed: {}", ve.getMessage());
        }

        // 5. 恢复流程状态为RUNNING
        instance.setStatus(ProcessStatus.RUNNING);

        // ★ 流程恢复事件
        eventPublisher.fireProcessResumed(instance, definition);

        // ★ 活动完成事件（恢复后当前活动标记完成）
        eventPublisher.fireActivityCompleted(instance, actInstance, actDef, definition);

        // ★★★ P1 分阶段架构(2026-07-30): 恢复路径的阶段推进/回滚检测
        // 根因: ResumeService 是 LLM_AGENT/HUMAN 恢复的关键路径(出口HUMAN确认后经此完成活动),
        // 若不在此触发 PhaseManager, 则 phase_advanced/phase_rolled_back 永远不会推送。
        // 分流:
        //   - HUMAN 恢复 → onHumanConfirmed (CONFIRM→推进下一阶段 / REJECT→阶段回滚)
        //   - 非 HUMAN(LLM_AGENT 等) 恢复 → onActivityCompleted (Case 2: 阶段最后活动完成自动推进)
        // 注意: HUMAN 活动经 ActivityDispatcher 时为 PAUSED(不调 onActivityCompleted),
        //       故此处 onHumanConfirmed 不会与 ActivityDispatcher.onActivityCompleted 重复推进。
        if (phaseManager != null && definition != null && definition.hasPhases()) {
            try {
                boolean phaseTriggered;
                if (actDef.getType() == ActivityType.HUMAN) {
                    String confirmAction = extractHumanConfirmAction(instance, resumeInput);
                    phaseTriggered = phaseManager.onHumanConfirmed(instance, actDef, definition, confirmAction);
                    log.info("[ResumeService] ★ HUMAN恢复阶段检测: activity={}, action={}, phaseTriggered={}",
                        currentActivityId, confirmAction, phaseTriggered);
                } else {
                    phaseTriggered = phaseManager.onActivityCompleted(instance, actDef, definition);
                    log.info("[ResumeService] ★ 非HUMAN恢复阶段检测: activity={}, phaseTriggered={}",
                        currentActivityId, phaseTriggered);
                }
            } catch (Exception pce) {
                log.warn("[ResumeService] PhaseManager 阶段检测失败(non-fatal): activity={}, error={}",
                    currentActivityId, pce.getMessage());
            }
        }

        // 6. 沿路由推进到下一个活动
        // ★★★ Fix (2026-07-23): 检测 human operation 标记 → 使用 RouteToEngine 消费
        // 根因: resumeActivity 原先用 legacy routeToNext，不检查 _specialSendFrom/_returnFrom 等标记，
        // 导致 SPECIAL_SEND/RETURN 等操作后 evaluateCondition("confirmed") 失败 → no_route_matched → guard_escalation
        // 修复: 有 human operation 标记时调用 RouteToEngine.resolveRoute（含 checkHumanOperationRoute），
        // 无标记时（如 /confirm 正常确认）保持 legacy routeToNext（已通过 evaluateCondition 修复验证）
        boolean hasHumanOpMarkers = instance.getContext().containsKey("_specialSendFrom")
            || instance.getContext().containsKey("_returnFrom")
            || instance.getContext().containsKey("_delegatedFrom_" + currentActivityId);

        if (hasHumanOpMarkers && routeToEngine != null) {
            log.info("[ResumeService] ★ Human operation markers detected, using RouteToEngine: activity={}", currentActivityId);
            ActivityRouteResult routeResult = routeToEngine.resolveRoute(instance, definition, actDef, actInstance);
            log.info("[RouteToEngine] Route resolved (resumeActivity): activity={}, action={}, next={}, reason={}",
                actDef.getActivityId(), routeResult.getAction(), routeResult.getNextActivityId(), routeResult.getReason());

            // ★ 2026-11-02（远端同步服务化）：前向路由目标需同步远端镜像；且必须在
            //   handleRouteResult **之前** —— 后者会递归 continueExecution 执行下一活动，
            //   若下一活动完成后才登记本跳目标映射，其远端 routeTo 会因映射缺失而断链。
            if (remoteRouteSyncService != null) {
                boolean remoteSynced = remoteRouteSyncService.syncForwardRoute(
                    instance, actDef, routeResult, definition, "(RouteToEngine路径)");
                // ★ O2(2026-11-06)：远端 HUMAN 目标路由失败 ⇒ 实例已被置 ERROR，不得本地继续推进。
                if (!remoteSynced && instance.getStatus() == net.ooder.bpm.enums.ProcessStatus.ERROR) {
                    log.error("[ResumeService] ★ O2 远端HUMAN路由失败(实例已置ERROR) ⇒ 中断本地推进: "
                            + "instance={}, activity={}, next={}, lastError={}",
                            instance.getInstanceId(), actDef.getActivityId(),
                            routeResult.getNextActivityId(), instance.getLastError());
                    instance.getContext().remove("_humanResumeInFlight");
                    return false;
                }
            }

            // ★ 阶段5重构: handleRouteResult → engineCallback.handleRouteResult
            engineCallback.handleRouteResult(instance, actDef, actInstance, routeResult);
            instance.getContext().remove("_humanResumeInFlight");   // ★ 恢复窗口结束
            return true;
        }

        // 6b. Legacy routeToNext（/confirm 等正常确认路径）
        // ★ 阶段5重构: routeToNext → engineCallback.routeToNext
        Deque<String> activityQueue = new ArrayDeque<>();
        boolean archived = engineCallback.routeToNext(instance, definition, actDef, actInstance, activityQueue);

        if (archived) {
            return true;
        }

        // ★★ P2(2026-09-13): 角色→人落地断链修复 —— 本地路由决策后同步远端 routeTo（含 performerList 办理人）。
        // 根因: resumeActivity 路径(HUMAN确认/审批恢复的主路径)只做本地推进，从未触发远端镜像，
        // 远端 BPM 无目标活动实例 → BpmTodoSyncListener 无源可镜像 → 经理/财务/出纳待办永不生成。
        // 修复: 消费 RoutingService 记录的 _lastRouteTarget（XOR_SPLIT 本地决策结果），经
        // RouteToEngine.executeRouteTo 委托远端（目标活动配置 performerList 时按名单 routeToWithAssignee）。
        Object routeTargetObj = instance.getContext().remove("_lastRouteTarget");
        String routeTarget = routeTargetObj != null ? routeTargetObj.toString() : null;
        if (routeTarget != null && !routeTarget.isEmpty() && remoteRouteSyncService != null) {
            boolean remoteSynced = remoteRouteSyncService.syncForwardRoute(
                instance, currentActivityId, routeTarget, definition, "(legacy路径)");
            // ★ O2(2026-11-06)：远端 HUMAN 目标路由失败 ⇒ 实例已被置 ERROR，不得本地继续推进。
            if (!remoteSynced && instance.getStatus() == net.ooder.bpm.enums.ProcessStatus.ERROR) {
                log.error("[ResumeService] ★ O2 远端HUMAN路由失败(实例已置ERROR, legacy路径) ⇒ 中断本地推进: "
                        + "instance={}, from={}, to={}, lastError={}",
                        instance.getInstanceId(), currentActivityId, routeTarget, instance.getLastError());
                instance.getContext().remove("_humanResumeInFlight");
                return false;
            }
        }

        // ★ 阶段5重构: continueExecution → engineCallback.continueExecution
        engineCallback.continueExecution(instance, definition, activityQueue);
        instance.getContext().remove("_humanResumeInFlight");   // ★ 恢复窗口结束

        return true;
    }

    /**
     * ★ AGENT_EVENT 活动事件分支激活 — 事件匹配后创建一级图层 ActivityInstance。
     *
     * <p>由 AgentEventBridge.handleEventForSubscription() 在事件匹配后调用。
     * 创建与主流程平级的全新 ActivityInstance，后续工具调用/产出物
     * 安全渲染到该 activityInstId 下。</p>
     *
     * <p><b>执行步骤</b>：</p>
     * <ol>
     *   <li>从流程定义查找 AGENT_EVENT 活动定义</li>
     *   <li>创建一级图层 ActivityInstance（与主流程平级），添加到泳道</li>
     *   <li>创建事件分支 Token（eventBranch=true，parentBranchTokenId 指向主分支）</li>
     *   <li>注册事件分支信息到 ProcessInstance</li>
     *   <li>更新 hookLifecycle（onEvent/onComplete 阶段）</li>
     *   <li>根据 EventMergeMode（AUTO_ADVANCE/JOIN_BACK/MERGE_JOIN）设置汇聚方式</li>
     *   <li>★★★ V1 修复 (2026-07-23): 更新 history 为 COMPLETED 状态（避免一级图层 VFS 缺失）</li>
     * </ol>
     *
     * @param instance   流程实例
     * @param activityId 触发事件的 AGENT_EVENT 活动ID
     * @param eventData  事件数据
     * @return 新创建的一级图层 ActivityInstance；定义未找到返回 null
     */
    public ActivityInstance activateEventBranch(ProcessInstance instance, String activityId,
                                                 Map<String, Object> eventData) {
        // ★ 从流程定义中查找活动定义
        // ★ 阶段5重构: getDefinition → engineCallback.getDefinition
        String definitionId = instance.getDefinitionId();
        ProcessDefinition definition = engineCallback.getDefinition(definitionId);
        if (definition == null) {
            log.error("[ResumeService] activateEventBranch: definition not found: {}", definitionId);
            return null;
        }
        ActivityDefinition actDef = definition.findActivity(activityId).orElse(null);
        if (actDef == null) {
            log.error("[ResumeService] activateEventBranch: activity definition not found: {}", activityId);
            return null;
        }

        // ★ 创建全新的一级图层ActivityInstance — 与主流程平级
        String eventInstId = (String) instance.getContext().get("_pendingEventInstId_" + activityId);
        if (eventInstId == null) {
            eventInstId = "ev-" + activityId + "-" + System.currentTimeMillis();
        }

        ActivityInstance eventActInstance = new ActivityInstance();
        eventActInstance.setInstanceId(eventInstId);
        eventActInstance.setActivityId(activityId);
        eventActInstance.setStatus(ActivityStatus.RUNNING);
        eventActInstance.setStartTime(System.currentTimeMillis());
        eventActInstance.setSwimLaneInstanceId(actDef.getSwimLaneId());

        // ★ 将事件实例添加到流程的泳道实例中(与主流程活动平级)
        SwimLaneInstance laneForAct = findSwimLaneForActivity(instance, activityId);
        if (laneForAct != null) {
            laneForAct.addActivity(eventActInstance);
        } else {
            // 如果泳道不存在，创建新泳道
            SwimLaneInstance newLane = SwimLaneInstance.builder()
                .laneId(actDef.getSwimLaneId() != null ? actDef.getSwimLaneId() : "SG-EVENT")
                .processInstanceId(instance.getInstanceId())
                .status(SwimLaneInstance.LaneStatus.RUNNING)
                .addActivity(eventActInstance)
                .build();
            instance.getSwimLaneInstances().add(newLane);
        }

        // ★ 创建事件分支Token
        String mainTokenId = instance.getCurrentActivityId() + ":" + activityId;
        Token eventToken = Token.builder()
            .tokenId("evt-" + activityId + "-" + System.currentTimeMillis())
            .processInstanceId(instance.getInstanceId())
            .currentActivityId(activityId)
            .currentSwimLaneId(actDef.getSwimLaneId())
            .eventBranch(true)            // ★ 标记为事件分支
            .parentBranchTokenId(mainTokenId)  // ★ 指向主分支
            .eventActivityInstId(eventInstId)  // ★ 关联activityInstId
            .build();
        instance.getTokens().add(eventToken);

        // ★ 更新事件分支注册信息
        instance.registerEventBranch(mainTokenId, eventToken.getTokenId(), activityId, eventInstId);

        // 将事件数据注入上下文
        if (eventData != null) {
            instance.getContext().putAll(eventData);
        }
        instance.getContext().put("_eventBranchActive_" + activityId, true);
        instance.getContext().put("_activeEventInstId_" + activityId, eventInstId);

        // ★★★ Phase C-1: 更新hookLifecycle — 标记onEvent阶段(事件已触发)和onComplete阶段(分支已激活)
        Object hookLifecycleObj = instance.getContext().get("_hookLifecycle_" + activityId);
        if (hookLifecycleObj instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Long> hookLifecycle = (Map<String, Long>) hookLifecycleObj;
            hookLifecycle.put("onEvent", System.currentTimeMillis());
            hookLifecycle.put("onComplete", System.currentTimeMillis());
            log.debug("[ResumeService] hookLifecycle已更新(阶段=onEvent/onComplete): activity={}", activityId);
        }

        // ★★★ Phase C-3: 根据EventMergeMode决定事件分支汇聚方式
        ActivityDefinition.EventMergeMode mergeMode = actDef.getEventMergeMode();
        if (mergeMode == null) mergeMode = ActivityDefinition.EventMergeMode.AUTO_ADVANCE;
        switch (mergeMode) {
            case AUTO_ADVANCE:
                // 自动推进 — 事件完成后直接推进到下一个活动
                instance.getContext().put("_eventBranchResult_" + activityId, "AUTO_ADVANCE");
                break;
            case JOIN_BACK:
                // 回到产生分裂的节点 — 事件完成后回到AGENT_EVENT所在节点
                instance.getContext().put("_eventBranchReturnTo_" + activityId, activityId);
                instance.getContext().put("_eventBranchResult_" + activityId, "JOIN_BACK");
                break;
            case MERGE_JOIN:
                // 到指定AND_JOIN节点汇聚 — 需在config.mergeJoinNodeId中定义汇聚节点
                String joinNodeId = actDef.getConfig() != null ?
                    (String) actDef.getConfig().get("mergeJoinNodeId") : null;
                if (joinNodeId != null) {
                    instance.getContext().put("_eventBranchJoinTo_" + activityId, joinNodeId);
                    instance.getContext().put("_eventBranchResult_" + activityId, "MERGE_JOIN");
                } else {
                    log.warn("[ResumeService] MERGE_JOIN模式未配置mergeJoinNodeId, 降级为AUTO_ADVANCE: activity={}",
                        activityId);
                    instance.getContext().put("_eventBranchResult_" + activityId, "AUTO_ADVANCE");
                }
                break;
        }

        log.info("[ResumeService] ★ AGENT_EVENT自活激活(一级图层): activity={}, eventInstId={}, eventTokenId={}, mergeMode={}",
            activityId, eventInstId, eventToken.getTokenId(), mergeMode);

        // ★★★ V1 修复 (2026-07-23): 事件分支真正激活完成时更新 history 为 COMPLETED 状态
        // 根因: activateEventBranch 创建事件分支实例后未写 history，导致一级图层活动 VFS 缺失
        try {
            String activateSummary = ActivityDefinition.buildRichActivityDescription(actDef) + " (事件分支已激活)";
            // ★ 阶段5重构: writeExecutionSummary → engineCallback.writeExecutionSummary
            engineCallback.writeExecutionSummary(instance, eventActInstance, actDef, "COMPLETED", activateSummary);
            log.info("[ResumeService] ★ activateEventBranch history updated to COMPLETED: activity={}", activityId);
        } catch (Exception ex) {
            log.warn("[ResumeService] activateEventBranch history update failed: {}", ex.getMessage());
        }

        return eventActInstance;
    }

    /**
     * 将暂停的活动信息写入 VFS，供 ChatScene 读取。
     *
     * <p>将活动定义的关键属性（activityId/type/displayName/skillId/llmPluginRef/config 等）
     * 序列化为 JSON 写入 {@code flow/current-activity.json}，前端 ChatScene 读取此文件
     * 渲染暂停面板（LLM_AGENT 交互框 / HUMAN 确认框 / AGENT_EVENT 等待提示等）。</p>
     *
     * @param instance     流程实例（提供 instanceId + knowledgeFolder）
     * @param actDef       活动定义（提供各属性）
     * @param activityType 活动类型标识（"HUMAN" / "LLM_AGENT" / "AGENT_EVENT" / "SUBPROCESS"）
     */
    public void writeActivityPauseContext(ProcessInstance instance, ActivityDefinition actDef, String activityType) {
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

            log.info("[ResumeService] Activity pause context written to VFS: inst={}, activity={}", instId, actDef.getActivityId());
        } catch (Exception e) {
            log.warn("[ResumeService] Failed to write activity pause context: {}", e.getMessage());
        }
    }

    // ===== 内部辅助方法 =====

    /**
     * 查找活动所属的泳道实例 — 遍历实例的所有泳道，找到包含指定活动的泳道。
     *
     * <p>原 SkillFlowEngine 私有方法，因 {@link #activateEventBranch} 使用而内联至本类。
     * 逻辑简单（5行遍历），无需通过 engineCallback 回调。</p>
     *
     * @param instance   流程实例
     * @param activityId 活动 ID
     * @return 泳道实例；未找到返回 null
     */
    private SwimLaneInstance findSwimLaneForActivity(ProcessInstance instance, String activityId) {
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            ActivityInstance actInstance = lane.findActivityInstance(activityId);
            if (actInstance != null) {
                return lane;
            }
        }
        return null;
    }
}
