package net.ooder.bpm.client.ct;

import net.ooder.bpm.metadata.enums.right.RightCtx;

import java.util.Map;

/**
 * 流程生命周期事件 — workflowEngine 发布的核心事件。
 *
 * <p><b>架构定位（ARCH-005）：</b></p>
 * <blockquote>
 * 替代原命令式调用（CtWorkflowClientServiceImpl 直接调用各引擎的 routeTo/split/combine），<br>
 * 改为事件驱动模式：workflowEngine 发布事件 → 各引擎 @Subscribe 订阅。<br>
 * <b>禁止任何引擎直接调用 workflowEngine 的内部方法，必须通过事件总线通信。</b>
 * </blockquote>
 *
 * <p><b>事件类型：</b></p>
 * <ul>
 *   <li>{@link Type#ROUTE_TO} — 路由到下一活动（dataEngine/fileEngine/rightEngine 订阅）</li>
 *   <li>{@link Type#ROUTE_BACK} — 回退到历史活动（dataEngine/fileEngine 订阅，需上下文恢复）</li>
 *   <li>{@link Type#SPLIT} — 活动分裂 AND_SPLIT（dataEngine 上下文分裂 + fileEngine 目录克隆）</li>
 *   <li>{@link Type#COMBINE} — 活动合并 AND_JOIN（dataEngine 上下文合并 + fileEngine 目录合并）</li>
 *   <li>{@link Type#SUSPEND} — 活动挂起（SG 执行中 / HUMAN 等待）</li>
 *   <li>{@link Type#RESUME} — 活动恢复（SG 完成 / HUMAN 确认后）</li>
 *   <li>{@link Type#COMPLETE} — 活动完成（dataEngine 归档 + fileEngine 归档）</li>
 * </ul>
 *
 * <p><b>事件携带数据：</b></p>
 * <ul>
 *   <li>activityInstId — 当前活动实例ID</li>
 *   <li>activityDefId — 目标活动定义ID（ROUTE_TO 时）</li>
 *   <li>processInstId — 所属流程实例ID</li>
 *   <li>subActivityInstIds — SPLIT/COMBINE 时的子活动实例ID列表</li>
 *   <li>activityInstHistoryId — ROUTE_BACK 时的历史活动ID</li>
 *   <li>ctx — 权限上下文（含 USERID/PERFORMERS/READERS + ARCH-004 ACTIVITY_TYPE/TASK_MODE）</li>
 * </ul>
 */
public class LifecycleEvent {

    /** 事件类型 */
    public enum Type {
        /** 路由到下一活动 */
        ROUTE_TO,
        /** 回退到历史活动 */
        ROUTE_BACK,
        /** 活动分裂（AND_SPLIT） */
        SPLIT,
        /** 活动合并（AND_JOIN） */
        COMBINE,
        /** 活动挂起（SG 执行中 / HUMAN 等待） */
        SUSPEND,
        /** 活动恢复（SG 完成 / HUMAN 确认后） */
        RESUME,
        /** 活动完成 */
        COMPLETE
    }

    private final Type type;
    private final String activityInstId;
    private final String activityDefId;
    private final String processInstId;
    private final String[] subActivityInstIds;
    private final String activityInstHistoryId;
    private final Map<RightCtx, Object> ctx;

    private LifecycleEvent(Builder builder) {
        this.type = builder.type;
        this.activityInstId = builder.activityInstId;
        this.activityDefId = builder.activityDefId;
        this.processInstId = builder.processInstId;
        this.subActivityInstIds = builder.subActivityInstIds;
        this.activityInstHistoryId = builder.activityInstHistoryId;
        this.ctx = builder.ctx;
    }

    // ===== Getters =====

    public Type getType() { return type; }
    public String getActivityInstId() { return activityInstId; }
    public String getActivityDefId() { return activityDefId; }
    public String getProcessInstId() { return processInstId; }
    public String[] getSubActivityInstIds() { return subActivityInstIds; }
    public String getActivityInstHistoryId() { return activityInstHistoryId; }
    public Map<RightCtx, Object> getCtx() { return ctx; }

    // ===== 从 ctx 获取 ARCH-004 类型信息 =====

    /** 获取 scene-engine ActivityType 字符串（ARCH-004 跨层传递） */
    public String getActivityType() {
        return ctx != null ? (String) ctx.get(RightCtx.ACTIVITY_TYPE) : null;
    }

    /** 获取 TASK 子模式字符串（ARCH-004 跨层传递） */
    public String getTaskMode() {
        return ctx != null ? (String) ctx.get(RightCtx.TASK_MODE) : null;
    }

    // ===== 工厂方法 =====

    public static LifecycleEvent routeTo(String activityInstId, String activityDefId,
                                          String processInstId, Map<RightCtx, Object> ctx) {
        return new Builder(Type.ROUTE_TO)
            .activityInstId(activityInstId)
            .activityDefId(activityDefId)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent routeBack(String activityInstId, String activityInstHistoryId,
                                            String processInstId, Map<RightCtx, Object> ctx) {
        return new Builder(Type.ROUTE_BACK)
            .activityInstId(activityInstId)
            .activityInstHistoryId(activityInstHistoryId)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent split(String activityInstId, String[] subActivityInstIds,
                                        String processInstId, Map<RightCtx, Object> ctx) {
        return new Builder(Type.SPLIT)
            .activityInstId(activityInstId)
            .subActivityInstIds(subActivityInstIds)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent combine(String[] activityInstIds, String processInstId,
                                          Map<RightCtx, Object> ctx) {
        return new Builder(Type.COMBINE)
            .subActivityInstIds(activityInstIds)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent suspend(String activityInstId, String processInstId,
                                          Map<RightCtx, Object> ctx) {
        return new Builder(Type.SUSPEND)
            .activityInstId(activityInstId)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent resume(String activityInstId, String processInstId,
                                         Map<RightCtx, Object> ctx) {
        return new Builder(Type.RESUME)
            .activityInstId(activityInstId)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    public static LifecycleEvent complete(String activityInstId, String processInstId,
                                           Map<RightCtx, Object> ctx) {
        return new Builder(Type.COMPLETE)
            .activityInstId(activityInstId)
            .processInstId(processInstId)
            .ctx(ctx)
            .build();
    }

    // ===== Builder =====

    public static class Builder {
        private final Type type;
        private String activityInstId;
        private String activityDefId;
        private String processInstId;
        private String[] subActivityInstIds;
        private String activityInstHistoryId;
        private Map<RightCtx, Object> ctx;

        public Builder(Type type) { this.type = type; }

        public Builder activityInstId(String activityInstId) { this.activityInstId = activityInstId; return this; }
        public Builder activityDefId(String activityDefId) { this.activityDefId = activityDefId; return this; }
        public Builder processInstId(String processInstId) { this.processInstId = processInstId; return this; }
        public Builder subActivityInstIds(String[] subActivityInstIds) { this.subActivityInstIds = subActivityInstIds; return this; }
        public Builder activityInstHistoryId(String activityInstHistoryId) { this.activityInstHistoryId = activityInstHistoryId; return this; }
        public Builder ctx(Map<RightCtx, Object> ctx) { this.ctx = ctx; return this; }

        public LifecycleEvent build() { return new LifecycleEvent(this); }
    }

    @Override
    public String toString() {
        return "LifecycleEvent{" +
                "type=" + type +
                ", activityInstId='" + activityInstId + '\'' +
                ", activityDefId='" + activityDefId + '\'' +
                ", processInstId='" + processInstId + '\'' +
                '}';
    }
}
