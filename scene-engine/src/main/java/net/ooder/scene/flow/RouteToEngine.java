package net.ooder.scene.flow;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.SplitMode;
import net.ooder.scene.collaboration.UnifiedPerformerConfig;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.expression.FlowExpressionEvaluator;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 统一路由引擎 — 7种Activity类型的routeTo规则实现
 *
 * <p>新旧对比：</p>
 * <pre>
 * 【旧模型】步骤号驱动：
 *   Step1 → Step2 → Step3 → ... → 完成后自动推进
 *   问题：LLM/HUMAN/Event节点无法通过步骤号驱动
 *
 * 【新模型】ActivityInst + routeTo驱动：
 *   TASK:         内部steps执行 → routeToNext自动推进
 *                 (taskMode=SCENE_GROUP时，走resolveSceneGroupRoute)
 *   LLM_AGENT:    LLM回复routeTo命令 → 调度到指定活动
 *   HUMAN:        推送nextRoutes给用户 → 用户选择后routeTo / 任务完成后routeTo
 *   AGENT_EVENT:  暂停等待外部事件 → 事件触发后routeTo
 *   SUBPROCESS:   子流程执行完毕后 → routeTo推进
 *   CALL_ACTIVITY: 调用活动执行完毕后 → routeTo推进
 * </pre>
 *
 * <p>★ 委托架构：本引擎仅负责ActivityType语义判定，实际路由执行委托给
 * {@link RemoteWorkflowBridge}，它调用成熟的 {@code WorkflowClientServiceImpl.routeTo}
 * 完成多引擎协调（rightEngine/deviceEngine/eventEngine/agentEngine/serviceEngine/
 * dataEngine/fileEngine/workflowEngine + AND_JOIN/SPLIT处理）。</p>
 *
 * <p>不重复实现以下逻辑（由WorkflowClientServiceImpl提供）：</p>
 * <ul>
 *   <li>条件评估（RouteConditionFilter + FilterChain + 权限检查）</li>
 *   <li>transition匹配（workflowEngine.getNextRoutes）</li>
 *   <li>BACKWARD路由（routeBack + 历史恢复 + 状态重置）</li>
 *   <li>AND_JOIN suspend/combine</li>
 *   <li>AND_SPLIT multi-route</li>
 *   <li>多引擎协调（right/device/event/agent/service/data/file）</li>
 * </ul>
 */
public class RouteToEngine {

    private static final Logger log = LoggerFactory.getLogger(RouteToEngine.class);

    /**
     * 远程BPM桥接 — 委托给WorkflowClientServiceImpl
     */
    private WorkflowBridge workflowBridge;

    /**
     * 本地流程定义查找 — 用于ActivityType语义判定和END节点检查
     */
    private ProcessDefinition localDefinition;

    /**
     * ★ 2026-11-11（条件路由专项）：与 RoutingService 同口径的条件求值器。
     *
     * <p>bridge 返回的是"定义级候选路由"，不承担条件决策；本类必须在推进前按本地
     * transition 条件过滤，否则 `tables != null` 这类条件会被无视（实测导致 0 产物）。</p>
     */
    private final net.ooder.scene.flow.internal.ConditionEvaluator conditionEvaluator =
            new net.ooder.scene.flow.internal.ConditionEvaluator();

    /**
     * ★ O2-a（2026-11-06）：快照落盘服务 —— HUMAN 目标 routeTo 失败时必须把 {@code ERROR}
     * 与 {@code lastError} 写进磁盘，否则重启后水化回失败前的 {@code PAUSED}、失败证据全丢。
     */
    private net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService snapshotService;

    /**
     * ★ 2026-11-11（映射缺失降级 · 方案1）：最近一次 {@link #executeRouteTo} 是否走了
     * "远端映射缺失 → 仅本地推进" 降级（返回 true 但不代表远端已同步）。
     *
     * <p>调用方（{@code RemoteRouteSyncService}）据此把日志从 success 降为 WARN，
     * 避免把"远端镜像未建"当成真实同步成功。</p>
     */
    private volatile boolean lastRouteDegraded;

    /** 最近一次 executeRouteTo 是否降级为仅本地推进（映射缺失/远端正向失败但非拒绝）。 */
    public boolean isLastRouteDegraded() {
        return lastRouteDegraded;
    }

    /**
     * 注入RemoteWorkflowBridge
     */
    public void setWorkflowBridge(WorkflowBridge bridge) {
        this.workflowBridge = bridge;
    }

    /** ★ O2-a（2026-11-06）：注入快照服务（可选；未注入时失败仍置内存 ERROR 并打 ERROR 日志）。 */
    public void setSnapshotService(
            net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService snapshotService) {
        this.snapshotService = snapshotService;
    }

    /**
     * 统一路由解析 — Activity执行完毕后调用，获取下一步路由
     *
     * <p>路由策略按ActivityType分派：</p>
     * <ul>
     *   <li>TASK/SUBPROCESS/CALL_ACTIVITY/GATEWAY: 调用bridge.getNextRoutes获取可用路由，
     *       单条自动推进，多条返回HUMAN_CHOICE（除非配置了自动选择）；
     *       TASK(taskMode=SCENE_GROUP)走resolveSceneGroupRoute</li>
     *   <li>LLM_AGENT: 检查context中_routeToActivityId，有则推进，无则暂停等待LLM调度</li>
     *   <li>HUMAN: 调用bridge.getNextRoutes推送nextRoutes给用户选择；检查_taskCompleted，完成则按规则推进</li>
     *   <li>AGENT_EVENT: 暂停等待外部事件(A2A/harness)触发routeTo</li>
     *   <li>END: 直接归档</li>
     * </ul>
     *
     * @param instance    流程实例
     * @param definition  流程定义（本地，用于ActivityType语义判定）
     * @param actDef      当前活动定义
     * @param actInstance 当前活动实例
     * @return 路由结果
     */
    public ActivityRouteResult resolveRoute(ProcessInstance instance,
                                             ProcessDefinition definition,
                                             ActivityDefinition actDef,
                                             ActivityInstance actInstance) {
        if (actDef == null) {
            return ActivityRouteResult.noMatch("ActivityDefinition is null");
        }

        this.localDefinition = definition;

        ActivityType type = actDef.getType();
        if (type == null) type = ActivityType.TASK;

        log.info("[RouteToEngine] resolveRoute: activity={}, type={}", actDef.getActivityId(), type);

        // END节点直接归档
        if (type == ActivityType.END || actDef.isEndNode()) {
            return ActivityRouteResult.archive();
        }

        switch (type) {
            case TASK:
            case SUBPROCESS:
            case CALL_ACTIVITY:
                // ★ v4: 场景组统一由 SUBPROCESS+activitysSet 承载（原 TASK(taskMode=SCENE_GROUP) 分支已随 TaskMode 移除）
                if (actDef.isActivitysSet()) {
                    return resolveSceneGroupRoute(instance, definition, actDef);
                }
                return resolveTaskRoute(instance, definition, actDef);

            case LLM_AGENT:
                return resolveLlmAgentRoute(instance, definition, actDef);

            case HUMAN:
                return resolveHumanRoute(instance, definition, actDef, actInstance);

            case AGENT_EVENT:
                return resolveAgentEventRoute(instance, definition, actDef);

            default:
                return resolveTaskRoute(instance, definition, actDef);
        }
    }

    // ===== 7种ActivityType路由解析 =====

    /**
     * TASK路由 — 执行完内部steps后，通过bridge.getNextRoutes获取可用路由
     *
     * <p>★ 委托给RemoteWorkflowBridge.getNextRoutes，它调用
     * WorkflowClientServiceImpl.getNextRoutes，使用RouteConditionFilter +
     * FilterChain + 权限检查，比本地evaluateCondition更完整准确。</p>
     *
     * <p>路由规则：</p>
     * <ul>
     *   <li>无可用路由 → NO_MATCH（让旧routeToNext处理BACKWARD等特殊场景）</li>
     *   <li>单条路由 → AUTO_ADVANCE自动推进</li>
     *   <li>多条路由 → 返回HUMAN_CHOICE让上层决定（或按XOR_SPLIT自动选第一条）</li>
     *   <li>目标为END节点 → ARCHIVE归档</li>
     * </ul>
     */
    private ActivityRouteResult resolveTaskRoute(ProcessInstance instance,
                                                  ProcessDefinition definition,
                                                  ActivityDefinition actDef) {
        // ★ 委托给RemoteWorkflowBridge获取可用路由（调用WorkflowClientServiceImpl.getNextRoutes）
        List<ActivityRouteResult.RouteOption> routes = fetchNextRoutes(instance, actDef);

        if (routes == null || routes.isEmpty()) {
            // ★ 本地降级：远程bridge不可用时，使用ProcessDefinition的transitions路由
            routes = resolveLocalRoutes(definition, actDef);
            if (routes == null || routes.isEmpty()) {
                log.info("[RouteToEngine] No routes (remote+local), delegating to legacy: activity={}",
                    actDef.getActivityId());
                return ActivityRouteResult.noMatch("No routes available (remote+local): " + actDef.getActivityId());
            }
            log.info("[RouteToEngine] Local fallback routes: activity={}, count={}",
                actDef.getActivityId(), routes.size());
        }

        // ★ 2026-11-11（条件路由专项）：bridge 只返回"定义级候选"，不做条件决策（见 fetchNextRoutes 注释）。
        //   此前直接 XOR 取第一条 ⇒ `tables == null` 仍推进到 relation-analyze，后续 stage5 因无表跳过、
        //   产物为 0。此处按本地 transition 条件求值过滤；全部不命中时走声明式默认兜底边。
        List<ActivityRouteResult.RouteOption> conditioned = filterRoutesByCondition(instance, definition, actDef, routes);
        if (conditioned != null && conditioned.isEmpty()) {
            Transition defaultEdge = findDefaultForwardEdge(definition, actDef);
            if (defaultEdge != null) {
                ActivityDefinition defaultTarget = definition.findActivity(defaultEdge.getTargetId()).orElse(null);
                if (defaultTarget != null && defaultTarget.isEndNode()) {
                    log.info("[RouteToEngine] 全部条件不匹配 → 默认兜底边归档: from={}, transition={}, to={}",
                        actDef.getActivityId(), defaultEdge.getTransitionId(), defaultEdge.getTargetId());
                    return ActivityRouteResult.archive();
                }
                log.info("[RouteToEngine] 全部条件不匹配 → 默认兜底边推进: from={}, transition={}, to={}",
                    actDef.getActivityId(), defaultEdge.getTransitionId(), defaultEdge.getTargetId());
                return ActivityRouteResult.autoAdvance(defaultEdge.getTargetId(), defaultEdge.getTransitionId());
            }
            log.warn("[RouteToEngine] 全部条件不匹配且无默认兜底边, 保持旧行为取首条: activity={}, candidates={}",
                actDef.getActivityId(), routes.size());
        } else if (conditioned != null) {
            routes = conditioned;
        }

        // 检查是否到达END节点
        if (routes.size() == 1) {
            ActivityRouteResult.RouteOption only = routes.get(0);
            ActivityDefinition targetDef = definition.findActivity(only.getActivityId()).orElse(null);
            if (targetDef != null && targetDef.isEndNode()) {
                return ActivityRouteResult.archive();
            }
            // 单条路由 → 自动推进
            log.info("[RouteToEngine] TASK auto-advance: from={}, to={}", actDef.getActivityId(), only.getActivityId());
            return ActivityRouteResult.autoAdvance(only.getActivityId(), only.getTransitionId());
        }

        // 多条路由 → XOR_SPLIT自动选第一条（按priority），或返回HUMAN_CHOICE
        // ★ 条件已在上面过滤，这里取的是"条件命中的最高优先级"候选
        if (actDef.getSplitMode() == SplitMode.XOR_SPLIT) {
            ActivityRouteResult.RouteOption first = routes.get(0);
            ActivityDefinition targetDef = definition.findActivity(first.getActivityId()).orElse(null);
            if (targetDef != null && targetDef.isEndNode()) {
                return ActivityRouteResult.archive();
            }
            log.info("[RouteToEngine] XOR_SPLIT auto-select first route: from={}, to={}",
                actDef.getActivityId(), first.getActivityId());
            return ActivityRouteResult.autoAdvance(first.getActivityId(), first.getTransitionId());
        }

        // AND_SPLIT或多分支场景 → 返回所有路由供上层处理
        log.info("[RouteToEngine] Multiple routes available: activity={}, count={}", actDef.getActivityId(), routes.size());
        return ActivityRouteResult.humanChoice(routes, "Multiple routes available for " + actDef.getActivityId());
    }

