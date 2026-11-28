package net.ooder.scene.flow.internal;

import net.ooder.bpm.client.ProcessInst;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.ProcessDefinitionRepository;
import net.ooder.scene.flow.dto.WorklistItem;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;


/**
 * 远程持久化委托器 — 阶段1重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担 "本地运算 + 远程持久化" 模式中的远程一侧：把 {@code SkillFlowEngine}
 * 每步流程状态变更同步委托给 aiserver 的 bpm-web 引擎，aiserver 端创建真实的
 * EIProcessInst / EIActivityInst / EIActivityInstHistory / EIRouteInst。</p>
 *
 * <p><b>迁移自 SkillFlowEngine 的方法：</b></p>
 * <ul>
 *   <li>{@link #createRemoteProcessInstance} — 远程创建流程实例（newProcess）</li>
 *   <li>{@link #delegateRouteToRemote} — 远程 routeTo 持久化状态变更</li>
 *   <li>{@link #delegateVfsSave} — 远程 VFS 上下文保存（与流程路由解耦）</li>
 *   <li>{@link #delegateRouteBackToRemote} — Phase2 远程 routeBack（保留设计意图，当前 0 调用，TODO 待接线）</li>
 *   <li>{@link #delegateCompleteToRemote} — 远程 completeProcessInst</li>
 * </ul>
 *
 * <p><b>本地→远程 ID 映射</b>：本类持有 {@code localToRemoteInstId} /
 * {@code localToRemoteActInstId} 两个 Map，由 {@link #createRemoteProcessInstance} 写入，
 * 由各 {@code delegate*} 方法读取。</p>
 *
 * <p><b>架构原则</b>：本地运算（{@code evaluateCondition} / {@code routeTransitions} /
 * {@code executeActivity}）仍在 {@code SkillFlowEngine}，本类仅负责远程持久化副作用。</p>
 *
 * <p>参见 <code>.trae/documents/skillflow-engine-refactor-plan-20260725.md</code> 阶段1。</p>
 *
 * <p><b>★★ 2026-08-08 Loop修复: 降级追踪与告警</b></p>
 * <ul>
 *   <li>添加降级计数器和ELOG级别告警，当远程持久化被跳过时记录ERROR日志</li>
 *   <li>流程完成时输出降级汇总</li>
 *   <li>添加重试机制，远程操作失败后自动重试</li>
 * </ul>
 */
@Component
public class RemotePersistenceDelegator {

    private static final Logger log = LoggerFactory.getLogger(RemotePersistenceDelegator.class);

    /** ★ 2026-11-09（O2 补偿）：收口前补偿复查次数与间隔（覆盖远端状态可见性延迟）。 */
    private static final int SETTLE_RETRY_TIMES = 3;
    private static final long SETTLE_RETRY_INTERVAL_MS = 2000L;
    /** ★ 2026-11-09（O2 异步补收口）：同步被拒后的延迟与最多尝试次数。 */
    private static final long ASYNC_COMPLETION_DELAY_MS = 3000L;
    private static final int ASYNC_COMPLETION_ATTEMPTS = 2;
    /** endTask 后等待远端状态可见的时间（列表查询存在滞后）。 */
    private static final long ASYNC_COMPLETION_SETTLE_WAIT_MS = 1500L;
    /** 正在异步补收口的实例（同一实例只调度一个）。 */
    private final Set<String> asyncCompletionInFlight = ConcurrentHashMap.newKeySet();

    /**
     * 远程BPM服务桥接 — 远程优先，本地降级
     */
    @Autowired
    private WorkflowBridge workflowBridge;

    /**
     * 分层上下文管理器 — delegateVfsSave 读取 WORKING 层
     */
    @Autowired
    private ContextLayerManager contextLayerManager;

    /**
     * 本地实例ID到远程实例ID的映射
     */
    private final Map<String, String> localToRemoteInstId = new ConcurrentHashMap<>();

    /**
     * ★ 2.5(2026-09-06) 断链修复: 本地→远程"活动实例"映射统一存于 instance.context["_remoteActivityInstMap"]。
     * 与 RouteToEngine.getRemoteActivityInstId 同源读取，消除两套映射分裂（原 localToRemoteActInstId 全仓无写点，
     * 活动级远端 routeTo 被静默跳过或本地 ID 冒充远端实例 ID）。
     */

    /**
     * 最大重试次数
     */
    private static final int MAX_RETRY = 3;

    /**
     * 重试间隔基数(ms)
     */
    private static final long RETRY_BASE_DELAY_MS = 500;

