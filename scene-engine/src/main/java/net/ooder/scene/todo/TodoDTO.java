package net.ooder.scene.todo;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 待办DTO
 * 
 * <p>待办数据传输对象，包含待办的完整信息。</p>
 * 
 * @author SE Team
 * @version 2.3.1
 * @since 2.3.1
 */
public class TodoDTO {
    
    private String id;
    private TodoType type;
    private String title;
    private String description;
    private TodoStatus status;
    private String priority;
    
    private String sceneGroupId;
    private String sceneGroupName;
    private String fromUserId;
    private String fromUserName;
    private String toUserId;
    private String toUserName;

    // ========== Work Track 兼容字段 (from TodoItem) ==========

    private String assigneeId;
    private String assigneeType;
    private String assigneeRole;
    private List<String> dependsOn = new ArrayList<>();
    private String result;
    private String createdBy;

    private String role;
    private String installId;
    private String capabilityId;
    private String actionType;
    
    private Long deadline;
    private Long createTime;
    private Long completedTime;
    private String completedBy;
    
    private String errorMessage;
    
    private Map<String, Object> extra = new HashMap<>();

    // ---- BPM关联扩展 ----
    private String processInstId;          // BPM流程实例ID
    private String activityInstId;         // BPM活动实例ID
    private String activityDefId;          // BPM活动定义ID
    private String processDefId;           // BPM流程定义ID
    private String planId;                 // 编排计划ID
    private String executionId;            // 编排执行ID
    private TaskSource taskSource;         // 来源: MANUAL/BPM_WORKFLOW/TASK/SCENE_SYSTEM
    private TodoSubStatus subStatus;       // 子状态: 扩展BPM/Agent语义
    
    // ---- 统一分配扩展 ----
    private List<String> candidateUsers;   // 候选用户列表
    private List<String> candidateGroups;  // 候选组列表
    private String claimMode;              // 认领模式: AUTO/MANUAL/CLAIM
    private String delegatedFrom;          // 原始分配人(委派时)
    
    // ---- 统一状态扩展 ----
    private boolean canTakeBack;           // 是否可取回
    private Double progress;               // 进度百分比 (0.0-1.0)
    private Integer retryCount;            // 重试次数
    private Map<String, Object> metrics;   // 运行指标
    private Long startedTime;              // 实际开始时间
    private Long suspendedTime;            // 暂停时间
    private Long alertedTime;              // 预警时间

    // ---- 统一协同扩展（多机多人多LLM协同方案） ----
    private List<String> coAssignees;           // 协办人列表（区别于主办理人 assigneeId）
    private String delegateStrategy;            // 协同策略: SINGLE|SIGN_OFF|OR_SIGN|SEQUENTIAL|CANDIDATE_POOL
    private Map<String, Object> metadata;       // 元数据（会签组ID、或签组ID、跨类型协同上下文等）
    private String collaborationGroupId;        // 协同组ID（会签/或签任务组的唯一标识）
    private Integer collaborationTotal;         // 协同组总人数（会签场景）
    private Integer collaborationCompleted;     // 协同组已完成人数
    private String assigneeEndpoint;            // 办理人远程端点（AGENT/REMOTE_MACHINE类型）
    private String assigneeProtocol;            // 办理人通讯协议: LOCAL|HTTP_REST|A2A|MCP_STDIO|MCP_SSE|LLM_API

    public TodoDTO() {}
    
    public String getId() {
        return id;
    }
    
    public void setId(String id) {
        this.id = id;
    }
    
    public TodoType getType() {
        return type;
    }
    
    public void setType(TodoType type) {
        this.type = type;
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
    
    
    
    public String getPriority() {
        return priority;
    }
    
    public void setPriority(String priority) {
        this.priority = priority;
    }
    
    public String getSceneGroupId() {
        return sceneGroupId;
    }
    
    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }
    
    public String getSceneGroupName() {
        return sceneGroupName;
    }
    
    public void setSceneGroupName(String sceneGroupName) {
        this.sceneGroupName = sceneGroupName;
    }
    
    public String getFromUserId() {
        return fromUserId;
    }
    
    public void setFromUserId(String fromUserId) {
        this.fromUserId = fromUserId;
    }
    