    /**
     * ★ 2026-11-11（条件路由专项）：按本地 transition 条件过滤 bridge 候选路由。
     *
     * @return {@code null} = 本地定义缺失/无出边，无法判定（调用方保持原候选）；
     *         空列表 = 有定义但所有条件均不匹配（调用方走默认兜底边）。
     */
    private List<ActivityRouteResult.RouteOption> filterRoutesByCondition(
            ProcessInstance instance, ProcessDefinition definition, ActivityDefinition actDef,
            List<ActivityRouteResult.RouteOption> routes) {
        if (definition == null || routes == null || routes.isEmpty()) {
            return null;
        }
        List<Transition> outTransitions = definition.getTransitionsFrom(actDef.getActivityId());
        if ((outTransitions == null || outTransitions.isEmpty()) && actDef.getSkillId() != null) {
            // 兼容未加流程前缀的运行时定义
            outTransitions = definition.getTransitionsFrom(actDef.getSkillId());
        }
        if (outTransitions == null || outTransitions.isEmpty()) {
            return null;
        }

        Map<String, Transition> byTransitionId = new HashMap<>();
        Map<String, Transition> byTargetId = new HashMap<>();
        for (Transition t : outTransitions) {
            if (t.getTransitionId() != null) {
                byTransitionId.put(t.getTransitionId(), t);
            }
            if (t.getTargetId() != null) {
                byTargetId.put(t.getTargetId(), t);
            }
        }

        List<ActivityRouteResult.RouteOption> matched = new ArrayList<>();
        for (ActivityRouteResult.RouteOption option : routes) {
            Transition transition = null;
            if (option.getTransitionId() != null) {
                transition = byTransitionId.get(option.getTransitionId());
            }
            if (transition == null && option.getActivityId() != null) {
                transition = byTargetId.get(option.getActivityId());
            }
            if (transition == null) {
                // 无法映射到本地边 ⇒ 保守放行，避免误伤远端专属路由
                matched.add(option);
                continue;
            }
            if (transition.isDefault() || "DEFAULT".equalsIgnoreCase(transition.getConditionType())) {
                // 默认兜底边不参与常规匹配（条件全不命中时由 findDefaultForwardEdge 使用）
                continue;
            }
            if (conditionEvaluator.evaluate(transition, actDef, instance.getContext())) {
                matched.add(option);
            } else {
                log.info("[RouteToEngine] 条件不匹配, 过滤候选: from={}, to={}, transition={}, condition={}",
                        actDef.getActivityId(), option.getActivityId(),
                        transition.getTransitionId(), transition.getCondition());
            }
        }
        log.info("[RouteToEngine] 条件过滤: activity={}, candidates={}, matched={}",
                actDef.getActivityId(), routes.size(), matched.size());
        return matched;
    }

    /**
     * ★ 2026-11-11（条件路由专项）：查找声明式默认兜底 FORWARD 边。
     * 优先 {@code isDefault/conditionType=DEFAULT}，其次 condition 为空的无条件边。
     */
    private Transition findDefaultForwardEdge(ProcessDefinition definition, ActivityDefinition actDef) {
        if (definition == null) {
            return null;
        }
        List<Transition> outTransitions = definition.getTransitionsFrom(actDef.getActivityId());
        if (outTransitions == null || outTransitions.isEmpty()) {
            return null;
        }
        Transition emptyConditionEdge = null;
        for (Transition t : outTransitions) {
            if (t.getDirection() != null && t.getDirection() != Transition.Direction.FORWARD) {
                continue;
            }
            if (t.isDefault() || "DEFAULT".equalsIgnoreCase(t.getConditionType())) {
                return t;
            }
            String condition = t.getCondition();
            if ((condition == null || condition.trim().isEmpty()) && emptyConditionEdge == null) {
                emptyConditionEdge = t;
            }
        }
        return emptyConditionEdge;
    }

    /**
     * TASK(taskMode=SCENE_GROUP)路由 — 场景组模式的专用路由解析
     *
     * <p>场景组（SceneGroup）是TASK的特殊模式，多个场景（scene）按照
     * sceneGroup配置的顺序/条件执行，每个scene完成后路由到下一个scene，
     * 全部scene完成后路由到下一个Activity。</p>
     *
     * <p>策略：</p>
     * <ol>
     *   <li>检查context中当前scene执行状态（_currentSceneIndex, _sceneCompleted）</li>
     *   <li>如果当前scene完成 → 推进到下一个scene（scene内部routeTo）</li>
     *   <li>如果所有scene完成 → 按正常TASK逻辑routeTo到下一个Activity</li>
     *   <li>如果当前scene未完成 → 暂停等待scene执行完毕</li>
     * </ol>
     */
    private ActivityRouteResult resolveSceneGroupRoute(ProcessInstance instance,
                                                        ProcessDefinition definition,
                                                        ActivityDefinition actDef) {
        // 1. 检查当前scene是否完成
        Boolean sceneCompleted = (Boolean) instance.getContext().get("_sceneCompleted");
        Integer currentSceneIndex = (Integer) instance.getContext().getOrDefault("_currentSceneIndex", 0);
        Integer totalSceneCount = (Integer) instance.getContext().getOrDefault("_totalSceneCount", 0);

        if (Boolean.TRUE.equals(sceneCompleted)) {
            instance.getContext().remove("_sceneCompleted");
            int nextIndex = currentSceneIndex + 1;

            // 所有scene完成 → 按正常TASK逻辑routeTo到下一个Activity
            if (totalSceneCount > 0 && nextIndex >= totalSceneCount) {
                log.info("[RouteToEngine] SCENE_GROUP all scenes completed, routeTo next activity: activity={}",
                    actDef.getActivityId());
                instance.getContext().remove("_currentSceneIndex");
                instance.getContext().remove("_totalSceneCount");
                return resolveTaskRoute(instance, definition, actDef);
            }

            // 推进到下一个scene
            instance.getContext().put("_currentSceneIndex", nextIndex);
            log.info("[RouteToEngine] SCENE_GROUP advance to next scene: activity={}, sceneIndex={}/{}",
                actDef.getActivityId(), nextIndex, totalSceneCount);
            return ActivityRouteResult.autoAdvance(actDef.getActivityId(), "scene_group_next");
        }

        // 2. 当前scene未完成 → 暂停等待scene执行完毕
        instance.getContext().put("_currentActivityType", "TASK");
        instance.getContext().put("_currentActivityId", actDef.getActivityId());
        instance.getContext().put("_waitingForResume", true);

        log.info("[RouteToEngine] SCENE_GROUP paused, waiting for scene completion: activity={}, sceneIndex={}/{}",
            actDef.getActivityId(), currentSceneIndex, totalSceneCount);
        return ActivityRouteResult.eventWait(actDef.getActivityId(),
            "SCENE_GROUP waiting for scene completion (scene " + currentSceneIndex + "/" + totalSceneCount + ")");
    }

    // 注：原 isSceneGroupMode(TaskMode=SCENE_GROUP 判定) 已随 TaskMode 移除——
    //     场景组路由改由 SUBPROCESS+activitysSet 统一触发（见上方 isActivitysSet() 分支）。

    /**
     * LLM_AGENT路由 — LLM通过routeTo工具指定下一个活动
 *
     * <p>策略：</p>
     * <ol>
     *   <li>检查context中是否有LLM指定的_routeToActivityId</li>
     *   <li>如果有 → 通过bridge.routeTo执行路由</li>
     *   <li>如果没有 → 调用bridge.getNextRoutes获取可选路径，暂停等待LLM调度</li>
     * </ol>
     */
    private ActivityRouteResult resolveLlmAgentRoute(ProcessInstance instance,
                                                      ProcessDefinition definition,
                                                      ActivityDefinition actDef) {
        // 1. 检查LLM是否已指定routeTo目标
        String routeToTarget = (String) instance.getContext().get("_routeToActivityId");
        if (routeToTarget != null && !routeToTarget.isEmpty()) {
            log.info("[RouteToEngine] LLM_AGENT routeTo specified: target={}", routeToTarget);
            instance.getContext().remove("_routeToActivityId"); // 消费后清除
            // 检查是否END节点
            ActivityDefinition targetDef = definition.findActivity(routeToTarget).orElse(null);
            if (targetDef != null && targetDef.isEndNode()) {
                return ActivityRouteResult.archive();
            }
            return ActivityRouteResult.llmDispatch(routeToTarget, "LLM specified routeTo: " + routeToTarget);
        }

        // 2. LLM尚未指定 — 获取可选路径，暂停等待LLM调度
        List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
        if (options == null || options.isEmpty()) {
            log.warn("[RouteToEngine] LLM_AGENT has no available routes: activity={}", actDef.getActivityId());
            return ActivityRouteResult.noMatch("No routes available for LLM_AGENT: " + actDef.getActivityId());
        }

        // 写入可选路径到context，供LLM routeTo工具使用
        instance.getContext().put("_availableRoutes", options);
        instance.getContext().put("_currentActivityType", "LLM_AGENT");
        instance.getContext().put("_currentActivityId", actDef.getActivityId());
        instance.getContext().put("_waitingForResume", true);

        log.info("[RouteToEngine] LLM_AGENT paused, available routes: {}", options.size());
        return ActivityRouteResult.eventWait(actDef.getActivityId(), "LLM_AGENT waiting for routeTo dispatch");
    }

