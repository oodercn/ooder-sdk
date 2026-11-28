package net.ooder.scene.flow.execution;

import net.ooder.scene.group.SceneGroupEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 场景组输出契约 — SG完成交付后统一对外输出的标准契约。
 *
 * <p>SG是独立封闭的自驱动单元，流程不可调度SG内部节点，
 * 只能通过此契约获取SG完整的生命周期产出。</p>
 *
 * <h3>契约内容：</h3>
 * <ul>
 *   <li>taskStatus: 任务完成状态</li>
 *   <li>taskSummary: 任务摘要</li>
 *   <li>contextUpdates: SG上下文变更</li>
 *   <li>artifacts: 产出物列表</li>
 *   <li>phaseDeliverables: 阶段目标交付物</li>
 *   <li>auditLog: 运行历程</li>
 * </ul>
 *
 * @author Ooder Team
 * @version 4.0
 */
public class SceneGroupOutput {

    public enum TaskStatus {
        COMPLETED("completed", "正常完成"),
        FAILED("failed", "执行失败"),
        PARTIAL("partial", "部分完成"),
        CANCELLED("cancelled", "已取消");

        private final String code;
        private final String label;
        TaskStatus(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    /** 场景组ID */
    private String sceneGroupId;

    /** 关联的流程实例ID */
    private String processInstId;

    /** 关联的活动ID */
    private String activityId;

    /** 任务状态 */
    private TaskStatus taskStatus = TaskStatus.COMPLETED;

    /** 任务摘要 */
    private String taskSummary;

    /** SG上下文变更 — 流程可读取并合并到processInst.context */
    private Map<String, Object> contextUpdates = new HashMap<>();

    /** 产出物列表 */
    private List<ArtifactInfo> artifacts = new ArrayList<>();

    /** 阶段目标交付物 */
    private Map<String, Object> phaseDeliverables = new HashMap<>();

    /** 运行历程（精简版） */
    private List<SceneGroupEvent> auditLog = new ArrayList<>();

    /** 执行耗时(ms) */
    private long durationMs;

    // ===== Getters & Setters =====

    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }

    public String getProcessInstId() { return processInstId; }
    public void setProcessInstId(String processInstId) { this.processInstId = processInstId; }

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }

    public TaskStatus getTaskStatus() { return taskStatus; }
    public void setTaskStatus(TaskStatus taskStatus) { this.taskStatus = taskStatus; }

    public String getTaskSummary() { return taskSummary; }
    public void setTaskSummary(String taskSummary) { this.taskSummary = taskSummary; }

    public Map<String, Object> getContextUpdates() { return contextUpdates; }
    public void setContextUpdates(Map<String, Object> contextUpdates) { this.contextUpdates = contextUpdates != null ? contextUpdates : new HashMap<>(); }

    public List<ArtifactInfo> getArtifacts() { return artifacts; }
    public void setArtifacts(List<ArtifactInfo> artifacts) { this.artifacts = artifacts != null ? artifacts : new ArrayList<>(); }

    public Map<String, Object> getPhaseDeliverables() { return phaseDeliverables; }
    public void setPhaseDeliverables(Map<String, Object> phaseDeliverables) { this.phaseDeliverables = phaseDeliverables != null ? phaseDeliverables : new HashMap<>(); }

    public List<SceneGroupEvent> getAuditLog() { return auditLog; }
    public void setAuditLog(List<SceneGroupEvent> auditLog) { this.auditLog = auditLog != null ? auditLog : new ArrayList<>(); }

    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }

    /** 是否成功完成 */
    public boolean isCompleted() {
        return taskStatus == TaskStatus.COMPLETED || taskStatus == TaskStatus.PARTIAL;
    }

    // ===== 产出物信息 =====

    /**
     * 产出物信息
     */
    public static class ArtifactInfo {
        private String artifactId;
        private String artifactType;  // file, config, code, model
        private String name;
        private String description;
        private String vfsPath;       // VFS路径
        private Map<String, Object> metadata = new HashMap<>();

        public String getArtifactId() { return artifactId; }
        public void setArtifactId(String artifactId) { this.artifactId = artifactId; }
        public String getArtifactType() { return artifactType; }
        public void setArtifactType(String artifactType) { this.artifactType = artifactType; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getVfsPath() { return vfsPath; }
        public void setVfsPath(String vfsPath) { this.vfsPath = vfsPath; }
        public Map<String, Object> getMetadata() { return metadata; }
        public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata != null ? metadata : new HashMap<>(); }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final SceneGroupOutput instance = new SceneGroupOutput();

        public Builder sceneGroupId(String sceneGroupId) { instance.sceneGroupId = sceneGroupId; return this; }
        public Builder processInstId(String processInstId) { instance.processInstId = processInstId; return this; }
        public Builder activityId(String activityId) { instance.activityId = activityId; return this; }
        public Builder taskStatus(TaskStatus taskStatus) { instance.taskStatus = taskStatus; return this; }
        public Builder taskSummary(String taskSummary) { instance.taskSummary = taskSummary; return this; }
        public Builder contextUpdates(Map<String, Object> contextUpdates) { instance.contextUpdates = contextUpdates != null ? contextUpdates : new HashMap<>(); return this; }
        public Builder phaseDeliverables(Map<String, Object> phaseDeliverables) { instance.phaseDeliverables = phaseDeliverables != null ? phaseDeliverables : new HashMap<>(); return this; }
        public Builder durationMs(long durationMs) { instance.durationMs = durationMs; return this; }
        public SceneGroupOutput build() { return instance; }
    }

    @Override
    public String toString() {
        return "SceneGroupOutput{" +
                "sceneGroupId='" + sceneGroupId + '\'' +
                ", taskStatus=" + taskStatus +
                ", taskSummary='" + taskSummary + '\'' +
                ", artifacts=" + artifacts.size() +
                ", durationMs=" + durationMs +
                '}';
    }
}
