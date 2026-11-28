package net.ooder.scene.flow;

import java.util.List;
import java.util.Map;

/**
 * Activity路由结果 — 统一的5种Activity类型路由模型
 *
 * <p>路由规则：</p>
 * <pre>
 * TASK:       执行内部steps → 自动routeToNext推进
 * LLM_AGENT:  LLM回复中调用routeTo工具 → 推进到指定活动
 * HUMAN:      推送nextRoutes给用户选择 → 用户选择后routeTo
 * AGENT_EVENT: 暂停等待外部事件(A2A/harness等) → 事件触发后routeTo
 * SUBPROCESS: 子流程完成 → 自动routeToNext推进
 * </pre>
 */
public class ActivityRouteResult {

    /** 路由动作类型 */
    public enum RouteAction {
        /** 自动推进（TASK完成后自动routeToNext） */
        AUTO_ADVANCE,
        /** LLM调度（LLM通过routeTo工具指定下一个活动） */
        LLM_DISPATCH,
        /** 人工选择（推送可选路径给用户选择） */
        HUMAN_CHOICE,
        /** 事件等待（暂停等待外部事件触发） */
        EVENT_WAIT,
        /** 任务完成（HUMAN确认/表单完成后获取规则推进） */
        TASK_COMPLETE,
        /** 流程归档（到达END节点） */
        ARCHIVE,
        /** 无路由匹配（触发noMatchPolicy） */
        NO_MATCH,
        // ★★★ Phase A-2: HUMAN一等公民操作新增 — 由HumanOperationEngine触发
        /** 特送（跨步骤routeTo跳过中间节点）— 来自HUMAN SPECIAL_SEND操作 */
        SPECIAL_SEND,
        /** 收回（已发送但未执行的活动收回，终止当前分支）— 来自HUMAN WITHDRAW操作 */
        WITHDRAWN,
        /** 退回（BACKWARD路由到上一节点）— 来自HUMAN RETURN操作 */
        RETURNED,
        /** 委托（H2A/H2H/H2T路由到委托目标）— 来自HUMAN DELEGATE操作 */
        DELEGATED,
        // ★★★ Phase B-1: AGENT_EVENT并行触发 — 自活事件埋点后主流程立即推进
        /** 并行触发（AGENT_EVENT自活钩子已注册, 主流程不暂停继续推进, 事件分支触发时独立激活） */
        PARALLEL_TRIGGER
    }

    private RouteAction action;
    private String nextActivityId;
    private String transitionId;
    private List<RouteOption> nextRoutes;
    private String reason;
    private Map<String, Object> routeContext;

    public ActivityRouteResult() {}

    public ActivityRouteResult(RouteAction action, String nextActivityId, String reason) {
        this.action = action;
        this.nextActivityId = nextActivityId;
        this.reason = reason;
    }

    // ===== 静态工厂方法 =====

