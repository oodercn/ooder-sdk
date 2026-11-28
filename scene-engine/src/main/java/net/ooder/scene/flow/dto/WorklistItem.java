package net.ooder.scene.flow.dto;

import java.util.List;

/**
 * 工作列表项 DTO — 替代 {@code List<Map<String, Object>>} 的强类型视图。
 *
 * <p>覆盖待办/已办/流程实例列表的统一返回结构，供 WorkflowBridge 接口及所有消费方使用。</p>
 *
 * <p>★ 归一重构(2026-09-09): 移除"本地 Conversation 融合字段"9 个（conversationId/title/taskStatus/
 * taskSummary/messageCount/lastMessageAt/completedAt/workMode/sceneId）—— 全链路零读者死封装
 * （studio 端装配 ConversationListItemDTO 时逐字段新建拷贝，从不读本 DTO 融合字段）。
 * 本 DTO 回归纯 BPM 工作项语义；会话元数据融合职责收敛到 studio ConversationListItemDTO。</p>
 *
 * @see net.ooder.scene.flow.remote.WorkflowBridge
 */
public class WorklistItem {

    // ===== BPM 活动实例字段 =====
    private String activityInstId;      // 活动实例ID（活动级查询时填充）
    private String activityDefId;       // 活动定义ID
    private Long limitTime;             // 限时时间戳

    // ===== BPM 流程实例字段 =====
    private String processInstId;
    private String processDefId;
    private String processDefVersionId;
    private String name;
    private String state;               // running/suspended/completed/notRunning/aborted
    private String initiator;
    private Long startTime;
    private Long endTime;
    private Integer urgency;

    // ===== 活动级字段（活动列表合并后） =====
    private String activityName;        // 最新活动的名称
    private String activityType;        // HUMAN/TASK/EVENT/SUBPROCESS/START/END
    private String activityDefImpl;
    private List<String> activityTypes;     // 合并后所有活动类型
    private List<String> activityStatuses;  // 合并后所有活动状态
    private List<String> activityInstIds;
    private List<String> activityNames;

    // ===== 数据源标记 =====
    private String dataSource;          // LOCAL / REMOTE / CLIENT_PROXY / CLIENT_PROXY_WITH_ASSIGNEE / CLIENT_PROXY_WITH_TYPE

    // ===== 活动实例字段 =====
    public String getActivityInstId() { return activityInstId; }
    public void setActivityInstId(String activityInstId) { this.activityInstId = activityInstId; }

    public String getActivityDefId() { return activityDefId; }
    public void setActivityDefId(String activityDefId) { this.activityDefId = activityDefId; }

    public Long getLimitTime() { return limitTime; }
    public void setLimitTime(Long limitTime) { this.limitTime = limitTime; }

    // ===== 流程实例字段 =====
    public String getProcessInstId() { return processInstId; }
    public void setProcessInstId(String processInstId) { this.processInstId = processInstId; }


    public String getProcessDefId() { return processDefId; }
    public void setProcessDefId(String processDefId) { this.processDefId = processDefId; }

    public String getProcessDefVersionId() { return processDefVersionId; }
    public void setProcessDefVersionId(String processDefVersionId) { this.processDefVersionId = processDefVersionId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getInitiator() { return initiator; }
    public void setInitiator(String initiator) { this.initiator = initiator; }

    public Long getStartTime() { return startTime; }
    public void setStartTime(Long startTime) { this.startTime = startTime; }

    public Long getEndTime() { return endTime; }
    public void setEndTime(Long endTime) { this.endTime = endTime; }

    public Integer getUrgency() { return urgency; }
    public void setUrgency(Integer urgency) { this.urgency = urgency; }

    // ===== 活动级字段 =====
    public String getActivityName() { return activityName; }
    public void setActivityName(String activityName) { this.activityName = activityName; }

    public String getActivityType() { return activityType; }
    public void setActivityType(String activityType) { this.activityType = activityType; }

    public String getActivityDefImpl() { return activityDefImpl; }
    public void setActivityDefImpl(String activityDefImpl) { this.activityDefImpl = activityDefImpl; }

    public List<String> getActivityTypes() { return activityTypes; }
    public void setActivityTypes(List<String> activityTypes) { this.activityTypes = activityTypes; }

    public List<String> getActivityStatuses() { return activityStatuses; }
    public void setActivityStatuses(List<String> activityStatuses) { this.activityStatuses = activityStatuses; }

    public List<String> getActivityInstIds() { return activityInstIds; }
    public void setActivityInstIds(List<String> activityInstIds) { this.activityInstIds = activityInstIds; }

    public List<String> getActivityNames() { return activityNames; }
    public void setActivityNames(List<String> activityNames) { this.activityNames = activityNames; }

    // ===== 数据源 =====
    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }
}