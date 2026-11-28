package net.ooder.scene.todo;

import net.ooder.scene.participant.Participant;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 待办任务领域模型
 *
 * <p>表示场景组中的一个待办任务，包含任务的基本信息、分配信息、优先级和依赖关系。</p>
 *
 * <h3>核心职责：</h3>
 * <ul>
 *   <li>维护待办任务的基本属性</li>
 *   <li>跟踪任务状态和分配信息</li>
 *   <li>管理任务依赖关系</li>
 *   <li>记录任务完成信息</li>
 * </ul>
 *
 * @author SE Team
 * @since 2.5.0
 */
public class TodoItem {

    // ========== 基础信息 ==========

    /** 待办ID */
    private String todoId;

    /** 所属场景组ID */
    private String sceneGroupId;

    /** 标题 */
    private String title;

    /** 描述 */
    private String description;

    /** 状态 */
    private TodoStatus status = TodoStatus.CREATED;

    // ========== 分配信息 ==========

    /** 被分配者ID（对应 Participant.participantId） */
    private String assigneeId;

    /** 被分配者类型 */
    private Participant.Type assigneeType;

    /** 被分配者角色 */
    private Participant.Role assigneeRole;

    // ========== 优先级与时间 ==========

    /** 优先级（默认5，1最高10最低） */
    private int priority = 5;

    /** 截止时间（毫秒时间戳，0表示无截止时间） */
    private long dueDate = 0;

    // ========== 依赖关系 ==========

    /** 依赖的待办ID列表 */
    private List<String> dependsOn = new ArrayList<>();

    // ========== 完成信息 ==========

    /** 结果描述 */
    private String result;

    /** 完成时间 */
    private long completedAt = 0;

    /** 完成者 */
    private String completedBy;

    // ========== 审计信息 ==========

    /** 创建者 */
    private String createdBy;

    /** 创建时间 */
    private long createdAt = System.currentTimeMillis();

    // ========== 扩展信息 ==========

    /** 元数据 */
    private Map<String, Object> metadata = new ConcurrentHashMap<>();

    // ========== 便捷方法 ==========

    /**
     * 是否已完成
     */
    public boolean isCompleted() {
        return status == TodoStatus.COMPLETED;
    }

    /**
     * 是否已过期
     */
    public boolean isOverdue() {
        return dueDate > 0 && System.currentTimeMillis() > dueDate
                && status != TodoStatus.COMPLETED
                && status != TodoStatus.CANCELLED
                && status != TodoStatus.EXPIRED;
    }

    /**
     * 是否可以分配给指定参与者
     */
    public boolean canAssignTo(String participantId) {
        if (participantId == null) {
            return false;
        }
        return status == TodoStatus.CREATED || status == TodoStatus.ASSIGNED;
    }

    // ========== Getter / Setter ==========

    public String getTodoId() {
        return todoId;
    }

    public void setTodoId(String todoId) {
        this.todoId = todoId;
    }

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public TodoStatus getStatus() {
        return status;
    }

    public void setStatus(TodoStatus status) {
        this.status = status;
    }

    public String getAssigneeId() {
        return assigneeId;
    }

    public void setAssigneeId(String assigneeId) {
        this.assigneeId = assigneeId;
    }

    public Participant.Type getAssigneeType() {
        return assigneeType;
    }

    public void setAssigneeType(Participant.Type assigneeType) {
        this.assigneeType = assigneeType;
    }

    public Participant.Role getAssigneeRole() {
        return assigneeRole;
    }

    public void setAssigneeRole(Participant.Role assigneeRole) {
        this.assigneeRole = assigneeRole;
    }

    public int getPriority() {
        return priority;
    }

    public void setPriority(int priority) {
        this.priority = priority;
    }

    public long getDueDate() {
        return dueDate;
    }

    public void setDueDate(long dueDate) {
        this.dueDate = dueDate;
    }

    public List<String> getDependsOn() {
        return dependsOn;
    }

    public void setDependsOn(List<String> dependsOn) {
        this.dependsOn = dependsOn;
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public long getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(long completedAt) {
        this.completedAt = completedAt;
    }

    public String getCompletedBy() {
        return completedBy;
    }

    public void setCompletedBy(String completedBy) {
        this.completedBy = completedBy;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    @Override
    public String toString() {
        return "TodoItem{" +
                "todoId='" + todoId + '\'' +
                ", sceneGroupId='" + sceneGroupId + '\'' +
                ", title='" + title + '\'' +
                ", status=" + status +
                ", assigneeId='" + assigneeId + '\'' +
                ", priority=" + priority +
                '}';
    }
}
