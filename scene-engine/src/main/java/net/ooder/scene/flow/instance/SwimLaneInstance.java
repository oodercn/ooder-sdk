package net.ooder.scene.flow.instance;

import java.util.ArrayList;
import java.util.List;

/**
 * 泳道实例 - 运行时泳道执行状态。
 *
 * <p>每个泳道实例对应一个 SwimLaneDefinition 的运行时状态，
 * 包含该泳道内所有活动的实例。</p>
 */
public class SwimLaneInstance {

    /** 实例唯一ID */
    private String instanceId;

    /** 泳道定义ID */
    private String laneId;

    /** 所属流程实例ID */
    private String processInstanceId;

    /** 泳道状态 */
    private LaneStatus status;

    /** 泳道内的活动实例列表 */
    private List<ActivityInstance> activities = new ArrayList<>();

    /** 开始时间 */
    private long startTime;

    /** 结束时间 */
    private long endTime;

    public SwimLaneInstance() {}

    // ===== Getters & Setters =====

    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }

    public String getLaneId() { return laneId; }
    public void setLaneId(String laneId) { this.laneId = laneId; }

    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }

    public LaneStatus getStatus() { return status; }
    public void setStatus(LaneStatus status) { this.status = status; }

    public List<ActivityInstance> getActivities() { return activities; }
    public void setActivities(List<ActivityInstance> activities) { this.activities = activities != null ? activities : new ArrayList<>(); }

    public long getStartTime() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }

    public long getEndTime() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }

    // ===== 枚举 =====

    /** 泳道状态枚举 */
    public enum LaneStatus {
        PENDING, RUNNING, COMPLETED, FAILED
    }

    // ===== 便捷方法 =====

    /**
     * 添加活动实例
     */
    public void addActivity(ActivityInstance activity) {
        if (activity != null) {
            this.activities.add(activity);
        }
    }

    /**
     * 查找指定活动ID的实例
     */
    public ActivityInstance findActivityInstance(String activityId) {
        for (ActivityInstance activity : activities) {
            if (activityId.equals(activity.getActivityId())) {
                return activity;
            }
        }
        return null;
    }

    /** 执行耗时（毫秒） */
    public long getDuration() {
        if (startTime > 0 && endTime > 0) {
            return endTime - startTime;
        }
        return 0;
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final SwimLaneInstance instance = new SwimLaneInstance();

        public Builder instanceId(String instanceId) { instance.instanceId = instanceId; return this; }
        public Builder laneId(String laneId) { instance.laneId = laneId; return this; }
        public Builder processInstanceId(String processInstanceId) { instance.processInstanceId = processInstanceId; return this; }
        public Builder status(LaneStatus status) { instance.status = status; return this; }
        public Builder activities(List<ActivityInstance> activities) { instance.activities = activities != null ? activities : new ArrayList<>(); return this; }
        public Builder addActivity(ActivityInstance activity) { if (activity != null) instance.activities.add(activity); return this; }
        public Builder startTime(long startTime) { instance.startTime = startTime; return this; }
        public Builder endTime(long endTime) { instance.endTime = endTime; return this; }

        public SwimLaneInstance build() { return instance; }
    }

    @Override
    public String toString() {
        return "SwimLaneInstance{" +
                "instanceId='" + instanceId + '\'' +
                ", laneId='" + laneId + '\'' +
                ", status=" + status +
                ", activities=" + activities.size() +
                '}';
    }
}
