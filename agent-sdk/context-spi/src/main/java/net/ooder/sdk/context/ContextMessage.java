package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文消息（D2 契约下沉：自 scene-engine {@code net.ooder.scene.core.context.ContextMessage}
 * 迁入，内容零改动，仅包名变更）。
 */
public class ContextMessage {

    private String messageId;
    private String role;
    private String content;
    /**
     * 思维链 / 推理内容（T2-3 新增：承接 pro {@code ChatContext.ChatMessage#reasoningContent}，
     * 使本类型成为 pro 消息载体的严格超集，从而支持类型统一时零字段丢失）。
     */
    private String reasoningContent;
    private String summaryContent;
    private Map<String, Object> metadata = new HashMap<>();
    private List<ToolCall> toolCalls = new ArrayList<>();
    private String toolCallId;
    private long timestamp;
    private int importance = 5;
    private boolean compressed;

    public ContextMessage() {
        this.timestamp = System.currentTimeMillis();
    }

    public ContextMessage(String role, String content) {
        this.role = role;
        this.content = content;
        this.timestamp = System.currentTimeMillis();
    }

    public String getEffectiveContent() {
        return compressed && summaryContent != null && !summaryContent.isEmpty()
                ? summaryContent : content;
    }

    public int estimateTokens() {
        String effective = getEffectiveContent();
        return effective != null ? (int) (effective.length() / 4.0) : 0;
    }

    public static ContextMessage user(String content) {
        return new ContextMessage("user", content);
    }

    public static ContextMessage assistant(String content) {
        return new ContextMessage("assistant", content);
    }

    public static ContextMessage system(String content) {
        return new ContextMessage("system", content);
    }

    public static ContextMessage tool(String toolCallId, String content) {
        ContextMessage msg = new ContextMessage("tool", content);
        msg.setToolCallId(toolCallId);
        return msg;
    }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    /** T2-3：思维链 / 推理内容 */
    public String getReasoningContent() { return reasoningContent; }
    public void setReasoningContent(String reasoningContent) { this.reasoningContent = reasoningContent; }
    public String getSummaryContent() { return summaryContent; }
    public void setSummaryContent(String summaryContent) { this.summaryContent = summaryContent; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata != null ? metadata : new HashMap<>(); }
    public List<ToolCall> getToolCalls() { return toolCalls; }
    public void setToolCalls(List<ToolCall> toolCalls) { this.toolCalls = toolCalls != null ? toolCalls : new ArrayList<>(); }
    public String getToolCallId() { return toolCallId; }
    public void setToolCallId(String toolCallId) { this.toolCallId = toolCallId; }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
    public int getImportance() { return importance; }
    public void setImportance(int importance) { this.importance = importance; }
    public boolean isCompressed() { return compressed; }
    public void setCompressed(boolean compressed) { this.compressed = compressed; }

    public static class ToolCall {
        private String id;
        private String name;
        private String arguments;

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getArguments() { return arguments; }
        public void setArguments(String arguments) { this.arguments = arguments; }
    }
}