    /**
     * 带重试的远程操作执行
     */
    private <T> T executeWithRetry(String instanceId, String operation, RemoteOperation<T> op) throws Exception {
        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_RETRY; attempt++) {
            try {
                T result = op.execute();
                if (attempt > 1) {
                    log.warn("[RemotePersistenceDelegator] 重试成功: 实例={}, 操作={}, 尝试次数={}",
                            instanceId, operation, attempt);
                }
                return result;
            } catch (Exception e) {
                lastException = e;
                if (attempt < MAX_RETRY) {
                    long delay = RETRY_BASE_DELAY_MS * attempt;
                    log.warn("[RemotePersistenceDelegator] 重试中({}/{}): 实例={}, 操作={}, 延迟={}ms, 错误={}",
                            attempt, MAX_RETRY, instanceId, operation, delay, e.getMessage());
                    Thread.sleep(delay);
                }
            }
        }
        throw lastException;
    }

    @FunctionalInterface
    private interface RemoteOperation<T> {
        T execute() throws Exception;
    }

    // ===== 原有方法 =====

    /**
     * 更新本地实例ID映射 — 用于远程优先启动场景。
     * 当本地实例ID从临时ID变更为远程ID时，更新映射表使后续操作能找到正确的远程实例。
     */
    public void updateLocalInstIdMapping(String oldLocalId, String newLocalId) {
        String remoteId = localToRemoteInstId.remove(oldLocalId);
        if (remoteId != null) {
            localToRemoteInstId.put(newLocalId, remoteId);
            log.info("[RemotePersistenceDelegator] Updated local\u2192remote mapping: {} \u2192 {} (remote={})",
                    oldLocalId, newLocalId, remoteId);
        } else {
            log.warn("[RemotePersistenceDelegator] updateLocalInstIdMapping: oldLocalId={} not found in mapping", oldLocalId);
        }
    }

    /**
     * 返回本地实例对应的远程实例ID；若本地实例尚未注册到远端，则抛出异常。
     * <p>不做预检查（isRemoteAvailable），直接返回映射，由调用方执行远程操作并处理失败异常。</p>
     *
     * @throws RuntimeException 本地实例未通过createRemoteProcessInstance注册到远程时抛出
     */
    private String getRequiredRemoteInstanceId(ProcessInstance instance, String operation) {
        String remoteId = localToRemoteInstId.get(instance.getInstanceId());
        if (remoteId == null) {
            // ★★★ #16（2026-09-13）惰性恢复：映射缺失时先做一次**存在性探测**再决定是否放弃。
            //   为什么不能只在"再水化时"探测：探测是**时点检查**，远端冷启动/定义注册滞后会造成假阴性
            //   （实测：再水化探测 11:31:36 未命中，而远端定义注册到 11:31:54 才完成）。
            //   在实际需要远端操作的那一刻再探一次，可显著提高命中率，且保持"命中才恢复、未命中不补建"。
            remoteId = probeAndRestoreMapping(instance, null, false);
        }
        if (remoteId == null) {
            String msg = "远程实例不存在: 本地实例=" + instance.getInstanceId()
                    + ", 操作=" + operation + " (请先调用createRemoteProcessInstance)";
            log.error("[RemotePersistenceDelegator] {}", msg);
            throw new RuntimeException(msg);
        }
        return remoteId;
    }

    /**
     * ★★★ #16（2026-09-13）：**存在性探测 + 命中即恢复自映射**（零远端写，绝不补建）。
     *
     * <p>探测依据：远端实例 id 与本地实例 id 同体（{@code startExecution} 中形成自映射）。
     * 以 {@code getRemoteActivityInstId(本地id, 当前活动)} 是否能查到活动实例作为"远端已知此实例"的证据。</p>
     *
     * @param fallbackActivityId 当前活动为空时的候选活动（如定义的首个活动）；可为 null
     * @param verbose            是否输出未命中的 WARN（再水化路径需要；惰性路径只需 debug 以免刷屏）
     * @return 远端实例 id；未命中返回 null
     */
    private String probeAndRestoreMapping(ProcessInstance instance, String fallbackActivityId, boolean verbose) {
        if (instance == null || instance.getInstanceId() == null || workflowBridge == null) {
            return null;
        }
        String localId = instance.getInstanceId();
        String existing = localToRemoteInstId.get(localId);
        if (existing != null) {
            return existing;
        }
        if (!workflowBridge.isRemoteAvailable()) {
            if (verbose) {
                log.warn("[#16] 再水化实例的远端映射恢复**跳过**(远端不可用): instId={}", localId);
            }
            return null;
        }
        // ① ★ 实例级探测（首选）：getProcessInstState 仅主键 loadByKey、无权限过滤，
        //    对"远端已建实例但活动级镜像未路由"的流程也能命中（此前活动级探测在此场景恒假阴性）。
        try {
            String state = workflowBridge.getProcessInstState(localId);
            if (state != null && !state.isEmpty()) {
                localToRemoteInstId.put(localId, localId);
                log.info("[#16] ★ 实例级存在性探测命中，已恢复本地→远端**自映射**(零远端写): "
                        + "instId={}, remoteState={}", localId, state);
                return localId;
            }
        } catch (Exception e) {
            log.debug("[#16] 实例级探测异常(转活动级): instId={}, err={}", localId, e.getMessage());
        }

        // ② 活动级探测（次选）：命中时同时能拿到活动实例 id，供后续 routeTo/镜像创建使用
        String probeActivityId = instance.getCurrentActivityId() != null
                ? instance.getCurrentActivityId() : fallbackActivityId;
        if (probeActivityId == null) {
            if (verbose) {
                log.warn("[#16] 远端映射恢复**未命中**(实例级与活动级均无证据, 拒绝盲目补建防重复实例): instId={}",
                        localId);
            }
            return null;
        }
        try {
            String probed = lookupRemoteActivityInstId(instance, localId, probeActivityId, instance.getDefinitionId());
            if (probed != null && !probed.isEmpty()) {
                localToRemoteInstId.put(localId, localId);
                log.info("[#16] ★ 活动级存在性探测命中，已恢复本地→远端**自映射**(零远端写): "
                        + "instId={}, probeActivity={}, remoteActivityInst={}", localId, probeActivityId, probed);
                return localId;
            }
            if (verbose) {
                log.warn("[#16] 存在性探测**未命中**(实例级+活动级均无证据)：远端未知该实例，拒绝盲目补建(避免重复远端实例): "
                        + "instId={}, probeActivity={}, definition={} → 调用方应按远端不可用降级",
                        localId, probeActivityId, instance.getDefinitionId());
            } else {
                log.debug("[#16] 惰性探测未命中(保持显式失败语义): instId={}, probeActivity={}",
                        localId, probeActivityId);
            }
        } catch (Exception e) {
            log.debug("[#16] 存在性探测异常: instId={}, err={}", localId, e.getMessage());
        }
        return null;
    }

    /**
     * 在远程BPM创建流程实例 - 远程持久化（对齐 WorkflowClientService.newProcess）。
     *
     * <p>架构原则：本地运算+远程持久化</p>
     * <ul>
     *   <li>本地：SkillFlowEngine 创建 ProcessInstance，执行所有流程逻辑</li>
     *   <li>远程：aiserver 创建 EIProcessInst/EIActivityInst（持久化落盘）</li>
     * </ul>
     *
     * <p>流程实例创建是纯状态操作（对齐 bpm-web WorkflowEngine.newProcess），
     * 初始上下文数据由 VFS 引擎独立保存 (vfsSave)。</p>
     * <p>★★ 2026-08-08: 添加重试机制和降级日志</p>
     */
    public ProcessInst createRemoteProcessInstance(ProcessInstance instance, ProcessDefinition definition) {
        if (workflowBridge == null) {
            throw new RuntimeException("RemotePersistenceDelegator: workflowBridge为null, 无法创建远程流程实例");
        }

        try {
            String processDefId = definition.getDefinitionId();
            String processInstName = instance.getInstanceId();

            ProcessInst processInst = newProcessWithStartNodeRetry(instance, processDefId, processInstName);

            if (processInst == null) {
                throw new RuntimeException("远程newProcess返回null: processDefId=" + processDefId
                        + ", 本地实例=" + instance.getInstanceId());
            }
            String remoteProcessInstId = processInst.getProcessInstId();
            if (remoteProcessInstId == null) {
                throw new RuntimeException("远程newProcess返回的ProcessInst缺少processInstId: 本地实例="
                        + instance.getInstanceId());
            }

            localToRemoteInstId.put(instance.getInstanceId(), remoteProcessInstId);
            log.info("[RemotePersistenceDelegator] Created remote process instance: local={}, remote={}",
                    instance.getInstanceId(), remoteProcessInstId);

            // VFS引擎：独立保存初始上下文（非致命）
            if (instance.getContext() != null && !instance.getContext().isEmpty()) {
                Map<String, Object> contextData = new HashMap<>(instance.getContext());
                contextData.put("localInstanceId", instance.getInstanceId());
                contextData.put("definitionId", processDefId);
                try {
                    boolean vfsOk = workflowBridge.vfsSave(remoteProcessInstId, null, contextData);
                    if (!vfsOk) {
                        log.warn("[RemotePersistenceDelegator] Initial VFS save failed (non-fatal): processInstId={}",
                                remoteProcessInstId);
                    }
                } catch (Exception e) {
                    log.warn("[RemotePersistenceDelegator] Initial VFS save failed (non-fatal): {}", e.getMessage());
                }
            }

            return processInst;
        } catch (Exception e) {
            throw new RuntimeException("创建远程流程实例失败: " + instance.getInstanceId() + " — " + e.getMessage(), e);
        }
    }

    /**
     * ★ 2026-11-02（P0 首启竞态）：远端定义注册是异步的（`flow-remote-reg` 线程），
     * 立即 `newProcess` 时偶发 `processDef def error not found startNode`（实测首启 500、重试成功）。
     *
     * <p>策略：识别 startNode 未就绪错误 → 1s×8 重试（优先给注册线程时间）；其它错误沿用原 3 次重试。</p>
     */
    private ProcessInst newProcessWithStartNodeRetry(ProcessInstance instance, String processDefId,
                                                     String processInstName) {
        Exception last = null;
        /**
         * ★ 2026-11-16（S2 修复）：**发起人兜底从实例上下文再取一次**。
         *
         * <p>现象：`scene/start?userId=xxx` 返回 200 且实例创建成功，但 `RT_ACTIVITY_PERSON`
         * 的 SPONSOR/PERFORMER 落成 `app_admin`，真实用户待办为 0。</p>
         *
         * <p>根因链：`instance.getUserId()` 为 null（上游 `ProcessInstance.builder().userId(...)`
         * 取值键未命中）→ 桥接 `newProcess(..., null)` → bpm 侧 `fillInUserID` 判定"无显式主体"
         * → 回落 JDS 会话身份 `app_admin`。</p>
         *
         * <p>本处不改上层语义，只做**防御性二次取值**（userId → _userId → ownerUserId），
         * 命中即用真实发起人；仍为空才交由桥接回落（并保留其告警），避免"静默冒名"。</p>
         */
        String starterId = instance.getUserId();
        if (starterId == null || starterId.trim().isEmpty()) {
            Map<String, Object> ic = instance.getContext();
            if (ic != null) {
                for (String k : new String[]{"userId", "_userId", "ownerUserId", "starterId"}) {
                    Object v = ic.get(k);
                    if (v != null && !String.valueOf(v).trim().isEmpty()) {
                        starterId = String.valueOf(v).trim();
                        break;
                    }
                }
            }
            if (starterId != null && !starterId.isEmpty()) {
                log.info("[RemotePersistenceDelegator] 发起人由实例上下文补齐: inst={}, starter={}",
                        instance.getInstanceId(), starterId);
            } else {
                log.warn("[RemotePersistenceDelegator] 发起人缺失（实例与上下文均无 userId）: inst={}, def={}",
                        instance.getInstanceId(), processDefId);
            }
        }
        for (int attempt = 1; attempt <= 8; attempt++) {
            try {
                return workflowBridge.newProcess(processDefId, processInstName, starterId);
            } catch (Exception e) {
                last = e;
                if (!isStartNodeNotReady(e) || attempt >= 8) {
                    throw new RuntimeException(e.getMessage(), e);
                }
                log.warn("[RemotePersistenceDelegator] 远端 startNode 未就绪，等待注册后重试({}/8): "
                        + "processDefId={}, instance={}, err={}", attempt, processDefId,
                        instance.getInstanceId(), e.getMessage());
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("等待远端流程定义注册被中断", ie);
                }
            }
        }
        throw new RuntimeException(last != null ? last.getMessage() : "newProcess失败", last);
    }

    private static boolean isStartNodeNotReady(Throwable e) {
        Throwable cur = e;
        while (cur != null) {
            String msg = cur.getMessage();
            if (msg != null && (msg.contains("not found startNode") || msg.contains("startNode"))) {
                return true;
            }
            cur = cur.getCause();
        }
        return false;
    }

    /**
     * ★ 2.5(2026-09-06) 断链修复: 获取/创建实例级"本地活动→远端活动实例"映射（与 RouteToEngine.getRemoteActivityInstId 同源）。
     */
    @SuppressWarnings("unchecked")
    private Map<String, String> getOrCreateActMap(ProcessInstance instance) {
        Map<String, Object> ctx = instance.getContext();
        Object mapping = ctx.get("_remoteActivityInstMap");
        if (mapping instanceof Map) {
            return (Map<String, String>) mapping;
        }
        Map<String, String> actMap = new ConcurrentHashMap<>();
        ctx.put("_remoteActivityInstMap", actMap);
        return actMap;
    }

    /**
     * ★ 2.5(2026-09-06) 断链修复: 登记起始活动映射（startExecution 创建远端实例后调用）。
     * <p>查询远端起始活动实例并写入 instance.context，使首次 delegateRouteToRemote 能定位 from 活动
     * （此前映射全仓无写点，活动级远端 routeTo 被静默跳过或本地 ID 冒充远端实例 ID）。</p>
     */
    public void registerStartActivityMapping(ProcessInstance instance, ProcessDefinition definition) {
        if (workflowBridge == null || instance == null || definition == null) {
            return;
        }
        String remoteProcessInstId = localToRemoteInstId.get(instance.getInstanceId());
        if (remoteProcessInstId == null) {
            log.warn("[RemotePersistenceDelegator] registerStartActivityMapping skipped: 本地实例未注册远端, instance={}",
                    instance.getInstanceId());
            return;
        }
        String startActivityId = resolveStartActivityId(definition);
        if (startActivityId == null) {
            // ★ 2026-09-12(③): 原先此处**静默 return** —— 实测 free-flow 起始映射始终未登记且无任何日志，
            //   根因不可见。现显式 WARN（含活动数），保证"映射缺失"一定可观测。
            java.util.List<net.ooder.scene.flow.definition.ActivityDefinition> acts = null;
            try { acts = definition.getAllActivities(); } catch (Exception ignore) { /* 回退下方计数 */ }
            if (acts == null) acts = definition.getActivities();
            log.warn("[RemotePersistenceDelegator] 起始活动映射**跳过**(无法解析起始活动ID): definition={}, activities={}, instance={}",
                    definition.getDefinitionId(), acts == null ? -1 : acts.size(), instance.getInstanceId());
            return;
        }
        try {
            String remoteStartAct = lookupRemoteActivityInstId(instance, remoteProcessInstId,
                    startActivityId, definition.getDefinitionId());
            if (remoteStartAct != null && !remoteStartAct.isEmpty()) {
                getOrCreateActMap(instance).put(startActivityId, remoteStartAct);
                log.info("[RemotePersistenceDelegator] 登记起始活动映射: local={}, remote={}, instance={}",
                        startActivityId, remoteStartAct, instance.getInstanceId());
            } else {
                // ★ 2026-09-12(③): 由 debug 提升为 WARN —— 该映射缺失会使后续活动级远端镜像全链静默失效
                //   （实测: free-flow 直启后无任何远端活动实例 → H2H 转办降级）。
                log.warn("[RemotePersistenceDelegator] 起始活动映射**未命中**(远端无该活动实例): activityDefId={}, instance={}, remotePid={}",
                        startActivityId, instance.getInstanceId(), remoteProcessInstId);
            }
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] 起始活动映射登记失败(非致命): activity={}, error={}",
                    startActivityId, e.getMessage());
        }
    }

    /**
     * ★ 2026-09-12（③）：**确保某本地活动在远端引擎有活动实例并登记映射**。
     *
     * <p>为什么需要：H2H 转办（BPM `transferActivity`）的前置条件是能定位**远端活动实例 ID**；
     * 而本地执行的流程只有"起始活动"映射（{@link #registerStartActivityMapping}），
     * 其余活动在 `_remoteActivityInstMap` 中缺失 → 转办只能降级为路由语义（活动被 COMPLETED，受托人无待办）。</p>
     *
     * <p>解析顺序：① 现有映射 → ② 按 `<activityDefId>` 直查 → ③ 按 `<processDefId>__<activityDefId>`
     * （引擎侧的命名空间形态，如 `free-flow__activity_start`）回退查询。命中即登记并返回；均未命中返回 null
     * （由调用方决定降级语义，**不静默**）。</p>
     *
     * @param instance    本地流程实例（须已注册远端映射）
     * @param activityDefId 本地活动定义 ID
     * @param processDefId  流程定义 ID（用于命名空间回退；可空）
     * @return 远端活动实例 ID；无法定位时返回 null
     */
    public String ensureRemoteActivityMapping(ProcessInstance instance, String activityDefId, String processDefId) {
        if (workflowBridge == null || instance == null || activityDefId == null || activityDefId.isEmpty()) {
            return null;
        }
        java.util.Map<String, String> actMap = getOrCreateActMap(instance);
        String existing = actMap.get(activityDefId);
        if (existing != null && !existing.isEmpty()) {
            return existing;
        }
        String remoteProcessInstId = localToRemoteInstId.get(instance.getInstanceId());
        if (remoteProcessInstId == null) {
            log.warn("[RemotePersistenceDelegator] ensureRemoteActivityMapping: 本地实例未注册远端, instance={}, activity={}",
                    instance.getInstanceId(), activityDefId);
            return null;
        }
        try {
            String remote = lookupRemoteActivityInstId(instance, remoteProcessInstId, activityDefId, processDefId);
            if (remote != null && !remote.isEmpty()) {
                actMap.put(activityDefId, remote);
                log.info("[RemotePersistenceDelegator] 登记活动映射(③ 惰性): local={}, remote={}, instance={}",
                        activityDefId, remote, instance.getInstanceId());
                return remote;
            }
            // ★ 2026-09-12（③ 完整形态）：**主动镜像创建** —— 远端没有该活动实例时，
            //   以"远端已存在的锚点活动"为 from 调一次远端 routeTo，使远端生成目标活动实例（含其办理人行），
            //   再回查并登记映射。这是 H2H 转办（transferActivity）能定位远端活动实例的唯一途径。
            String anchor = findRemoteAnchorActivity(instance, remoteProcessInstId, processDefId);
            if (anchor == null || anchor.isEmpty()) {
                log.warn("[RemotePersistenceDelegator] 主动镜像创建**放弃**(无远端锚点活动): activity={}, instance={}",
                        activityDefId, instance.getInstanceId());
                return null;
            }
            String namespacedTarget = namespacedActivityDefId(processDefId, activityDefId);
            boolean ok = false;
            try {
                final String from = anchor;
                ok = executeWithRetry(instance.getInstanceId(), "routeTo",
                        () -> workflowBridge.routeTo(from, namespacedTarget, instance.getUserId()));
                if (!ok && !namespacedTarget.equals(activityDefId)) {
                    ok = executeWithRetry(instance.getInstanceId(), "routeTo",
                            () -> workflowBridge.routeTo(from, activityDefId, instance.getUserId()));
                }
            } catch (Exception e) {
                log.warn("[RemotePersistenceDelegator] 主动镜像 routeTo 异常(非致命): activity={}, anchor={}, err={}",
                        activityDefId, anchor, e.getMessage());
            }
            log.info("[RemotePersistenceDelegator] 主动镜像创建远端活动实例(③): from={}, to={}, ok={}, instance={}",
                    anchor, namespacedTarget, ok, instance.getInstanceId());
            if (ok) {
                String created = lookupRemoteActivityInstId(instance, remoteProcessInstId, activityDefId, processDefId);
                if (created != null && !created.isEmpty()) {
                    actMap.put(activityDefId, created);
                    log.info("[RemotePersistenceDelegator] ★ 主动镜像创建成功并登记活动映射: local={}, remote={}, instance={}",
                            activityDefId, created, instance.getInstanceId());
                    return created;
                }
            }
            log.warn("[RemotePersistenceDelegator] ensureRemoteActivityMapping**未命中**(远端无该活动实例且镜像创建未成功): "
                    + "activity={}, instance={}, remotePid={} → 调用方应走本地降级语义",
                    activityDefId, instance.getInstanceId(), remoteProcessInstId);
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] ensureRemoteActivityMapping 异常(非致命): activity={}, error={}",
                    activityDefId, e.getMessage());
        }
        return null;
    }

    /**
     * ★ 2026-09-12（③）：解析**远端锚点活动实例**（主动镜像创建时的 routeTo 起点）。
     *
     * <p>优先级：① 已登记映射中的起始活动（键含 `start`）→ ② 按 `<processDefId>__activity_start` 回查远端
     * → ③ 已登记映射中的任意一个。</p>
     */
    private String findRemoteAnchorActivity(ProcessInstance instance, String remoteProcessInstId, String processDefId)
            throws Exception {
        java.util.Map<String, String> actMap = getOrCreateActMap(instance);
        for (java.util.Map.Entry<String, String> e : actMap.entrySet()) {
            String k = e.getKey() == null ? "" : e.getKey().toLowerCase();
            if (k.contains("start") && e.getValue() != null && !e.getValue().isEmpty()) {
                return e.getValue();
            }
        }
        if (processDefId != null && !processDefId.isEmpty()) {
            String localStart = "activity_start";
            String nsStart = namespacedActivityDefId(processDefId, localStart);
            String byNs = executeWithRetry(instance.getInstanceId(), "getRemoteActivityInstId",
                    () -> workflowBridge.getRemoteActivityInstId(remoteProcessInstId, nsStart, instance.getUserId()));
            if (byNs != null && !byNs.isEmpty()) {
                // ★ 方案1: 映射键与装载后本地活动 ID 同口径（命名空间形态）
                actMap.put(nsStart, byNs);
                log.info("[RemotePersistenceDelegator] 锚点活动按命名空间命中: {} → {}", nsStart, byNs);
                return byNs;
            }
        }
        for (String v : actMap.values()) {
            if (v != null && !v.isEmpty()) {
                return v;
            }
        }
        return null;
    }

    /**
     * ★ 方案1(2026-09-12): 构造远端活动定义 ID 的命名空间形态 {@code <processDefId>__<localId>}。
     * <b>幂等</b> —— 装载器（{@code VfsFlowDefinitionLoader}）已按同口径加前缀后，此处不可重复拼接。
     */
    private static String namespacedActivityDefId(String processDefId, String activityDefId) {
        if (processDefId == null || processDefId.isEmpty() || activityDefId == null || activityDefId.isEmpty()) {
            return activityDefId;
        }
        String prefix = processDefId + "__";
        return activityDefId.startsWith(prefix) ? activityDefId : prefix + activityDefId;
    }

    /**
     * ★ 2026-09-12（③）：查询远端活动实例 ID（支持引擎命名空间回退）。
     * 先按本地 ID 直查，未命中再试 `<processDefId>__<activityDefId>`（引擎实测活动定义形如 `free-flow__activity_start`）。
     *
     * <p>内部经 {@link #executeWithRetry} 调用远端桥（checked exception）→ 由调用方 try/catch 收敛为降级。</p>
     */
    private String lookupRemoteActivityInstId(ProcessInstance instance, String remoteProcessInstId,
                                              String activityDefId, String processDefId) throws Exception {
        String remote = executeWithRetry(instance.getInstanceId(), "getRemoteActivityInstId",
                () -> workflowBridge.getRemoteActivityInstId(remoteProcessInstId, activityDefId, instance.getUserId()));
        if (remote != null && !remote.isEmpty()) {
            return remote;
        }
        if (processDefId != null && !processDefId.isEmpty()) {
            String namespaced = namespacedActivityDefId(processDefId, activityDefId);
            String byNs = executeWithRetry(instance.getInstanceId(), "getRemoteActivityInstId",
                    () -> workflowBridge.getRemoteActivityInstId(remoteProcessInstId, namespaced, instance.getUserId()));
            if (byNs != null && !byNs.isEmpty()) {
                log.info("[RemotePersistenceDelegator] 远端活动实例按命名空间命中: {} → {}", namespaced, byNs);
                return byNs;
            }
        }
        /**
         * ★ 2026-11-16（O2 收口卡点 · 远端映射兜底）：远端 {@code listUnfinishedActivityDefIds} 已明确
         * 该活动仍未完成，但按 {@code (pid, defId, userId)} 查不到活动实例 —— 远端 HUMAN 行常因
         * "尚未绑定办理人 / 办理人不是当前用户"而按 userId 过滤落空，于是本地归档被 O2 拒绝
         * （日志：{@code O2 拒绝收口 completeProcessInst(HUMAN 活动未完成/未创建)}，
         * 结果是本地 ARCHIVED、远端永久 RUNNING）。
         *
         * <p>这里补一次**不带办理人过滤**的纯查询（null userId）；命中即可正常 endTask 收口，
         * 未命中/远端不支持 null 时保持原语义（返回 null，O2 护栏不变）。只增查询，不改判定。</p>
         */
        String byNoUser = tryResolveRemoteActInst(instance, remoteProcessInstId, activityDefId);
        if (byNoUser != null && !byNoUser.isEmpty()) {
            log.info("[RemotePersistenceDelegator] 远端活动实例按无办理人命中: activity={} → {}", activityDefId, byNoUser);
            return byNoUser;
        }
        if (processDefId != null && !processDefId.isEmpty()) {
            String namespaced = namespacedActivityDefId(processDefId, activityDefId);
            String nsNoUser = tryResolveRemoteActInst(instance, remoteProcessInstId, namespaced);
            if (nsNoUser != null && !nsNoUser.isEmpty()) {
                log.info("[RemotePersistenceDelegator] 远端活动实例按命名空间+无办理人命中: {} → {}", namespaced, nsNoUser);
                return nsNoUser;
            }
        }
        return null;
    }

    /** 不带办理人过滤的远端活动实例查询（异常/不支持 ⇒ null，不抛出）。 */
    private String tryResolveRemoteActInst(ProcessInstance instance, String remoteProcessInstId, String activityDefId) {
        try {
            return executeWithRetry(instance.getInstanceId(), "getRemoteActivityInstId",
                    () -> workflowBridge.getRemoteActivityInstId(remoteProcessInstId, activityDefId, null));
        } catch (Exception e) {
            log.debug("[RemotePersistenceDelegator] 远端活动实例(null-user)查询失败: activity={}, err={}",
                    activityDefId, e.getMessage());
            return null;
        }
    }

    /**
     * ★ 2.5(2026-09-06) 断链修复: 解析本地定义起始活动ID（优先工程约定 "START"，否则首个活动）。
     *
     * <p>★ 2026-09-12(③) 关键修复：必须用 **`getAllActivities()`**（顶层 + 泳道内）——
     * 定义装载器把活动放入 swimLanes，**顶层 `activities` 字段为空**（装载日志用 `getAllActivities()` 打印 `activities=3`，
     * 而运行时此处用 `getActivities()` 得到 0 ⇒ 起始映射从未登记、远端活动实例链路整链失效，实测 free-flow）。
     * 与 `VfsFlowDefinitionLoader` 的装载口径对齐后，起始映射可正常登记。</p>
     */
    private String resolveStartActivityId(ProcessDefinition definition) {
        // ★ #16(2026-09-13): 空守卫 —— 再水化路径可能拿不到流程定义（如定义未加载），
        //   此前直接解引用会 NPE 并中断恢复。
        if (definition == null) {
            return null;
        }
        java.util.List<net.ooder.scene.flow.definition.ActivityDefinition> activities = null;
        try {
            activities = definition.getAllActivities();
        } catch (Exception e) {
            log.debug("[RemotePersistenceDelegator] getAllActivities 不可用, 回退 getActivities: {}", e.getMessage());
        }
        if (activities == null || activities.isEmpty()) {
            activities = definition.getActivities();
        }
        if (activities == null || activities.isEmpty()) {
            return null;
        }
        for (net.ooder.scene.flow.definition.ActivityDefinition act : activities) {
            if ("START".equals(act.getActivityId())) {
                return act.getActivityId();
            }
        }
        return activities.get(0).getActivityId();
    }

    /**
     * 委托远程 routeTo - 远程持久化流程状态变更。
     *
     * <p>架构原则：本地运算+远程持久化</p>
     * <ul>
     *   <li>本地：SkillFlowEngine 完成条件计算(evaluateCondition)和路由决策(routeTransitions)</li>
     *   <li>远程：aiserver 执行 routeTo 持久化状态变更（写入 EI* 表）</li>
     * </ul>
     *
     * <p>多引擎分离（对齐 WorkflowClientServiceImpl.routeTo）：</p>
     * <ol>
     *   <li>workflowEngine.routeTo() → 远程流程状态持久化（本方法）</li>
     *   <li>vfsSave() → 远程 VFS 上下文持久化（{@link #delegateVfsSave}）</li>
     * </ol>
     * <p>★★ 2026-08-08: 使用新getRemoteInstanceIdOrNull签名和重试机制</p>
     */
    public void delegateRouteToRemote(ProcessInstance instance, String fromActivityId,
                                      String toActivityId, Map<String, Object> context) {
        String remoteProcessInstId = getRequiredRemoteInstanceId(instance, "delegateRouteToRemote");

        // ★ 2.5(2026-09-06): 统一读取 instance.context 活动映射（与 RouteToEngine 同源）
        Map<String, String> actMap = getOrCreateActMap(instance);
        String fromRemoteActInstId = actMap.get(fromActivityId);
        if (fromRemoteActInstId == null) {
            log.warn("[RemotePersistenceDelegator] No remote activity inst for {}, skipping remote routeTo (instance={})",
                    fromActivityId, instance.getInstanceId());
            return;
        }

        // 流程引擎：routeTo - 仅处理流程状态流转，带重试
        try {
            executeWithRetry(instance.getInstanceId(), "routeTo",
                    () -> {
                        boolean success = workflowBridge.routeTo(
                                fromRemoteActInstId, toActivityId, instance.getUserId());
                        if (success) {
                            log.debug("[RemotePersistenceDelegator] Remote routeTo: {}→{} (remote: {}→{})",
                                    fromActivityId, toActivityId, fromRemoteActInstId, toActivityId);
                        }
                        return success;
                    });
        } catch (Exception e) {
            throw new RuntimeException("远程routeTo失败: 本地实例=" + instance.getInstanceId()
                    + ", from=" + fromActivityId + ", to=" + toActivityId + " — " + e.getMessage(), e);
        }

        // ★ 2.5(2026-09-06): routeTo 成功后登记目标活动映射，供下一次 delegateRouteToRemote 定位
        try {
            String remoteNewAct = executeWithRetry(instance.getInstanceId(), "getRemoteActivityInstId",
                    () -> workflowBridge.getRemoteActivityInstId(remoteProcessInstId, toActivityId, instance.getUserId()));
            if (remoteNewAct != null && !remoteNewAct.isEmpty()) {
                getOrCreateActMap(instance).put(toActivityId, remoteNewAct);
                log.info("[RemotePersistenceDelegator] 登记路由目标活动映射: local={}, remote={}, instance={}",
                        toActivityId, remoteNewAct, instance.getInstanceId());
            } else {
                log.debug("[RemotePersistenceDelegator] 路由目标活动查询未命中: activityDefId={}, instance={}",
                        toActivityId, instance.getInstanceId());
            }
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] 路由目标活动映射登记失败(非致命): activity={}, error={}",
                    toActivityId, e.getMessage());
        }

        // VFS引擎：保存上下文数据 - 独立于流程路由
        delegateVfsSave(instance, fromActivityId, context);
    }

    /**
     * VFS 引擎：保存活动上下文到远程 - 对齐 fileEngine.saveActivityHistoryInst。
     * 与流程路由解耦，独立处理业务数据。
     * <p>★★ 2026-08-08: 使用新getRemoteInstanceIdOrNull签名，记录vfsSave stub降级</p>
     */
    public void delegateVfsSave(ProcessInstance instance, String activityDefId, Map<String, Object> context) {
        String remoteProcessInstId = getRequiredRemoteInstanceId(instance, "delegateVfsSave");

        // 加载本地VFS上下文（通过ContextLayerManager读取WORKING层）
        Map<String, Object> vfsContext = contextLayerManager.readActivityLayer(
                instance.getInstanceId(), activityDefId, ContextLayer.WORKING);
        Map<String, Object> contextData = new HashMap<>();
        if (vfsContext != null && !vfsContext.isEmpty()) {
            contextData.putAll(vfsContext);
        } else if (context != null) {
            contextData.putAll(context);
        }
        contextData.put("localInstanceId", instance.getInstanceId());

        if (!contextData.isEmpty()) {
            boolean vfsSuccess = workflowBridge.vfsSave(
                    remoteProcessInstId, activityDefId, contextData);
            if (vfsSuccess) {
                log.debug("[RemotePersistenceDelegator] VFS saved context: process={}, activity={}, keys={}",
                        remoteProcessInstId, activityDefId, contextData.keySet().size());
            } else {
                throw new RuntimeException("远程vfsSave返回false: processInstId=" + remoteProcessInstId
                        + ", activity=" + activityDefId + ", 本地实例=" + instance.getInstanceId());
            }
        }
    }

    // ==================== ★★★ #16（2026-09-13）：重启后再水化实例的远端映射恢复 ====================

    /**
     * ★★★ #16（2026-09-13）：为**再水化（重启后由持久化快照重建）**的实例恢复
     * 本地→远端实例映射，**存在性探测优先，绝不盲目补建**。
     *
     * <h4>问题</h4>
     * <p>{@link #localToRemoteInstId} 是**纯内存映射表**（进程私有），重启即失。
     * 而 B5 再水化只重建本地实例图，**不恢复该映射** → 之后任何 {@code delegate*}
     * 都会命中 {@link #getRequiredRemoteInstanceId} 抛出
     * "远程实例不存在: … (请先调用createRemoteProcessInstance)"，
     * 导致"重启后恢复"停在 resume 起步阶段（B5 E2E 实测）。</p>
     *
     * <h4>为什么不能直接补建</h4>
     * <p>远端实例在 {@code startExecution} 阶段已由 {@code newProcess} 创建过，
     * 补建会产生**重复远端流程实例**（用户待办出现两条、RT_* 表分叉）。</p>
     *
     * <h4>本方法的探测依据</h4>
     * <p>远端实例 id 与**本地实例 id 同体**（{@code startExecution} 中
     * {@code createInstance(def, ctx, remoteInstId)} + {@code updateLocalInstIdMapping(tempId, remoteInstId)}
     * 形成自映射 {@code remoteInstId → remoteInstId}）。故用
     * {@code getRemoteActivityInstId(localId, 当前活动)} 探测：
     * <b>能查到该实例的当前活动实例 ⇒ 远端已知此实例</b>，直接恢复自映射即可（零远端写）。</p>
     *
     * <h4>策略</h4>
     * <ol>
     *   <li>已有映射 → 直接返回；</li>
     *   <li>探测命中 → 写入自映射；</li>
     *   <li>探测未命中 → 记 WARN 并返回 null，**不补建**（由调用方按"远端不可用"降级，
     *       避免重复实例；如需补建须由显式运维动作触发）。</li>
     * </ol>
     *
     * @return 远端流程实例 ID；无法确认时返回 null
     */
    public String ensureRemoteMappingForRehydrated(ProcessInstance instance, ProcessDefinition definition) {
        if (instance == null || instance.getInstanceId() == null) {
            return null;
        }
        // 优先用当前活动探测；为空时回退到定义的起始活动
        String fallback = instance.getCurrentActivityId() == null ? resolveStartActivityId(definition) : null;
        return probeAndRestoreMapping(instance, fallback, true);
    }

    /**
     * Phase2: 委托远程 routeBack - 回退路由。
     * <p>
     * TODO(refactor): 当前 0 调用点。Phase2 设计意图保留，待 BACKWARD 路由远程持久化需求上线时接线。
     * <p>★★ 2026-08-08: 使用新getRemoteInstanceIdOrNull签名</p>
     */
    public void delegateRouteBackToRemote(ProcessInstance instance, String fromActivityId, String toHistoryId) {
        String remoteProcessInstId = getRequiredRemoteInstanceId(instance, "delegateRouteBackToRemote");

        // ★ 2.5(2026-09-06): 统一读取 instance.context 活动映射（与 RouteToEngine 同源）
        Map<String, String> actMap = getOrCreateActMap(instance);
        String fromRemoteActInstId = actMap.get(fromActivityId);
        if (fromRemoteActInstId == null) {
            throw new RuntimeException("远程活动实例不存在: 本地活动=" + fromActivityId
                    + ", 本地实例=" + instance.getInstanceId());
        }

        boolean success = workflowBridge.routeBack(
                fromRemoteActInstId, toHistoryId, instance.getUserId());

        if (success) {
            log.info("[RemotePersistenceDelegator] Remote routeBack: {}→history({})", fromActivityId, toHistoryId);
        } else {
            throw new RuntimeException("远程routeBack失败: fromActivityInstId=" + fromRemoteActInstId
                    + ", toHistoryId=" + toHistoryId + ", 本地实例=" + instance.getInstanceId());
        }
    }

    /**
     * Phase2: 委托远程 completeProcessInst - 流程完成（<b>历史签名，保持二进制兼容</b>）。
     *
     * <p>仅做转发：ERROR 留痕与终态核验都在
     * {@link #delegateCompleteToRemoteChecked(ProcessInstance)} 内完成，此处丢弃返回值。</p>
     */
    public void delegateCompleteToRemote(ProcessInstance instance) {
        delegateCompleteToRemoteChecked(instance);
    }

    /**
     * Phase2: 委托远程 completeProcessInst - 流程完成。
     * <p>★★ 2026-08-08: 使用新getRemoteInstanceIdOrNull签名，添加重试和降级汇总</p>
     *
     * <p>★★★ 2026-11-06（D-W21）：**BPM 终态收口**。本地到达 END/archive 后必须把远端流程置
     * COMPLETED/ARCHIVED；此前 {@code completeProcessInst} 返回 false 时无任何日志（静默），
     * 实测表现为"本地已归档、BPM 仍 RUNNING、活动列表为空"。现在：</p>
     * <ul>
     *   <li>返回 false / 抛异常 ⇒ <b>ERROR</b>（带远端实例 id，不静默）；</li>
     *   <li>返回 true 后追加**终态核验**（getProcessInstState），非 COMPLETED/ARCHIVED 同样 ERROR。</li>
     * </ul>
     *
     * <p><b>★ R4.2 二进制兼容</b>：对外只保留历史签名
     * {@code void delegateCompleteToRemote(ProcessInstance)}；需要返回值的调用方走
     * {@link #delegateCompleteToRemoteChecked(ProcessInstance)}。jar 内可能存在未随本次重编的
     * 旧调用方，方法签名一旦改变会在运行期抛 {@code NoSuchMethodError}（R4 实测事故）。</p>
     *
     * @return true=远端已确认终态；false=完成失败或核验不一致
     */
    public boolean delegateCompleteToRemoteChecked(ProcessInstance instance) {
        String remoteProcessInstId = getRequiredRemoteInstanceId(instance, "delegateCompleteToRemote");

        // ★★★ O2(2026-11-06)：**收口护栏** —— 存在"未创建或未完成"的 HUMAN 活动时拒绝 finish 远端流程，
        //   否则 BPM 侧仍有在办 HUMAN 活动却被置 COMPLETED/ARCHIVED ⇒ 待办永不产生、实例假终态。
        //   取不到查询能力时按日志声明的降级口径放行（不影响历史行为）。
        String blockReason = checkOpenHumanActivities(instance, remoteProcessInstId);
        if (blockReason != null) {
            // ★ 2026-11-09（O2 补偿 + 短重试）：本地已到 END/archive 而远端仍有未完成 HUMAN 活动时，
            //   先按 D-W20 安全口径（待办守卫 + D-W43 键回查）做 endTask 再复查；
            //   远端状态刷新存在可见性延迟 ⇒ 3×2s 复查，仍不通过才拒绝收口
            //   （否则本地 ARCHIVED、远端永久 RUNNING，实测 bpm-demo-leave）。
            for (int attempt = 1; attempt <= SETTLE_RETRY_TIMES; attempt++) {
                settleOpenHumanActivities(instance, remoteProcessInstId);
                blockReason = checkOpenHumanActivities(instance, remoteProcessInstId);
                if (blockReason == null) {
                    log.info("[D-W20] 收口前补偿回写成功: instance={}, remote={}, attempt={}",
                            instance.getInstanceId(), remoteProcessInstId, attempt);
                    break;
                }
                if (attempt < SETTLE_RETRY_TIMES) {
                    try {
                        Thread.sleep(SETTLE_RETRY_INTERVAL_MS);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        if (blockReason != null) {
            log.error("[RemotePersistenceDelegator] ★ O2 拒绝收口 completeProcessInst(HUMAN 活动未完成/未创建): "
                            + "本地实例={}, remote={}, 原因={}",
                    instance.getInstanceId(), remoteProcessInstId, blockReason);
            // ★ 2026-11-09（O2 异步补收口）：同步重试仍未通过时延迟再补一次 completeProcessInst，
            //   覆盖"检查时远端活动尚未刷成终态"的时序竞争（本地归档已完成，不能回滚）。
            scheduleAsyncRemoteCompletion(instance, remoteProcessInstId);
            return false;
        }

        boolean success;
        try {
            success = executeWithRetry(instance.getInstanceId(), "completeProcessInst",
                    () -> workflowBridge.completeProcessInst(remoteProcessInstId));
        } catch (Exception e) {
            log.error("[RemotePersistenceDelegator] ★ D-W21 远程 completeProcessInst **失败**(BPM 终态未收口): "
                            + "本地实例={}, remote={}, err={}",
                    instance.getInstanceId(), remoteProcessInstId, e.getMessage(), e);
            throw new RuntimeException("远程completeProcessInst失败: 本地实例=" + instance.getInstanceId()
                    + ", remote=" + remoteProcessInstId + " — " + e.getMessage(), e);
        }
        if (!success) {
            log.error("[RemotePersistenceDelegator] ★ D-W21 远程 completeProcessInst **返回失败**(BPM 终态未收口): "
                            + "本地实例={}, remote={}",
                    instance.getInstanceId(), remoteProcessInstId);
            return false;
        }
        log.info("[RemotePersistenceDelegator] Remote process completed: local={}, remote={}",
                instance.getInstanceId(), remoteProcessInstId);

        // ★ D-W21 终态核验：complete 返回 true 不等于 BPM 侧已落终态（历史上有 success=true 但 state=RUNNING）。
        try {
            String state = workflowBridge.getProcessInstState(remoteProcessInstId);
            if (state != null && !state.isEmpty()) {
                net.ooder.bpm.enums.ProcessStatus st = net.ooder.bpm.enums.ProcessStatus.fromValue(state);
                if (st != net.ooder.bpm.enums.ProcessStatus.COMPLETED
                        && st != net.ooder.bpm.enums.ProcessStatus.ARCHIVED) {
                    log.error("[RemotePersistenceDelegator] ★ D-W21 completeProcessInst 返回成功但 BPM 状态仍为 {}"
                                    + "(期望 COMPLETED/ARCHIVED, 终态未收口): 本地实例={}, remote={}",
                            state, instance.getInstanceId(), remoteProcessInstId);
                    return false;
                }
            }
            log.info("[RemotePersistenceDelegator] ★ D-W21 BPM 终态核验通过: local={}, remote={}, state={}",
                    instance.getInstanceId(), remoteProcessInstId, state);
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] D-W21 终态核验异常(不回退成功结论): remote={}, err={}",
                    remoteProcessInstId, e.getMessage());
        }
        return true;
    }

    /**
     * ★ 2026-11-09（O2 补偿）：收口前对远端未完成活动做 endTask。
     *
     * <p>背景：{@link #completeRemoteActivityIfActive} 历史上只在离开 START 时被调用，
     * HUMAN 环节完成后不做远端回写；本地走到 END/archive 时，O2 护栏看到
     * 「远端仍有未完成活动」直接拒绝收口 ⇒ 本地 ARCHIVED、远端永久 RUNNING。</p>
     *
     * <p>这里在拒绝前补一次 endTask，复用 D-W20 的待办守卫（有 ASSIGNED/ACCEPTED 则拒绝，
     * 不抹除人工待办）与 D-W43 的键回查（只完成当前活动行）。失败保持原拒绝语义。</p>
     *
     * @return true=至少尝试过一次回写
     */
    private boolean settleOpenHumanActivities(ProcessInstance instance, String remoteProcessInstId) {
        if (workflowBridge == null || instance == null
                || remoteProcessInstId == null || remoteProcessInstId.isEmpty()) {
            return false;
        }
        List<String> unfinished;
        try {
            unfinished = workflowBridge.listUnfinishedActivityDefIds(remoteProcessInstId);
        } catch (Exception e) {
            log.warn("[D-W20] 收口前补偿回写跳过(未完成活动查询异常): instance={}, remote={}, err={}",
                    instance.getInstanceId(), remoteProcessInstId, e.getMessage());
            return false;
        }
        if (unfinished == null || unfinished.isEmpty()) {
            return false;
        }
        ProcessDefinition definition = loadDefinitionForCheck(instance.getDefinitionId());
        boolean attempted = false;
        for (String defId : unfinished) {
            if (defId == null || defId.trim().isEmpty()) {
                continue;
            }
            boolean ok = completeRemoteActivityIfActive(instance, defId, definition);
            attempted = true;
            log.info("[D-W20] 收口前补偿回写: instance={}, activity={}, ok={}, 未完成活动={}",
                    instance.getInstanceId(), defId, ok, unfinished);
        }
        return attempted;
    }

    /**
     * ★ 2026-11-09（O2 异步补收口）：同步重试仍被 O2 拒绝时，延迟再尝试
     * settle + completeProcessInst，覆盖"检查时远端活动尚未刷成终态"的时序竞争。
     * 同一实例同时只允许一个异步任务。
     */
    private void scheduleAsyncRemoteCompletion(ProcessInstance instance, String remoteProcessInstId) {
        if (workflowBridge == null || instance == null
                || remoteProcessInstId == null || remoteProcessInstId.isEmpty()) {
            return;
        }
        final String key = instance.getInstanceId();
        if (key == null || !asyncCompletionInFlight.add(key)) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            try {
                Thread.sleep(ASYNC_COMPLETION_DELAY_MS);
                for (int attempt = 1; attempt <= ASYNC_COMPLETION_ATTEMPTS; attempt++) {
                    // 先做 endTask 补偿；远端活动列表存在可见性延迟（实测 endTask ok=true 后
                    // listUnfinishedActivityDefIds 仍返回旧集合），不能以它作为收口的唯一前置。
                    settleOpenHumanActivities(instance, remoteProcessInstId);
                    Thread.sleep(ASYNC_COMPLETION_SETTLE_WAIT_MS);
                    // completeProcessInst 由 BPM 侧负责最终校验（仍有人工活动未完成时会失败），
                    // 本地 O2 护栏已在同步阶段拒绝过，这里只做兜底重试。
                    boolean ok = workflowBridge.completeProcessInst(remoteProcessInstId);
                    log.info("[RemotePersistenceDelegator] 异步补收口: instance={}, remote={}, attempt={}, ok={}",
                            key, remoteProcessInstId, attempt, ok);
                    if (ok) {
                        return;
                    }
                    if (attempt < ASYNC_COMPLETION_ATTEMPTS) {
                        Thread.sleep(SETTLE_RETRY_INTERVAL_MS);
                    }
                }
                log.error("[RemotePersistenceDelegator] 异步补收口仍未成功(BPM 终态未收口): instance={}, remote={}",
                        key, remoteProcessInstId);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("[RemotePersistenceDelegator] 异步补收口异常: instance={}, remote={}, err={}",
                        key, remoteProcessInstId, e.getMessage(), e);
            } finally {
                asyncCompletionInFlight.remove(key);
            }
        });
    }

    /**
     * ★★★ O2(2026-11-06)：收口护栏判定 —— 返回 null 表示可收口；非 null 为拒绝原因。
     *
     * <p><b>判定口径</b>：</p>
     * <ol>
     *   <li><b>未完成</b>：远端仍有活动实例状态 ∉ {COMPLETED, ARCHIVED}（PENDING/RUNNING 等）⇒ 拒绝；</li>
     *   <li><b>未创建</b>：<b>本地已实例化</b>的 HUMAN 活动，在远端该 activityDefId 没有任何已完成记录
     *       （远端活动历史，即 {@code getDoneList}）⇒ 拒绝。</li>
     * </ol>
     *
     * <p><b>为什么用"本地已实例化"而不是"定义里声明的全部 HUMAN"</b>：条件分支下未被走过的 HUMAN 节点
     * 在任何实例里都不会有远端记录，按定义全量校验会把所有含可选分支的流程永久卡死。取本地实际
     * 创建过的 HUMAN 活动，既不放过"本地走过但远端没建"的真漏，也不误伤未到达的分支。</p>
     *
     * <p><b>降级</b>：桥接层返回 null（不支持查询）/查询异常/取不到本地定义 ⇒ 打印 WARN 说明降级原因后放行。</p>
     */
    private String checkOpenHumanActivities(ProcessInstance instance, String remoteProcessInstId) {
        if (instance == null || workflowBridge == null
                || remoteProcessInstId == null || remoteProcessInstId.isEmpty()) {
            return null;
        }
        List<String> unfinished;
        try {
            unfinished = workflowBridge.listUnfinishedActivityDefIds(remoteProcessInstId);
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] ★ O2 降级放行：远端未完成活动查询异常 ⇒ 跳过收口护栏: "
                    + "本地实例={}, remote={}, err={}", instance.getInstanceId(), remoteProcessInstId, e.getMessage());
            return null;
        }
        if (unfinished == null) {
            log.warn("[RemotePersistenceDelegator] ★ O2 降级放行：桥接层未提供未完成活动查询(返回null) ⇒ "
                            + "无法判定『未完成/未创建』, 按历史行为直接收口: 本地实例={}, remote={}",
                    instance.getInstanceId(), remoteProcessInstId);
            return null;
        }
        if (!unfinished.isEmpty()) {
            return "远端仍有未完成活动(状态非 COMPLETED/ARCHIVED): activityDefIds=" + unfinished;
        }

        ProcessDefinition definition = loadDefinitionForCheck(instance.getDefinitionId());
        if (definition == null) {
            log.warn("[RemotePersistenceDelegator] ★ O2 降级：取不到本地流程定义(definitionId={}) ⇒ "
                            + "跳过『未创建 HUMAN 活动』判定，仅以『远端存在未完成活动』为准: 本地实例={}, remote={}",
                    instance.getDefinitionId(), instance.getInstanceId(), remoteProcessInstId);
            return null;
        }
        Set<String> completedDefIds;
        try {
            List<WorklistItem> done = workflowBridge.getDoneList(remoteProcessInstId);
            if (done == null) {
                log.warn("[RemotePersistenceDelegator] ★ O2 降级放行：远端已完成活动查询失败(null) ⇒ "
                                + "无法判定『未创建 HUMAN 活动』: 本地实例={}, remote={}",
                        instance.getInstanceId(), remoteProcessInstId);
                return null;
            }
            completedDefIds = new HashSet<>();
            for (WorklistItem item : done) {
                if (item == null || item.getActivityDefId() == null || item.getActivityDefId().isEmpty()) {
                    continue;
                }
                String defId = item.getActivityDefId();
                completedDefIds.add(defId);
                // 远端活动定义可能带引擎命名空间前缀（`<definitionId>__<activityId>`），两种形态都视为已完成
                int sep = defId.indexOf("__");
                if (sep > 0) {
                    completedDefIds.add(defId.substring(sep + 2));
                }
            }
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] ★ O2 降级放行：远端已完成活动查询异常 ⇒ 跳过『未创建』判定: "
                    + "本地实例={}, remote={}, err={}", instance.getInstanceId(), remoteProcessInstId, e.getMessage());
            return null;
        }

        List<String> missing = new ArrayList<>();
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            if (lane == null) {
                continue;
            }
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai == null || ai.getActivityId() == null || missing.contains(ai.getActivityId())) {
                    continue;
                }
                Optional<ActivityDefinition> opt = definition.findActivity(ai.getActivityId());
                if (!opt.isPresent() || opt.get().getType() == null) {
                    continue;
                }
                if (!ActivityType.HUMAN.matches(opt.get().getType().name())) {
                    continue;
                }
                if (completedDefIds.contains(ai.getActivityId())) {
                    continue;
                }
                missing.add(ai.getActivityId());
            }
        }
        if (!missing.isEmpty()) {
            return "本地已实例化但远端无任何已完成记录的 HUMAN 活动: activityDefIds=" + missing;
        }
        return null;
    }

    /** ★ O2(2026-11-06)：护栏专用本地定义加载（可选装配，失败即降级返回 null）。 */
    private ProcessDefinition loadDefinitionForCheck(String definitionId) {
        if (definitionRepository == null || definitionId == null || definitionId.isEmpty()) {
            return null;
        }
        try {
            return definitionRepository.load(definitionId);
        } catch (Exception e) {
            log.warn("[RemotePersistenceDelegator] ★ O2 本地流程定义加载异常(降级): definitionId={}, err={}",
                    definitionId, e.getMessage());
            return null;
        }
    }

    /**
     * ★★★ O2(2026-11-06)：本地流程定义仓库（只读，供收口护栏判定 HUMAN 活动用）。可选装配。
     */
    @Autowired(required = false)
    private ProcessDefinitionRepository definitionRepository;

    /**
     * ★★★ 2026-11-06（R4 保护）：待办服务 —— 用于在 START 完成回写前判定"远端活动是否还有人未办完"。
     * 可选注入；未装配时按"无待办"处理（与历史行为一致），但装配后一旦查询异常按"有未完结待办"处理（fail-safe）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private net.ooder.scene.todo.TodoService todoService;

    /**
     * ★★★ 2026-11-06（R4 保护）：**硬约束** —— 若该远端活动在待办镜像中仍有未完结待办
     * （ASSIGNED / ACCEPTED，来源 {@code TaskSource.BPM_WORKFLOW}），禁止 {@code endTask}。
     *
     * <p>理由：START 通常是 SYSTEM 节点，但不能假设所有流程都这样。若某流程把 START 配成 HUMAN，
     * 直接 endTask 会把人的待办抹掉。宁可跳过并 ERROR，也不静默完成。</p>
     *
     * <p>查询异常时返回 true（fail-safe：宁可跳过）。</p>
     */
    private boolean hasActiveBpmTodo(String remoteActInstId) {
        if (todoService == null || remoteActInstId == null || remoteActInstId.isEmpty()) {
            return false;
        }
        try {
            for (net.ooder.scene.todo.TodoDTO t
                    : todoService.listByTaskSource(net.ooder.scene.todo.TaskSource.BPM_WORKFLOW)) {
                if (!remoteActInstId.equals(t.getActivityInstId()) || t.getStatus() == null) {
                    continue;
                }
                if (t.getStatus() == net.ooder.scene.todo.TodoStatus.ASSIGNED
                        || t.getStatus() == net.ooder.scene.todo.TodoStatus.ACCEPTED) {
                    log.error("[D-W20] 远端活动仍有未完结待办(ASSIGNED/ACCEPTED) ⇒ **拒绝 endTask**(防抹除人工待办): "
                                    + "remoteAct={}, todoId={}, userId={}, status={}",
                            remoteActInstId, t.getId(), t.getAssigneeId(), t.getStatus());
                    return true;
                }
            }
        } catch (Exception e) {
            log.error("[D-W20] 待办查询异常 ⇒ 按'有未完结待办'处理(fail-safe, 拒绝 endTask): remoteAct={}, err={}",
                    remoteActInstId, e.getMessage(), e);
            return true;
        }
        return false;
    }

    /**
     * ★ A2（2026-11-06）：**自动型 START** 判定 —— 定义类型为 {@code START} 且没有任何人工办理人配置。
     *
     * <p>口径：仅当 {@code config} 中 performerList/performer(s)/candidateUsers/candidateGroups/assignee(s)
     * **全部为空**时，才视为"无需人工办理的边界节点"。任一非空即按人工节点保护，不做自动收口。</p>
     */
    private boolean isAutomaticStartActivity(ProcessDefinition definition, String activityDefId) {
        if (definition == null || activityDefId == null || activityDefId.isEmpty()) {
            return false;
        }
        net.ooder.scene.flow.definition.ActivityDefinition def = definition.findActivity(activityDefId).orElse(null);
        if (def == null || def.getType() != net.ooder.bpm.metadata.enums.ActivityType.START) {
            return false;
        }
        Map<String, Object> config = def.getConfig();
        if (config == null || config.isEmpty()) {
            return true;
        }
        String[] performerKeys = {"performerList", "performers", "performer",
                "candidateUsers", "candidateGroups", "assignee", "assignees"};
        for (String key : performerKeys) {
            Object v = config.get(key);
            if (v == null) {
                continue;
            }
            if (v instanceof java.util.Collection && !((java.util.Collection<?>) v).isEmpty()) {
                return false;
            }
            if (v instanceof CharSequence && ((CharSequence) v).toString().trim().length() > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * ★ A2（2026-11-06）：自动型 START 收口前清除**未认领**待办。
     *
     * <p><b>硬约束（不许放松）</b>：只取消 {@code ASSIGNED}（未认领）；一旦存在 {@code ACCEPTED}（已认领），
     * 立即 ERROR 并返回 false —— 不取消、不 {@code endTask}，"取消也算"不成立。</p>
     */
    private boolean clearAssignedTodosForAutomaticStart(String instanceId, String activityDefId,
                                                        String remoteActInstId) {
        if (todoService == null) {
            log.error("[D-W20] 自动型 START 收口失败(待办服务未装配, 无法确认待办状态): "
                            + "instance={}, activity={}, remoteAct={}",
                    instanceId, activityDefId, remoteActInstId);
            return false;
        }
        java.util.List<net.ooder.scene.todo.TodoDTO> assigned = new java.util.ArrayList<>();
        try {
            for (net.ooder.scene.todo.TodoDTO t
                    : todoService.listByTaskSource(net.ooder.scene.todo.TaskSource.BPM_WORKFLOW)) {
                if (!remoteActInstId.equals(t.getActivityInstId()) || t.getStatus() == null) {
                    continue;
                }
                if (t.getStatus() == net.ooder.scene.todo.TodoStatus.ACCEPTED) {
                    log.error("[D-W20] 自动型 START 存在**已认领(ACCEPTED)**待办 ⇒ 拒绝收口(不取消、不 endTask): "
                                    + "instance={}, activity={}, remoteAct={}, todoId={}, user={}",
                            instanceId, activityDefId, remoteActInstId, t.getId(), t.getAssigneeId());
                    return false;
                }
                if (t.getStatus() == net.ooder.scene.todo.TodoStatus.ASSIGNED) {
                    assigned.add(t);
                }
            }
        } catch (Exception e) {
            log.error("[D-W20] 自动型 START 待办查询异常 ⇒ 拒绝收口: remoteAct={}, err={}",
                    remoteActInstId, e.getMessage(), e);
            return false;
        }
        for (net.ooder.scene.todo.TodoDTO t : assigned) {
            boolean cancelled = false;
            try {
                cancelled = todoService.cancelTodo(t.getId(),
                        "D-W20 START 自动收口：自动型 START 无办理人配置，取消未认领待办后回写 endTask");
            } catch (Exception e) {
                log.error("[D-W20] 自动型 START 取消待办异常: todoId={}, err={}", t.getId(), e.getMessage(), e);
            }
            if (!cancelled) {
                log.error("[D-W20] 自动型 START 取消失败 ⇒ 拒绝收口: instance={}, activity={}, remoteAct={}, todoId={}",
                        instanceId, activityDefId, remoteActInstId, t.getId());
                return false;
            }
            log.info("[D-W20] 自动型 START 已取消未认领待办: instance={}, activity={}, remoteAct={}, todoId={}",
                    instanceId, activityDefId, remoteActInstId, t.getId());
        }
        if (assigned.isEmpty()) {
            log.info("[D-W20] 自动型 START 无未认领待办，直接 endTask: instance={}, activity={}, remoteAct={}",
                    instanceId, activityDefId, remoteActInstId);
        }
        return true;
    }

    /**
     * ★★★ 2026-11-06（D-W20·a）：把**单个本地活动**的完成状态回写 BPM（仅在该活动仍活跃时执行）。
     *
     * <p><b>问题</b>：本地引擎离开 START 时只置本地 COMPLETED，BPM 侧 `__START` 活动实例仍 PENDING
     * ⇒ BPM 待办同步器持续把它镜像成待办（取消后 4 分钟内重生，实测 5 例）。远端 {@code routeTo}
     * 成功时会顺带完成源活动；但映射缺失/路由失败时源活动长期滞留，必须有显式回写通道。</p>
     *
     * <p><b>语义</b>：① 解析远端活动实例（映射 → 按活动定义回查，含命名空间回退）；
     * ② 查远端状态：已终态/已入历史 ⇒ 无需回写；仍活跃 ⇒ {@code endTask} 完成它；
     * ③ 任一步失败均 **ERROR 留痕，不静默**（不阻断本地推进）。</p>
     *
     * @return true=远端已是终态或回写成功；false=失败
     */
    public boolean completeRemoteActivityIfActive(ProcessInstance instance, String activityDefId,
                                                  ProcessDefinition definition) {
        if (workflowBridge == null || instance == null
                || activityDefId == null || activityDefId.isEmpty()) {
            return false;
        }
        String processDefId = definition != null ? definition.getDefinitionId() : instance.getDefinitionId();

        String remoteProcessInstId = localToRemoteInstId.get(instance.getInstanceId());
        if (remoteProcessInstId == null) {
            remoteProcessInstId = probeAndRestoreMapping(instance, activityDefId, false);
        }
        if (remoteProcessInstId == null) {
            log.error("[D-W20] 远端活动完成回写**失败**(本地实例无远端映射): instance={}, activity={}",
                    instance.getInstanceId(), activityDefId);
            return false;
        }

        // ★ D-W43（2026-11-07）：回写前**按当前活动重新回查键**，不再沿用 START 旧键。
        //   BPM routeTo 复用同一个 activityInstId 原地推进（WorkflowEngineImpl#routeTo），
        //   START 的旧映射在推进后仍指向同一个 ID；直接沿用会把当前活动（apply/nd_submit）完成掉。
        String remoteActInstId;
        try {
            remoteActInstId = lookupRemoteActivityInstId(instance, remoteProcessInstId, activityDefId, processDefId);
        } catch (Exception e) {
            log.error("[D-W20] 远端活动实例解析异常: instance={}, activity={}, processDefId={}, err={}",
                    instance.getInstanceId(), activityDefId, processDefId, e.getMessage(), e);
            return false;
        }
        if (remoteActInstId == null || remoteActInstId.isEmpty()) {
            // 判别依据（D-W43）：未命中不能一刀切跳过，必须区分两种情形——
            //   ① 远端已推进到别的活动（START 行现在是 apply/nd_submit，或 START 已不存在）⇒ 跳过回写，返回 true；
            //   ② 远端仍停在 START，只是本次查不到（processDefId 不匹配/查询抖动/实现缺陷）⇒ 返回 false，
            //      否则 START 永不完成、流程静默死在起点。
            // 首选 bridge 现成能力 listUnfinishedActivityDefIds(pid) 取"远端当前未完成活动"：
            //   含本活动 ⇒ 情形②；非空且不含本活动 ⇒ 情形①；空 ⇒ 本活动已不存在 ⇒ 情形①。
            // 该查询不可用（null）时退到"旧映射 ID 的远端状态"：查不到/已终态 ⇒ 情形①；否则情形②。
            java.util.List<String> unfinished = null;
            try {
                unfinished = workflowBridge.listUnfinishedActivityDefIds(remoteProcessInstId);
            } catch (Exception e) {
                // 附加判断失败不得阻断回写：只记 WARN，保持 unfinished=null，降级到旧键状态判别。
                log.warn("[D-W20] 未定位到该活动的远端实例，未完成活动查询异常，降级为旧映射状态判别: "
                                + "instance={}, activity={}, processDefId={}, remotePid={}, err={}",
                        instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, e.getMessage());
            }
            if (unfinished != null) {
                boolean stillAtActivity = false;
                for (String defId : unfinished) {
                    if (sameActivityDef(defId, activityDefId)) {
                        stillAtActivity = true;
                        break;
                    }
                }
                if (stillAtActivity) {
                    log.warn("[D-W20] 未定位到该活动的远端实例，但该活动在远端仍未完成，拒绝静默跳过: "
                                    + "instance={}, activity={}, processDefId={}, remotePid={}, 未完成活动={}",
                            instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, unfinished);
                    return false;
                }
                log.warn("[D-W20] 未定位到该活动的远端实例，远端已推进到其他活动或无未完成活动，跳过完成回写"
                                + "（可能原因：引擎原地推进后旧键失效）: instance={}, activity={}, processDefId={}, remotePid={}, 未完成活动={}",
                        instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, unfinished);
                return true;
            }
            // 未完成活动查询不可用：用旧映射 ID 的远端状态做降级判据（只读，不再沿用旧键回写）。
            String mappedActInstId = getOrCreateActMap(instance).get(activityDefId);
            String mappedState = null;
            if (mappedActInstId != null && !mappedActInstId.isEmpty()) {
                try {
                    mappedState = workflowBridge.getActivityInstState(mappedActInstId);
                } catch (Exception e) {
                    log.warn("[D-W20] 未定位到该活动的远端实例，且旧映射状态查询异常，按仍在原活动保守处理: "
                                    + "instance={}, activity={}, processDefId={}, remotePid={}, err={}",
                            instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, e.getMessage());
                    return false;
                }
            }
            if (mappedActInstId == null || mappedState == null || mappedState.isEmpty()) {
                log.warn("[D-W20] 未定位到该活动的远端实例，未完成活动查询不可用，旧映射亦无活跃实例，跳过完成回写: "
                                + "instance={}, activity={}, processDefId={}, remotePid={}, mappedAct={}",
                        instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, mappedActInstId);
                return true;
            }
            net.ooder.bpm.enums.ActivityStatus mappedSt = net.ooder.bpm.enums.ActivityStatus.fromValue(mappedState);
            if (mappedSt != null && mappedSt.isTerminal()) {
                log.warn("[D-W20] 未定位到该活动的远端实例，未完成活动查询不可用，旧映射已是终态({})，跳过完成回写: "
                                + "instance={}, activity={}, processDefId={}, remotePid={}, mappedAct={}",
                        mappedState, instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, mappedActInstId);
                return true;
            }
            log.warn("[D-W20] 未定位到该活动的远端实例，未完成活动查询不可用，旧映射仍活跃，按仍在原活动保守处理: "
                            + "instance={}, activity={}, processDefId={}, remotePid={}, mappedAct={}, mappedState={}",
                    instance.getInstanceId(), activityDefId, processDefId, remoteProcessInstId, mappedActInstId, mappedState);
            return false;
        }
        getOrCreateActMap(instance).put(activityDefId, remoteActInstId);

        try {
            String state = workflowBridge.getActivityInstState(remoteActInstId);
            if (state == null || state.isEmpty()) {
                log.info("[D-W20] 远端无该活动实例(已入历史/终态), 无需回写完成: instance={}, activity={}, remoteAct={}",
                        instance.getInstanceId(), activityDefId, remoteActInstId);
                return true;
            }
            net.ooder.bpm.enums.ActivityStatus st = net.ooder.bpm.enums.ActivityStatus.fromValue(state);
            if (st != null && st.isTerminal()) {
                log.info("[D-W20] 远端活动已是终态({}), 无需回写完成: instance={}, activity={}, remoteAct={}",
                        state, instance.getInstanceId(), activityDefId, remoteActInstId);
                return true;
            }
            // ★★ A2（2026-11-06）：**自动型 START**（无任何人工办理人配置）先清未认领待办再 endTask；
            //   存在 ACCEPTED 时该方法内部 ERROR 并返回 false（拒绝收口，不取消、不 endTask）。
            if (isAutomaticStartActivity(definition, activityDefId)) {
                log.info("[D-W20] 自动型 START 收口检查: instance={}, activity={}, remoteAct={}",
                        instance.getInstanceId(), activityDefId, remoteActInstId);
                if (!clearAssignedTodosForAutomaticStart(
                        instance.getInstanceId(), activityDefId, remoteActInstId)) {
                    return false;
                }
            }
            // ★★★ R4 硬约束：远端活动仍有未完结待办（ASSIGNED/ACCEPTED）⇒ **禁止 endTask**，ERROR 并跳过。
            if (hasActiveBpmTodo(remoteActInstId)) {
                log.error("[D-W20] 跳过 START 完成回写(远端仍有未完结待办, 防抹除人工待办): "
                                + "instance={}, activity={}, remoteAct={}",
                        instance.getInstanceId(), activityDefId, remoteActInstId);
                return false;
            }
            boolean ok = workflowBridge.completeActivity(remoteActInstId, instance.getUserId());
            if (ok) {
                log.info("[D-W20] ★ 远端活动完成回写成功: instance={}, activity={}, remoteAct={}, 原状态={}",
                        instance.getInstanceId(), activityDefId, remoteActInstId, state);
            } else {
                log.error("[D-W20] 远端活动完成回写**失败**(endTask 返回 false): instance={}, activity={}, remoteAct={}, 状态={}",
                        instance.getInstanceId(), activityDefId, remoteActInstId, state);
            }
            return ok;
        } catch (Exception e) {
            log.error("[D-W20] 远端活动完成回写**异常**: instance={}, activity={}, remoteAct={}, err={}",
                    instance.getInstanceId(), activityDefId, remoteActInstId, e.getMessage(), e);
            return false;
        }
    }

    /**
     * D-W43：远端/本地活动定义 ID 归一比较（兼容 `defId__activity` 命名空间前缀）。
     */
    private static boolean sameActivityDef(String remoteDefId, String localDefId) {
        if (remoteDefId == null || localDefId == null) {
            return false;
        }
        if (remoteDefId.equals(localDefId)) {
            return true;
        }
        return remoteDefId.endsWith("__" + localDefId) || localDefId.endsWith("__" + remoteDefId);
    }
}
