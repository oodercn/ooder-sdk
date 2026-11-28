package net.ooder.scene.flow.dto;

import java.util.List;
import java.util.Map;

/**
 * 流程实例状态摘要 DTO — 替代 {@code buildProcessStatus()} 的 Map 返回。
 *
 * <p>覆盖流程实例概览视图，包含基本状态 + 活动列表。</p>
 *
 * @see ActivityStatusSummary
 */
public class ProcessStatusSummary {

    private String instanceId;
    private String definitionId;
    private String status;               // PENDING / RUNNING / PAUSED / COMPLETED / FAILED / CANCELLED / ARCHIVED
    private String currentActivityId;
    private String sceneGroupId;
    private String projectId;
    private String userId;
    private Long startTime;
    private Long endTime;
    private Long duration;
    private String dataSource;
    private Map<String, Object> extensions;
    private List<ActivityStatusSummary> activities;

    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }

    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCurrentActivityId() { return currentActivityId; }
    public void setCurrentActivityId(String currentActivityId) { this.currentActivityId = currentActivityId; }

    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }

    public String getProjectId() { return projectId; }
    public void setProjectId(String projectId) { this.projectId = projectId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public Long getStartTime() { return startTime; }
    public void setStartTime(Long startTime) { this.startTime = startTime; }

    public Long getEndTime() { return endTime; }
    public void setEndTime(Long endTime) { this.endTime = endTime; }

    public Long getDuration() { return duration; }
    public void setDuration(Long duration) { this.duration = duration; }

    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }

    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) { this.extensions = extensions; }

    public List<ActivityStatusSummary> getActivities() { return activities; }
    public void setActivities(List<ActivityStatusSummary> activities) { this.activities = activities; }
}