package net.ooder.scene.skill.conversation.entity;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * 对话消息实体 — 单个消息的VFS持久化结构。
 *
 * <p>使用fastjson2序列化，写入VFS conversation.json的messages[]数组。</p>
 *
 * <p>不同实体类型写入VFS的不同文件名，避免相互覆盖：</p>
 * <ul>
 *   <li>ConversationDataEntity → conversation.json（元数据 + 消息列表）</li>
 *   <li>ConversationMessageEntity → conversation.json 的 messages[] 数组元素</li>
 * </ul>
 *
 * @author Ooder Team
 * @since 2026-08-11
 */
public class ConversationMessageEntity {

    @JSONField(name = "messageId")
    private String messageId;

    @JSONField(name = "role")
    private String role;

    @JSONField(name = "content")
    private String content;

    @JSONField(name = "timestamp")
    private long timestamp;

    /** ★★★ 2026-08-16: 流程时间线数据(flow状态JSON) — 供历史对话跨刷新恢复完整时间线 */
    @JSONField(name = "flowData")
    private String flowData;

    public ConversationMessageEntity() {
    }

    public ConversationMessageEntity(String messageId, String role, String content, long timestamp) {
        this.messageId = messageId;
        this.role = role;
        this.content = content;
        this.timestamp = timestamp;
    }

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }

    public String getFlowData() {
        return flowData;
    }

    public void setFlowData(String flowData) {
        this.flowData = flowData;
    }
}