    /**
     * HUMAN路由 — 统一确认/表单/审批/委托的路由逻辑
     *
     * <p>★ 委托给RemoteWorkflowBridge.getNextRoutes获取可用路由（包含权限过滤），
     * 比本地transition遍历更准确（包含RouteConditionFilter权限检查）。</p>
     *
     * <p>策略（按优先级顺序）：</p>
     * <ol>
     *   <li>★ Phase A-2: 检查HUMAN一等公民操作上下文（SPECIAL_SEND/WITHDRAWN/RETURNED/DELEGATE）</li>
     *   <li>检查任务是否完成（context中_taskCompleted=true）</li>
     *   <li>如果完成 → 通过bridge.getNextRoutes获取可用路由并推进</li>
     *   <li>如果未完成 → 调用bridge.getNextRoutes获取可用路由</li>
     *   <li>如果只有一条路径 → 自动选择</li>
     *   <li>如果有多条路径 → 推送给用户选择</li>
     *   <li>用户选择后通过resumeActivity触发routeTo</li>
     * </ol>
     *
     * <p>★ Phase A-2 关键：HumanOperationEngine.executeSpecialSend/Withdraw/Return/Delegate
     * 会在context和activity status中设置操作标记，必须优先处理这些标记，否则用户触发的
     * 特殊操作会被默认路由逻辑覆盖。</p>
     */
    private ActivityRouteResult resolveHumanRoute(ProcessInstance instance,
                                                   ProcessDefinition definition,
                                                   ActivityDefinition actDef,
                                                   ActivityInstance actInstance) {
        // ★★★ Phase A-2: HUMAN一等公民操作路由 — 优先处理
        // 检查顺序: SPECIAL_SEND → RETURNED → WITHDRAWN → DELEGATE
        // 任一命中即返回，未命中则继续走默认路由
        ActivityRouteResult opRoute = checkHumanOperationRoute(instance, definition, actDef, actInstance);
        if (opRoute != null) {
            return opRoute;
        }

        // 1. 检查任务是否完成（HUMAN确认/表单完成逻辑）
        Boolean taskCompleted = (Boolean) instance.getContext().get("_taskCompleted");
        if (Boolean.TRUE.equals(taskCompleted)) {
            // 任务完成 → 通过bridge获取可用路由
            instance.getContext().remove("_taskCompleted");
            List<ActivityRouteResult.RouteOption> routes = fetchNextRoutes(instance, actDef);

            if (routes == null || routes.isEmpty()) {
                log.info("[RouteToEngine] HUMAN completed but no routes, delegating to legacy: activity={}",
                    actDef.getActivityId());
                return ActivityRouteResult.noMatch("No routes after HUMAN complete: " + actDef.getActivityId());
            }

            if (routes.size() == 1) {
                ActivityRouteResult.RouteOption only = routes.get(0);
                ActivityDefinition targetDef = definition.findActivity(only.getActivityId()).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    return ActivityRouteResult.archive();
                }
                return ActivityRouteResult.taskComplete(only.getActivityId(), only.getTransitionId());
            }

            // 多条路由 → XOR_SPLIT选第一条
            if (actDef.getSplitMode() == SplitMode.XOR_SPLIT) {
                ActivityRouteResult.RouteOption first = routes.get(0);
                ActivityDefinition targetDef = definition.findActivity(first.getActivityId()).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    return ActivityRouteResult.archive();
                }
                return ActivityRouteResult.taskComplete(first.getActivityId(), first.getTransitionId());
            }

