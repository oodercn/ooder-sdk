package net.ooder.scene.skill.conversation.entity;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * 对话元数据实体 — VFS conversation.json中元数据部分的持久化结构。
 *
 * <p>使用fastjson2序列化，独立于消息列表，避免与消息数据相互覆盖。</p>
 *
 * <p>写入VFS文件：conversation.json 的顶级字段（不含messages）</p>
 *
 * @author Ooder Team
 * @since 2026-08-11
 */
public class ConversationMetadataEntity {

    @JSONField(name = "conversationId")
    private String conversationId;

    @JSONField(name = "processInstId")
    private String processInstId;

    @JSONField(name = "title")
    private String title;

    @JSONField(name = "workMode")
    private String workMode;

    /**
     * ★ T17(2026-09-16) 入口 profile（**权威粘性键**）—— 与 workMode 同链持久化到 conversation.json，
     * 使重启后仍能保留"来自哪个入口页"（否则只能由 workMode 粗粒度推导，三个设计入口退化为一）。
     */
    @JSONField(name = "entryProfile")
    private String entryProfile;

    @JSONField(name = "sceneId")
    private String sceneId;

    @JSONField(name = "pageId")
    private String pageId;

    @JSONField(name = "processDefId")
    private String processDefId;

    @JSONField(name = "taskStatus")
    private String taskStatus;

    @JSONField(name = "taskSummary")
    private String taskSummary;

    @JSONField(name = "messageCount")
    private int messageCount;

    @JSONField(name = "lastMessageAt")
    private long lastMessageAt;

    @JSONField(name = "completedAt")
    private long completedAt;

    @JSONField(name = "createdAt")
    private long createdAt;

    @JSONField(name = "updatedAt")
    private long updatedAt;

    public ConversationMetadataEntity() {
    }

    // ===== Getters / Setters =====

    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }

    public String getProcessInstId() { return processInstId; }
    public void setProcessInstId(String processInstId) { this.processInstId = processInstId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getWorkMode() { return workMode; }
    public void setWorkMode(String workMode) { this.workMode = workMode; }

    /** ★ T17：入口 profile（权威粘性键） */
    public String getEntryProfile() { return entryProfile; }
    public void setEntryProfile(String entryProfile) { this.entryProfile = entryProfile; }

    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }

    public String getPageId() { return pageId; }
    public void setPageId(String pageId) { this.pageId = pageId; }

    public String getProcessDefId() { return processDefId; }
    public void setProcessDefId(String processDefId) { this.processDefId = processDefId; }

    public String getTaskStatus() { return taskStatus; }
    public void setTaskStatus(String taskStatus) { this.taskStatus = taskStatus; }

    public String getTaskSummary() { return taskSummary; }
    public void setTaskSummary(String taskSummary) { this.taskSummary = taskSummary; }

    public int getMessageCount() { return messageCount; }
    public void setMessageCount(int messageCount) { this.messageCount = messageCount; }

    public long getLastMessageAt() { return lastMessageAt; }
    public void setLastMessageAt(long lastMessageAt) { this.lastMessageAt = lastMessageAt; }

    public long getCompletedAt() { return completedAt; }
    public void setCompletedAt(long completedAt) { this.completedAt = completedAt; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
}