    /** TASK完成 — 自动推进 */
    public static ActivityRouteResult autoAdvance(String nextActivityId, String transitionId) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.AUTO_ADVANCE, nextActivityId, "TASK auto advance");
        r.transitionId = transitionId;
        return r;
    }

    /** LLM调度 — LLM通过routeTo工具指定 */
    public static ActivityRouteResult llmDispatch(String targetActivityId, String reason) {
        return new ActivityRouteResult(RouteAction.LLM_DISPATCH, targetActivityId, reason);
    }

    /** 人工选择 — 推送可选路径 */
    public static ActivityRouteResult humanChoice(List<RouteOption> nextRoutes, String reason) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.HUMAN_CHOICE, null, reason);
        r.nextRoutes = nextRoutes;
        return r;
    }

    /** 事件等待 — 暂停等待外部事件 */
    public static ActivityRouteResult eventWait(String currentActivityId, String reason) {
        return new ActivityRouteResult(RouteAction.EVENT_WAIT, null, reason);
    }

    /** 任务完成 — HUMAN完成后推进 */
    public static ActivityRouteResult taskComplete(String nextActivityId, String transitionId) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.TASK_COMPLETE, nextActivityId, "HUMAN complete");
        r.transitionId = transitionId;
        return r;
    }

    /** 流程归档 */
    public static ActivityRouteResult archive() {
        return new ActivityRouteResult(RouteAction.ARCHIVE, null, "Process reached END node");
    }

    /** 无路由匹配 */
    public static ActivityRouteResult noMatch(String reason) {
        return new ActivityRouteResult(RouteAction.NO_MATCH, null, reason);
    }

    // ===== ★★★ Phase A-2: HUMAN一等公民操作静态工厂方法 =====

    /**
     * 特送 — HUMAN SPECIAL_SEND操作触发，跨步骤routeTo目标
     *
     * @param targetActivityId 特送目标活动ID
     * @param fromActivityId   源活动ID（执行特送的HUMAN节点）
     * @param reason           路由原因
     */
    public static ActivityRouteResult specialSend(String targetActivityId, String fromActivityId, String reason) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.SPECIAL_SEND, targetActivityId, reason);
        // 复用transitionId字段承载源活动信息，便于调用方日志/SSE推送
        r.transitionId = "special_send_from:" + fromActivityId;
        return r;
    }

    /**
     * 收回 — HUMAN WITHDRAW操作触发，已发送但未执行的活动收回，终止当前分支不推进
     *
     * @param activityId 被收回的活动ID
     * @param reason     路由原因
     */
    public static ActivityRouteResult withdrawn(String activityId, String reason) {
        return new ActivityRouteResult(RouteAction.WITHDRAWN, activityId, reason);
    }

    /**
     * 退回 — HUMAN RETURN操作触发，BACKWARD路由到上一节点
     *
     * @param fromActivityId   被退回的活动ID
     * @param targetActivityId 退回目标活动ID（可为null，null时由legacy routeToNext推断）
     * @param reason           路由原因
     */
    public static ActivityRouteResult returned(String fromActivityId, String targetActivityId, String reason) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.RETURNED, targetActivityId, reason);
        r.transitionId = "return_from:" + fromActivityId;
        return r;
    }

    /**
     * 委托 — HUMAN DELEGATE操作触发，路由到委托目标
     *
     * @param targetActivityId 委托目标活动ID
     * @param delegateType     委托类型（DELEGATE_H2A/H2H/H2T）
     * @param reason           路由原因
     */
    public static ActivityRouteResult delegated(String targetActivityId, String delegateType, String reason) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.DELEGATED, targetActivityId, reason);
        r.transitionId = "delegate:" + delegateType;
        return r;
    }

    /**
     * ★★★ Phase B-1: 并行触发 — AGENT_EVENT自活钩子已注册, 主流程立即推进
     *
     * <p>与 AUTO_ADVANCE 的区别：</p>
     * <ul>
     *   <li>语义：AGENT_EVENT埋点完成, 主流程不暂停, 事件分支触发时由 activateEventBranch 独立激活</li>
     *   <li>SSE：前端看到 PARALLEL_TRIGGER 时渲染事件等待标记 + 主流程继续</li>
     *   <li>日志：明确区分"普通推进"与"事件埋点后推进"</li>
     * </ul>
     *
     * @param nextActivityId 主流程下一个推进的活动ID
     * @param eventActivityId 触发事件的AGENT_EVENT活动ID
     * @param reason          路由原因
     */
    public static ActivityRouteResult parallelTrigger(String nextActivityId, String eventActivityId, String reason) {
        ActivityRouteResult r = new ActivityRouteResult(RouteAction.PARALLEL_TRIGGER, nextActivityId, reason);
        r.transitionId = "parallel_trigger_from:" + eventActivityId;
        return r;
    }

    // ===== Getters/Setters =====

    public RouteAction getAction() { return action; }
    public void setAction(RouteAction action) { this.action = action; }

    public String getNextActivityId() { return nextActivityId; }
    public void setNextActivityId(String nextActivityId) { this.nextActivityId = nextActivityId; }

    public String getTransitionId() { return transitionId; }
    public void setTransitionId(String transitionId) { this.transitionId = transitionId; }

    public List<RouteOption> getNextRoutes() { return nextRoutes; }
    public void setNextRoutes(List<RouteOption> nextRoutes) { this.nextRoutes = nextRoutes; }

    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }

    public Map<String, Object> getRouteContext() { return routeContext; }
    public void setRouteContext(Map<String, Object> routeContext) { this.routeContext = routeContext; }

    /** 是否需要暂停（LLM/HUMAN/EVENT_WAIT） */
    public boolean isPauseRequired() {
        return action == RouteAction.LLM_DISPATCH
            || action == RouteAction.HUMAN_CHOICE
            || action == RouteAction.EVENT_WAIT;
    }

    /** 是否可以直接推进（AUTO_ADVANCE/TASK_COMPLETE/ARCHIVE/SPECIAL_SEND/DELEGATED/PARALLEL_TRIGGER） */
    public boolean isAutoAdvanceable() {
        return action == RouteAction.AUTO_ADVANCE
            || action == RouteAction.TASK_COMPLETE
            || action == RouteAction.ARCHIVE
            // ★ Phase A-2: HUMAN一等公民操作中可正向推进的两种
            || action == RouteAction.SPECIAL_SEND
            || action == RouteAction.DELEGATED
            // ★ Phase B-1: AGENT_EVENT并行触发也属于主流程可推进
            || action == RouteAction.PARALLEL_TRIGGER;
    }

    /** ★ Phase A-2: 是否需要BACKWARD路由（HUMAN RETURN触发） */
    public boolean isBackwardRequired() {
        return action == RouteAction.RETURNED;
    }

    /** ★ Phase A-2: 是否终止当前分支不推进（HUMAN WITHDRAW触发） */
    public boolean isBranchTerminated() {
        return action == RouteAction.WITHDRAWN;
    }

    // ===== 内部类 =====

    /**
     * 可选路由项 — 用于HUMAN选择场景
     */
    public static class RouteOption {
        private String activityId;
        private String transitionId;
        private String label;
        private String description;
        private Map<String, Object> metadata;

        public RouteOption() {}

        public RouteOption(String activityId, String transitionId, String label, String description) {
            this.activityId = activityId;
            this.transitionId = transitionId;
            this.label = label;
            this.description = description;
        }

        public String getActivityId() { return activityId; }
        public void setActivityId(String activityId) { this.activityId = activityId; }

        public String getTransitionId() { return transitionId; }
        public void setTransitionId(String transitionId) { this.transitionId = transitionId; }

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }

        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }

        public Map<String, Object> getMetadata() { return metadata; }
        public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
    }

    @Override
    public String toString() {
        return "ActivityRouteResult{action=" + action +
            ", next=" + nextActivityId +
            ", transition=" + transitionId +
            ", routes=" + (nextRoutes != null ? nextRoutes.size() : 0) +
            ", reason=" + reason + "}";
    }
}