            return ActivityRouteResult.humanChoice(routes, "HUMAN multiple routes available");
        }

        // 2. 任务未完成 — 获取可选路径（HUMAN待确认/选择逻辑）
        List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
        if (options == null || options.isEmpty()) {
            log.warn("[RouteToEngine] HUMAN has no available routes: activity={}", actDef.getActivityId());
            return ActivityRouteResult.noMatch("No routes available for HUMAN: " + actDef.getActivityId());
        }

        // 只有一条路径 → 自动选择
        if (options.size() == 1) {
            ActivityRouteResult.RouteOption only = options.get(0);
            ActivityDefinition targetDef = definition.findActivity(only.getActivityId()).orElse(null);
            if (targetDef != null && targetDef.isEndNode()) {
                return ActivityRouteResult.archive();
            }
            log.info("[RouteToEngine] HUMAN auto-select single route: {}", only.getActivityId());
            return ActivityRouteResult.autoAdvance(only.getActivityId(), only.getTransitionId());
        }

        // 多条路径 → 推送给用户选择
        instance.getContext().put("_availableRoutes", options);
        instance.getContext().put("_currentActivityType", "HUMAN");
        instance.getContext().put("_currentActivityId", actDef.getActivityId());
        instance.getContext().put("_waitingForResume", true);
        instance.getContext().put("_humanConfirmRequired", true);
        instance.getContext().put("_waitingForTaskCompletion", true);

        log.info("[RouteToEngine] HUMAN choice: {} routes available", options.size());
        return ActivityRouteResult.humanChoice(options, "HUMAN requires user selection");
    }

    /**
     * ★★★ Phase A-2: HUMAN一等公民操作路由检查
     *
     * <p>处理由 {@link net.ooder.scene.flow.operation.HumanOperationEngine} 触发的特殊操作上下文。
     * HumanOperationEngine 的 4 个特殊操作会在 context 和 activity status 中设置标记：</p>
     *
     * <ul>
     *   <li><b>SPECIAL_SEND</b>: executeSpecialSend 设置 _specialSendFrom + _routeToActivityId
     *       → 跨步骤routeTo目标</li>
     *   <li><b>RETURNED</b>: executeReturn 设置 actInstance.status=RETURNED + _returnFrom
     *       + _returnToActivityId(可选) → BACKWARD路由到上一节点</li>
     *   <li><b>WITHDRAWN</b>: executeWithdraw 设置 actInstance.status=WITHDRAWN
     *       → 终止当前分支不推进</li>
     *   <li><b>DELEGATED</b>: executeDelegate 设置 _delegatedFrom_{activityId}
     *       + _delegateType_{activityId} + _delegateConfig_{activityId}
     *       → 路由到委托目标</li>
     * </ul>
     *
     * <p><b>关键：必须优先于 _taskCompleted 检查</b>，因为用户触发的特殊操作应当立即响应，
     * 而非被默认路由逻辑覆盖。</p>
     *
     * @param instance    流程实例
     * @param definition  流程定义
     * @param actDef      当前活动定义
     * @param actInstance 当前活动实例
     * @return 非null表示已处理特殊操作；null表示无特殊操作，继续走默认路由
     */
    private ActivityRouteResult checkHumanOperationRoute(ProcessInstance instance,
                                                          ProcessDefinition definition,
                                                          ActivityDefinition actDef,
                                                          ActivityInstance actInstance) {
        String activityId = actDef.getActivityId();

        // ===== 1. 特送检查 — HumanOperationEngine.executeSpecialSend 设置 =====
        Object specialSendFrom = instance.getContext().get("_specialSendFrom");
        if (specialSendFrom != null && activityId.equals(specialSendFrom.toString())) {
            String targetActivityId = (String) instance.getContext().get("_routeToActivityId");
            if (targetActivityId != null && !targetActivityId.isEmpty()) {
                // 消费操作上下文（避免重复触发）
                instance.getContext().remove("_specialSendFrom");
                instance.getContext().remove("_routeToActivityId");

                ActivityDefinition targetDef = definition.findActivity(targetActivityId).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    log.info("[RouteToEngine] HUMAN SPECIAL_SEND → END: from={}, to={}",
                        activityId, targetActivityId);
                    return ActivityRouteResult.archive();
                }
                log.info("[RouteToEngine] HUMAN SPECIAL_SEND: from={}, to={}", activityId, targetActivityId);
                return ActivityRouteResult.specialSend(targetActivityId, activityId, "HUMAN special send");
            }
            // _specialSendFrom 存在但目标缺失 — 清理后继续
            log.warn("[RouteToEngine] HUMAN SPECIAL_SEND context invalid (no target), clearing: activity={}",
                activityId);
            instance.getContext().remove("_specialSendFrom");
        }

        // ===== 1.5 ★★★ ROUTE_TO检查 — HumanOperationEngine.executeRouteTo 设置 =====
        // executeRouteTo 设置 _routeToOrigin + _routeToActivityId（不设置 _specialSendFrom），
        // 用户从 nextRouteDefs 中选择目标步骤跳过条件判断直接路由。
        // 必须优先于 RETURNED/WITHDRAWN/DELEGATE 检查。
        Object routeToOrigin = instance.getContext().get("_routeToOrigin");
        if (routeToOrigin != null && activityId.equals(routeToOrigin.toString())) {
            String targetActivityId = (String) instance.getContext().get("_routeToActivityId");
            if (targetActivityId != null && !targetActivityId.isEmpty()) {
                // 消费操作上下文（避免重复触发）
                instance.getContext().remove("_routeToOrigin");
                instance.getContext().remove("_routeToActivityId");

                ActivityDefinition targetDef = definition.findActivity(targetActivityId).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    log.info("[RouteToEngine] HUMAN ROUTE_TO → END: from={}, to={}",
                        activityId, targetActivityId);
                    return ActivityRouteResult.archive();
                }
                log.info("[RouteToEngine] HUMAN ROUTE_TO: from={}, to={}", activityId, targetActivityId);
                // 复用 specialSend 语义：跳过条件判断直接路由到目标活动
                return ActivityRouteResult.specialSend(targetActivityId, activityId, "HUMAN route-to");
            }
            // _routeToOrigin 存在但目标缺失 — 清理后继续
            log.warn("[RouteToEngine] HUMAN ROUTE_TO context invalid (no target), clearing: activity={}",
                activityId);
            instance.getContext().remove("_routeToOrigin");
            instance.getContext().remove("_routeToActivityId");
        }

        // ===== 2. 退回检查 — HumanOperationEngine.executeReturn 设置 =====
        if (actInstance != null && actInstance.getStatus() == ActivityStatus.RETURNED) {
            Object returnFrom = instance.getContext().get("_returnFrom");
            if (returnFrom != null && activityId.equals(returnFrom.toString())) {
                // 显式目标（来自 params.targetActivityId）— 优先使用
                Object returnTo = instance.getContext().get("_returnToActivityId");
                String targetActivityId = returnTo != null ? returnTo.toString() : null;

                // 清理退回上下文
                instance.getContext().remove("_returnFrom");
                instance.getContext().remove("_returnToActivityId");

                log.info("[RouteToEngine] HUMAN RETURN: from={}, target={}",
                    activityId, targetActivityId != null ? targetActivityId : "(legacy inferred)");
                return ActivityRouteResult.returned(activityId, targetActivityId,
                    "HUMAN return - BACKWARD routing");
            }
        }

        // ===== 3. 收回检查 — HumanOperationEngine.executeWithdraw 设置 =====
        if (actInstance != null && actInstance.getStatus().equals(ActivityStatus.WITHDRAWN)) {
            log.info("[RouteToEngine] HUMAN WITHDRAW: activity={}, branch terminated (no advance)",
                activityId);
            return ActivityRouteResult.withdrawn(activityId, "HUMAN withdraw - branch terminated");
        }

        // ===== 4. 委托检查 — HumanOperationEngine.executeDelegate 设置 =====
        Object delegatedFromKey = "_delegatedFrom_" + activityId;
        Object delegatedFrom = instance.getContext().get(delegatedFromKey);
        if (delegatedFrom != null) {
            Object delegateType = instance.getContext().get("_delegateType_" + activityId);
            Object delegateConfig = instance.getContext().get("_delegateConfig_" + activityId);

            // 从委托配置中提取目标活动ID
            String targetActivityId = null;
            if (delegateConfig instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> dConfig = (Map<String, Object>) delegateConfig;
                Object target = dConfig.get("targetActivityId");
                if (target != null) targetActivityId = target.toString();
            }

            // 清理委托上下文
            instance.getContext().remove(delegatedFromKey);
            instance.getContext().remove("_delegateType_" + activityId);
            instance.getContext().remove("_delegateConfig_" + activityId);

            if (targetActivityId != null) {
                String delegateTypeStr = delegateType != null ? delegateType.toString() : "UNKNOWN";
                log.info("[RouteToEngine] HUMAN DELEGATE: type={}, from={}, to={}",
                    delegateTypeStr, activityId, targetActivityId);
                return ActivityRouteResult.delegated(targetActivityId, delegateTypeStr, "HUMAN delegate");
            }
            // 委托配置无目标 → 回退到默认路由
            log.warn("[RouteToEngine] HUMAN DELEGATE config missing targetActivityId, fallback to default: {}",
                activityId);
        }

        // 无任何特殊操作标记 → 返回null，继续走默认路由
        return null;
    }

    /**
     * AGENT_EVENT路由 — ★★★ Phase B-1: 并行触发设计（替代原EVENT_WAIT暂停模型）
     *
     * <p><b>设计变更（2026-07-23）：</b>AGENT_EVENT由"等待外部事件触发routeTo"改为
     * "埋点即注册, 主流程立即推进, 事件触发时独立激活分支"。</p>
     *
     * <p><b>三阶段生命周期（对齐 workflow-concept-alignment.md A-03）：</b></p>
     * <ol>
     *   <li><b>埋点（EVENT_WAITING, non-blocking）</b>: executeAgentEventActivity注册订阅,
     *       设置 _eventSelfLive=true, 活动状态EVENT_WAITING</li>
     *   <li><b>触发（AgentEventBridge匹配）</b>: 外部事件到达, 调用activateEventBranch</li>
     *   <li><b>自活（一级图层分裂）</b>: 创建全新activityInstId, 与主流程平级, 后续工具调用挂在该实例下</li>
     * </ol>
     *
     * <p><b>路由策略：</b></p>
     * <ol>
     *   <li>检查外部事件指定的_routeToActivityId（已触发路径） → 直接推进</li>
     *   <li>检查 eventReceived（事件已接收） → 自动推进到下一活动</li>
     *   <li>检查 eventSkipped（事件被跳过/超时） → 自动推进</li>
     *   <li>★★★ Phase B-1: 检查 _eventSelfLive=true（自活钩子模式） → 返回 PARALLEL_TRIGGER,
     *       主流程立即推进, 事件分支触发时由activateEventBranch独立激活</li>
     *   <li>遗留阻塞模式（_eventSelfLive未设置） → 仍返回 EVENT_WAIT, 兼容旧设计</li>
     * </ol>
     */
    private ActivityRouteResult resolveAgentEventRoute(ProcessInstance instance,
                                                         ProcessDefinition definition,
                                                         ActivityDefinition actDef) {
        // 1. 检查外部事件是否已指定routeTo目标（AgentEventBridge匹配成功后设置）
        String routeToTarget = (String) instance.getContext().get("_routeToActivityId");
        if (routeToTarget != null && !routeToTarget.isEmpty()) {
            log.info("[RouteToEngine] AGENT_EVENT routeTo specified by external event: target={}", routeToTarget);
            instance.getContext().remove("_routeToActivityId");
            ActivityDefinition targetDef = definition.findActivity(routeToTarget).orElse(null);
            if (targetDef != null && targetDef.isEndNode()) {
                return ActivityRouteResult.archive();
            }
            return ActivityRouteResult.taskComplete(routeToTarget, "external_event_route");
        }

        // 2. 检查事件是否已触发resume（AgentEventBridge通过resumeActivity设置eventReceived）
        Boolean eventReceived = (Boolean) instance.getContext().get("eventReceived");
        if (Boolean.TRUE.equals(eventReceived)) {
            log.info("[RouteToEngine] AGENT_EVENT event received, auto-advancing: activity={}", actDef.getActivityId());
            // 事件已接收，自动推进到下一个活动
            List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
            if (options != null && !options.isEmpty()) {
                if (options.size() == 1) {
                    return ActivityRouteResult.autoAdvance(options.get(0).getActivityId(),
                        "event_received_auto_advance");
                }
                return ActivityRouteResult.humanChoice(options, "AGENT_EVENT received, multiple routes available");
            }
            return ActivityRouteResult.noMatch("No routes after AGENT_EVENT: " + actDef.getActivityId());
        }

        // 3. 检查事件是否被跳过（超时/条件不匹配）
        Boolean eventSkipped = (Boolean) instance.getContext().get("eventSkipped");
        if (Boolean.TRUE.equals(eventSkipped)) {
            log.info("[RouteToEngine] AGENT_EVENT skipped, auto-advancing: activity={}", actDef.getActivityId());
            List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
            if (options != null && !options.isEmpty()) {
                return ActivityRouteResult.autoAdvance(options.get(0).getActivityId(),
                    "event_skipped_auto_advance");
            }
            return ActivityRouteResult.noMatch("No routes after skipped AGENT_EVENT: " + actDef.getActivityId());
        }

        // 3.5 ★ S2/G3(2026-10-11): SYNC_PAUSE 模式 —— 暂停等待；事件/HUMAN 到达后由 LLM 经
        //     _routeToActivityId 决策路由（命中已在上方分支 1 处理）。此处尚无决策 ⇒ 保持 EVENT_WAIT，
        //     且**不得**误入下方 PARALLEL(_eventSelfLive) 分支。
        Boolean eventPauseMode = (Boolean) instance.getContext().get("_eventPauseMode");
        if (Boolean.TRUE.equals(eventPauseMode)) {
            List<ActivityRouteResult.RouteOption> pauseOptions = fetchNextRoutes(instance, actDef);
            if (pauseOptions == null || pauseOptions.isEmpty()) {
                pauseOptions = resolveLocalRoutes(definition, actDef);
            }
            if (pauseOptions == null || pauseOptions.isEmpty()) {
                log.warn("[RouteToEngine] AGENT_EVENT(SYNC_PAUSE) 无可用路由: activity={}", actDef.getActivityId());
                return ActivityRouteResult.noMatch("No routes available for AGENT_EVENT(SYNC_PAUSE): " + actDef.getActivityId());
            }
            instance.getContext().put("_availableRoutes", pauseOptions);
            instance.getContext().put("_currentActivityType", "AGENT_EVENT");
            instance.getContext().put("_currentActivityId", actDef.getActivityId());
            instance.getContext().put("_waitingForResume", true);
            instance.getContext().put("_waitingForExternalEvent", true);
            log.info("[RouteToEngine] AGENT_EVENT(SYNC_PAUSE) 暂停等待事件/HUMAN/LLM 决策: activity={}", actDef.getActivityId());
            return ActivityRouteResult.eventWait(actDef.getActivityId(),
                "AGENT_EVENT(SYNC_PAUSE) waiting for event/human/llm decision");
        }

        // 4. ★★★ Phase B-1: 自活钩子模式 — 主流程立即推进, 事件分支触发时独立激活
        // 此模式下不再阻塞主流程, AGENT_EVENT埋点完成后立刻routeTo下一活动,
        // 事件触发由AgentEventBridge.handleEventForSubscription异步调用activateEventBranch
        Boolean eventSelfLive = (Boolean) instance.getContext().get("_eventSelfLive");
        if (Boolean.TRUE.equals(eventSelfLive)) {
            List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
            if (options == null || options.isEmpty()) {
                // ★★★ P0 修复 (2026-07-25): 本地降级路由 — RemoteWorkflowBridge.getNextRoutes
                // 在认证上下文缺失时返回null，导致fetchNextRoutes返回空列表。此时AGENT_EVENT
                // 误判为"无下一路由"返回PARALLEL_TRIGGER(next=null)，触发legacy routeToNext
                // 循环重处理活动，最终在archiveProcess处抛出NullPointerException。
                // 修复：与resolveTaskRoute一致，调用resolveLocalRoutes从本地ProcessDefinition
                // 的transitions获取路由（如 ae_attachment_analyzed → ae_field_suggestion）。
                options = resolveLocalRoutes(definition, actDef);
                if (options != null && !options.isEmpty()) {
                    log.info("[RouteToEngine] AGENT_EVENT local fallback routes: activity={}, count={}",
                        actDef.getActivityId(), options.size());
                } else {
                    // 本地降级也无路由 → 主流程归档, 事件分支独立运行
                    log.info("[RouteToEngine] AGENT_EVENT self-live but no next route (remote+local), archive main flow: activity={}",
                        actDef.getActivityId());
                    return ActivityRouteResult.parallelTrigger(null, actDef.getActivityId(),
                        "AGENT_EVENT self-live: main flow archive, event branch may trigger independently");
                }
            }
            // 单条路由 → 主流程立即推进, 事件分支独立运行
            if (options.size() == 1) {
                ActivityRouteResult.RouteOption only = options.get(0);
                ActivityDefinition targetDef = definition.findActivity(only.getActivityId()).orElse(null);
                if (targetDef != null && targetDef.isEndNode()) {
                    log.info("[RouteToEngine] AGENT_EVENT self-live main flow → END: activity={}",
                        actDef.getActivityId());
                    return ActivityRouteResult.parallelTrigger(null, actDef.getActivityId(),
                        "AGENT_EVENT self-live: main flow reach END, event branch independent");
                }
                log.info("[RouteToEngine] AGENT_EVENT self-live PARALLEL_TRIGGER: activity={}, main advance to={}",
                    actDef.getActivityId(), only.getActivityId());
                return ActivityRouteResult.parallelTrigger(only.getActivityId(), actDef.getActivityId(),
                    "AGENT_EVENT self-live: main flow advance, event branch independent");
            }
            // 多条路由 — 主流程按XOR_SPLIT选第一条, 事件分支独立
            if (actDef.getSplitMode() == SplitMode.XOR_SPLIT) {
                ActivityRouteResult.RouteOption first = options.get(0);
                log.info("[RouteToEngine] AGENT_EVENT self-live XOR_SPLIT first route: activity={}, to={}",
                    actDef.getActivityId(), first.getActivityId());
                return ActivityRouteResult.parallelTrigger(first.getActivityId(), actDef.getActivityId(),
                    "AGENT_EVENT self-live XOR_SPLIT: main flow advance first route");
            }
            // 多路由非XOR_SPLIT → 仍按PARALLEL_TRIGGER返回主流程选择
            log.info("[RouteToEngine] AGENT_EVENT self-live multiple routes, HUMAN_CHOICE for main flow: activity={}",
                actDef.getActivityId());
            instance.getContext().put("_availableRoutes", options);
            instance.getContext().put("_currentActivityType", "AGENT_EVENT");
            instance.getContext().put("_currentActivityId", actDef.getActivityId());
            return ActivityRouteResult.humanChoice(options, "AGENT_EVENT self-live: main flow route selection");
        }

        // 5. 遗留阻塞模式（_eventSelfLive未设置） — 兼容旧设计, 暂停等待
        log.warn("[RouteToEngine] AGENT_EVENT legacy blocking mode (no _eventSelfLive), EVENT_WAIT: activity={}",
            actDef.getActivityId());
        List<ActivityRouteResult.RouteOption> options = fetchNextRoutes(instance, actDef);
        if (options == null || options.isEmpty()) {
            log.warn("[RouteToEngine] AGENT_EVENT has no available routes: activity={}", actDef.getActivityId());
            return ActivityRouteResult.noMatch("No routes available for AGENT_EVENT: " + actDef.getActivityId());
        }

        instance.getContext().put("_availableRoutes", options);
        instance.getContext().put("_currentActivityType", "AGENT_EVENT");
        instance.getContext().put("_currentActivityId", actDef.getActivityId());
        instance.getContext().put("_waitingForResume", true);
        instance.getContext().put("_waitingForExternalEvent", true);

        log.info("[RouteToEngine] AGENT_EVENT paused (legacy), waiting for external event: activity={}",
            actDef.getActivityId());
        return ActivityRouteResult.eventWait(actDef.getActivityId(), "AGENT_EVENT waiting for external event trigger");
    }

    // ===== 委托RemoteWorkflowBridge的方法 =====

    /**
     * 通过RemoteWorkflowBridge获取候选路由
     *
     * <p>★ 2026-09-06 契约修正（getNextRoutes-audit §7）：远程<b>仅返回定义级候选（展示/审计）</b>，
     * 不承担"远程条件决策"——路由条件求值与可执行性由本地（scene 真实上下文）完成。
     * 远端候选不可得（无活动实例映射 / 条件表达式在 studio 环境不可求值 / 引擎不可用）时返回空，
     * 调用方降级本地决策（resolveLocalRoutes / NO_MATCH→legacy）。</p>
     */
    private List<ActivityRouteResult.RouteOption> fetchNextRoutes(ProcessInstance instance,
                                                                    ActivityDefinition actDef) {
        if (workflowBridge == null || !workflowBridge.isRemoteAvailable()) {
            log.debug("[RouteToEngine] RemoteWorkflowBridge unavailable, cannot fetch routes: activity={}",
                actDef.getActivityId());
            return null;
        }

        try {
            String processDefId = instance.getDefinitionId();
            String activityDefId = actDef.getActivityId();
            String remoteActivityInstId = getRemoteActivityInstId(instance, activityDefId);

            List<ActivityRouteResult.RouteOption> options = workflowBridge.getNextRoutes(
                    remoteActivityInstId, processDefId, activityDefId, instance.getUserId());

            if (options == null || options.isEmpty()) {
                log.debug("[RouteToEngine] Bridge returned no routes: activity={}", activityDefId);
                return new ArrayList<>();
            }

            // 补充本地定义信息（如果远程没有提供label/desc）
            if (localDefinition != null) {
                for (ActivityRouteResult.RouteOption option : options) {
                    if (option.getLabel() == null || option.getLabel().equals(option.getActivityId())) {
                        ActivityDefinition targetDef = localDefinition.findActivity(option.getActivityId()).orElse(null);
                        if (targetDef != null) {
                            if (targetDef.getDisplayName() != null) option.setLabel(targetDef.getDisplayName());
                            if (targetDef.getDescription() != null) option.setDescription(targetDef.getDescription());
                        }
                    }
                }
            }

            log.info("[RouteToEngine] Fetched {} routes from bridge for activity={}",
                options.size(), activityDefId);
            return options;

        } catch (Exception e) {
            log.warn("[RouteToEngine] fetchNextRoutes failed: activity={}, error={}",
                actDef.getActivityId(), e.getMessage());
            return null;
        }
    }

    /**
     * ★ 本地降级路由 — 当RemoteWorkflowBridge不可用时，使用ProcessDefinition的transitions获取路由
     *
     * <p>从本地流程定义中获取以当前活动为源的所有transition，按priority排序后转换为RouteOption。
     * 条件评估简化：仅过滤condition为null或条件求值为true的transition（不调用RouteConditionFilter）。</p>
     *
     * <p>适用场景：</p>
     * <ul>
     *   <li>aiserver未启动（端口9004不可达）</li>
     *   <li>RemoteWorkflowBridge初始化失败</li>
     *   <li>远程getNextRoutes调用异常</li>
     * </ul>
     *
     * @param definition 本地流程定义
     * @param actDef     当前活动定义
     * @return 本地路由列表，null或空表示无可用路由
     */
    private List<ActivityRouteResult.RouteOption> resolveLocalRoutes(ProcessDefinition definition,
                                                                       ActivityDefinition actDef) {
        if (definition == null) {
            log.debug("[RouteToEngine] Local fallback skipped: definition is null, activity={}", actDef.getActivityId());
            return null;
        }

        List<Transition> outTransitions = definition.getTransitionsFrom(actDef.getActivityId());
        if (outTransitions == null || outTransitions.isEmpty()) {
            log.debug("[RouteToEngine] Local fallback: no outgoing transitions for activity={}", actDef.getActivityId());
            return null;
        }

        // 按 priority 排序
        outTransitions.sort(Comparator.comparingInt(t -> t.getPriority()));

        List<ActivityRouteResult.RouteOption> options = new ArrayList<>();
        for (Transition t : outTransitions) {
            String targetId = t.getTargetId();
            if (targetId == null || targetId.isEmpty()) continue;

            // ★ 条件评估简化：condition为null表示无条件流转，直接放行
            // 有条件的transition由XOR_SPLIT逻辑在resolveTaskRoute中处理（取第一条匹配）
            String condition = t.getCondition();
            if (condition != null && !condition.isEmpty()) {
                // 简单条件求值：检查context中是否有对应的key且值为true
                // 完整条件评估需RouteConditionFilter，本地降级仅做简单匹配
                log.debug("[RouteToEngine] Local transition has condition, will be evaluated by XOR_SPLIT logic: transition={}, condition={}",
                    t.getTransitionId(), condition);
            }

            // 补充目标活动的label/desc
            ActivityDefinition targetDef = definition.findActivity(targetId).orElse(null);
            String label = targetId;
            String desc = "";
            if (targetDef != null) {
                if (targetDef.getDisplayName() != null) label = targetDef.getDisplayName();
                if (targetDef.getDescription() != null) desc = targetDef.getDescription();
            }

            options.add(new ActivityRouteResult.RouteOption(targetId, t.getTransitionId(), label, desc));
            log.debug("[RouteToEngine] Local transition: {} → {} (transition={})",
                actDef.getActivityId(), targetId, t.getTransitionId());
        }

        return options;
    }

    /**
     * ★ 执行routeTo — 委托给RemoteWorkflowBridge
     *
     * <p>调用WorkflowClientServiceImpl.routeTo，完成多引擎协调：
     * <ul>
     *   <li>workflowEngine.routeTo() — 流程状态流转</li>
     *   <li>rightEngine.routeTo() — 权限流转</li>
     *   <li>dataEngine.routeTo() — 数据流转</li>
     *   <li>fileEngine.routeTo() — 文件流转</li>
     *   <li>agentEngine.routeTo() — Agent调度</li>
     *   <li>eventEngine.routeTo() — 事件触发</li>
     *   <li>AND_JOIN suspend/combine</li>
     *   <li>AND_SPLIT multi-route</li>
     * </ul>
     * </p>
     *
     * @param instance           流程实例
     * @param fromActivityId     源活动ID
     * @param toActivityDefId    目标活动定义ID
     * @return true=路由成功，false=路由失败或远程不可用
     */
    public boolean executeRouteTo(ProcessInstance instance, String fromActivityId, String toActivityDefId) {
        return executeRouteTo(instance, fromActivityId, toActivityDefId, null);
    }

    /**
     * ★★ P2(2026-09-13): 带显式流程定义的路由执行。
     *
     * <p>修复：legacy 路径（ResumeService.resumeActivity → delegateRemoteRouteTo）不经过
     * resolveRoute，{@code this.localDefinition} 可能为 null → 目标活动 ActivityType 与
     * performerList 提取全部落空 → 退化为无办理人的普通 routeTo，远端待办分派不到岗位人。</p>
     *
     * @param definition 调用方持有的本地流程定义（可为 null，回退 this.localDefinition）
     */
    public boolean executeRouteTo(ProcessInstance instance, String fromActivityId,
                                  String toActivityDefId, ProcessDefinition definition) {
        lastRouteDegraded = false;
        if (workflowBridge == null || !workflowBridge.isRemoteAvailable()) {
            log.warn("[RouteToEngine] Cannot execute routeTo: bridge unavailable");
            return false;
        }

        // ★ O2(2026-11-06)：提到 try 之外 —— 失败分支（含异常分支）需要判定目标活动类型，
        //   以便 HUMAN 目标失败时置实例为显式异常态，而非静默返回 false。
        String activityType = null;

        try {
            // ★★ P2(2026-09-13): 定义解析优先级 — 显式传入 > 实例字段（resolveRoute 注入）。
            //    提前到映射解析之前，供 D-W20 的活动实例回查使用。
            ProcessDefinition effectiveDefinition = definition != null ? definition : this.localDefinition;

            // 获取远程活动实例ID映射
            String remoteProcessInstId = getRemoteProcessInstId(instance);
            String remoteActivityInstId = getRemoteActivityInstId(instance, fromActivityId);

            if (remoteActivityInstId == null) {
                // ★★★ 2026-11-06（D-W20）：映射缺失时**不再直接放弃** —— 按 (远端pid, 活动定义) 回查远端，
                //   并做引擎命名空间回退（`<definitionId>__<activityId>`）。实测 START 的映射在部分实例上
                //   从未登记，导致远端 routeTo 整链跳过 ⇒ BPM 侧 `__START` 长期 PENDING ⇒ 待办被反复重镜像。
                remoteActivityInstId = lookupRemoteActivityInstId(instance, remoteProcessInstId, fromActivityId,
                        effectiveDefinition != null ? effectiveDefinition.getDefinitionId() : null);
                if (remoteActivityInstId == null) {
                    // ★★ 2026-11-11（映射缺失降级 · 方案1）：远端没有该活动的实例映射 = 远端镜像未建，
                    //   并非远端拒绝路由。本地优先部署下只能"仅本地推进"：不得置 ERROR/PAUSED，
                    //   与既有 HUMAN 目标降级口径（isRemoteMappingMissing）保持一致。
                    lastRouteDegraded = true;
                    String targetType = resolveActivityType(effectiveDefinition, toActivityDefId);
                    log.warn("[RouteToEngine] ★ 远端无活动实例映射 → 降级为仅本地推进(跳过远端同步): "
                                    + "instance={}, from={}, to={}, targetType={}, human={}",
                            instance.getInstanceId(), fromActivityId, toActivityDefId,
                            targetType, isHumanTarget(targetType));
                    return true;
                }
                getOrCreateActMap(instance).put(fromActivityId, remoteActivityInstId);
                log.info("[RouteToEngine] ★ 映射缺失已回查命中并登记: from={}, remote={}", fromActivityId, remoteActivityInstId);
            }

            // ★ ARCH-004: 获取目标活动的 ActivityType + TaskMode，通过 routeToWithType 显式传递
            // 让 BPM 引擎层无需反向查询 ActivityDef 即可知晓目标活动的执行语义
            // ★ O2(2026-11-06)：activityType 已在方法入口声明（失败分支需要），此处不再重复声明。
            String taskMode = null;
            // ★★ P2(2026-09-13): 角色→人落地 —— 目标活动配置单 USER performerList 时按名单指定办理人
            // ★ E 批（2026-11-06）：改为**全量**收集 USER 办理人（原来只取 performerList[0] 且多办理人整列丢弃，
            //   导致 HUMAN 环节创建时没有办理人）。口径：配置里有几个照写几个，保真，不静默过滤。
            List<String> performerIds = new ArrayList<>();
            // ★ 2026-10-10（A2A 审计任务 T5）：目标活动声明的委托目标 agentId（T6-schema 新增）。
            //   默认 null → 后续沿用既有 5 参调用，流程走向与改前完全一致（向后兼容）。
            String delegationAgentId = null;
            if (effectiveDefinition == null) {
                log.warn("[RouteToEngine] executeRouteTo 无可用本地流程定义（跳过 performerList/ActivityType 提取）: "
                        + "from={}, to={}", fromActivityId, toActivityDefId);
            }
            if (effectiveDefinition != null) {
                Optional<ActivityDefinition> targetOpt = effectiveDefinition.findActivity(toActivityDefId);
                // ★ 2026-10-10（A2A 审计任务 T5）：读取目标活动的委托目标 agentId（T6-schema）。
                //   取不到/为空 → 保持 null → 后续走既有 5 参调用，流程走向完全不变（失败非致命）。
                if (targetOpt.isPresent()) {
                    try {
                        delegationAgentId = targetOpt.get().getDelegationTargetAgentId();
                    } catch (Exception t5ex) {
                        log.warn("[RouteToEngine] 读取目标活动委托目标失败(非致命,忽略): to={}, err={}",
                                toActivityDefId, t5ex.getMessage());
                        delegationAgentId = null;
                    }
                }
                if (targetOpt.isPresent() && targetOpt.get().getType() != null) {
                    activityType = targetOpt.get().getType().name();
                    // v4: TaskMode 已移除——TASK 统一为 SKILLS（技能绑定驱动），场景组改由 SUBPROCESS 承载
                    // ★ Phase2B: 使用ActivityType枚举替代字符串比较
                    if (ActivityType.TASK.matches(activityType)) {
                        taskMode = "SKILLS";
                    }
                    // ★★ P2(2026-09-13): 从目标活动配置提取统一办理人
                    // ★ E 批：不再要求"单办理人"，也不再只取第 0 个 —— 全量收集 USER 办理人。
                    // ★ 2026-11-06（W-05）：非 USER 项不再静默跳过。
                    // ★ 2026-11-09：ROLE/GROUP 交给桥接层经 org-server 展开为人员 id；
                    //   RULE/AGENT/LLM 等仍无法展开，逐条 WARN 留痕。若声明了办理人但展开后
                    //   一个有效人员都没有，HUMAN 目标 fail-closed（ERROR + 活动不创建）。
                    UnifiedPerformerConfig perfCfg = UnifiedPerformerConfig.fromActivityDefinition(targetOpt.get());
                    List<String> skippedPerformers = new ArrayList<>();
                    collectUserPerformers(perfCfg, performerIds, skippedPerformers, performerContext(instance));
                    // legacy config.performers（角色名列表）不参与路由解析，必须显形
                    Object legacyPerformers = targetOpt.get().getConfig() == null ? null
                            : targetOpt.get().getConfig().get("performers");
                    boolean declaredPerformers = hasDeclaredPerformers(perfCfg, legacyPerformers);
                    if (declaredPerformers && perfCfg.isEmpty() && legacyPerformers instanceof List) {
                        log.warn("[RouteToEngine] ★ 目标活动只配了 legacy config.performers（不参与路由解析，请改用 "
                                        + "config.performerList + performerType=USER）: instance={}, to={}, performers={}",
                                instance.getInstanceId(), toActivityDefId, legacyPerformers);
                    }
                    if (!skippedPerformers.isEmpty()) {
                        log.warn("[RouteToEngine] ★ 目标活动含无法展开的办理人类型（ROLE/GROUP 已交桥接层展开，"
                                        + "其余类型跳过）: instance={}, from={}, to={}, skipped={}, candidates={}",
                                instance.getInstanceId(), fromActivityId, toActivityDefId,
                                skippedPerformers, performerIds);
                    }
                    if (failClosedOnPerformers(activityType, performerIds, declaredPerformers)) {
                        log.error("[RouteToEngine] ★ 目标活动办理人全部无法解析，整条活动不创建(fail-closed): "
                                        + "instance={}, from={}, to={}, skipped={}, legacyPerformers={}",
                                instance.getInstanceId(), fromActivityId, toActivityDefId,
                                skippedPerformers, legacyPerformers);
                        markHumanRouteFailure(instance, fromActivityId, toActivityDefId, remoteActivityInstId,
                                "配置的办理人全部无法解析(角色/组织展开为空或无有效人员): skipped=" + skippedPerformers
                                        + ", performers=" + legacyPerformers);
                        return false;
                    }
                }
            }

            // ★★ P2(2026-09-13): 角色→人落地 —— 目标活动指定了办理人名单则按名单路由
            // （HUMAN 审批节点分派给经理/财务等岗位；CONTEXT_WAITPERFORMER/USERS 写入指定办理人）
            // ★ E 批（2026-11-06）：创建时一次写对全部办理人；一个都解析不了 ⇒ 整条活动不创建（ERROR + 跳过）。
            boolean success;
            if (!performerIds.isEmpty()) {
                List<String> resolved = workflowBridge.resolvePersons(performerIds);
                if (resolved == null || resolved.isEmpty()) {
                    log.error("[RouteToEngine] ★ 目标活动办理人全部无法解析，整条活动不创建(fail-closed): "
                            + "instance={}, from={}, to={}, configuredIds={}",
                            instance.getInstanceId(), fromActivityId, toActivityDefId, performerIds);
                    // ★ W-05(2026-11-06)：HUMAN 目标同样置显式异常态，不能只返回 false 让上游当成"普通路由失败"。
                    if (isHumanTarget(activityType)) {
                        markHumanRouteFailure(instance, fromActivityId, toActivityDefId, remoteActivityInstId,
                                "配置的办理人全部无法解析(人员表未命中且角色/组织展开为空): configuredIds=" + performerIds);
                    }
                    return false;
                }
                success = workflowBridge.routeToWithAssignees(
                    remoteActivityInstId, toActivityDefId, instance.getUserId(), resolved);
                log.info("[RouteToEngine] routeTo with assignees executed: {} → {}, configured={}, resolved={}, success={}",
                    fromActivityId, toActivityDefId, performerIds, resolved, success);
            } else if (delegationAgentId != null && !delegationAgentId.isEmpty()) {
                // ★ 2026-10-10（A2A 审计任务 T5）：目标活动声明了委托目标 → 改调 6 参重载并透传 agentId
                //   （RemoteWorkflowBridge 将其注入 RightCtx.AGENT_ID，打通活动级跨节点委托）。
                //   为空时不会进入本分支 → 沿用下方既有 5 参调用，行为完全不变。
                success = workflowBridge.routeToWithType(
                    remoteActivityInstId, toActivityDefId, instance.getUserId(),
                    activityType, taskMode, delegationAgentId);
                log.info("[RouteToEngine] routeTo with delegation executed: {} → {}, agentId={}, activityType={}, success={}",
                    fromActivityId, toActivityDefId, delegationAgentId, activityType, success);
            } else if (activityType != null) {
                success = workflowBridge.routeToWithType(
                    remoteActivityInstId, toActivityDefId, instance.getUserId(),
                    activityType, taskMode);
            } else {
                // 类型未知时回退到原 routeTo
                success = workflowBridge.routeTo(
                    remoteActivityInstId, toActivityDefId, instance.getUserId());
            }

            // ★ 2026-10-10（A2A 审计任务 T5）：摘要日志补充 agentId，便于观测委托是否被透传
            log.info("[RouteToEngine] routeTo executed via bridge: {} → {} (remote: {}, type={}, taskMode={}, agentId={}, success={})",
                fromActivityId, toActivityDefId, remoteActivityInstId, activityType, taskMode, delegationAgentId, success);

            // ★★★ O2(2026-11-06)：**HUMAN 目标路由失败不得被本地静默忽略**。
            //   远端 HUMAN 活动没建成 ⇒ 真实办理人永远收不到待办，本地继续推进只会产出"本地已完成、
            //   BPM 无活动"的假 PASS。此处置实例为显式异常态并把远端失败明细打进同一条 ERROR 日志。
            //   非 HUMAN 目标保持原有行为（只返回 false），避免扩大影响面。
            if (!success && isHumanTarget(activityType)) {
                String detail = readRouteFailureDetail();
                // ★ 2026-11-10（路线3 修复）：本地优先部署下，远端缺少该活动的实例映射
                //   （RemoteWorkflowBridge 报 "No remote activity inst mapping" / "act is null"）
                //   并不代表"远端拒绝创建 HUMAN 活动" —— 此时 fail-closed 会把整个子流程置 ERROR，
                //   父流程永久停在「消费Agent路由」。这类"映射缺失"降级为 WARN + 仅本地推进；
                //   真正的远端拒绝（其它 mainCode/错误明细）仍保持 O2 fail-closed。
                if (isRemoteMappingMissing(detail, remoteActivityInstId)) {
                    lastRouteDegraded = true;
                    log.warn("[RouteToEngine] ★ 远端无活动实例映射(HUMAN 目标) → 降级为仅本地推进: "
                                    + "instance={}, from={}, to={}, remoteAct={}, detail={}",
                            instance.getInstanceId(), fromActivityId, toActivityDefId,
                            remoteActivityInstId, detail);
                    return true;
                }
                markHumanRouteFailure(instance, fromActivityId, toActivityDefId, remoteActivityInstId,
                        detail);
                return false;
            }

            // ★★ P2(2026-09-13): 路由成功后登记目标活动映射（对齐 RemotePersistenceDelegator#delegateRouteToRemote），
            // 供下一次 executeRouteTo / delegateRouteToRemote 定位远端活动实例 —— 否则多段路由链条在第2跳即断。
            if (success) {
                try {
                    String remoteNewAct = workflowBridge.getRemoteActivityInstId(
                        remoteProcessInstId, toActivityDefId, instance.getUserId());
                    if (remoteNewAct != null && !remoteNewAct.isEmpty()) {
                        getOrCreateActMap(instance).put(toActivityDefId, remoteNewAct);
                        log.info("[RouteToEngine] 登记路由目标活动映射: local={}, remote={}",
                            toActivityDefId, remoteNewAct);
                    } else {
                        log.debug("[RouteToEngine] 路由目标活动查询未命中: activityDefId={}", toActivityDefId);
                    }
                } catch (Exception rex) {
                    log.warn("[RouteToEngine] 路由目标活动映射登记失败(非致命): activity={}, error={}",
                        toActivityDefId, rex.getMessage());
                }
            }

            return success;

        } catch (Exception e) {
            log.error("[RouteToEngine] executeRouteTo failed: {} → {}, error={}",
                fromActivityId, toActivityDefId, e.getMessage(), e);
            // ★ O2(2026-11-06)：异常同样不得对 HUMAN 目标静默 —— 置异常态，交调用方中断。
            if (isHumanTarget(activityType)) {
                markHumanRouteFailure(instance, fromActivityId, toActivityDefId, null,
                        "mainCode/errorCode=EXCEPTION, subCode=null, message=" + e.getMessage());
            }
            return false;
        }
    }

    /**
     * ★ 2026-11-11：路由期表达式上下文 —— 补 {@code initiatorId}/{@code userId}（流程发起人）。
     *
     * <p>设计器允许把办理人写成 {@code right.performerExpression: "${initiatorId}"}
     * （"由发起人确认"）。实例上下文默认不含发起人变量，导致表达式求值为 null ⇒
     * 被当成"办理人全部无法解析"而 fail-closed。这里在求值前补齐，不改动实例原上下文。</p>
     */
    static java.util.Map<String, Object> performerContext(ProcessInstance instance) {
        java.util.Map<String, Object> base = instance == null ? null : instance.getContext();
        java.util.Map<String, Object> ctx = base == null
                ? new java.util.LinkedHashMap<String, Object>()
                : new java.util.LinkedHashMap<String, Object>(base);
        String initiator = instance == null ? null : instance.getUserId();
        if (initiator != null && !initiator.trim().isEmpty()) {
            ctx.putIfAbsent("initiatorId", initiator.trim());
            ctx.putIfAbsent("userId", initiator.trim());
        }
        return ctx;
    }

    /** ★ O2(2026-11-06)：目标活动是否为 HUMAN（其为空时按"非 HUMAN"处理，保持原行为）。 */
    private static boolean isHumanTarget(String activityType) {
        return activityType != null && ActivityType.HUMAN.matches(activityType);
    }

    /** ★ 2026-11-11（映射缺失降级 · 方案1）：解析目标活动类型，定义缺失/查不到时返回 null。 */
    private static String resolveActivityType(ProcessDefinition definition, String activityId) {
        if (definition == null || activityId == null) {
            return null;
        }
        try {
            Optional<ActivityDefinition> opt = definition.findActivity(activityId);
            if (opt.isPresent() && opt.get().getType() != null) {
                return opt.get().getType().name();
            }
        } catch (Exception ignore) {
            // 定义查询失败 → 按未知类型处理（降级日志 human=false）
        }
        return null;
    }

    /**
     * ★ W-05(2026-11-06)：从统一办理人配置中收集**可路由的办理人**，其余类型逐条记入 skipped。
     *
     * <p>★ 2026-11-09（角色展开）：USER 直接进候选；ROLE/GROUP 以 {@code role:}/{@code group:}
     * 前缀进候选，由 {@code RemoteWorkflowBridge#resolvePersons} 经 org-server 展开为人员 id。
     * 展开为空时上层 fail-closed（整条活动不创建），不再"建了但没人能办"。</p>
     *
     * <p>RULE / AGENT / LLM / SKILL / TOOL 等类型仍无法展开，逐条记入 skipped 供调用方 WARN。</p>
     *
     * <p>兼容口径：{@code performerType} 缺省/空视为 USER（旧配置未写类型时沿用原行为），
     * 但其 id 仍要过人员表校验，解析不了同样会被判为不可用。</p>
     */
    static void collectUserPerformers(UnifiedPerformerConfig cfg,
                                      List<String> resolvedUserIds,
                                      List<String> skippedPerformers) {
        collectUserPerformers(cfg, resolvedUserIds, skippedPerformers, Map.of());
    }

    /**
     * ★ 2026-11-08（流程权限窗口）：办理人表达式支持。
     *
     * <p>设计器权限面板允许把办理人写成表达式（{@code right.performerExpression} /
     * {@code performerList[].expression}）。此前引擎只认静态 USER id，表达式被静默跳过。
     * 现在按 {@link FlowExpressionEvaluator} 求值，结果可为单个用户 id、逗号分隔 id 或列表。</p>
     */
    static void collectUserPerformers(UnifiedPerformerConfig cfg,
                                      List<String> resolvedUserIds,
                                      List<String> skippedPerformers,
                                      Map<String, Object> context) {
        if (cfg == null || cfg.getPerformerList() == null || cfg.getPerformerList().isEmpty()) {
            return;
        }
        for (Map<String, Object> performer : cfg.getPerformerList()) {
            if (performer == null) {
                skippedPerformers.add("<null-entry>");
                continue;
            }
            String type = performer.get("performerType") == null
                    ? "" : String.valueOf(performer.get("performerType")).trim();
            Object idObj = performer.get("performerId");
            String id = idObj == null ? "" : String.valueOf(idObj).trim();
            Object expressionObj = performer.get("expression") != null
                    ? performer.get("expression") : performer.get("performerExpression");
            String expression = expressionObj == null ? null : String.valueOf(expressionObj).trim();

            boolean expressionType = "EXPRESSION".equalsIgnoreCase(type)
                    || (expression != null && FlowExpressionEvaluator.looksLikeExpression(expression));
            if (expressionType) {
                if (expression == null || expression.isEmpty()) {
                    skippedPerformers.add("EXPRESSION:<empty-expression>");
                    continue;
                }
                Object value = FlowExpressionEvaluator.evaluate(expression, context);
                collectExpressionUsers(value, resolvedUserIds, skippedPerformers, expression);
                continue;
            }

            if (id.isEmpty()) {
                skippedPerformers.add((type.isEmpty() ? "<no-type>" : type) + ":<empty-id>");
                continue;
            }
            if (type.isEmpty() || "USER".equalsIgnoreCase(type)) {
                resolvedUserIds.add(id);
            } else if ("ROLE".equalsIgnoreCase(type)
                    || "GROUP".equalsIgnoreCase(type)
                    || "PERFORMER_GROUP".equalsIgnoreCase(type)
                    || "ROLE_GROUP".equalsIgnoreCase(type)) {
                // ★ 2026-11-09（角色展开 fail-closed）：角色/组织型办理人不再路由期丢弃，
                //   保留 role:/group: 前缀交桥接层（RemoteWorkflowBridge#resolvePersons）
                //   经 org-server 展开为人员 id；展开为空 ⇒ 上层 fail-closed 不创建活动。
                resolvedUserIds.add(("ROLE".equalsIgnoreCase(type) ? "role:" : "group:") + id);
            } else {
                skippedPerformers.add(type + ":" + id);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void collectExpressionUsers(Object value, List<String> resolvedUserIds,
                                              List<String> skippedPerformers, String expression) {
        if (value == null) {
            skippedPerformers.add("EXPRESSION:<null>:" + expression);
            return;
        }
        if (value instanceof Iterable<?>) {
            for (Object item : (Iterable<?>) value) {
                collectExpressionUsers(item, resolvedUserIds, skippedPerformers, expression);
            }
            return;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty() || "false".equalsIgnoreCase(text)) {
            skippedPerformers.add("EXPRESSION:<empty>:" + expression);
            return;
        }
        for (String part : text.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            // role:/group: 前缀由桥接层（RemoteWorkflowBridge#resolvePersons）展开为人员 id；
            // 普通 token 直接作为人员 id（由人员表校验）。
            resolvedUserIds.add(token);
        }
    }

    /**
     * ★ W-05(2026-11-06)：目标活动是否**声明过**办理人（新格式 performerList 或 legacy config.performers）。
     *
     * <p>区别"没配办理人"（沿用引擎默认，不报错）与"配了但全都解析不了"（必须 fail-closed）。</p>
     */
    static boolean hasDeclaredPerformers(UnifiedPerformerConfig cfg, Object legacyPerformers) {
        boolean byPerformerList = cfg != null
                && cfg.getPerformerList() != null && !cfg.getPerformerList().isEmpty();
        boolean byLegacy = legacyPerformers instanceof List && !((List<?>) legacyPerformers).isEmpty();
        return byPerformerList || byLegacy;
    }

    /**
     * ★ W-05(2026-11-06)：HUMAN 目标"声明了办理人但一个可用 USER 都没有" ⇒ fail-closed。
     *
     * <p>返回 true 时调用方报 ERROR 并**不创建目标活动**：建一个没有办理人的 HUMAN 活动，
     * 等于让这单永远没人能办，且上下游都不会报错。</p>
     */
    static boolean failClosedOnPerformers(String activityType, List<String> resolvedUserIds,
                                          boolean declaredPerformers) {
        return declaredPerformers
                && (resolvedUserIds == null || resolvedUserIds.isEmpty())
                && isHumanTarget(activityType);
    }

    /** ★ O2(2026-11-06)：读取桥接层最近一次 routeTo 失败明细（只读诊断，取不到返回 null）。 */
    private String readRouteFailureDetail() {
        try {
            return workflowBridge != null ? workflowBridge.getLastRouteFailureDetail() : null;
        } catch (Exception e) {
            log.warn("[RouteToEngine] 读取远端routeTo失败明细异常(忽略): {}", e.getMessage());
            return null;
        }
    }

    /**
     * ★★★ O2(2026-11-06)：HUMAN 目标远端路由失败的**显式异常态**收口。
     *
     * <p>状态取 {@link ProcessStatus#ERROR}（枚举中唯一表示"错误态"的值，且不在 {@code isTerminal()} 集合内，
     * 不会被误判为已完成/已归档），错误文本写入实例现有的 {@code lastError} 字段 —— 不新增持久化字段。</p>
     */
    /** ★ 2026-11-10（路线3 修复）：远端只是"没有该活动的实例映射"，不同于远端拒绝。 */
    private static boolean isRemoteMappingMissing(String detail, String remoteActivityInstId) {
        if (remoteActivityInstId == null || remoteActivityInstId.trim().isEmpty()) {
            return true;
        }
        if (detail == null) {
            return false;
        }
        String d = detail.toLowerCase();
        // ★ 2026-11-10（路线3 修复）：远端返回「MAINCODE_FAIL + subCode/message 均为 null」属于
        //   无动作明细的通用失败（远端 BPM 镜像未建活动/桥接不可用），不是"远端明确拒绝 HUMAN"。
        //   继续 fail-closed 会让整个 understand-subflow 置 ERROR → 父流程停在「消费Agent路由」。
        boolean nonSpecificRemoteFail = d.contains("maincode_fail")
                && d.contains("subcode=null") && d.contains("message=null");
        return nonSpecificRemoteFail
                || d.contains("no remote activity inst mapping")
                || d.contains("act is null")
                || d.contains("activityinstnotfound")
                || d.contains("activity inst not found");
    }

    private void markHumanRouteFailure(ProcessInstance instance, String fromActivityId,
                                       String toActivityDefId, String remoteActivityInstId,
                                       String bridgeDetail) {
        if (instance == null) {
            return;
        }
        String detail = (bridgeDetail != null && !bridgeDetail.trim().isEmpty())
                ? bridgeDetail.trim()
                : "mainCode/errorCode=UNKNOWN, subCode=UNKNOWN, message=null(桥接层未回传失败明细)";
        String msg = "远端routeTo失败且目标为HUMAN活动(不得继续推进): localProcessInstId=" + instance.getInstanceId()
                + ", fromActivityId=" + fromActivityId
                + ", toActivityDefId=" + toActivityDefId
                + ", remoteActivityInstId=" + remoteActivityInstId
                + ", " + detail;
        log.error("[RouteToEngine] ★ O2 {}", msg);
        instance.setStatus(ProcessStatus.ERROR);
        instance.setLastError(msg);
        // ★★★ O2-a(2026-11-06)：**失败必须落盘**。只改内存态会在重启后被再水化回失败前的
        //   PAUSED，lastError 随之丢失 —— "失败"在磁盘上没有证据，与 3/68 挂起态未落盘同族。
        //   严格写入（同步 + 重试）；写失败本身也必须 ERROR 留痕，不许静默。
        if (snapshotService != null) {
            boolean saved = snapshotService.saveSnapshotStrict(
                    instance, net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService.REASON_ROUTE_FAILED);
            if (saved) {
                log.error("[RouteToEngine] ★ O2-a 失败态已落盘: instId={}, status=ERROR, reason=ROUTE_FAILED",
                        instance.getInstanceId());
            } else {
                log.error("[RouteToEngine] ★★★ O2-a 失败态落盘失败(重启后将丢失 ERROR/lastError): instId={}",
                        instance.getInstanceId());
            }
        } else {
            log.error("[RouteToEngine] ★★★ O2-a 未注入快照服务，失败态仅存内存(重启将丢失): instId={}",
                    instance.getInstanceId());
        }
    }

    /**
     * ★ 执行routeBack — 委托给RemoteWorkflowBridge
     *
     * <p>调用WorkflowClientServiceImpl.routeBack，完成：
     * <ul>
     *   <li>workflowEngine状态回退</li>
     *   <li>历史记录恢复</li>
     *   <li>活动状态重置</li>
     *   <li>权限/数据/文件恢复</li>
     * </ul>
     * </p>
     */
    public boolean executeRouteBack(ProcessInstance instance, String fromActivityId,
                                                  String toActivityInstHistoryId) {
        if (workflowBridge == null || !workflowBridge.isRemoteAvailable()) {
            log.warn("[RouteToEngine] Cannot execute routeBack: bridge unavailable");
            return false;
        }

        try {
            String remoteActivityInstId = getRemoteActivityInstId(instance, fromActivityId);

            if (remoteActivityInstId == null) {
                log.warn("[RouteToEngine] No remote activity inst mapping for: {}", fromActivityId);
                return false;
            }

            // ★ 委托给RemoteWorkflowBridge.routeBack → WorkflowClientServiceImpl.routeBack
            boolean success = workflowBridge.routeBack(
                remoteActivityInstId, toActivityInstHistoryId, instance.getUserId());

            log.info("[RouteToEngine] routeBack executed via bridge: {} → history={}, success={}",
                fromActivityId, toActivityInstHistoryId, success);

            return success;

        } catch (Exception e) {
            log.error("[RouteToEngine] executeRouteBack failed: {} → {}, error={}",
                fromActivityId, toActivityInstHistoryId, e.getMessage(), e);
            return false;
        }
    }

    // ===== 辅助方法（本地定义查找，不涉及路由逻辑） =====

    /**
     * 获取远程流程实例ID — 通过SkillFlowEngine的映射表
     * TODO: 需要SkillFlowEngine注入映射关系，或通过instance扩展属性获取
     */
    private String getRemoteProcessInstId(ProcessInstance instance) {
        // 从instance扩展属性获取远程实例ID
        Object remoteId = instance.getContext().get("_remoteProcessInstId");
        return remoteId != null ? remoteId.toString() : instance.getInstanceId();
    }

    /**
     * 获取远程活动实例ID — 通过instance扩展属性获取
     */
    private String getRemoteActivityInstId(ProcessInstance instance, String localActivityId) {
        // 从instance扩展属性获取远程活动实例ID映射
        Object mapping = instance.getContext().get("_remoteActivityInstMap");
        if (mapping instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, String> actMap = (Map<String, String>) mapping;
            return actMap.get(localActivityId);
        }
        // ★ 2.5(2026-09-06) 断链修复: 移除"使用本地活动ID"冒充远端实例ID的降级。
        // 映射缺失返回 null，调用方走本地决策/跳过（executeRouteTo 已有 null 守卫），不再把本地 ID 当远端实例 ID 导致远端错乱。
        return null;
    }

    /**
     * ★★★ 2026-11-06（D-W20）：按"远端流程实例 + 活动定义"回查远端活动实例 ID。
     * 先按本地活动 ID 直查，未命中再试引擎命名空间形态 {@code <processDefId>__<activityId>}。
     */
    private String lookupRemoteActivityInstId(ProcessInstance instance, String remoteProcessInstId,
                                              String activityDefId, String processDefId) {
        if (workflowBridge == null || remoteProcessInstId == null || activityDefId == null) {
            return null;
        }
        try {
            String direct = workflowBridge.getRemoteActivityInstId(
                    remoteProcessInstId, activityDefId, instance.getUserId());
            if (direct != null && !direct.isEmpty()) {
                return direct;
            }
            if (processDefId != null && !processDefId.isEmpty()) {
                String prefix = processDefId + "__";
                String namespaced = activityDefId.startsWith(prefix) ? activityDefId : prefix + activityDefId;
                String byNs = workflowBridge.getRemoteActivityInstId(
                        remoteProcessInstId, namespaced, instance.getUserId());
                if (byNs != null && !byNs.isEmpty()) {
                    return byNs;
                }
            }
        } catch (Exception e) {
            log.warn("[RouteToEngine] 远端活动实例回查失败(继续按映射缺失处理): from={}, err={}",
                    activityDefId, e.getMessage());
        }
        return null;
    }

    /**
     * ★★ P2(2026-09-13): 获取或创建本地→远程活动实例映射（与 RemotePersistenceDelegator#getOrCreateActMap 同源同语义，
     * 统一存于 instance.context["_remoteActivityInstMap"]）
     */
    @SuppressWarnings("unchecked")
    private Map<String, String> getOrCreateActMap(ProcessInstance instance) {
        Object mapping = instance.getContext().get("_remoteActivityInstMap");
        if (mapping instanceof Map) {
            return (Map<String, String>) mapping;
        }
        Map<String, String> actMap = new HashMap<>();
        instance.getContext().put("_remoteActivityInstMap", actMap);
        return actMap;
    }

    // ===== 多机多人多LLM协同方案 — 统一办理人推导 & 增强路由入口 =====

    /**
     * ★ 统一办理人推导 — 多机多人多LLM协同方案核心入口
     *
     * <p>通过 {@link UnifiedPerformerConfig} 从 ActivityDefinition.config 提取协同字段，
     * 根据 delegateStrategy 决策办理人，支持四种办理人类型：
     * USER / AGENT / LLM / REMOTE_MACHINE</p>
     *
     * <p>推导优先级：</p>
     * <ol>
     *   <li>performerList 非空 → 根据 delegateStrategy 决策</li>
     *   <li>assigneeDerivation 配置 → LLM 推导</li>
     *   <li>默认 → 当前用户</li>
     * </ol>
     *
     * @param instance 流程实例
     * @param actDef 活动定义
     * @return 办理人信息（AssigneeInfo 的 Map 表示）
     */
    public Map<String, Object> resolveUnifiedPerformer(ProcessInstance instance,
                                                        ActivityDefinition actDef) {
        if (actDef == null) {
            return defaultUserPerformer(instance);
        }

        // ★ 通过 UnifiedPerformerConfig 提取协同字段（P2 阶段重构）
        UnifiedPerformerConfig config = UnifiedPerformerConfig.fromActivityDefinition(actDef);
        if (config.isEmpty()) {
            log.debug("[RouteToEngine] No performerList configured, default to current user: activity={}",
                actDef.getActivityId());
            return defaultUserPerformer(instance);
        }

        List<Map<String, Object>> performerList = config.getPerformerList();

        // 单一办理人
        if (!config.hasMultiPerformers()) {
            return performerList.get(0);
        }

        // 多办理人：根据 delegateStrategy 决策（从 UnifiedPerformerConfig 读取，而非条目级）
        String strategy = config.getDelegateStrategy();
        log.info("[RouteToEngine] Multi-performer strategy: {}, count={}", strategy, performerList.size());

        switch (strategy.toUpperCase()) {
            case "SIGN_OFF":
            case "OR_SIGN":
            case "SEQUENTIAL":
                // 返回全部办理人，由 UnifiedCollaborationService 处理
                Map<String, Object> multiResult = new HashMap<>();
                multiResult.put("performerType", "MULTI");
                multiResult.put("delegateStrategy", strategy.toUpperCase());
                multiResult.put("performerList", performerList);
                multiResult.put("candidateUsers", config.getCandidateUsers());
                multiResult.put("candidateGroups", config.getCandidateGroups());
                return multiResult;

            case "CANDIDATE_POOL":
                // 返回候选池
                Map<String, Object> poolResult = new HashMap<>();
                poolResult.put("performerType", "CANDIDATE_POOL");
                poolResult.put("delegateStrategy", "CANDIDATE_POOL");
                poolResult.put("performerList", performerList);
                poolResult.put("candidateUsers", config.getCandidateUsers());
                poolResult.put("candidateGroups", config.getCandidateGroups());
                return poolResult;

            case "SINGLE":
            default:
                // 默认取第一个
                return performerList.get(0);
        }
    }

    /**
     * ★ 执行 routeTo 并指定下一办理人 — 多机多人协同方案增强入口
     *
     * <p>在原 executeRouteTo 基础上增加 nextAssigneeUserId 参数，传递给
     * WorkflowBridge，最终通过 RightCtx.USERS / CONTEXT_WAITPERFORMER
     * 写入 BPM 权限上下文。</p>
     *
     * @param instance 流程实例
     * @param fromActivityId 源活动ID
     * @param toActivityDefId 目标活动定义ID
     * @param nextAssigneeUserId 下一办理人ID（null=回退到当前用户）
     * @return 路由结果
     */
    public boolean executeRouteToWithAssignee(ProcessInstance instance,
                                                           String fromActivityId,
                                                           String toActivityDefId,
                                                           String nextAssigneeUserId) {
        if (workflowBridge == null || !workflowBridge.isRemoteAvailable()) {
            log.warn("[RouteToEngine] Cannot execute routeTo: bridge unavailable");
            return false;
        }

        try {
            String remoteProcessInstId = getRemoteProcessInstId(instance);
            String remoteActivityInstId = getRemoteActivityInstId(instance, fromActivityId);

            if (remoteActivityInstId == null) {
                log.warn("[RouteToEngine] No remote activity inst mapping for: {}", fromActivityId);
                return false;
            }

            // 解析下一办理人：null 时回退到当前用户
            String resolvedAssignee = nextAssigneeUserId != null
                ? nextAssigneeUserId
                : instance.getUserId();

            log.info("[RouteToEngine] executeRouteToWithAssignee: {} → {}, assignee={}",
                fromActivityId, toActivityDefId, resolvedAssignee);

            // ★ 委托给 RemoteWorkflowBridge.routeToWithAssignee — 传递办理人到 BPM 权限上下文
            boolean success = workflowBridge.routeToWithAssignee(
                remoteActivityInstId, toActivityDefId, resolvedAssignee, nextAssigneeUserId);

            log.info("[RouteToEngine] routeTo with assignee executed: {} → {}, assignee={}, success={}",
                fromActivityId, toActivityDefId, resolvedAssignee, success);

            return success;

        } catch (Exception e) {
            log.error("[RouteToEngine] executeRouteToWithAssignee failed: {} → {}, assignee={}, error={}",
                fromActivityId, toActivityDefId, nextAssigneeUserId, e.getMessage(), e);
            return false;
        }
    }

    /**
     * 默认办理人 = 当前用户
     */
    private Map<String, Object> defaultUserPerformer(ProcessInstance instance) {
        Map<String, Object> result = new HashMap<>();
        result.put("performerType", "USER");
        result.put("performerId", instance.getUserId());
        result.put("performerName", instance.getUserId());
        result.put("delegateStrategy", "SINGLE");
        return result;
    }

    /**
     * 从活动定义中提取 performerList（通过 UnifiedPerformerConfig 统一提取）
     *
     * <p>★ P2 阶段重构：委托给 {@link UnifiedPerformerConfig#fromActivityDefinition}，
     * 统一从 ActivityDefinition.config 提取协同字段，避免直接操作 Map。</p>
     */
    private List<Map<String, Object>> extractPerformerList(ActivityDefinition actDef) {
        UnifiedPerformerConfig config = UnifiedPerformerConfig.fromActivityDefinition(actDef);
        return config.getPerformerList();
    }
}
