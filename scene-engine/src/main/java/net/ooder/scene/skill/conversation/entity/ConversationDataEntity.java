package net.ooder.scene.skill.conversation.entity;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * 完整对话数据实体 — 对话在VFS中的唯一主数据源。
 *
 * <p>由 ConversationMetadataEntity（元数据） + ConversationMessageEntity[]（消息列表）组成。
 * 写入VFS文件：conversation.json（process-inst/{pid}/conversation.json）</p>
 *
 * <p>不同的实体类型写入不同的VFS文件名，避免写入时序不同相互覆盖：</p>
 * <ul>
 *   <li>ConversationDataEntity → conversation.json（主数据源，元数据+消息列表）</li>
 *   <li>ConversationMetadataEntity → 单独作为conversation.json的元数据部分</li>
 *   <li>ConversationMessageEntity → 作为conversation.json中messages[]数组元素</li>
 *   <li>VfsPathDef.CONVERSATION_CONTEXT → conversation-context.json（压缩上下文）</li>
 *   <li>VfsPathDef.CONVERSATION_RESULT → conversation-result.json（最终输出）</li>
 *   <li>VfsPathDef.CONVERSATION_HISTORY → conversation-history.json（历史兼容）</li>
 *   <li>VfsPathDef.PREDECESSOR_REF → predecessor-ref.json（前驱流程引用）</li>
 * </ul>
 *
 * @author Ooder Team
 * @since 2026-08-11
 */
public class ConversationDataEntity {

    // ===== 元数据字段 =====

    @JSONField(name = "conversationId")
    private String conversationId;

    @JSONField(name = "processInstId")
    private String processInstId;

    @JSONField(name = "title")
    private String title;

    @JSONField(name = "workMode")
    private String workMode;

    /** ★ T17(2026-09-16)：入口 profile（权威粘性键），随 conversation.json 持久化 */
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

    // ===== 消息列表 =====

    @JSONField(name = "messages")
    private List<ConversationMessageEntity> messages;

    public ConversationDataEntity() {
        this.messages = new ArrayList<>();
    }

    // ===== 工厂方法 =====

    /**
     * 从元数据实体构建对话数据实体（不含消息）
     */
    public static ConversationDataEntity fromMetadata(ConversationMetadataEntity meta) {
        ConversationDataEntity entity = new ConversationDataEntity();
        entity.conversationId = meta.getConversationId();
        entity.processInstId = meta.getProcessInstId();
        entity.title = meta.getTitle();
        entity.workMode = meta.getWorkMode();
        entity.entryProfile = meta.getEntryProfile();   // ★ T17
        entity.sceneId = meta.getSceneId();
        entity.pageId = meta.getPageId();
        entity.processDefId = meta.getProcessDefId();
        entity.taskStatus = meta.getTaskStatus();
        entity.taskSummary = meta.getTaskSummary();
        entity.messageCount = meta.getMessageCount();
        entity.lastMessageAt = meta.getLastMessageAt();
        entity.completedAt = meta.getCompletedAt();
        entity.createdAt = meta.getCreatedAt();
        entity.updatedAt = meta.getUpdatedAt();
        return entity;
    }

    /**
     * 提取元数据部分（不含消息）
     */
    public ConversationMetadataEntity extractMetadata() {
        ConversationMetadataEntity meta = new ConversationMetadataEntity();
        meta.setConversationId(this.conversationId);
        meta.setProcessInstId(this.processInstId);
        meta.setTitle(this.title);
        meta.setWorkMode(this.workMode);
        meta.setEntryProfile(this.entryProfile);   // ★ T17
        meta.setSceneId(this.sceneId);
        meta.setPageId(this.pageId);
        meta.setProcessDefId(this.processDefId);
        meta.setTaskStatus(this.taskStatus);
        meta.setTaskSummary(this.taskSummary);
        meta.setMessageCount(this.messageCount);
        meta.setLastMessageAt(this.lastMessageAt);
        meta.setCompletedAt(this.completedAt);
        meta.setCreatedAt(this.createdAt);
        meta.setUpdatedAt(this.updatedAt);
        return meta;
    }

    /**
     * 序列化为JSON字符串
     */
    public String toJson() {
        return JSON.toJSONString(this, JSONWriter.Feature.PrettyFormat);
    }

    /**
     * 从JSON字符串反序列化
     */
    public static ConversationDataEntity fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        return JSON.parseObject(json, ConversationDataEntity.class);
    }

    // ===== 便捷方法 =====

    /**
     * 追加一条消息
     */
    public void addMessage(ConversationMessageEntity message) {
        if (message != null) {
            this.messages.add(message);
            this.messageCount = this.messages.size();
            this.lastMessageAt = message.getTimestamp() > 0 ? message.getTimestamp() : System.currentTimeMillis();
            this.updatedAt = System.currentTimeMillis();
        }
    }

    /**
     * 设置消息列表，同时更新messageCount
     */
    public void setMessages(List<ConversationMessageEntity> messages) {
        this.messages = messages != null ? messages : new ArrayList<>();
        this.messageCount = this.messages.size();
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

    /** ★ T17(2026-09-16)：入口 profile（权威粘性键） */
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

    public List<ConversationMessageEntity> getMessages() { return messages; }
}