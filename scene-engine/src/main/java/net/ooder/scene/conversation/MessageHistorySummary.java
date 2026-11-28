package net.ooder.scene.conversation;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 消息历史摘要
 *
 * <p>保存场景组对话历史的统计和摘要信息，用于快照恢复后的对话连续性。</p>
 *
 * @author SE Team
 * @since 3.1.0
 */
public class MessageHistorySummary implements Serializable {

    private static final long serialVersionUID = 1L;

    private String sceneGroupId;
    private int totalMessageCount;
    private int userMessageCount;
    private int assistantMessageCount;
    private int toolCallCount;
    private long timeRangeStart;
    private long timeRangeEnd;
    private List<MessageSummaryEntry> recentMessages;
    private Map<String, Integer> topicDistribution;
    private String lastUserIntent;
    private String lastActionResult;

    public MessageHistorySummary() {
        this.recentMessages = Collections.emptyList();
        this.topicDistribution = Collections.emptyMap();
    }

    public MessageHistorySummary(String sceneGroupId, int totalMessageCount, int userMessageCount,
                                  int assistantMessageCount, int toolCallCount,
                                  long timeRangeStart, long timeRangeEnd,
                                  List<MessageSummaryEntry> recentMessages,
                                  Map<String, Integer> topicDistribution,
                                  String lastUserIntent, String lastActionResult) {
        this.sceneGroupId = sceneGroupId;
        this.totalMessageCount = totalMessageCount;
        this.userMessageCount = userMessageCount;
        this.assistantMessageCount = assistantMessageCount;
        this.toolCallCount = toolCallCount;
        this.timeRangeStart = timeRangeStart;
        this.timeRangeEnd = timeRangeEnd;
        this.recentMessages = recentMessages != null ? recentMessages : Collections.emptyList();
        this.topicDistribution = topicDistribution != null ? topicDistribution : Collections.emptyMap();
        this.lastUserIntent = lastUserIntent;
        this.lastActionResult = lastActionResult;
    }

    public static MessageHistorySummary empty(String sceneGroupId) {
        return new MessageHistorySummary(sceneGroupId, 0, 0, 0, 0, 0, 0,
            Collections.emptyList(), Collections.emptyMap(), null, null);
    }

    // ===== Getters and Setters =====

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public int getTotalMessageCount() {
        return totalMessageCount;
    }

    public void setTotalMessageCount(int totalMessageCount) {
        this.totalMessageCount = totalMessageCount;
    }

    public int getUserMessageCount() {
        return userMessageCount;
    }

    public void setUserMessageCount(int userMessageCount) {
        this.userMessageCount = userMessageCount;
    }

    public int getAssistantMessageCount() {
        return assistantMessageCount;
    }

    public void setAssistantMessageCount(int assistantMessageCount) {
        this.assistantMessageCount = assistantMessageCount;
    }

    public int getToolCallCount() {
        return toolCallCount;
    }

    public void setToolCallCount(int toolCallCount) {
        this.toolCallCount = toolCallCount;
    }

    public long getTimeRangeStart() {
        return timeRangeStart;
    }

    public void setTimeRangeStart(long timeRangeStart) {
        this.timeRangeStart = timeRangeStart;
    }

    public long getTimeRangeEnd() {
        return timeRangeEnd;
    }

    public void setTimeRangeEnd(long timeRangeEnd) {
        this.timeRangeEnd = timeRangeEnd;
    }

    public List<MessageSummaryEntry> getRecentMessages() {
        return recentMessages;
    }

    public void setRecentMessages(List<MessageSummaryEntry> recentMessages) {
        this.recentMessages = recentMessages;
    }

    public Map<String, Integer> getTopicDistribution() {
        return topicDistribution;
    }

    public void setTopicDistribution(Map<String, Integer> topicDistribution) {
        this.topicDistribution = topicDistribution;
    }

    public String getLastUserIntent() {
        return lastUserIntent;
    }

    public void setLastUserIntent(String lastUserIntent) {
        this.lastUserIntent = lastUserIntent;
    }

    public String getLastActionResult() {
        return lastActionResult;
    }

    public void setLastActionResult(String lastActionResult) {
        this.lastActionResult = lastActionResult;
    }

    /**
     * 消息摘要条目
     */
    public static class MessageSummaryEntry implements Serializable {

        private static final long serialVersionUID = 1L;

        private String role;
        private String content;
        private long timestamp;
        private String toolName;

        public MessageSummaryEntry() {}

        public MessageSummaryEntry(String role, String content, long timestamp, String toolName) {
            this.role = role;
            this.content = content;
            this.timestamp = timestamp;
            this.toolName = toolName;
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

        public String getToolName() {
            return toolName;
        }

        public void setToolName(String toolName) {
            this.toolName = toolName;
        }
    }
}
