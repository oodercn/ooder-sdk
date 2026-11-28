package net.ooder.scene.flow.dto;

import java.util.Map;

/**
 * 活动状态摘要 DTO — 流程实例概览中单个活动的精简视图。
 *
 * @see ProcessStatusSummary
 */
public class ActivityStatusSummary {

    private String activityId;
    private String activityDefId;
    private String status;          // PENDING / RUNNING / COMPLETED / FAILED / SKIPPED / CANCELLED
    private Integer retryCount;
    private Long duration;
    private Long arrivedTime;
    private Long startTime;
    private Long endTime;
    private String activityType;    // HUMAN / TASK / EVENT / SUBPROCESS / START / END
    private Map<String, Object> extensions;

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }

    public String getActivityDefId() { return activityDefId; }
    public void setActivityDefId(String activityDefId) { this.activityDefId = activityDefId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Integer getRetryCount() { return retryCount; }
    public void setRetryCount(Integer retryCount) { this.retryCount = retryCount; }

    public Long getDuration() { return duration; }
    public void setDuration(Long duration) { this.duration = duration; }

    public Long getArrivedTime() { return arrivedTime; }
    public void setArrivedTime(Long arrivedTime) { this.arrivedTime = arrivedTime; }

    public Long getStartTime() { return startTime; }
    public void setStartTime(Long startTime) { this.startTime = startTime; }

    public Long getEndTime() { return endTime; }
    public void setEndTime(Long endTime) { this.endTime = endTime; }

    public String getActivityType() { return activityType; }
    public void setActivityType(String activityType) { this.activityType = activityType; }

    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) { this.extensions = extensions; }
}