    public String getFromUserName() {
        return fromUserName;
    }
    
    public void setFromUserName(String fromUserName) {
        this.fromUserName = fromUserName;
    }
    
    public String getToUserId() {
        return toUserId;
    }
    
    public void setToUserId(String toUserId) {
        this.toUserId = toUserId;
    }
    
    public String getToUserName() {
        return toUserName;
    }
    
    public void setToUserName(String toUserName) {
        this.toUserName = toUserName;
    }

    public String getAssigneeId() {
        return assigneeId;
    }

    public void setAssigneeId(String assigneeId) {
        this.assigneeId = assigneeId;
    }

    public String getAssigneeType() {
        return assigneeType;
    }

    public void setAssigneeType(String assigneeType) {
        this.assigneeType = assigneeType;
    }

    public String getAssigneeRole() {
        return assigneeRole;
    }

    public void setAssigneeRole(String assigneeRole) {
        this.assigneeRole = assigneeRole;
    }

    public List<String> getDependsOn() {
        return dependsOn;
    }

    public void setDependsOn(List<String> dependsOn) {
        this.dependsOn = dependsOn != null ? dependsOn : new ArrayList<>();
    }

    public String getResult() {
        return result;
    }

    public void setResult(String result) {
        this.result = result;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getRole() {
        return role;
    }
    
    public void setRole(String role) {
        this.role = role;
    }
    
    public String getInstallId() {
        return installId;
    }
    
    public void setInstallId(String installId) {
        this.installId = installId;
    }
    
    public String getCapabilityId() {
        return capabilityId;
    }
    
    public void setCapabilityId(String capabilityId) {
        this.capabilityId = capabilityId;
    }
    
    public String getActionType() {
        return actionType;
    }
    
    public void setActionType(String actionType) {
        this.actionType = actionType;
    }
    
    public Long getDeadline() {
        return deadline;
    }
    
    public void setDeadline(Long deadline) {
        this.deadline = deadline;
    }
    
    public Long getCreateTime() {
        return createTime;
    }
    
    public void setCreateTime(Long createTime) {
        this.createTime = createTime;
    }
    
    public Long getCompletedTime() {
        return completedTime;
    }
    
    public void setCompletedTime(Long completedTime) {
        this.completedTime = completedTime;
    }
    
    public String getCompletedBy() {
        return completedBy;
    }
    
    public void setCompletedBy(String completedBy) {
        this.completedBy = completedBy;
    }
    
    public String getErrorMessage() {
        return errorMessage;
    }
    
    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
    
    public Map<String, Object> getExtra() {
        return extra;
    }
    
    public void setExtra(Map<String, Object> extra) {
        this.extra = extra != null ? extra : new HashMap<>();
    }
    
    public void addExtra(String key, Object value) {
        this.extra.put(key, value);
    }
    
    // ---- BPM关联扩展 Getter/Setter ----
    
    public String getProcessInstId() {
        return processInstId;
    }
    
    public void setProcessInstId(String processInstId) {
        this.processInstId = processInstId;
    }
    
    public String getActivityInstId() {
        return activityInstId;
    }
    
    public void setActivityInstId(String activityInstId) {
        this.activityInstId = activityInstId;
    }
    
    public String getActivityDefId() {
        return activityDefId;
    }
    
    public void setActivityDefId(String activityDefId) {
        this.activityDefId = activityDefId;
    }
    
    public String getProcessDefId() {
        return processDefId;
    }
    
    public void setProcessDefId(String processDefId) {
        this.processDefId = processDefId;
    }
    
    public String getPlanId() {
        return planId;
    }
    
    public void setPlanId(String planId) {
        this.planId = planId;
    }
    
    public String getExecutionId() {
        return executionId;
    }
    
    public void setExecutionId(String executionId) {
        this.executionId = executionId;
    }
    
    public TaskSource getTaskSource() {
        return taskSource;
    }
    
    public void setTaskSource(TaskSource taskSource) {
        this.taskSource = taskSource;
    }
    
    public TodoSubStatus getSubStatus() {
        return subStatus;
    }
    
    public void setSubStatus(TodoSubStatus subStatus) {
        this.subStatus = subStatus;
    }
    
    // ---- 统一分配扩展 Getter/Setter ----
    
    public List<String> getCandidateUsers() {
        return candidateUsers;
    }
    
    public void setCandidateUsers(List<String> candidateUsers) {
        this.candidateUsers = candidateUsers;
    }
    
    public List<String> getCandidateGroups() {
        return candidateGroups;
    }
    
    public void setCandidateGroups(List<String> candidateGroups) {
        this.candidateGroups = candidateGroups;
    }
    
    public String getClaimMode() {
        return claimMode;
    }
    
    public void setClaimMode(String claimMode) {
        this.claimMode = claimMode;
    }
    
    public String getDelegatedFrom() {
        return delegatedFrom;
    }
    
    public void setDelegatedFrom(String delegatedFrom) {
        this.delegatedFrom = delegatedFrom;
    }
    
    // ---- 统一状态扩展 Getter/Setter ----
    
    public boolean isCanTakeBack() {
        return canTakeBack;
    }
    
    public void setCanTakeBack(boolean canTakeBack) {
        this.canTakeBack = canTakeBack;
    }
    
    public Double getProgress() {
        return progress;
    }
    
    public void setProgress(Double progress) {
        this.progress = progress;
    }
    
    public Integer getRetryCount() {
        return retryCount;
    }
    
    public void setRetryCount(Integer retryCount) {
        this.retryCount = retryCount;
    }
    
    public Map<String, Object> getMetrics() {
        return metrics;
    }
    
    public void setMetrics(Map<String, Object> metrics) {
        this.metrics = metrics;
    }
    
    public Long getStartedTime() {
        return startedTime;
    }
    
    public void setStartedTime(Long startedTime) {
        this.startedTime = startedTime;
    }
    
    public Long getSuspendedTime() {
        return suspendedTime;
    }
    
    public void setSuspendedTime(Long suspendedTime) {
        this.suspendedTime = suspendedTime;
    }
    
    public Long getAlertedTime() {
        return alertedTime;
    }

    public void setAlertedTime(Long alertedTime) {
        this.alertedTime = alertedTime;
    }

    // ---- 统一协同扩展 Getter/Setter ----

    public List<String> getCoAssignees() {
        return coAssignees;
    }

    public void setCoAssignees(List<String> coAssignees) {
        this.coAssignees = coAssignees;
    }

    public String getDelegateStrategy() {
        return delegateStrategy;
    }

    public void setDelegateStrategy(String delegateStrategy) {
        this.delegateStrategy = delegateStrategy;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    public String getCollaborationGroupId() {
        return collaborationGroupId;
    }

    public void setCollaborationGroupId(String collaborationGroupId) {
        this.collaborationGroupId = collaborationGroupId;
    }

    public Integer getCollaborationTotal() {
        return collaborationTotal;
    }

    public void setCollaborationTotal(Integer collaborationTotal) {
        this.collaborationTotal = collaborationTotal;
    }

    public Integer getCollaborationCompleted() {
        return collaborationCompleted;
    }

    public void setCollaborationCompleted(Integer collaborationCompleted) {
        this.collaborationCompleted = collaborationCompleted;
    }

    public String getAssigneeEndpoint() {
        return assigneeEndpoint;
    }

    public void setAssigneeEndpoint(String assigneeEndpoint) {
        this.assigneeEndpoint = assigneeEndpoint;
    }

    public String getAssigneeProtocol() {
        return assigneeProtocol;
    }

    public void setAssigneeProtocol(String assigneeProtocol) {
        this.assigneeProtocol = assigneeProtocol;
    }

    public boolean isExpired() {
        if (deadline == null) {
            return false;
        }
        return System.currentTimeMillis() > deadline;
    }
    
    public static Builder builder() {
        return new Builder();
    }
    
    public static class Builder {
        private final TodoDTO dto = new TodoDTO();
        
        public Builder id(String id) {
            dto.setId(id);
            return this;
        }
        
        public Builder type(TodoType type) {
            dto.setType(type);
            return this;
        }
        
        public Builder title(String title) {
            dto.setTitle(title);
            return this;
        }
        
        public Builder description(String description) {
            dto.setDescription(description);
            return this;
        }
        
        public Builder status(TodoStatus status) {
            dto.setStatus(status);
            return this;
        }
        
        public Builder priority(String priority) {
            dto.setPriority(priority);
            return this;
        }
        
        public Builder sceneGroupId(String sceneGroupId) {
            dto.setSceneGroupId(sceneGroupId);
            return this;
        }
        
        public Builder sceneGroupName(String sceneGroupName) {
            dto.setSceneGroupName(sceneGroupName);
            return this;
        }
        
        public Builder fromUserId(String fromUserId) {
            dto.setFromUserId(fromUserId);
            return this;
        }
        
        public Builder fromUserName(String fromUserName) {
            dto.setFromUserName(fromUserName);
            return this;
        }
        
        public Builder toUserId(String toUserId) {
            dto.setToUserId(toUserId);
            return this;
        }
        
        public Builder toUserName(String toUserName) {
            dto.setToUserName(toUserName);
            return this;
        }

        public Builder assigneeId(String assigneeId) {
            dto.setAssigneeId(assigneeId);
            return this;
        }

        public Builder assigneeType(String assigneeType) {
            dto.setAssigneeType(assigneeType);
            return this;
        }

        public Builder assigneeRole(String assigneeRole) {
            dto.setAssigneeRole(assigneeRole);
            return this;
        }

        public Builder dependsOn(List<String> dependsOn) {
            dto.setDependsOn(dependsOn);
            return this;
        }

        public Builder result(String result) {
            dto.setResult(result);
            return this;
        }

        public Builder createdBy(String createdBy) {
            dto.setCreatedBy(createdBy);
            return this;
        }

        public Builder role(String role) {
            dto.setRole(role);
            return this;
        }
        
        public Builder installId(String installId) {
            dto.setInstallId(installId);
            return this;
        }
        
        public Builder capabilityId(String capabilityId) {
            dto.setCapabilityId(capabilityId);
            return this;
        }
        
        public Builder actionType(String actionType) {
            dto.setActionType(actionType);
            return this;
        }
        
        public Builder deadline(Long deadline) {
            dto.setDeadline(deadline);
            return this;
        }
        
        public Builder createTime(Long createTime) {
            dto.setCreateTime(createTime);
            return this;
        }

        public Builder coAssignees(List<String> coAssignees) {
            dto.setCoAssignees(coAssignees);
            return this;
        }

        public Builder delegateStrategy(String delegateStrategy) {
            dto.setDelegateStrategy(delegateStrategy);
            return this;
        }

        public Builder metadata(Map<String, Object> metadata) {
            dto.setMetadata(metadata);
            return this;
        }

        public Builder collaborationGroupId(String collaborationGroupId) {
            dto.setCollaborationGroupId(collaborationGroupId);
            return this;
        }

        public Builder collaborationTotal(Integer collaborationTotal) {
            dto.setCollaborationTotal(collaborationTotal);
            return this;
        }

        public Builder collaborationCompleted(Integer collaborationCompleted) {
            dto.setCollaborationCompleted(collaborationCompleted);
            return this;
        }

        public Builder assigneeEndpoint(String assigneeEndpoint) {
            dto.setAssigneeEndpoint(assigneeEndpoint);
            return this;
        }

        public Builder assigneeProtocol(String assigneeProtocol) {
            dto.setAssigneeProtocol(assigneeProtocol);
            return this;
        }

        public Builder extra(String key, Object value) {
            dto.addExtra(key, value);
            return this;
        }
        
        public TodoDTO build() {
            if (dto.getId() == null) {
                dto.setId(generateId());
            }
            if (dto.getCreateTime() == null) {
                dto.setCreateTime(System.currentTimeMillis());
            }
            if (dto.getStatus() == null) {
                dto.setStatus(TodoStatus.CREATED);
            }
            return dto;
        }
        
        private String generateId() {
            return "todo-" + System.currentTimeMillis() + "-" + 
                   Integer.toHexString((int)(Math.random() * 0xFFFF));
        }
    }
    
    @Override
    public String toString() {
        return "TodoDTO{" +
                "id='" + id + '\'' +
                ", type=" + type +
                ", title='" + title + '\'' +
                ", status=" + status +
                ", toUserId='" + toUserId + '\'' +
                ", sceneGroupId='" + sceneGroupId + '\'' +
                '}';
    }
}
