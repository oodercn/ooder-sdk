package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.definition.GuardConfig;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.NoMatchPolicy;
import net.ooder.bpm.metadata.enums.SplitMode;
import net.ooder.scene.flow.ActivityRouteResult;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ActivityExtensionConfig;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.event.AgentEventBridgePort;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.persistence.ContextCompressor;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.KnowledgeFlywheel;
import net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.WorkMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 路由服务 — 阶段6重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担流程路由推进的核心职责（Group E, ~600 LOC）：</p>
 * <ul>
 *   <li>{@link #routeToNext} — 路由推进主入口，按 SplitMode 分派到对应 handler</li>
 *   <li>{@link #handleXorSplit} — XOR_SPLIT：按 priority 排序，第一个 condition 匹配的路由</li>
 *   <li>{@link #handleAndSplit} — AND_SPLIT：所有出边同时走（委托 {@link SplitMergeService} 并行执行）</li>
 *   <li>{@link #handleComplexSplit} — COMPLEX_SPLIT：所有 condition 匹配的出边都走</li>
 *   <li>{@link #handleNoMatch} — 无路由匹配 → 触发 noMatchPolicy（FAIL/SKIP/WAIT/ESCALATE_HUMAN）</li>
 *   <li>{@link #handleBackwardTransition} — BACKWARD 路由：重置目标活动状态为 PENDING</li>
 *   <li>{@link #canRetry} — 检查 BACKWARD 路由是否可重试（归档/单边/全局限制）</li>
 *   <li>{@link #findBackwardTransition} — 查找从指定活动出发的 BACKWARD 路由</li>
 *   <li>{@link #handleRouteResult} — 处理 RouteToEngine 路由结果（AUTO_ADVANCE/LLM_DISPATCH/HUMAN_CHOICE 等 10 种动作）</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>原 {@code SkillFlowEngine.routeToNext} 及所有 handle* 方法完整迁出，方法签名与行为保持不变。</li>
 *   <li>{@code handleAndSplit} 的分裂执行逻辑委托给 {@link SplitMergeService#splitActivity}。</li>
 *   <li>{@code handleRouteResult} 调用 {@code continueExecution} → 通过 {@link SkillFlowEngineInternalApi} 回调
 *       （避免 ActivityDispatcher ↔ RoutingService 循环依赖）。</li>
 *   <li>{@code evaluateCondition} → 委托给已抽取的 {@link ConditionEvaluator#evaluate}。</li>
 *   <li>{@code getGuardConfig} → 委托给已抽取的 {@link GuardService#getGuardConfig}。</li>
 *   <li>{@code emitGuardEvent} → 通过 {@link SkillFlowEngineInternalApi} 回调。</li>
 *   <li>{@code archiveProcess} / {@code checkLoopEscalation} / {@code handleHumanEscalation} 作为私有辅助方法一并迁出。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 * @see SplitMergeService
 * @see ActivityDispatcher
 * @see ConditionEvaluator
 */
@Component
public class RoutingService {

    private static final Logger log = LoggerFactory.getLogger(RoutingService.class);

    /** ★ 回调 SkillFlowEngine 核心方法 — 打破反向依赖 */
    @Autowired
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    /** ★ 分流合流服务 — handleAndSplit 委托 splitActivity 执行并行分支 */
    @Autowired
    @Lazy
    private SplitMergeService splitMergeService;

    /** ★ 条件求值器 — Transition 路由条件评估 */
    @Autowired
    private ConditionEvaluator conditionEvaluator;

    /** ★ 守卫服务 — getGuardConfig / checkProcessGuard / checkActivityGuard */
    @Autowired
    private GuardService guardService;

    /** ★ 流程事件发布器 — fireGuardEscalation / fireProcessArchived */
    @Autowired
    private net.ooder.scene.flow.listener.FlowEventPublisher eventPublisher;

    /** 分层上下文管理器 — handleBackwardTransition 的 saveHistorySnapshot / writeActivityLayer / restoreContext */
    @Autowired
    private ContextLayerManager contextLayerManager;

    /** 上下文压缩引擎 — archiveProcess 的 buildFullContext */
    @Autowired
    private ContextCompressor contextCompressor;

    /** 统一VFS管理器 — archiveProcess / writeActivityPauseContext */
    @Autowired
    private UnifiedVFSManager vfsManager;

    /** ★ 2026-11-02（远端状态同步）：归档时同步远端 completeProcessInst。 */
    @Autowired(required = false)
    private RemotePersistenceDelegator remoteDelegator;

    /** Agent-Event桥接引擎 — archiveProcess 的 cleanupProcessSubscriptions */
    @Autowired(required = false)
    private AgentEventBridgePort agentEventBridge;

    /** 知识飞轮引擎 — archiveProcess 的 archiveKnowledgeToBase */
    @Autowired
    private KnowledgeFlywheel knowledgeFlywheel;

    /**
     * ★ D-W15 B 批（2026-11-06）：归档终态快照服务。
     *
     * <p>与 {@code SkillFlowEngine} 注入的是同一个单例，共用同一条单调 {@code stateVersion} 序列，
     * 因此无论归档走哪条路径，ARCHIVED 版本都严格大于此前的 PAUSE 版本。</p>
     */
    @Autowired(required = false)
    private ProcessInstanceSnapshotService snapshotService;

    // ===== 路由推进主循环 =====

    /**
     * ★ 路由推进 — 从当前活动出发，按 SplitMode 分派到对应 handler。
     *
     * <p>路由模式：</p>
     * <ul>
     *   <li>XOR_SPLIT：第一个匹配的→走该路由</li>
     *   <li>AND_SPLIT：所有出边同时走</li>
     *   <li>无路由匹配→触发 noMatchPolicy</li>
     * </ul>
     *
     * @return true=流程已归档（发现虚拟结束节点）
     */
    public boolean routeToNext(ProcessInstance instance, ProcessDefinition definition,
                                ActivityDefinition actDef, ActivityInstance actInstance,
                                Deque<String> activityQueue) {
        String currentActivityId = actDef.getActivityId();

        // ★★ P2(2026-09-13): 清理上一次路由决策的标记，防止陈旧目标被下游误消费
        instance.getContext().remove("_lastRouteTarget");

        // ★★★ 2026-09-27（死循环逻辑脱离 · 拓扑回环闸）：本活动已实际执行 → 记入"已访问"事实源。
        //   回环性判定不再依赖作者在定义里声明的 direction（误声明为 FORWARD 的回环边会绕开
        //   BACKWARD 域全部重试闸），而是以"目标活动是否已执行过"这一拓扑事实为准。
        recordVisited(instance, actDef.getActivityId());

        // 获取所有 sourceId=currentActivity 的出边，按priority排序
        List<Transition> outEdges = getOutgoingTransitions(definition, currentActivityId);

        if (outEdges.isEmpty()) {
            // ★ 2026-09-11 接线: 无出边时尝试活动级声明式路由分支（config.routeBranches）
            Boolean declared = tryDeclaredRouteBranches(instance, definition, actDef, activityQueue);
            if (declared != null) {
                return declared;
            }
            // 无出边，流程自然结束该分支
            log.debug("[RoutingService] No outgoing transitions from: {}", currentActivityId);
            return false;
        }

        switch (actDef.getSplitMode()) {
            case XOR_SPLIT:
                return handleXorSplit(instance, definition, actDef, actInstance, outEdges, activityQueue);
            case AND_SPLIT:
                return handleAndSplit(instance, definition, actDef, outEdges, activityQueue);
            case COMPLEX_SPLIT:
                return handleComplexSplit(instance, definition, actDef, actInstance, outEdges, activityQueue);
            default:
                return handleXorSplit(instance, definition, actDef, actInstance, outEdges, activityQueue);
        }
    }

    /**
     * XOR_SPLIT：按priority排序，第一个condition匹配的→走该路由
     *
     * @return true=流程已归档（发现虚拟结束节点）
     */
    private boolean handleXorSplit(ProcessInstance instance, ProcessDefinition definition,
                                   ActivityDefinition actDef, ActivityInstance actInstance,
                                   List<Transition> outEdges, Deque<String> activityQueue) {
        // 按priority排序（数字越小越优先）
        List<Transition> sorted = outEdges.stream()
            .sorted(Comparator.comparingInt(Transition::getPriority))
            .collect(Collectors.toList());

        // ★ E 批（2026-11-06）：多出边同时命中 → WARN 列出全部命中 transition（不改变选择语义）
        warnIfMultipleRouteMatches(instance, actDef, sorted);

        boolean backwardExceeded = false;

        // ★★★ 2026-09-27（纪元重置）：路由源自 HUMAN 门完成 → 外部输入已改变状态，        //   全部"自动重入"预算清零 —— 人工返工环（门→失败→退回→门→…）永远合法；
        //   两次门之间同一边上第二次自动重入 = 确定性死循环 → 熔断。
        if (actDef.getType() == ActivityType.HUMAN) {
            clearAutoReworkBudgets(instance);
        }
        // ★★★ 2026-10-15（实例级推进去重 · 起始活动=新纪元）：
        //   实测（教育版 08:52，understand-subflow 实例 fe37ade2 单线程串行）：
        //   同一实例被**再次从起始活动** `ic_consume_agent_route` 推进（该活动**无任何入边**，
        //   流程内不可能回环到达 ⇒ 只能是外部重驱动），但上一纪元的 `_autoRework_*` 计数被沿用，
        //   随即再走 `t_detect_to_rag` 即被按"同纪元第 2 次重入"熔断为 FAILED（假死循环）。
        //   判据与处置：**从无入边的起始活动推进 = 外部重驱动 ⇒ 视为新纪元**，清空自动重入预算。
        //   真正的死循环仍由 `guardRoutingBudget`（累计 200 跳）与回环闸兜底，不会因此失控。
        if (isStartActivity(definition, actDef.getActivityId())) {
            clearAutoReworkBudgets(instance);
        }

        for (Transition edge : sorted) {
            boolean xsplitMatched = conditionEvaluator.evaluate(edge, actDef, instance.getContext());
            // ★ 2026-11-11（分支变量可观测）：HUMAN 门出边"条件不命中"时打印条件原文与分支变量。
            //   实测 module-build 确认后直接归档：t_mode_to_build 判定 false → 落 t_mode_default
            //   （空条件）→ end_node；原日志只有 "matched: transition=t_mode_default"，看不到变量值。
            if (!xsplitMatched && actDef.getType() == ActivityType.HUMAN) {
                String cond = edge.getCondition();
                if (cond != null && !cond.trim().isEmpty()) {
                    log.info("[RoutingService] HUMAN 出边条件未命中: from={}, transition={}, to={}, condition={}, "
                                    + "selectedBranch={}, selectedOption={}, selected={}, operation={}, humanConfirmed={}, user_confirm={}",
                            actDef.getActivityId(), edge.getTransitionId(), edge.getTargetId(), cond,
                            instance.getContext().get("selectedBranch"),
                            instance.getContext().get("selectedOption"),
                            instance.getContext().get("selected"),
                            instance.getContext().get("operation"),
                            instance.getContext().get("humanConfirmed"),
                            instance.getContext().get("user_confirm"));
                }
            }
            if (xsplitMatched) {
                log.info("[RoutingService] XOR_SPLIT matched: from={}, via transition={}, to={}, direction={}",
                    actDef.getActivityId(), edge.getTransitionId(), edge.getTargetId(), edge.getDirection());                // ★★★ 2026-09-26（风暴治本 · 形状无关熔断）：**单实例路由匹配总预算**。
                //   事故证据（两次：09-25 累计 64G；09-26 再次 62G、实测 47MB/s）：
                //     bs_validate --(bs_validate_redo_1, validationPassed==false)--> bs_classify
                //                 --(t_classify_to_validate)--> bs_validate → … 无限循环。
                //   为什么既有 `_loopGuardKey` 没拦住：它只判"**连续同一 (源活动|转移)**"，
                //   而本环是**两条转移交替**命中 ⇒ 键每次都在变 ⇒ 计数恒为 1，守卫从不触发。
                //   现口径：累计匹配次数超过预算即熔断 —— 与环路形状无关，任何环都必然撞上预算。
                //   熔断动作：实例置 FAILED（`SkillFlowEngine` 两个主循环均对 FAILED 短路 return）
                //   + ERROR 日志带最近 12 跳轨迹（定位环路用）+ `_loopGuardTripped` 落 ctx。
                if (guardRoutingBudget(instance, actDef, edge)) {
                    return true;   // 与既有守卫同语义：终止本次推进
                }
                // ★★★ 2026-10-19（重复驱动前置去重）：把「短窗同边重复推进」判定提前到
                //   连续同转移守卫**之前**。原顺序下 5 次毫秒级重复推进会把 _loopGuardCount 打满
                //   ⇒ 误报「路由熔断触发(连续同一转移) 连续=5次」（实测 18:38:08 bs_intent_disambiguate
                //   → t_disambiguate_to_upload 在 0.7s 内被驱动 5 次）。重复跳不应计数、不应熔断。
                // ★★★ 2026-11-06（D-W18-R2 · 去重误杀治本）：
                //   事故样本 fin-nlp-expense-approval / 3c09ebbe：nd_manager 的**第二次驳回**
                //   与首次驳回同 (from, transition=rt_manager_back)，落在 1500ms 去重窗内被判"重复"，
                //   旧实现 `continue` 继续评估其余出边 ⇒ 命中前进路由 rt_manager_finance ⇒
                //   「驳回」变成「前进」，nd_cfo 永不激活、approvalAction=rejected 残留带进 nd_finance。
                //   两条不变式：
                //     ① 驳回/退回是用户显式决策，二次驳回合法 ⇒ action=REJECT 一律不参与时间窗去重；
                //     ② 其余去重命中必须 **fail-closed**：保持原活动、不评估任何其它出边，
                //        绝不 fallthrough（否则同一缺陷会以"命中别的边"的形式复发）。
                if (!isExplicitRejectAction(instance, edge) && isDuplicateAdvance(instance, actDef, edge)) {
                    Map<String, Object> conflict = new LinkedHashMap<>();
                    conflict.put("code", "DUPLICATE_ADVANCE_CONFLICT");
                    conflict.put("from", actDef.getActivityId());
                    conflict.put("transition", edge.getTransitionId());
                    conflict.put("to", edge.getTargetId());
                    conflict.put("action", currentHumanAction(instance));
                    conflict.put("at", System.currentTimeMillis());
                    instance.getContext().put("_advanceConflict", conflict);
                    log.warn("[RoutingService] ★ 实例级推进去重命中(fail-closed，不再 fallthrough): "
                            + "instance={}, action={}, from={}, transition={}, to={}",
                        instance.getInstanceId(), conflict.get("action"),
                        actDef.getActivityId(), edge.getTransitionId(), edge.getTargetId());
                    return false;   // 保持原活动：不评估任何其它出边
                }
                // 兼容保留：连续同一转移守卫（形状相关，纳入预算熔断之前的快速通道）
                try {
                    java.util.Map<String, Object> ctx = instance.getContext();
                    if (ctx != null) {
                        String guardKey = actDef.getActivityId() + "|" + edge.getTransitionId();
                        Object prevKey = ctx.get("_loopGuardKey");
                        if (guardKey.equals(prevKey)) {
                            int n = ctx.get("_loopGuardCount") instanceof Number
                                ? ((Number) ctx.get("_loopGuardCount")).intValue() : 0;
                            n++;
                            ctx.put("_loopGuardCount", n);
                            if (n == 5) {
                                log.warn("[RoutingService] ★★ 路由熔断触发(连续同一转移): from={}, transition={}, 连续={}次",
                                    actDef.getActivityId(), edge.getTransitionId(), n);
                            }
                            if (n >= 5) {
                                return true;
                            }
                        } else {
                            ctx.put("_loopGuardKey", guardKey);
                            ctx.put("_loopGuardCount", 1);
                        }
                    }
                } catch (Exception ignoreGuard) {
                    log.debug("[RoutingService] 路由熔断检查失败(非致命): {}", ignoreGuard.getMessage());
                }

                if (edge.getDirection() == Transition.Direction.BACKWARD) {
                    if (canRetry(instance, edge, actDef.getActivityId())) {
                        handleBackwardTransition(instance, edge, activityQueue);
                        return false;
                    } else {
                        log.info("[RoutingService] BACKWARD maxRetry exceeded: transition={}", edge.getTransitionId());
                        // ★★★ Phase B-3: loop>3 反向重试耗尽 → 检查 ESCALATE_HUMAN 触发 HUMAN 例外介入
                        if (checkLoopEscalation(instance, actDef, edge)) {
                            return false; // 已升级到 HUMAN 介入, 流程已 PAUSED, 停止后续路由
                        }
                        // 未配置 ESCALATE_HUMAN — 保持原有行为: 设置重试耗尽标志，break后重新评估所有FORWARD出边
                        instance.getContext().put("_retry_exceeded", "true");
                        backwardExceeded = true;
                        break; // ★ 关键修复：break而非continue，确保FORWARD出边能被重新评估
                    }
                } else {
                    // ★ 风险4防护：自环FORWARD检测 — from==to的FORWARD转换绕过canRetry()检查
                    // 修复：自环FORWARD视为BACKWARD处理，受maxRetry/maxBackwardCount限制
                    boolean isSelfLoop = edge.getTargetId().equals(actDef.getActivityId());
                    if (isSelfLoop) {
                        log.warn("[RoutingService] ★ 自环FORWARD检测: from={}, to={}, 视为BACKWARD处理",
                            actDef.getActivityId(), edge.getTargetId());
                        // 将自环FORWARD转换为BACKWARD语义
                        if (canRetry(instance, edge, actDef.getActivityId())) {
                            handleBackwardTransition(instance, edge, activityQueue);
                            return false;
                        } else {
                            log.info("[RoutingService] 自环BACKWARD maxRetry exceeded: transition={}", edge.getTransitionId());
                            // ★★★ Phase B-3: 自环重试耗尽也走 ESCALATE_HUMAN 检查
                            if (checkLoopEscalation(instance, actDef, edge)) {
                                return false;
                            }
                            instance.getContext().put("_retry_exceeded", "true");
                            backwardExceeded = true;
                            break;
                        }
                    }
                    // ★★★ 2026-09-27（死循环逻辑脱离 · 拓扑回环闸）：
                    //   实证事故（09-25 累计 64G、09-26 62G@47MB/s）：bs_validate --bs_validate_redo_1-->
                    //   bs_classify --t_classify_to_validate--> bs_validate 交替环，两条边在定义里都声明为
                    //   direction=FORWARD ⇒ BACKWARD 域的 maxRetry/全局≤3/ESCALATE 全部失效，
                    //   连续同转移守卫也因键交替而永不触发。
                    //   设计不变式：**回环必须经过外部输入（HUMAN 门）**。目标活动已执行过（拓扑回环）
                    //   且不是 HUMAN 门时，同一条边在同一纪元（两次门之间）只允许自动重入 1 次；
                    //   第 2 次 = 两次迭代间状态不可能变化 = 确定性死循环 → 直接 FAILED（fail-fast
                    //   单行 ERROR），不再依赖 200 跳总预算兜底。
                    // ★★★ 2026-10-15（实例级推进去重）：已上移至连续同转移守卫之前统一判定
                    //   （2026-10-19：重复推进不得计入熔断计数）。
                    if (guardAutoReworkReentry(instance, definition, actDef, edge)) {
                        return true;   // 已置 FAILED，终止推进（与 guardRoutingBudget 同语义）
                    }
                    // ★ 检查目标是否为虚拟结束节点（对应bpm-web VIRTUAL_LAST_DEF）
                    ActivityDefinition targetDef = definition.findActivity(edge.getTargetId()).orElse(null);
                    if (targetDef != null && targetDef.isEndNode()) {
                        archiveProcess(instance);
                        return true;
                    }
                    if (!rearmTargetIfAlreadyExecuted(instance, actDef, edge)) {
                        return false;
                    }
                    activityQueue.add(edge.getTargetId());
                    // ★★ P2(2026-09-13): 记录本地路由决策目标 — ResumeService 消费后经
                    // RouteToEngine.executeRouteTo 同步远端镜像（含 performerList 办理人分派）
                    instance.getContext().put("_lastRouteTarget", edge.getTargetId());
                    return false; // XOR只走第一条匹配的FORWARD
                }
            }
        }

        // ★ BACKWARD重试耗尽后，重新评估所有FORWARD出边（此时context中_retry_exceeded已更新）
        if (backwardExceeded) {
            log.info("[RoutingService] Re-evaluating FORWARD transitions after _retry_exceeded for activity={}", actDef.getActivityId());
            // ★ E 批：重评估同样是"多命中取首个"，重评前再取证一次
            warnIfMultipleRouteMatches(instance, actDef, sorted);
            for (Transition edge : sorted) {
                if (edge.getDirection() == Transition.Direction.FORWARD && conditionEvaluator.evaluate(edge, actDef, instance.getContext())) {
                    log.info("[RoutingService] FORWARD re-evaluated match: from={}, via transition={}, to={}",
                        actDef.getActivityId(), edge.getTransitionId(), edge.getTargetId());
                    ActivityDefinition targetDef = definition.findActivity(edge.getTargetId()).orElse(null);
                    if (targetDef != null && targetDef.isEndNode()) {
                        archiveProcess(instance);
                        return true;
                    }
                    if (!rearmTargetIfAlreadyExecuted(instance, actDef, edge)) {
                        return false;
                    }
                    activityQueue.add(edge.getTargetId());
                    // ★★ P2(2026-09-13): 重评估命中同样记录决策目标（远端镜像同步用）
                    instance.getContext().put("_lastRouteTarget", edge.getTargetId());
                    return false;
                }
            }
            // ★ 2026-09-08: 默认兜底分支优先于 noMatchPolicy
            Boolean defHandled = tryDefaultRoute(instance, definition, actDef, sorted, activityQueue);
            if (defHandled != null) {
                return defHandled;
            }
            // FORWARD也无匹配→触发noMatchPolicy
            Boolean declaredBack = tryDeclaredRouteBranches(instance, definition, actDef, activityQueue);
            if (declaredBack != null) {
                return declaredBack;
            }
            handleNoMatch(instance, actDef, activityQueue);
            return false;
        }

        // ★ 2026-09-08: 默认兜底分支优先于 noMatchPolicy（conditionType=DEFAULT 或 isDefault=true）
        Boolean defaultHandled = tryDefaultRoute(instance, definition, actDef, sorted, activityQueue);
        if (defaultHandled != null) {
            return defaultHandled;
        }
        // 无路由匹配→触发noMatchPolicy
        Boolean declaredXor = tryDeclaredRouteBranches(instance, definition, actDef, activityQueue);
        if (declaredXor != null) {
            return declaredXor;
        }
        handleNoMatch(instance, actDef, activityQueue);
        return false;
    }

    /**
     * ★ E 批（2026-11-06）：多出边同时命中取证。
     *
     * <p>E 批把值域桥接扩为"人类决策值统一比对"（比对字段从 1 个变为多个）后，
     * 同一活动可能同时命中两条出边。选择语义**不变**（沿用 priority 取首个），
     * 但必须留下 WARN 列出**所有**命中的 transition（from/transition/to/命中字段/命中值），
     * 避免以后走进没人预料的分支时日志里只有一条 "matched"。</p>
     */
    private void warnIfMultipleRouteMatches(ProcessInstance instance, ActivityDefinition actDef,
                                            List<Transition> sorted) {
        try {
            List<Transition> hitEdges = new ArrayList<>();
            List<ConditionEvaluator.MatchResult> hits = new ArrayList<>();
            for (Transition edge : sorted) {
                if (edge.getDirection() != Transition.Direction.FORWARD) {
                    continue;
                }
                ConditionEvaluator.MatchResult r =
                        conditionEvaluator.evaluateDetailed(edge, actDef, instance.getContext());
                if (r.isMatched()) {
                    hitEdges.add(edge);
                    hits.add(r);
                }
            }
            if (hits.size() <= 1) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < hitEdges.size(); i++) {
                Transition e = hitEdges.get(i);
                ConditionEvaluator.MatchResult r = hits.get(i);
                sb.append("\n  {from=").append(actDef.getActivityId())
                  .append(", transition=").append(e.getTransitionId())
                  .append(", to=").append(e.getTargetId())
                  .append(", priority=").append(e.getPriority())
                  .append(", field=").append(r.getField())
                  .append(", value=").append(r.getValue())
                  .append("}");
            }
            log.warn("[RoutingService] ★ 多出边条件命中(按 priority 取首个): instance={}, activity={}, hits={}{}",
                    instance.getInstanceId(), actDef.getActivityId(), hits.size(), sb);
        } catch (Exception e) {
            log.debug("[RoutingService] 多出边命中预扫失败(非致命): {}", e.getMessage());
        }
    }

    /**
     * ★ 2026-09-08 修复(泛活动属性消费): 尝试默认兜底路由。
     * <p>语义：当所有条件分支均不匹配时，走声明为 DEFAULT（conditionType=DEFAULT 或 isDefault=true）
     * 的 FORWARD 出边。此前面板的"条件类型=默认兜底 / 默认路由"配置从不生效。</p>
     * <p>安全：无 DEFAULT 边时返回 null，调用方行为与改动前完全一致（存量定义零影响）。</p>
     *
     * @return true=已归档(false/true 表示已处理)，null=不存在默认边（交给 noMatchPolicy）
     */
    private Boolean tryDefaultRoute(ProcessInstance instance, ProcessDefinition definition,
                                    ActivityDefinition actDef, List<Transition> sorted,
                                    Deque<String> activityQueue) {
        Transition defaultEdge = null;
        for (Transition e : sorted) {
            if (e.getDirection() == Transition.Direction.FORWARD
                    && (e.isDefault() || "DEFAULT".equalsIgnoreCase(e.getConditionType()))) {
                defaultEdge = e;
                break;
            }
        }
        if (defaultEdge == null) {
            return null;
        }
        log.info("[RoutingService] ★ 默认兜底路由命中: from={}, transition={}, to={}",
                defaultEdge.getSourceId(), defaultEdge.getTransitionId(), defaultEdge.getTargetId());
        ActivityDefinition targetDef = definition.findActivity(defaultEdge.getTargetId()).orElse(null);
        if (targetDef != null && targetDef.isEndNode()) {
            archiveProcess(instance);
            return true;
        }
        if (!rearmTargetIfAlreadyExecuted(instance, actDef, defaultEdge)) {
            return false;
        }
        activityQueue.add(defaultEdge.getTargetId());
        return false;
    }

    /**
     * ★ 2026-09-11 接线(泛活动属性消费闭环): 活动级声明式路由分支（{@code config.routeBranches}）。
     *
     * <p>集合项结构：{@code {branchId, condition, targetActivity, priority, isDefault}}（见 ActivityExtensionConfig）。
     * 此前该集合仅被注入 {@code _routeBranches} 上下文而无任何消费方 → 设计器"路由分支列表"零运行时效果。</p>
     *
     * <p>启用时机：出边缺失，或所有条件边/默认边均未命中（优先于 noMatchPolicy）。
     * 选择规则：按 priority 升序（数字越小越优先），取第一条条件命中的分支；
     * 无条件分支视为恒命中；{@code isDefault=true} 的分支仅作为兜底（有更早命中者则不选用）。</p>
     *
     * <p>安全：未声明该集合 / 无有效分支 / 目标活动不存在 → 返回 null，
     * 调用方行为与改动前完全一致（存量定义零影响）。</p>
     *
     * @return true=已归档；false=已推进；null=无可用声明分支
     */
    @SuppressWarnings("unchecked")
    private Boolean tryDeclaredRouteBranches(ProcessInstance instance, ProcessDefinition definition,
                                             ActivityDefinition actDef, Deque<String> activityQueue) {
        Map<String, Object> cfg = actDef.getConfig();
        Object raw = cfg != null ? cfg.get("routeBranches") : null;
        if (!(raw instanceof List) || ((List<?>) raw).isEmpty()) {
            return null;
        }
        List<Map<String, Object>> branches = new ArrayList<>();
        for (Object o : (List<?>) raw) {
            if (o instanceof Map) {
                branches.add((Map<String, Object>) o);
            }
        }
        if (branches.isEmpty()) {
            return null;
        }
        branches.sort(Comparator.comparingInt(b -> asInt(b.get("priority"), Integer.MAX_VALUE)));

        Map<String, Object> fallback = null;
        Map<String, Object> pick = null;
        for (Map<String, Object> b : branches) {
            if (asTrimmedStr(b.get("targetActivity")) == null) continue;
            if (isDefaultBranch(b)) {
                if (fallback == null) fallback = b; // 记录默认兜底，继续找条件命中者
                continue;
            }
            Transition probe = new Transition();
            probe.setCondition(asTrimmedStr(b.get("condition")));
            if (conditionEvaluator.evaluate(probe, instance.getContext())) {
                pick = b;
                break;
            }
        }
        if (pick == null) {
            pick = fallback;
        }
        if (pick == null) {
            return null;
        }

        String target = asTrimmedStr(pick.get("targetActivity"));
        log.info("[RoutingService] ★ 声明式路由分支命中: from={}, branch={}, to={}, condition={}",
                actDef.getActivityId(), pick.get("branchId"), target, pick.get("condition"));
        ActivityDefinition targetDef = definition.findActivity(target).orElse(null);
        if (targetDef == null) {
            log.warn("[RoutingService] 声明式路由分支目标活动不存在: from={}, to={}", actDef.getActivityId(), target);
            return null;
        }
        if (targetDef.isEndNode()) {
            archiveProcess(instance);
            return true;
        }
        Transition declaredEdge = new Transition();
        declaredEdge.setSourceId(actDef.getActivityId());
        declaredEdge.setTargetId(target);
        declaredEdge.setTransitionId("declared:" + pick.get("branchId"));
        declaredEdge.setDirection(Transition.Direction.FORWARD);
        if (!rearmTargetIfAlreadyExecuted(instance, actDef, declaredEdge)) {
            return false;
        }
        activityQueue.add(target);
        return false;
    }

    private static boolean isDefaultBranch(Map<String, Object> b) {
        Object v = b.get("isDefault");
        if (v == null) return false;
        String s = String.valueOf(v).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s) || "yes".equalsIgnoreCase(s);
    }

    private static int asInt(Object v, int def) {
        if (v instanceof Number) return ((Number) v).intValue();
        if (v != null) {
            try { return Integer.parseInt(String.valueOf(v).trim()); } catch (Exception ignored) { }
        }
        return def;
    }

    private static String asTrimmedStr(Object v) {
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return (!s.isEmpty() && !"null".equalsIgnoreCase(s)) ? s : null;
    }

    /**
     * AND_SPLIT：所有出边同时走（真正并行执行目标活动）
     *
     * <p>对齐bpm-web splitActivityInst：分裂时复制上下文到子活动</p>
     * <p>★ 优化：并行分支用CompletableFuture并行执行，而非activityQueue顺序执行</p>
     * <p>★ 阶段6重构：分裂执行逻辑委托给 {@link SplitMergeService#splitActivity}</p>
     *
     * @return true=流程已归档（发现虚拟结束节点）
     */
    private boolean handleAndSplit(ProcessInstance instance, ProcessDefinition definition,
                                   ActivityDefinition actDef, List<Transition> outEdges,
                                   Deque<String> activityQueue) {
        log.info("[RoutingService] AND_SPLIT: from={}, branches={}", actDef.getActivityId(), outEdges.size());

        java.util.List<String> forwardTargets = new java.util.ArrayList<>();
        for (Transition edge : outEdges) {
            if (edge.getDirection() == Transition.Direction.BACKWARD) {
                if (canRetry(instance, edge, actDef.getActivityId())) {
                    handleBackwardTransition(instance, edge, activityQueue);
                }
            } else {
                // ★ 检查目标是否为虚拟结束节点
                ActivityDefinition targetDef = definition.findActivity(edge.getTargetId()).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    archiveProcess(instance);
                    return true;
                }
                forwardTargets.add(edge.getTargetId());
            }
        }

        // ★ 阶段6重构：委托 SplitMergeService 执行分裂（上下文复制 + 并行分支启动）
        splitMergeService.splitActivity(instance, definition, actDef, forwardTargets, activityQueue);

        return false;
    }

    /**
     * COMPLEX_SPLIT：按条件走子集（所有condition匹配的出边都走）
     *
     * @return true=流程已归档（发现虚拟结束节点）
     */
    private boolean handleComplexSplit(ProcessInstance instance, ProcessDefinition definition,
                                       ActivityDefinition actDef, ActivityInstance actInstance,
                                       List<Transition> outEdges, Deque<String> activityQueue) {
        List<Transition> sorted = outEdges.stream()
            .sorted(Comparator.comparingInt(Transition::getPriority))
            .collect(Collectors.toList());

        boolean anyMatched = false;
        for (Transition edge : sorted) {
            if (conditionEvaluator.evaluate(edge, actDef, instance.getContext())) {
                anyMatched = true;
                if (edge.getDirection() == Transition.Direction.BACKWARD) {
                    if (canRetry(instance, edge, actDef.getActivityId())) {
                        handleBackwardTransition(instance, edge, activityQueue);
                    }
                } else {
                    // ★ 检查目标是否为虚拟结束节点
                    ActivityDefinition targetDef = definition.findActivity(edge.getTargetId()).orElse(null);
                    if (targetDef != null && targetDef.isEndNode()) {
                        archiveProcess(instance);
                        return true;
                    }
                    if (!rearmTargetIfAlreadyExecuted(instance, actDef, edge)) {
                        continue;
                    }
                    activityQueue.add(edge.getTargetId());
                }
            }
        }

        if (!anyMatched) {
            // ★ 2026-09-11 接线: 条件边全未命中时尝试活动级声明式路由分支（config.routeBranches）
            Boolean declaredComplex = tryDeclaredRouteBranches(instance, definition, actDef, activityQueue);
            if (declaredComplex != null) {
                return declaredComplex;
            }
            handleNoMatch(instance, actDef, activityQueue);
        }
        return false;
    }

    /**
     * 无路由匹配 → 触发 noMatchPolicy
     */
    private void handleNoMatch(ProcessInstance instance, ActivityDefinition actDef,
                                Deque<String> activityQueue) {
        NoMatchPolicy policy = actDef.getNoMatchPolicy();
        if (policy == null) {
            policy = NoMatchPolicy.SKIP;
        }

        log.info("[RoutingService] No route matched for activity={}, triggering noMatchPolicy={}",
            actDef.getActivityId(), policy);

        switch (policy) {
            case FAIL:
                instance.setStatus(ProcessStatus.FAILED);
                instance.setLastError("No route matched for activity " + actDef.getActivityId() + " with FAIL policy");
                break;
            case RETRY_LAST:
                // RETRY_LAST 在 routeToNext 层面由 BACKWARD transition 处理
                // 如果到这里说明没有 BACKWARD 出边，等同于SKIP
                log.info("[RoutingService] RETRY_LAST but no BACKWARD edge, skipping: {}", actDef.getActivityId());
                break;
            case WAIT:
                log.info("[RoutingService] WAIT policy: waiting for new input at {}", actDef.getActivityId());
                break;
            case ESCALATE_HUMAN:
                // ★★★ Phase B-2: 升级到HUMAN例外介入 — 挂起流程, 由用户决策
                // 适用于: loop>3 BACKWARD重试耗尽 / 全局BACKWARD次数超限 / 无路由匹配
                log.warn("[RoutingService] ESCALATE_HUMAN: backward retry exhausted or no route, escalating: activity={}",
                    actDef.getActivityId());
                handleHumanEscalation(instance, actDef, "no_route_matched");
                break;
            case SKIP:
            default:
                // SKIP: 不入队，该分支自然结束
                break;
        }
    }

    // ===== BACKWARD 路由处理 =====

    /**
     * ★ W1-3 接线（2026-09-07，spec 第十节）：当前活动是否自动保存历史快照。
     * 默认 true（存量行为）；仅当活动定义显式配置 config.autoSaveSnapshot 时读取。
     */
    private boolean isAutoSaveSnapshotEnabled(ProcessInstance instance) {
        try {
            ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
            ActivityDefinition curDef = def != null
                ? def.findActivity(instance.getCurrentActivityId()).orElse(null) : null;
            if (curDef != null && curDef.getConfig() != null
                    && curDef.getConfig().containsKey("autoSaveSnapshot")) {
                ActivityExtensionConfig ext = curDef.getExtensionConfig();
                return ext == null || ext.isAutoSaveSnapshot();
            }
        } catch (Exception e) {
            log.warn("[RoutingService] 解析autoSaveSnapshot失败, 默认保存快照: {}", e.getMessage());
        }
        return true;
    }

    /**
     * 处理 BACKWARD 路由：重置目标活动状态为PENDING
     *
     * <p>对齐bpm-web routeBack逻辑：</p>
     * <ul>
     *   <li>保存当前活动上下文为历史（对应saveActivityHistoryInst）</li>
     *   <li>恢复目标活动的上下文（从VFS历史中恢复）</li>
     *   <li>重置目标活动状态为PENDING</li>
     * </ul>
     */
    private void handleBackwardTransition(ProcessInstance instance, Transition edge,
                                           Deque<String> activityQueue) {
        String targetId = edge.getTargetId();

        // ★ 保存当前活动上下文为历史 - 对齐bpm-web saveActivityHistoryInst
        // ★ W1-3 接线（2026-09-07，spec 第十节）：当前活动显式配置 config.autoSaveSnapshot=false 时跳过快照（默认true，存量零影响）
        //   （historyId 无条件生成：下方 restoreContext 恢复目标活动时需要引用该ID）
        String historyId = "h-" + instance.getCurrentActivityId() + "-" + System.currentTimeMillis();
        if (isAutoSaveSnapshotEnabled(instance)) {
            ActivityInstance currentActInst = engineCallback.findActivityInstance(instance, instance.getCurrentActivityId());
            if (currentActInst != null) {
                // Save history snapshot
                contextLayerManager.saveHistorySnapshot(instance.getInstanceId(), currentActInst.getActivityId(), historyId, instance.getContext(),
                    contextLayerManager.readActivityLayer(instance.getInstanceId(), currentActInst.getActivityId(), ContextLayer.KNOWLEDGE));
            }
        }

        // 记录重试次数
        String retryKey = "_retry_" + edge.getTransitionId();
        int currentRetry = (int) instance.getContext().getOrDefault(retryKey, 0);
        currentRetry++;
        instance.getContext().put(retryKey, currentRetry);

        // ★ 递增全局BACKWARD计数器
        int globalBackwardCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        globalBackwardCount++;
        instance.getContext().put("_global_backward_count", globalBackwardCount);

        // 重置目标活动状态为PENDING
        ActivityInstance targetActInstance = engineCallback.findActivityInstance(instance, targetId);
        if (targetActInstance != null) {
            targetActInstance.setStatus(ActivityStatus.PENDING);
            targetActInstance.setRetryCount(targetActInstance.getRetryCount() + 1);

            // ★ 清除目标活动的WORKING和HISTORY层，防止陈旧数据导致LLM循环
            // 先保存当前活动的WORKING到历史（作为回退上下文），再清空目标活动的旧数据
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.WORKING, new HashMap<>());
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.HISTORY, new HashMap<>());
            log.info("[RoutingService] BACKWARD: cleared WORKING/HISTORY layers for target={}", targetId);

            // ★ 从历史上下文恢复目标活动的PROCESS/KNOWLEDGE层（只读层，不覆盖）
            // 这些层由流程定义决定，不需要清除
            // Restore from history — 只恢复流程级上下文（非活动级）
            contextLayerManager.restoreContext(instance.getInstanceId(), historyId, targetId);
            Map<String, Object> restoredWorking = contextLayerManager.readActivityLayer(instance.getInstanceId(), targetId, ContextLayer.WORKING);
            if (restoredWorking != null && !restoredWorking.isEmpty()) {
                // 保留当前重试计数等运行时变量，覆盖业务上下文
                for (Map.Entry<String, Object> entry : restoredWorking.entrySet()) {
                    if (!entry.getKey().startsWith("_retry_")) {
                        instance.getContext().put(entry.getKey(), entry.getValue());
                    }
                }
                log.info("[RoutingService] BACKWARD: restored context from history for target={}", targetId);
            }

            log.info("[RoutingService] BACKWARD: resetting target={} to PENDING, retry={}/{}",
                targetId, currentRetry, edge.getMaxRetry());

            // 将目标活动加入队列重新执行
            activityQueue.addFirst(targetId); // 优先执行回退目标
        } else {
            log.warn("[RoutingService] BACKWARD target not found: {}", targetId);
        }
    }

    /**
     * ★★★ 2026-11-05（D26 修复）：路由到“本轮已执行过”的活动时，把预创建的活动实例重新武装（新执行轮次）。
     *
     * <p><b>根因</b>：`SkillFlowEngine.createInstance` 建实例时按定义**预创建每个活动的一个
     * ActivityInstance**（SkillFlowEngine.java:1580-1601）；推进循环用
     * `findActivityInstance(instance, activityId)` 取到的是**上一轮的同一个对象**，状态仍是
     * COMPLETED/SKIPPED，于是命中“已完成则跳过”分支（SkillFlowEngine.java:1850-1858、
     * :3273-3285）→ 队列耗尽 → `队列耗尽但当前活动未完成` → 实例停在 PAUSED，
     * 目标环节永远不会重新派发。</p>
     *
     * <p>实测（`00d7f51f…` 主管驳回）：`[RoutingService] XOR_SPLIT matched … rt_manager_back → nd_submit`
     * → `[RouteToEngine] success=true` → `[SkillFlowEngine] ★ 队列耗尽但当前活动未完成`。
     * 退回边 `rt_manager_back` 在定义里声明为 forward，因此不会走
     * {@link #handleBackwardTransition} 的重置逻辑；且驳回后重提还要再次进入 `nd_manager`
     * （同样是已 COMPLETED 的实例）⇒ 同一根因。</p>
     *
     * <p><b>口径</b>：只对**终态**实例做重置，PAUSED/PENDING/RUNNING/EVENT_WAITING 一律不动
     * （保证“正常前向推进”“等待中环节”零影响）。</p>
     */
    private boolean rearmTargetIfAlreadyExecuted(ProcessInstance instance, ActivityDefinition actDef,
                                                  Transition edge) {
        if (instance == null || edge == null || edge.getTargetId() == null || edge.getTargetId().isEmpty()) {
            return true;
        }
        String targetId = edge.getTargetId();
        ActivityInstance target = engineCallback.findActivityInstance(instance, targetId);
        if (target == null) {
            return true;
        }
        ActivityStatus st = target.getStatus();
        if (st == ActivityStatus.PENDING || st == ActivityStatus.RUNNING || st == ActivityStatus.PAUSED
                || st == ActivityStatus.EVENT_WAITING || st == ActivityStatus.WAITING_MERGE
                || st == ActivityStatus.SUSPENDED) {
            return true;
        }
        // ★ 2026-11-10（路线3 修复 · re-arm 策略收口）：只有**外部输入改变状态**的再入才允许重新武装：
        //   源活动是 HUMAN 门（人工确认/驳回后的回退或重提），或边本身声明为 BACKWARD（重试边）。
        //   普通 FORWARD 边命中"已执行过的目标"= 同纪元重复推进（实测 understand-subflow 在确认后
        //   从起始 IC 链重新武装并整链重跑），不得再武装，直接抑制本次推进。
        boolean externalInput = actDef != null
                && actDef.getType() == ActivityType.HUMAN;
        boolean backward = edge.getDirection() == Transition.Direction.BACKWARD;
        if (!externalInput && !backward) {
            log.warn("[RoutingService] ★ 拒绝重新武装(非HUMAN/非BACKWARD的重复推进): instance={}, from={}, "
                            + "transition={}, target={}, targetStatus={}",
                    instance.getInstanceId(), actDef != null ? actDef.getActivityId() : "?",
                    edge.getTransitionId(), targetId, st);
            return false;
        }
        log.info("[RoutingService] ★ 路由目标已是终态({}) → 重新武装为本轮新执行: instance={}, target={}, actInst={}",
                st, instance.getInstanceId(), targetId, target.getInstanceId());
        target.setStatus(ActivityStatus.PENDING);
        target.setStartTime(0L);
        target.setEndTime(0L);
        target.setOutputContext(new java.util.HashMap<>());
        target.setRetryCount(target.getRetryCount() + 1);
        try {
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.WORKING, new java.util.HashMap<>());
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.HISTORY, new java.util.HashMap<>());
        } catch (Exception ex) {
            log.warn("[RoutingService] ★ 重新武装: 清理目标活动层失败(非致命): target={}, err={}",
                    targetId, ex.getMessage());
        }
        try {
            instance.getContext().put("_reentry_total", ((Number) instance.getContext()
                    .getOrDefault("_reentry_total", 0)).intValue() + 1);
            instance.getContext().put("_reentry_last", targetId);
        } catch (Exception ignore) {
            // 仅诊断用途，失败不影响主流程
        }
        return true;
    }

    /**
     * ★★★ 2026-09-26（风暴治本）：**单实例路由匹配总预算**熔断（形状无关）。
     *
     * <p>与 {@code _loopGuardKey}（只防"连续同一转移"）互补：本方法按**累计**匹配次数判定，
     * 因此对"两条转移交替"这类环（实测 bs_validate ↔ bs_classify）同样生效。</p>
     *
     * @return true = 已熔断（调用方须**终止本次推进**）
     */
    @SuppressWarnings("unchecked")
    private boolean guardRoutingBudget(ProcessInstance instance, ActivityDefinition actDef, Transition edge) {
        try {
            java.util.Map<String, Object> ctx = instance.getContext();
            if (ctx == null) {
                return false;
            }
            if (Boolean.TRUE.equals(ctx.get("_loopGuardTripped"))) {
                return true;
            }
            int total = ctx.get("_routeMatchTotal") instanceof Number
                ? ((Number) ctx.get("_routeMatchTotal")).intValue() : 0;
            total++;
            ctx.put("_routeMatchTotal", total);

            java.util.List<String> trail;
            Object prev = ctx.get("_routeTrail");
            trail = (prev instanceof java.util.List)
                ? new java.util.ArrayList<>((java.util.List<String>) prev) : new java.util.ArrayList<>();
            trail.add(actDef.getActivityId() + "--" + edge.getTransitionId() + "-->");
            while (trail.size() > 12) {
                trail.remove(0);
            }
            ctx.put("_routeTrail", trail);

            // ★★★ 2026-11-06（D-W17 第二道闸）：同一活动在极短窗口内被反复调度 ⇒ 判死循环。
            //   路由总预算（200 跳）只拦"单进程内"爆炸，且要多烧 200 跳；
            //   实测 201 跳里同一对活动在毫秒级已来回几十次。此闸 5 次/5s 即判死，
            //   并写 lastError=ROUTE_LOOP_SUSPECTED，便于事后归因。
            java.util.Map<String, java.util.List<Long>> actHits =
                (java.util.Map<String, java.util.List<Long>>) ctx.get("_actHits");
            if (actHits == null) {
                actHits = new java.util.HashMap<>();
                ctx.put("_actHits", actHits);
            }
            java.util.List<Long> hits = actHits.get(actDef.getActivityId());
            if (hits == null) {
                hits = new java.util.ArrayList<>();
                actHits.put(actDef.getActivityId(), hits);
            }
            long hitNow = System.currentTimeMillis();
            hits.add(hitNow);
            while (!hits.isEmpty() && hitNow - hits.get(0) > ROUTE_LOOP_WINDOW_MS) {
                hits.remove(0);
            }
            if (hits.size() >= ROUTE_LOOP_ACT_HITS) {
                ctx.put("_loopGuardTripped", Boolean.TRUE);
                log.error("[RoutingService] ★★★ 疑似死循环（同活动 {}ms 内 {} 次）: instance={}, activity={}, 轨迹={}",
                    ROUTE_LOOP_WINDOW_MS, hits.size(), instance.getInstanceId(), actDef.getActivityId(), trail);
                instance.setStatus(ProcessStatus.FAILED);
                instance.setLastError("ROUTE_LOOP_SUSPECTED");
                return true;
            }

            if (total > ROUTE_MATCH_BUDGET) {
                ctx.put("_loopGuardTripped", Boolean.TRUE);
                log.error("[RoutingService] ★★★ 路由总预算熔断（疑似死循环）: instance={}, 累计匹配={}, 预算={}, 轨迹={}",
                    instance.getInstanceId(), total, ROUTE_MATCH_BUDGET, trail);
                instance.setStatus(ProcessStatus.FAILED);
                instance.setLastError("ROUTE_BUDGET_EXCEEDED");
                return true;
            }
        } catch (Exception e) {
            log.debug("[RoutingService] 路由预算检查失败(非致命): {}", e.getMessage());
        }
        return false;
    }

    /** 单实例路由匹配总预算（超出即判死循环并置 FAILED）。取 200 跳：正常流程远达不到，
     *  而任何死循环都会在极短时间内撞上，避免"秒级百万次 × 毫秒级日志"写爆磁盘。 */
    private static final int ROUTE_MATCH_BUDGET = 200;

    /**
     * ★★★ 2026-11-06（D-W17 第二道闸）：同一活动在 {@link #ROUTE_LOOP_WINDOW_MS} 窗口内
     * 被反复调度的次数阈值。取 5 次/5 秒：正常流程单活动在一秒级内不会重复命中 5 次，
     * 而实测死循环在同一对活动上的间隔是毫秒级 ⇒ 远早于 200 跳总预算即被拦下。
     */
    private static final int ROUTE_LOOP_ACT_HITS = 5;

    /** ★ 同上：第二道闸的观察窗口（5 秒）。 */
    private static final long ROUTE_LOOP_WINDOW_MS = 5000L;

    /**
     * ★★★ 2026-10-15（实例级推进去重）：同一实例对同一 `(活动, 边)` 在**本窗口内**的重复推进
     * 判定为"重复驱动"（非真实回环）⇒ 跳过。窗口取值依据：实测重复推进出现在**毫秒级**间隔
     * （同毫秒/数十毫秒内多次命中）；取 1500ms 既能吸收重复驱动，又不影响正常的跨跳时序。
     */
    private static final long DUPLICATE_ADVANCE_WINDOW_MS = 1500L;

    // ===== ★★★ 2026-09-27（死循环逻辑脱离 · 拓扑回环闸）=====

    /**
     * 拓扑回环闸：FORWARD 声明的边，若目标活动**已在本实例执行过**且目标不是 HUMAN 门，
     * 则实为"自动重入"（回环性与声明无关，以拓扑事实为准）。
     *
     * <p>预算：同一条边在同一**纪元**（最近一次 HUMAN 门完成之后）内允许自动重入 1 次
     * （给"校验失败→退回→重跑"这类单次自动返工留出空间）；第 2 次 = 两次迭代之间没有任何
     * 外部输入、状态不可能变化 = 确定性死循环 → 实例置 FAILED 并单行 ERROR（fail-fast）。</p>
     *
     * <p>为什么不用 ESCALATE_HUMAN：熔断时上下文已证明"自动重试无意义"，升级人工只会把
     * 死循环换个入口；流程作者应在定义里把回环边显式声明为 BACKWARD+maxRetry 或把重试
     * 落点改到 HUMAN 门。已配置 ESCALATE 的声明确 BACKWARD 边仍走原有
     * {@code checkLoopEscalation} 路径，不受本闸影响。</p>
     *
     * @return true = 已熔断（实例已置 FAILED，调用方须终止推进）
     */
    private boolean guardAutoReworkReentry(ProcessInstance instance, ProcessDefinition definition,
                                           ActivityDefinition actDef, Transition edge) {
        try {
            Map<String, Object> ctx = instance.getContext();
            if (ctx == null) {
                return false;
            }
            if (Boolean.TRUE.equals(ctx.get("_loopGuardTripped"))) {
                return true;
            }
            ActivityDefinition targetDef = definition.findActivity(edge.getTargetId()).orElse(null);
            if (targetDef == null) {
                return false;
            }
            // HUMAN 门 / END 属"外部输入域"：目标态必然变化，天然有限，放行
            if (targetDef.isEndNode() || targetDef.getType() == ActivityType.HUMAN) {
                return false;
            }
            if (!isVisited(instance, edge.getTargetId())) {
                return false;
            }
            String key = "_autoRework_" + edge.getTransitionId();
            int n = ctx.get(key) instanceof Number ? ((Number) ctx.get(key)).intValue() + 1 : 1;
            ctx.put(key, n);
            if (n == 1) {
                log.warn("[RoutingService] 自动重入(拓扑回环,放行一次): from={}, transition={} --> to={}, "
                        + "declared=FORWARD(实际回环), instance={}",
                    actDef.getActivityId(), edge.getTransitionId(), edge.getTargetId(), instance.getInstanceId());
                return false;
            }
            ctx.put("_loopGuardTripped", Boolean.TRUE);
            Object trailObj = ctx.get("_routeTrail");
            log.error("[RoutingService] ★★★ 自动回环闸熔断（同纪元第{}次重入, 无外部输入的死循环）: "
                    + "instance={}, transition={} {} --> {}, 轨迹={}",
                n, instance.getInstanceId(), edge.getTransitionId(),
                actDef.getActivityId(), edge.getTargetId(), trailObj);
            instance.setStatus(ProcessStatus.FAILED);
            return true;
        } catch (Exception e) {
            log.debug("[RoutingService] 拓扑回环闸检查失败(非致命): {}", e.getMessage());
            return false;
        }
    }

    /**
     * ★★★ 2026-10-15（实例级推进去重）：同一实例在**同一短窗**内对同一 `(活动, 边)` 的重复推进，
     * 视为"同一逻辑跳被重复驱动"，而非真实回环 —— 调用方据此**跳过**（不计数、不熔断、不推进）。
     *
     * <p>判据落点：实例上下文（故天然按实例隔离），键 {@code _lastAdv_<activityId>_<transitionId>}，
     * 值 = 最近一次该跳被推进的毫秒时间戳。</p>
     *
     * <p><b>为什么需要</b>：回环闸 {@link #guardAutoReworkReentry} 以"同纪元同边第 2 次重入 = 死循环"
     * 为判据，其前提是"两次之间无外部输入"。但**重复驱动**（外部/引擎同一跳被推进多次）同样会把
     * 计数迅速打满 —— 教育版实测 `t_detect_to_rag` 累计 40 次命中、毫秒级并行/串行重复，最终
     * 假熔断为 FAILED。本闸先于计数闸生效，把"重复"与"回环"区分开。</p>
     *
     * @return true = 判定为重复推进（调用方应跳过本跳）
     */
    private boolean isDuplicateAdvance(ProcessInstance instance, ActivityDefinition actDef, Transition edge) {
        try {
            if (instance == null || actDef == null || edge == null) {
                return false;
            }
            Map<String, Object> ctx = instance.getContext();
            if (ctx == null) {
                return false;
            }
            String key = "_lastAdv_" + actDef.getActivityId() + "_" + edge.getTransitionId();
            long now = System.currentTimeMillis();
            Object prev = ctx.get(key);
            ctx.put(key, now);
            if (prev instanceof Number) {
                long delta = now - ((Number) prev).longValue();
                if (delta >= 0 && delta < DUPLICATE_ADVANCE_WINDOW_MS) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            log.debug("[RoutingService] 实例级推进去重检查失败(非致命): {}", e.getMessage());
            return false;
        }
    }

    /**
     * ★★★ 2026-11-06（D-W18-R2）：是否"显式驳回/退回类动作"。
     *
     * <p>判据双通道，任一命中即为驳回：</p>
     * <ol>
     *   <li>实例上下文里的人工动作（{@code approvalAction}/{@code userAction}/…）含
     *       reject/refuse/return/rollback/back ⇒ 用户在 HUMAN 门上显式做了否定决策；</li>
     *   <li>出边条件本身声明的是否定分支（如 {@code approvalAction == 'rejected'}）⇒
     *       该边只在驳回时可达，二次触发是合法返工。</li>
     * </ol>
     *
     * <p>命中后**不参与**时间窗去重、也不写入去重时间戳，避免驳回时间戳反而挡掉紧随其后的重提。</p>
     */
    private boolean isExplicitRejectAction(ProcessInstance instance, Transition edge) {
        try {
            String action = currentHumanAction(instance);
            if (action != null) {
                String a = action.toLowerCase();
                if (a.contains("reject") || a.contains("refus") || a.contains("return")
                        || a.contains("rollback") || a.endsWith("back")) {
                    return true;
                }
            }
            String cond = edge == null ? null : edge.getCondition();
            if (cond != null) {
                String c = cond.toLowerCase();
                if ((c.contains("reject") || c.contains("refus")) && c.contains("action")) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            log.debug("[RoutingService] 驳回动作判定失败(非致命): {}", e.getMessage());
            return false;
        }
    }

    /** 当前人工动作原始值（approvalAction / userAction / _humanAction / approvalResult），无则 null。 */
    private String currentHumanAction(ProcessInstance instance) {
        try {
            Map<String, Object> ctx = instance == null ? null : instance.getContext();
            if (ctx == null) {
                return null;
            }
            for (String k : new String[]{"approvalAction", "userAction", "_humanAction", "approvalResult"}) {
                Object v = ctx.get(k);
                if (v != null && !String.valueOf(v).trim().isEmpty()) {
                    return String.valueOf(v).trim();
                }
            }
        } catch (Exception ignore) {
            // 上下文不可读时按"非驳回"处理（保持原去重语义）
        }
        return null;
    }

    /**
     * 起始活动判定：**无任何入边**的活动（流程内不可能回环到达 ⇒ 出现即意味着"外部重驱动"）。
     *
     * <p>用途：`handleXorSplit` 中据此把"从起始活动重新推进"视为**新纪元**并清空自动重入预算，
     * 避免上一纪元的计数把重驱动误判为死循环（教育版实测假熔断的触发路径）。</p>
     */
    private boolean isStartActivity(ProcessDefinition definition, String activityId) {
        try {
            if (definition == null || activityId == null || definition.getTransitions() == null) {
                return false;
            }
            for (Transition t : definition.getTransitions()) {
                if (t != null && activityId.equals(t.getTargetId())) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            log.debug("[RoutingService] 起始活动判定失败(非致命): {}", e.getMessage());
            return false;
        }
    }

    /** 纪元重置：HUMAN 门完成即清除全部自动重入预算（外部输入已改变状态，返工环重新合法）。 */
    private void clearAutoReworkBudgets(ProcessInstance instance) {
        try {
            Map<String, Object> ctx = instance.getContext();
            if (ctx == null) {
                return;
            }
            ctx.keySet().removeIf(k -> k != null && k.startsWith("_autoRework_"));
            // ★ 2026-10-19：HUMAN 门 = 新纪元，连续同转移计数同样清零 ——
            //   否则用户在同一门上多次重选分支（合法操作）会被累计成"连续同一转移"假熔断。
            ctx.remove("_loopGuardKey");
            ctx.remove("_loopGuardCount");
        } catch (Exception e) {
            log.debug("[RoutingService] 纪元重置失败(非致命): {}", e.getMessage());
        }
    }

    /** 记录已执行活动（"已访问"事实源；List 存储以兼容 ctx 的 JSON 序列化/反序列化）。 */
    private void recordVisited(ProcessInstance instance, String activityId) {
        try {
            Map<String, Object> ctx = instance.getContext();
            if (ctx == null || activityId == null) {
                return;
            }
            Object prev = ctx.get("_visitedActivities");
            List<String> visited = (prev instanceof java.util.Collection)
                ? new ArrayList<>((java.util.Collection<String>) prev) : new ArrayList<>();
            if (!visited.contains(activityId)) {
                visited.add(activityId);
                ctx.put("_visitedActivities", visited);
            }
        } catch (Exception e) {
            log.debug("[RoutingService] recordVisited失败(非致命): {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private boolean isVisited(ProcessInstance instance, String activityId) {
        Object prev = instance.getContext() != null
            ? instance.getContext().get("_visitedActivities") : null;
        return prev instanceof java.util.Collection
            && ((java.util.Collection<Object>) prev).contains(activityId);
    }

    /**
     * 检查BACKWARD路由是否可以重试
     * 归档后不允许回退（对应bpm-web归档后routeBack被拒绝）
     *
     * <p>防护机制：</p>
     * <ul>
     *   <li>1. 归档后不允许回退</li>
     *   <li>2. 单条BACKWARD边的maxRetry限制</li>
     *   <li>3. ★ 全局BACKWARD次数限制（同一流程实例总BACKWARD不超过3次），防止跨活动循环</li>
     * </ul>
     */
    private boolean canRetry(ProcessInstance instance, Transition edge, String currentActivityId) {
        // ★ 归档后不允许回退
        if (instance.isArchived()) {
            log.info("[RoutingService] Cannot retry: process is archived, BACKWARD rejected for {}", currentActivityId);
            return false;
        }
        if (edge.getMaxRetry() <= 0) {
            return false; // maxRetry=0表示不重试
        }

        String retryKey = "_retry_" + edge.getTransitionId();
        int currentRetry = (int) instance.getContext().getOrDefault(retryKey, 0);
        if (currentRetry >= edge.getMaxRetry()) {
            return false;
        }

        // ★ 全局BACKWARD次数限制：从GuardConfig读取，默认3次
        int maxBackward = getGuardConfig(instance).getEffectiveMaxBackwardCount();
        int globalRetryCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        if (globalRetryCount >= maxBackward) {
            log.warn("[RoutingService] Cannot retry: global BACKWARD limit reached ({}/{}) for instance={}",
                globalRetryCount, maxBackward, instance.getInstanceId());
            return false;
        }

        return true;
    }

    /**
     * 查找从指定活动出发的BACKWARD路由
     */
    private Transition findBackwardTransition(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
            .filter(t -> activityId.equals(t.getSourceId()) && t.getDirection() == Transition.Direction.BACKWARD)
            .findFirst()
            .orElse(null);
    }

    // ===== RouteToEngine 路由结果处理 =====

    /**
     * ★ 处理路由结果 — 根据RouteAction类型决定后续行为
     *
     * <p>5种路由动作：</p>
     * <ul>
     *   <li>AUTO_ADVANCE: TASK完成 → 自动推进到nextActivity</li>
     *   <li>LLM_DISPATCH: LLM指定 → 推进到LLM指定的活动</li>
     *   <li>HUMAN_CHOICE: 人工选择 → 暂停等待用户选择</li>
     *   <li>EVENT_WAIT: 事件等待 → 暂停等待外部事件</li>
     *   <li>TASK_COMPLETE: HUMAN完成 → 获取规则推进</li>
     *   <li>ARCHIVE: 到达END → 归档流程</li>
     * </ul>
     */
    public void handleRouteResult(ProcessInstance instance, ActivityDefinition actDef,
                                   ActivityInstance actInstance, ActivityRouteResult routeResult) {
        ProcessDefinition definition = engineCallback.getDefinition(instance.getDefinitionId());
        if (definition == null) return;

        switch (routeResult.getAction()) {
            case AUTO_ADVANCE:
            case TASK_COMPLETE:
                // 自动推进 — 将nextActivity加入队列继续执行
                String nextId = routeResult.getNextActivityId();
                if (nextId != null) {
                    log.info("[RoutingService] Auto-advancing: from={}, to={}, transition={}",
                        actDef.getActivityId(), nextId, routeResult.getTransitionId());
                    // 写入路由信息到上下文
                    instance.getContext().put("_lastTransitionId", routeResult.getTransitionId());
                    instance.getContext().put("_lastRouteAction", routeResult.getAction().name());
                    // 继续执行后续活动
                    Deque<String> queue = new ArrayDeque<>();
                    queue.add(nextId);
                    engineCallback.continueExecution(instance, definition, queue);
                }
                break;

            case LLM_DISPATCH:
                // LLM调度 — 推进到LLM指定的活动
                String llmTarget = routeResult.getNextActivityId();
                if (llmTarget != null) {
                    log.info("[RoutingService] LLM dispatch: from={}, to={}", actDef.getActivityId(), llmTarget);
                    instance.getContext().put("_lastRouteAction", "LLM_DISPATCH");
                    Deque<String> llmQueue = new ArrayDeque<>();
                    llmQueue.add(llmTarget);
                    engineCallback.continueExecution(instance, definition, llmQueue);
                }
                break;

            case HUMAN_CHOICE:
                // ★★★ 2026-09-26（HUMAN 恢复后被误判回"等用户选择"致流程卡死）：
                //   HUMAN 活动**已由用户确认闭环**（actInstance 已 COMPLETED）时，绝不能再回退为 PAUSED。
                //   〖实测取证 本地实例 业务报表，inst=19368cae〗/confirm 线程已按定义算出 XOR 命中
                //   `t_disambiguate_to_parse_when_attached` → `bs_parse`，并经 bridge routeTo 成功
                //   （日志 `RouteToEngine routeTo executed via bridge: … → …__bs_parse, success=true`）；
                //   但引擎侧 `RouteToEngine.resolveHumanRoute` 走的是"任务未完成"分支
                //   （判据 `_taskCompleted` 全仓**无写入方**）⇒ 6 条出边全量返回 ⇒ 返回 HUMAN_CHOICE
                //   ⇒ 本分支把它重新 PAUSED，**覆盖掉刚算好的路由**，流程永久停在歧义门
                //   （日志 10:31:47.606 XOR→bs_parse 之后 10:31:47.758 `HUMAN_CHOICE: paused`）。
                //   判据：活动实例状态 —— 首次派发时为 PAUSED/WORKING；恢复路径上 ResumeService 已置 COMPLETED。
                if (actInstance != null && actInstance.getStatus() == ActivityStatus.COMPLETED) {
                    log.info("[RoutingService] HUMAN_CHOICE 但活动已 COMPLETED(用户已确认闭环) → 不再暂停, 交由恢复路径已算出的路由推进: activity={}",
                        actDef.getActivityId());
                    break;
                }
                // 人工选择 — 暂停流程，等待用户选择
                actInstance.setStatus(ActivityStatus.PAUSED);
                instance.setCurrentActivityId(actDef.getActivityId());
                instance.setStatus(ProcessStatus.PAUSED);
                writeActivityPauseContext(instance, actDef, "HUMAN");
                log.info("[RoutingService] HUMAN_CHOICE: paused, routes={}",
                    routeResult.getNextRoutes() != null ? routeResult.getNextRoutes().size() : 0);
                break;

            case EVENT_WAIT:
                // 事件等待 — 暂停流程，等待外部事件触发
                actInstance.setStatus(ActivityStatus.PAUSED);
                instance.setCurrentActivityId(actDef.getActivityId());
                instance.setStatus(ProcessStatus.PAUSED);
                writeActivityPauseContext(instance, actDef, "AGENT_EVENT");
                log.info("[RoutingService] EVENT_WAIT: paused at activity={}", actDef.getActivityId());
                break;

            case ARCHIVE:
                // 流程归档
                archiveProcess(instance);
                log.info("[RoutingService] ARCHIVE: process archived");
                break;

            case NO_MATCH:
                // ★★★ B1修复(2026-09-13): NO_MATCH 必须触发活动级 noMatchPolicy，不能静默当作"分支自然结束"。
                // 根因: TASK 无任何出边(remote+local 均无路由)时 RouteToEngine 返回 NO_MATCH，
                //       原逻辑直接 break 让队列自然耗尽 → executeProcess 置 COMPLETED（失败静默, 审计 G5/B1）。
                // 修复: NO_MATCH 时调用 handleNoMatch —— FAIL→置 FAILED / ESCALATE_HUMAN→挂起 / WAIT→等待 / SKIP→自然结束。
                //       存量流程默认 noMatchPolicy=SKIP，行为不变；仅显式声明 FAIL/WAIT/ESCALATE_HUMAN 的活动改变行为。
                log.info("[RoutingService] NO_MATCH from RouteToEngine, handling noMatchPolicy: activity={}, policy={}",
                    actDef.getActivityId(), actDef.getNoMatchPolicy());
                handleNoMatch(instance, actDef, null);
                break;

            // ===== ★★★ Phase A-2: HUMAN一等公民操作路由处理 =====

            case SPECIAL_SEND:
                // 特送 — 跨步骤routeTo目标（HUMAN SPECIAL_SEND操作触发）
                // 行为类似AUTO_ADVANCE：推进到nextActivityId继续执行
                {
                    String specialSendTarget = routeResult.getNextActivityId();
                    if (specialSendTarget != null) {
                        log.info("[RoutingService] SPECIAL_SEND: from={}, to={}, transition={}",
                            actDef.getActivityId(), specialSendTarget, routeResult.getTransitionId());
                        instance.getContext().put("_lastTransitionId", routeResult.getTransitionId());
                        // ★ 使用 routeResult.getAction().name() 避免依赖 RouteAction 直接引用
                        instance.getContext().put("_lastRouteAction", routeResult.getAction().name());
                        Deque<String> sendQueue = new ArrayDeque<>();
                        sendQueue.add(specialSendTarget);
                        engineCallback.continueExecution(instance, definition, sendQueue);
                    } else {
                        log.warn("[RoutingService] SPECIAL_SEND missing nextActivityId: activity={}",
                            actDef.getActivityId());
                    }
                }
                break;

            case DELEGATED:
                // 委托 — 路由到委托目标（HUMAN DELEGATE_H2A/H2H/H2T操作触发）
                // 行为类似AUTO_ADVANCE：推进到委托目标活动继续执行
                {
                    String delegateTarget = routeResult.getNextActivityId();
                    if (delegateTarget != null) {
                        log.info("[RoutingService] DELEGATED: from={}, to={}, type={}",
                            actDef.getActivityId(), delegateTarget, routeResult.getTransitionId());
                        instance.getContext().put("_lastTransitionId", routeResult.getTransitionId());
                        instance.getContext().put("_lastRouteAction", routeResult.getAction().name());
                        Deque<String> delegateQueue = new ArrayDeque<>();
                        delegateQueue.add(delegateTarget);
                        engineCallback.continueExecution(instance, definition, delegateQueue);
                    } else {
                        log.warn("[RoutingService] DELEGATED missing nextActivityId: activity={}",
                            actDef.getActivityId());
                    }
                }
                break;

            case RETURNED:
                // 退回 — HUMAN RETURN操作触发，BACKWARD路由
                // ★ 关键：如果RouteToEngine已提供显式退回目标，直接推进到该目标；
                //   否则不设置 _lastRouteAction，让 legacy routeToNext 处理 BACKWARD
                //   （routeToNext 通过遍历 BACKWARD transition 推断退回目标，与 NO_MATCH 路径一致）
                {
                    String returnTarget = routeResult.getNextActivityId();
                    if (returnTarget != null && !returnTarget.isEmpty()) {
                        log.info("[RoutingService] RETURNED with explicit target: from={}, to={}",
                            actDef.getActivityId(), returnTarget);
                        instance.getContext().put("_lastTransitionId", routeResult.getTransitionId());
                        instance.getContext().put("_lastRouteAction", routeResult.getAction().name());
                        Deque<String> returnQueue = new ArrayDeque<>();
                        returnQueue.add(returnTarget);
                        engineCallback.continueExecution(instance, definition, returnQueue);
                    } else {
                        // 无显式目标 — 不设置 _lastRouteAction（保持 null）
                        // 这样 routeHandledByEngine=false，legacy routeToNext 会被调用，
                        // 它通过遍历 BACKWARD transition 自动找到退回目标
                        log.info("[RoutingService] RETURNED without target, delegating to legacy routeToNext for BACKWARD: activity={}",
                            actDef.getActivityId());
                    }
                }
                break;

            case WITHDRAWN:
                // 收回 — HUMAN WITHDRAW操作触发，已发送但未执行的活动收回
                // ★ 关键：当前分支终止，不推进到下一个活动
                //   活动状态已被HumanOperationEngine设为WITHDRAWN，此处仅记录日志
                log.info("[RoutingService] WITHDRAWN: branch terminated, no advance: activity={}",
                    actDef.getActivityId());
                instance.getContext().put("_lastRouteAction", routeResult.getAction().name());
                break;

            // ===== ★★★ Phase B-1: AGENT_EVENT 并行触发路由处理 =====

            case PARALLEL_TRIGGER:
                // 并行触发 — AGENT_EVENT自活钩子埋点完成, 主流程立即推进, 事件分支触发时独立激活
                // ★ 与 AUTO_ADVANCE 的关键区别:
                //   - 主流程继续推进到 nextActivityId
                //   - 事件分支保持注册状态, 由 AgentEventBridge.handleEventForSubscription 异步触发 activateEventBranch
                //   - 活动状态保持 EVENT_WAITING (非PAUSED, 不阻塞)
                {
                    String parallelNext = routeResult.getNextActivityId();
                    if (parallelNext != null && !parallelNext.isEmpty()) {
                        log.info("[RoutingService] PARALLEL_TRIGGER: event activity={}, main flow advance to={}",
                            actDef.getActivityId(), parallelNext);
                        Deque<String> parallelQueue = new ArrayDeque<>();
                        parallelQueue.add(parallelNext);
                        engineCallback.continueExecution(instance, definition, parallelQueue);
                    } else {
                        // 主流程无下一活动(到达END) — 仅事件分支独立运行, 主流程归档
                        log.info("[RoutingService] PARALLEL_TRIGGER: event activity={}, main flow archive (event branch independent)",
                            actDef.getActivityId());
                        // 不主动archive, 让队列自然耗尽触发完成事件
                    }
                }
                break;
            }
    }

    // ===== 辅助方法（从 SkillFlowEngine 完整复制）=====

    /**
     * 归档流程 - 对应bpm-web WorkflowClientServiceImpl.completeProcessInst()
     * 归档后不允许回退（BACKWARD路由被拒绝）
     */
    private void archiveProcess(ProcessInstance instance) {
        // ★★★ P0 防御性检查 (2026-07-25): 防止重复归档导致 NPE (与 SkillFlowEngine.archiveProcess 一致)
        if (instance == null) {
            log.warn("[RoutingService] archiveProcess called with null instance, skipping");
            return;
        }
        if (instance.getStatus() == ProcessStatus.ARCHIVED) {
            log.warn("[RoutingService] Process already archived, skipping duplicate archive: instanceId={}",
                instance.getInstanceId());
            return;
        }

        instance.setStatus(ProcessStatus.ARCHIVED);
        instance.setEndTime(System.currentTimeMillis());

        // ★ 2026-11-02（远端状态同步）：本地归档必须同步远端 completeProcessInst，
        //   否则远端流程永远停留在 RUNNING，与本地 ARCHIVED 不一致（实测 fin-tool-audit-expense）。
        //   非致命：远端不可用/已归档只 WARN，不阻断本地归档。
        if (remoteDelegator != null) {
            try {
                remoteDelegator.delegateCompleteToRemote(instance);
            } catch (Exception e) {
                log.error("[RoutingService] ★ D-W21 远端completeProcessInst失败(本地已归档, BPM终态未收口): instanceId={}, err={}",
                        instance.getInstanceId(), e.getMessage(), e);
            }
        }

        String instanceId = instance.getInstanceId();
        String currentActivityId = instance.getCurrentActivityId();

        // ★ Archive context — 通过VfsFolder归档
        Map<String, Object> archiveContext = contextCompressor.buildFullContext(instanceId, currentActivityId);
        VfsFolder archiveFolder = instance.getArchiveFolder();
        if (archiveFolder == null) {
            log.warn("[RoutingService] archiveFolder is null for instance {}, skipping VFS archive",
                instanceId);
        } else {
            vfsManager.archiveProcess(archiveFolder, archiveContext, null);
        }

        // ★ 清理AgentEventBridge订阅
        if (agentEventBridge != null) {
            agentEventBridge.cleanupProcessSubscriptions(instanceId);
        }

        // ★★★ 修复(2026-08-25): 流程归档时, 将仍处于 EVENT_WAITING(AGENT_EVENT自活埋点) 的活动补发终态。
        //   根因: ae_compile_verify 等待 compile_completed 事件, 但 BPM 场景无真实编译, 事件永不触发,
        //   活动永久 EVENT_WAITING → 前端 timeline 显示"未完结步骤"(阶段进度 2/3 等), 只能依赖
        //   flow_complete 前端归一兜底, 事件流不完整。
        //   此时主流程已归档(订阅已清理, 事件不会再被消费) → 置 SKIPPED + 补发 flow_step 终态,
        //   让前端收到真实的 completed/skipped 事件(与 _finalizePhaseTimeline 兜底双保险)。
        //   ★ 与 SkillFlowEngine.archiveProcess 保持一致的补发逻辑。
        ProcessDefinition archiveDef = engineCallback.getDefinition(instance.getDefinitionId());
        for (net.ooder.scene.flow.instance.SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai.getStatus() == ActivityStatus.EVENT_WAITING) {
                    ai.setStatus(ActivityStatus.SKIPPED);
                    ActivityDefinition actDef = archiveDef != null
                        ? archiveDef.findActivity(ai.getActivityId()).orElse(null) : null;
                    if (actDef != null) {
                        engineCallback.writeExecutionSummary(instance, ai, actDef, "SKIPPED",
                            "事件未触发，流程已归档，活动跳过");
                        eventPublisher.fireActivityCompleted(instance, ai, actDef,
                            archiveDef != null ? archiveDef : new ProcessDefinition());
                        log.info("[RoutingService] ★ AGENT_EVENT 归档补发终态: activity={}, status=SKIPPED(事件未触发)",
                            ai.getActivityId());
                    } else {
                        log.warn("[RoutingService] AGENT_EVENT 归档补发终态: 活动定义未找到 activity={}",
                            ai.getActivityId());
                    }
                }
            }
        }

        // ★ Archive knowledge
        List<String> activityIds = instance.getSwimLaneInstances().stream()
            .flatMap(lane -> lane.getActivities().stream())
            .map(ActivityInstance::getActivityId)
            .collect(Collectors.toList());
        knowledgeFlywheel.archiveKnowledgeToBase(instanceId, instance.getDefinitionId(), activityIds);

        // ★ D-W15 B 批（2026-11-06）：与 SkillFlowEngine.archiveProcess 对齐 —— 归档终态落一笔
        //   reason=ARCHIVED 快照；严格写入 + 单调 stateVersion，旧 PAUSE 快照不会被覆盖回去。
        if (snapshotService != null) {
            snapshotService.saveSnapshotStrict(instance, ProcessInstanceSnapshotService.REASON_ARCHIVED);
        }

        // ★ 流程归档事件
        ProcessDefinition definition = engineCallback.getDefinition(instance.getDefinitionId());
        eventPublisher.fireProcessArchived(instance, definition != null ? definition : new ProcessDefinition());

        log.info("[RoutingService] Process archived: instanceId={}, duration={}ms (归档后不允许回退)",
            instance.getInstanceId(), instance.getDuration());
    }

    /**
     * ★★★ Phase B-2: HUMAN例外介入处理 — 创建合成HUMAN EXCEPTION_INTERVENTION活动并挂起流程
     *
     * <p><b>触发场景：</b></p>
     * <ul>
     *   <li>BACKWARD重试次数超限（loop &gt; 3）</li>
     *   <li>全局BACKWARD次数超限（默认3次）</li>
     *   <li>无路由匹配 + noMatchPolicy=ESCALATE_HUMAN</li>
     *   <li>自活事件超时未触发（可选）</li>
     * </ul>
     *
     * <p><b>处理流程：</b></p>
     * <ol>
     *   <li>创建合成 ActivityInstance, 状态=PAUSED, humanMode=EXCEPTION_INTERVENTION</li>
     *   <li>注入 _interventionRequired + _exceptionContext + _exceptionReason 上下文</li>
     *   <li>挂起流程实例 (instance.setStatus=PAUSED, 设置 _interventionActivityId)</li>
     *   <li>通过 emitGuardEvent 推送 guard_escalation SSE事件, 前端渲染HUMAN操作栏</li>
     *   <li>用户决策(RESUME_FORCE_RETRY / TERMINATE / MODIFY_CONTEXT / ESCALATE)后通过 resumeActivity 恢复</li>
     * </ol>
     *
     * @param instance      流程实例
     * @param failedActDef  失败的活动定义
     * @param reasonCode    介入原因代码（"backward_exhausted" / "global_backward_exceeded" / "no_route_matched"）
     */
    private void handleHumanEscalation(ProcessInstance instance, ActivityDefinition failedActDef, String reasonCode) {
        String failedActivityId = failedActDef.getActivityId();

        // ★★★ P0 死循环止血 (2026-07-29): 循环检测器 — 同一活动连续触发 guard_escalation 超过阈值则终止流程
        // 根因: 路由条件不匹配 → handleHumanEscalation → _interventionRequired=true → 用户点击按钮 →
        //       清理标记 + 状态 PAUSED→PENDING → 流程恢复 → 再次路由不匹配 → 再次 handleHumanEscalation → 死循环
        // 修复: 记录同一 failedActivityId 的 escalation 次数，超过 2 次直接 FAILED 流程，不再触发新的 escalation。
        //       阈值=2 容忍首次介入（可能是用户误操作），第二次确认是路由根因问题，强制终止。
        String escalationCountKey = "_escalation_count_" + failedActivityId;
        int escalationCount = 0;
        Object countVal = instance.getContext().get(escalationCountKey);
        if (countVal instanceof Number) {
            escalationCount = ((Number) countVal).intValue();
        }
        escalationCount++;
        instance.getContext().put(escalationCountKey, escalationCount);

        if (escalationCount > 2) {
            log.error("[RoutingService] ★★★ 死循环检测: activity={} 连续触发 guard_escalation {} 次 (阈值=2), " +
                "强制终止流程 instanceId={}, reasonCode={}",
                failedActivityId, escalationCount, instance.getInstanceId(), reasonCode);
            // 清理介入标记，避免残留
            instance.getContext().remove("_interventionRequired");
            instance.getContext().remove("_interventionActivityId");
            instance.getContext().remove("_intervenedFailedActivityId");
            instance.getContext().remove("_exceptionContext_" + failedActivityId);
            instance.getContext().remove("_exceptionReason_" + failedActivityId);
            instance.getContext().remove("_availableOperations_" + failedActivityId);
            instance.getContext().put("_loop_terminated", true);
            instance.getContext().put("_loop_terminated_reason",
                "活动[" + failedActivityId + "]连续触发例外介入" + escalationCount + "次，疑似路由条件无法满足，已强制终止");
            // 将流程标记为 FAILED
            instance.setStatus(ProcessStatus.FAILED);
            instance.setCurrentActivityId(failedActivityId);
            // 推送终止事件给前端
            String failMsg = String.format("活动[%s]路由条件持续不匹配，已强制终止流程（连续触发例外介入%d次）",
                failedActDef.getDisplayName() != null ? failedActDef.getDisplayName() : failedActivityId,
                escalationCount);
            engineCallback.emitGuardEvent(instance, "loop_terminated", failMsg);
            if (eventPublisher != null) {
                try {
                    eventPublisher.fireGuardEscalation(instance, failedActDef, new ActivityInstance(),
                        "loop_terminated", failMsg);
                } catch (Exception e) {
                    log.warn("[RoutingService] fireGuardEscalation(loop_terminated) failed (non-fatal): {}", e.getMessage());
                }
            }
            return; // 直接返回，不再执行后续 escalation 逻辑
        }

        // ★★★ v3 模式感知: 从 context 读取 workMode
        String workModeStr = (String) instance.getContext().get("workMode");

        // ★★★ v3 CHAT模式: 不弹面板，自动跳过 escalation（交由 LLM 兜底处理）
        if (workModeStr != null && WorkMode.is(workModeStr, WorkMode.CHAT)) {
            log.info("[RoutingService] CHAT模式 escalation: activity={}, reason={}, 自动跳过例外介入(不弹面板)",
                failedActivityId, reasonCode);
            // 清理介入标记，避免残留
            instance.getContext().remove("_interventionRequired");
            instance.getContext().remove("_interventionActivityId");
            instance.getContext().remove("_intervenedFailedActivityId");
            instance.getContext().remove("_exceptionContext_" + failedActivityId);
            instance.getContext().remove("_exceptionReason_" + failedActivityId);
            instance.getContext().remove("_availableOperations_" + failedActivityId);
            // 标记为自动跳过，前端和LLM层可据此感知
            instance.getContext().put("_escalation_auto_skipped", true);
            instance.getContext().put("_escalation_auto_skip_reason", reasonCode);
            // 不挂起流程，直接返回（LLM 兜底会在后续步骤接管）
            return;
        }

        log.warn("[RoutingService] ★ guard_escalation 触发: activity={}, reason={}, escalationCount={}/2, instanceId={}",
            failedActivityId, reasonCode, escalationCount, instance.getInstanceId());

        String interventionActivityId = "intervene-" + failedActivityId + "-" + System.currentTimeMillis();

        // ★ Step 1: 创建合成的HUMAN EXCEPTION_INTERVENTION活动实例
        ActivityInstance interventionAct = new ActivityInstance();
        interventionAct.setInstanceId(interventionActivityId);
        interventionAct.setActivityId(failedActivityId + "_intervene");
        interventionAct.setProcessInstanceId(instance.getInstanceId());
        interventionAct.setStatus(ActivityStatus.PAUSED);
        interventionAct.setStartTime(System.currentTimeMillis());
        interventionAct.setExtension("interventionFor", failedActivityId);
        interventionAct.setExtension("humanMode", "EXCEPTION_INTERVENTION");
        interventionAct.setExtension("interventionReason", reasonCode);

        // ★ Step 2: 注入介入操作上下文
        Map<String, Object> exceptionContext = new LinkedHashMap<>();
        exceptionContext.put("failedActivityId", failedActivityId);
        exceptionContext.put("reasonCode", reasonCode);
        exceptionContext.put("occurredAt", System.currentTimeMillis());

        // 收集重试统计信息(供SSE推送展示给用户)
        int globalBackwardCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String retryKey = "_retry_exceeded";
        Object retryExceeded = instance.getContext().get(retryKey);
        exceptionContext.put("globalBackwardCount", globalBackwardCount);
        exceptionContext.put("retryExceeded", retryExceeded);

        // 可用介入操作(默认全部可用, 无需DESIGNER定义)
        List<String> availableOps = Arrays.asList(
            "INTERVENE_EXCEPTION",  // 例外介入主操作(显示介入面板)
            "RESUME",                // 强制重试(忽略重试限制)
            "TERMINATE",             // 终止流程
            "SEND"                   // 跳过当前节点继续推进
        );
        exceptionContext.put("availableOperations", availableOps);

        // ★★★ v3 模式感知: 注入 workMode 和 nextRouteDefs 到 exceptionContext
        //   workMode: architect/business/chat — 前端据此决定渲染模式
        //   nextRouteDefs: 当前活动的出边列表(跳过条件判断) — 前端据此渲染步骤选项
        exceptionContext.put("workMode", workModeStr != null ? workModeStr : "architect");
        try {
            ProcessDefinition procDef = engineCallback.getDefinition(instance.getDefinitionId());
            if (procDef != null) {
                List<Transition> outgoingTransitions = procDef.getTransitionsFrom(failedActivityId);
                if (outgoingTransitions != null && !outgoingTransitions.isEmpty()) {
                    List<Map<String, Object>> routeDefs = new ArrayList<>();
                    for (Transition t : outgoingTransitions) {
                        if (!"FORWARD".equals(t.getDirection())) continue;
                        Map<String, Object> rd = new LinkedHashMap<>();
                        rd.put("transitionId", t.getTransitionId());
                        rd.put("targetId", t.getTargetId());
                        rd.put("condition", t.getCondition() != null ? t.getCondition() : "");
                        rd.put("label", t.getLabel() != null ? t.getLabel() : t.getTargetId());
                        rd.put("priority", t.getPriority());
                        routeDefs.add(rd);
                    }
                    exceptionContext.put("nextRouteDefs", routeDefs);
                    // 同时在 instance context 中存一份，供 SseEventPushListener 读取
                    instance.getContext().put("_nextRouteDefs_" + failedActivityId, routeDefs);
                }
            }
        } catch (Exception e) {
            log.warn("[RoutingService] 获取 nextRouteDefs 失败 (non-fatal): {}", e.getMessage());
        }
        instance.getContext().put("_interventionRequired", true);
        instance.getContext().put("_interventionActivityId", interventionActivityId);
        // ★★★ P2-3 修复(2026-07-27): 存储真实 failedActivityId, 供 executeInterveneException 反查 (详见 HumanEscalationService 同名修复)
        instance.getContext().put("_intervenedFailedActivityId", failedActivityId);
        instance.getContext().put("_exceptionContext_" + failedActivityId, exceptionContext);
        instance.getContext().put("_exceptionReason_" + failedActivityId, reasonCode);
        instance.getContext().put("_availableOperations_" + failedActivityId, availableOps);

        // ★ Step 3: 挂起流程实例
        instance.setStatus(ProcessStatus.PAUSED);
        instance.setCurrentActivityId(failedActivityId);
        instance.getContext().put("_guard_paused_reason", "HUMAN_ESCALATION");
        instance.getContext().put("_guard_paused_detail",
            "Activity " + failedActivityId + " escalated to HUMAN intervention: " + reasonCode);

        // ★ Step 4: 通过SSE推送介入事件
        String message = String.format("活动[%s]触发HUMAN介入: %s (全局回退次数=%d/3)",
            failedActDef.getDisplayName() != null ? failedActDef.getDisplayName() : failedActivityId,
            reasonCode, globalBackwardCount);
        engineCallback.emitGuardEvent(instance, "guard_escalation", message);

        // ★★★ Phase B-2 SSE推送: 通过FlowEventListener链触发SseEventPushListener.onGuardEscalation
        // emitGuardEvent仅推送到ContextEventBus(面向StudioChatRouter/ChatContextManager),
        // SseEventPushListener无法感知, 故需独立调用eventPublisher.fireGuardEscalation
        // 将interventionRequired/exceptionContext/availableOperations推送到前端SSE通道
        if (eventPublisher != null) {
            try {
                eventPublisher.fireGuardEscalation(instance, failedActDef, interventionAct, reasonCode, message);
            } catch (Exception e) {
                log.warn("[RoutingService] fireGuardEscalation failed (non-fatal): {}", e.getMessage());
            }
        }

        log.warn("[RoutingService] HUMAN escalation triggered: activity={}, reason={}, interventionActId={}, globalBackward={}/3",
            failedActivityId, reasonCode, interventionActivityId, globalBackwardCount);
    }

    /**
     * ★★★ Phase B-3: loop >3 反向重试耗尽 → ESCALATE_HUMAN 触发 HUMAN 例外介入
     *
     * <p><b>调用契约：</b>当 canRetry() 返回 false 时（单边 maxRetry 耗尽 或 全局 BACKWARD 次数超限），
     * 调用本方法检查活动是否配置了 noMatchPolicy=ESCALATE_HUMAN。若是，调用 handleHumanEscalation
     * 让用户决策；若否，返回 false 让调用方继续执行原有 _retry_exceeded 逻辑。</p>
     *
     * <p><b>reason 区分：</b></p>
     * <ul>
     *   <li>global_backward_exceeded — 全局 BACKWARD 次数超限（_global_backward_count &gt;= maxBackwardCount）</li>
     *   <li>backward_exhausted       — 单条 BACKWARD 边 maxRetry 耗尽</li>
     * </ul>
     *
     * @param instance     流程实例
     * @param actDef       失败的活动定义（必须包含 noMatchPolicy）
     * @param edge         触发耗尽的 BACKWARD 转换（用于判断是 per-edge 还是 global）
     * @return true=已升级到HUMAN介入（调用方应停止后续路由）；false=未升级（调用方继续现有逻辑）
     */
    private boolean checkLoopEscalation(ProcessInstance instance, ActivityDefinition actDef, Transition edge) {
        if (actDef == null) return false;
        NoMatchPolicy policy = actDef.getNoMatchPolicy();
        if (policy != NoMatchPolicy.ESCALATE_HUMAN) {
            // 未配置 ESCALATE_HUMAN — 不触发例外介入, 保持原有行为
            return false;
        }
        // 区分 reason: 全局次数超限 vs 单边耗尽
        int maxBackward = getGuardConfig(instance).getEffectiveMaxBackwardCount();
        int globalRetryCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String reasonCode = (globalRetryCount >= maxBackward)
            ? "global_backward_exceeded"
            : "backward_exhausted";
        log.warn("[RoutingService] ★★★ Phase B-3 loop>3 escalation: activity={}, policy={}, reason={}, globalBackward={}/{}, edgeRetry={}",
            actDef.getActivityId(), policy, reasonCode, globalRetryCount, maxBackward,
            edge != null ? edge.getMaxRetry() : -1);
        handleHumanEscalation(instance, actDef, reasonCode);
        return true;
    }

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

            log.info("[RoutingService] Activity pause context written to VFS: inst={}, activity={}", instId, actDef.getActivityId());
        } catch (Exception e) {
            log.warn("[RoutingService] Failed to write activity pause context: {}", e.getMessage());
        }
    }

    /**
     * ★ 获取流程的GuardConfig — 从流程定义中读取，兼容旧流程。
     *
     * <p>原 SkillFlowEngine 私有方法，通过 definitions Map 查找定义后委托给 {@link GuardService}。</p>
     */
    private GuardConfig getGuardConfig(ProcessInstance instance) {
        ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
        return guardService.getGuardConfig(def);
    }

    /**
     * 获取所有 sourceId=currentActivity 的出边，按priority排序
     */
    private List<Transition> getOutgoingTransitions(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
            .filter(t -> activityId.equals(t.getSourceId()))
            .sorted(Comparator.comparingInt(Transition::getPriority))
            .collect(Collectors.toList());
    }
}
