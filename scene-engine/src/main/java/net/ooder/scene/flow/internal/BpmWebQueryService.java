package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.FlowExecutionEngine;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.operation.ActivityAuthorization;
import net.ooder.scene.flow.dto.ActivityStatusSummary;
import net.ooder.scene.flow.dto.ProcessStatusSummary;
import net.ooder.scene.flow.dto.WorklistItem;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * BPM Web 查询服务 — 阶段7重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担对齐 bpm-web WorkflowClientService 的查询接口职责，本地优先 + 远程补充：</p>
 * <ul>
 *   <li>{@link #getTodoList} — 待办列表（本地优先，远程补充）</li>
 *   <li>{@link #getDoneList} — 已办列表（本地优先，远程补充）</li>
 *   <li>{@link #getAllProcessInstances} — 全量流程实例（本地优先，远程补充）</li>
 *   <li>{@link #getNextRoutes} — 可用路由查询（对齐 getNextRoutes）</li>
 *   <li>{@link #getProcessInstance} — 单实例查询</li>
 *   <li>{@link #findPausedInstance} — 查找 PAUSED 状态实例（用于 loop 复用）</li>
 * </ul>
 *
 * <p><b>架构原则</b>：本地运算优先 + 远程持久化同步 + dataSource 标注</p>
 * <ul>
 *   <li>客户端(本地): 运算、条件计算、状态查询、缓存管理 — 响应更快，可访问本地数据</li>
 *   <li>服务端(远程): 持久化、跨节点调度、数据一致性 — 保证数据安全</li>
 *   <li>查询：本地优先（本地内存有完整运行时状态），远程补充（查历史归档数据）</li>
 *   <li>写入：本地运算 + 远程持久化（routeTo/newProcess/completeProcessInst 走远程落盘）</li>
 * </ul>
 *
 * <p><b>依赖关系</b>：</p>
 * <ul>
 *   <li>{@link ProcessDefinitionRegistry} — 获取流程定义（definitions Map 已迁移至此）</li>
 *   <li>{@link SkillFlowEngineInternalApi} — 回调获取流程实例（instances Map 仍在 SkillFlowEngine）</li>
 *   <li>{@link ConditionEvaluator} — Transition 条件求值（用于 getNextRoutes 的 matched 字段）</li>
 *   <li>{@link WorkflowBridge} — 远程 BPM 查询补充</li>
 * </ul>
 *
 * <p>参见 <code>.trae/documents/skillflow-engine-refactor-plan-20260725.md</code> 阶段7。</p>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 * @see ProcessDefinitionRegistry
 */
@Component
public class BpmWebQueryService {

    private static final Logger log = LoggerFactory.getLogger(BpmWebQueryService.class);

    /** 流程定义注册器 — definitions Map 持有者 */
    @Autowired
    private ProcessDefinitionRegistry definitionRegistry;

    /** SkillFlowEngine 回调句柄 — 获取 instances Map 中的流程实例 */
    @Autowired
    private SkillFlowEngineInternalApi engineCallback;

    /** 条件求值器 — getNextRoutes 中评估 Transition 条件 */
    @Autowired
    private ConditionEvaluator conditionEvaluator;

    /** 远程BPM服务桥接 - 远程补充查询 */
    @Autowired
    private WorkflowBridge workflowBridge;

    // ===== 对齐bpm-web WorkflowClientService 查询接口 =====
    // 架构原则：本地运算优先 + 远程持久化同步 + dataSource标注

    /**
     * 获取待办列表 - 本地优先，远程补充
     *
     * <p>对齐CtBPMCacheManager设计：客户端本地从缓存(ActivityInst)查询待办，
     * 无需远程调用。本地内存有完整的ActivityInstance状态。</p>
     */
    public List<WorklistItem> getTodoList(String userId) {
        return getTodoList(userId, null);
    }

    /**
     * ★ 2026-11-09（闭环接线 · 单一实现）：SkillFlowEngine 把本地 definitions 传入，
     * 避免这里再依赖 {@code ActivityInstance.activityDefinition}（transient，再水化后为 null，
     * 旧实现会直接 fail-open 把待办放给任意用户）。定义不可达时一律跳过。
     */
    public List<WorklistItem> getTodoList(String userId, Map<String, ProcessDefinition> localDefinitions) {
        // ★ 本地优先：本地内存有完整运行时状态，响应更快
        List<WorklistItem> todoList = new ArrayList<>();
        // engineCallback 由 Spring 注入；POJO/单测场景可能为 null，此时只保留远程补充路径。
        java.util.Collection<ProcessInstance> instances = engineCallback == null
                ? java.util.List.of() : engineCallback.getAllInstances();
        for (ProcessInstance instance : instances) {
            if (instance.getStatus() == ProcessStatus.RUNNING
                || instance.getStatus() == ProcessStatus.PAUSED) {
                for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                    for (ActivityInstance act : lane.getActivities()) {
                        if (act.getStatus() == ActivityStatus.PENDING
                            || act.getStatus() == ActivityStatus.RUNNING) {
                            ProcessDefinition definition = localDefinitions == null ? null
                                    : localDefinitions.get(instance.getDefinitionId());
                            if (definition == null && definitionRegistry != null) {
                                definition = definitionRegistry.getDefinition(instance.getDefinitionId());
                            }
                            ActivityDefinition actDef = definition == null ? null
                                    : definition.findActivity(act.getActivityId()).orElse(null);
                            if (actDef == null) {
                                log.debug("[BpmWebQueryService] 活动定义不可达，待办不可判定已跳过: inst={}, act={}",
                                        instance.getInstanceId(), act.getActivityId());
                                continue;
                            }
                            // ★ 与运行权限校验共用 ActivityAuthorization 单一判定器。
                            if (!ActivityAuthorization.resolve(actDef, userId, instance.getContext())
                                    .isPerformerAllowed()) {
                                continue;
                            }
                            WorklistItem item = buildWorklistItem(instance, act, userId);
                            item.setDataSource("LOCAL");
                            todoList.add(item);
                        }
                    }
                }
            }
        }

        // 远程补充：查远程BPM中非本实例的待办（其他节点创建的流程）
        if (workflowBridge != null && workflowBridge.isRemoteAvailable() && todoList.isEmpty()) {
            List<WorklistItem> remoteResult = workflowBridge.getTodoList(userId);
            if (remoteResult != null && !remoteResult.isEmpty()) {
                remoteResult.forEach(item -> item.setDataSource("REMOTE"));
                log.debug("[BpmWebQueryService] getTodoList from REMOTE (supplement): count={}", remoteResult.size());
                return remoteResult;
            }
        }

        log.debug("[BpmWebQueryService] getTodoList from LOCAL: count={}", todoList.size());
        return todoList;
    }

    /**
     * 获取已办列表 - 本地优先，远程补充
     */
    public List<WorklistItem> getDoneList(String userId) {
        // ★ 本地优先：本地内存有完整历史数据
        List<WorklistItem> doneList = new ArrayList<>();
        for (ProcessInstance instance : engineCallback.getAllInstances()) {
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                for (ActivityInstance act : lane.getActivities()) {
                    if (act.getStatus() == ActivityStatus.COMPLETED
                        || act.getStatus() == ActivityStatus.SKIPPED) {
                        WorklistItem item = buildWorklistItem(instance, act, userId);
                        item.setDataSource("LOCAL");
                        doneList.add(item);
                    }
                }
            }
        }

        // 远程补充：本地无数据时查远程历史
        if (workflowBridge.isRemoteAvailable() && doneList.isEmpty()) {
            List<WorklistItem> remoteResults = new ArrayList<>();
            for (ProcessInstance instance : engineCallback.getAllInstances()) {
                List<WorklistItem> remoteHistory =
                    workflowBridge.getDoneList(instance.getInstanceId());
                if (remoteHistory != null) {
                    remoteHistory.forEach(item -> item.setDataSource("REMOTE"));
                    remoteResults.addAll(remoteHistory);
                }
            }
            if (!remoteResults.isEmpty()) {
                return remoteResults;
            }
        }

        return doneList;
    }

    /**
     * 获取所有流程实例 - 本地优先，远程补充
     */
    public List<ProcessStatusSummary> getAllProcessInstances(String userId) {
        // ★ 本地优先：本地instances有完整流程实例数据
        List<ProcessStatusSummary> result = new ArrayList<>();
        for (ProcessInstance instance : engineCallback.getAllInstances()) {
            ProcessStatusSummary status = buildProcessStatusSummary(instance);
            status.setUserId(userId);
            status.setDataSource("LOCAL");
            result.add(status);
        }

        // 远程补充：本地无实例时查远程
        if (workflowBridge.isRemoteAvailable() && result.isEmpty()) {
            List<WorklistItem> remoteResult = workflowBridge.getAllProcessInstances();
            if (remoteResult != null && !remoteResult.isEmpty()) {
                List<ProcessStatusSummary> remoteSummary = new ArrayList<>();
                for (WorklistItem item : remoteResult) {
                    ProcessStatusSummary ps = new ProcessStatusSummary();
                    ps.setInstanceId(item.getProcessInstId());
                    ps.setDefinitionId(item.getProcessDefId());
                    ps.setStatus(item.getState());
                    ps.setStartTime(item.getStartTime());
                    ps.setEndTime(item.getEndTime());
                    ps.setDataSource("REMOTE");
                    remoteSummary.add(ps);
                }
                return remoteSummary;
            }
        }

        return result;
    }

    /**
     * 获取可用路由 - 对齐getNextRoutes
     */
    public List<Map<String, Object>> getNextRoutes(String instanceId, String currentActivityId) {
        ProcessInstance instance = engineCallback.getProcessInstance(instanceId);
        ProcessDefinition definition = definitionRegistry.getDefinition(instance != null ? instance.getDefinitionId() : null);
        if (instance == null || definition == null) return Collections.emptyList();

        List<Map<String, Object>> routes = new ArrayList<>();
        List<Transition> outEdges = definition.getTransitionsFrom(currentActivityId);
        for (Transition edge : outEdges) {
            Map<String, Object> route = new HashMap<>();
            route.put("transitionId", edge.getTransitionId());
            route.put("from", edge.getSourceId());
            route.put("to", edge.getTargetId());
            route.put("condition", edge.getCondition());
            route.put("direction", edge.getDirection() != null ? edge.getDirection().name() : "FORWARD");
            route.put("priority", edge.getPriority());
            route.put("matched", conditionEvaluator.evaluate(edge, instance.getContext()));
            routes.add(route);
        }
        return routes;
    }

    /**
     * 获取流程实例
     */
    public ProcessInstance getProcessInstance(String instanceId) {
        return engineCallback.getProcessInstance(instanceId);
    }

    /**
     * ★ 查找指定流程定义下PAUSED状态的流程实例（用于loop复用）
     *
     * @param flowDefinitionId 流程定义ID（如rad-scene）
     * @param conversationId 可选，对话ID过滤
     * @return PAUSED实例ID，未找到返回null
     */
    public String findPausedInstance(String flowDefinitionId, String conversationId) {
        for (ProcessInstance inst : engineCallback.getAllInstances()) {
            if (inst.getStatus() == ProcessStatus.PAUSED
                && flowDefinitionId.equals(inst.getDefinitionId())) {
                if (conversationId != null) {
                    Object instConvId = inst.getContext() != null ? inst.getContext().get("conversationId") : null;
                    if (instConvId != null && conversationId.equals(instConvId.toString())) {
                        return inst.getInstanceId();
                    }
                } else {
                    return inst.getInstanceId();
                }
            }
        }
        return null;
    }

    private WorklistItem buildWorklistItem(ProcessInstance instance, ActivityInstance act, String userId) {
        WorklistItem item = new WorklistItem();
        item.setActivityDefId(act.getActivityId());
        item.setActivityInstId(act.getInstanceId());
        item.setProcessInstId(instance.getInstanceId());
        item.setProcessDefId(instance.getDefinitionId());
        item.setState(act.getStatus() != null ? act.getStatus().name() : null);
        item.setInitiator(userId);
        return item;
    }

    private ProcessStatusSummary buildProcessStatusSummary(ProcessInstance instance) {
        ProcessStatusSummary status = new ProcessStatusSummary();
        status.setInstanceId(instance.getInstanceId());
        status.setDefinitionId(instance.getDefinitionId());
        status.setStatus(instance.getStatus() != null ? instance.getStatus().name() : null);
        status.setCurrentActivityId(instance.getCurrentActivityId());
        status.setSceneGroupId(instance.getSceneGroupId());
        status.setProjectId(instance.getProjectId());
        status.setUserId(instance.getUserId());
        status.setStartTime(instance.getStartTimeMillis());
        status.setEndTime(instance.getEndTimeMillis());
        status.setDuration(instance.getDuration());
        status.setExtensions(new HashMap<>(instance.getExtensions()));

        List<ActivityStatusSummary> activities = new ArrayList<>();
        for (var lane : instance.getSwimLaneInstances()) {
            for (var act : lane.getActivities()) {
                ActivityStatusSummary actSummary = new ActivityStatusSummary();
                actSummary.setActivityId(act.getActivityId());
                actSummary.setStatus(act.getStatus() != null ? act.getStatus().name() : null);
                actSummary.setRetryCount(act.getRetryCount());
                actSummary.setDuration(act.getDuration());
                actSummary.setExtensions(new HashMap<>(act.getExtensions()));
                activities.add(actSummary);
            }
        }
        status.setActivities(activities);
        return status;
    }

    /**
     * 映射 ProcessStatus 到 ExecutionStatus
     */
    private FlowExecutionEngine.ExecutionStatus mapStatus(ProcessStatus status) {
        if (status == null) return FlowExecutionEngine.ExecutionStatus.PENDING;
        switch (status) {
            case PENDING: return FlowExecutionEngine.ExecutionStatus.PENDING;
            case RUNNING: return FlowExecutionEngine.ExecutionStatus.RUNNING;
            case PAUSED: return FlowExecutionEngine.ExecutionStatus.PAUSED;
            case COMPLETED: return FlowExecutionEngine.ExecutionStatus.COMPLETED;
            case FAILED: return FlowExecutionEngine.ExecutionStatus.FAILED;
            case CANCELLED: return FlowExecutionEngine.ExecutionStatus.CANCELLED;
            case ARCHIVED: return FlowExecutionEngine.ExecutionStatus.ARCHIVED;
            default: return FlowExecutionEngine.ExecutionStatus.PENDING;
        }
    }
}