package net.ooder.scene.conversation;

import net.ooder.sdk.memory.ConversationMemory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 消息历史摘要生成器
 *
 * <p>从对话内存中提取消息摘要信息，用于快照保存和恢复时的对话连续性。</p>
 *
 * @author SE Team
 * @since 3.1.0
 */
@Component
public class MessageHistorySummarizer {

    private static final Logger log = LoggerFactory.getLogger(MessageHistorySummarizer.class);

    private static final int MAX_RECENT_MESSAGES = 10;
    private static final int MAX_CONTENT_LENGTH = 200;
    private static final int MAX_TOPIC_ENTRIES = 10;

    @Autowired(required = false)
    private ConversationMemory conversationMemory;

    /**
     * 生成指定场景组的消息历史摘要
     */
    public MessageHistorySummary summarize(String sceneGroupId) {
        if (conversationMemory == null) {
            log.debug("[MessageHistorySummarizer] ConversationMemory不可用，返回空摘要: {}", sceneGroupId);
            return MessageHistorySummary.empty(sceneGroupId);
        }

        List<ConversationMemory.Message> messages = conversationMemory.getMessages(sceneGroupId);
        if (messages == null || messages.isEmpty()) {
            return MessageHistorySummary.empty(sceneGroupId);
        }

        int totalMessageCount = messages.size();
        int userMessageCount = 0;
        int assistantMessageCount = 0;
        int toolCallCount = 0;
        long timeRangeStart = Long.MAX_VALUE;
        long timeRangeEnd = Long.MIN_VALUE;
        String lastUserIntent = null;
        String lastActionResult = null;

        for (ConversationMemory.Message msg : messages) {
            String role = msg.getRole();
            if ("user".equals(role)) {
                userMessageCount++;
            } else if ("assistant".equals(role)) {
                assistantMessageCount++;
            } else if ("tool".equals(role)) {
                toolCallCount++;
            }

            long ts = msg.getTimestamp();
            if (ts > 0) {
                timeRangeStart = Math.min(timeRangeStart, ts);
                timeRangeEnd = Math.max(timeRangeEnd, ts);
            }
        }

        // 如果没有有效时间戳，重置为0
        if (timeRangeStart == Long.MAX_VALUE) {
            timeRangeStart = 0;
        }
        if (timeRangeEnd == Long.MIN_VALUE) {
            timeRangeEnd = 0;
        }

        // 提取最近N条消息摘要
        List<MessageHistorySummary.MessageSummaryEntry> recentEntries = extractRecentMessages(messages);

        // 从最后几条消息中提取最后用户意图和动作结果
        lastUserIntent = extractLastUserIntent(messages);
        lastActionResult = extractLastActionResult(messages);

        // 话题分布
        Map<String, Integer> topicDistribution = extractTopicDistribution(messages);

        MessageHistorySummary summary = new MessageHistorySummary();
        summary.setSceneGroupId(sceneGroupId);
        summary.setTotalMessageCount(totalMessageCount);
        summary.setUserMessageCount(userMessageCount);
        summary.setAssistantMessageCount(assistantMessageCount);
        summary.setToolCallCount(toolCallCount);
        summary.setTimeRangeStart(timeRangeStart);
        summary.setTimeRangeEnd(timeRangeEnd);
        summary.setRecentMessages(recentEntries);
        summary.setTopicDistribution(topicDistribution);
        summary.setLastUserIntent(lastUserIntent);
        summary.setLastActionResult(lastActionResult);

        log.debug("[MessageHistorySummarizer] 摘要生成: sceneGroupId={}, total={}, user={}, assistant={}, tool={}",
            sceneGroupId, totalMessageCount, userMessageCount, assistantMessageCount, toolCallCount);

        return summary;
    }

    /**
     * 生成适合快照存储的紧凑 Map 格式
     */
    public Map<String, Object> summarizeForSnapshot(String sceneGroupId) {
        MessageHistorySummary summary = summarize(sceneGroupId);
        return toMap(summary);
    }

    /**
     * 从快照 Map 数据恢复 MessageHistorySummary
     */
    @SuppressWarnings("unchecked")
    public MessageHistorySummary restoreFromSnapshot(Map<String, Object> data) {
        if (data == null || data.isEmpty()) {
            return null;
        }

        MessageHistorySummary summary = new MessageHistorySummary();
        summary.setSceneGroupId((String) data.get("sceneGroupId"));

        Object total = data.get("totalMessageCount");
        if (total instanceof Number) {
            summary.setTotalMessageCount(((Number) total).intValue());
        }
        Object user = data.get("userMessageCount");
        if (user instanceof Number) {
            summary.setUserMessageCount(((Number) user).intValue());
        }
        Object assistant = data.get("assistantMessageCount");
        if (assistant instanceof Number) {
            summary.setAssistantMessageCount(((Number) assistant).intValue());
        }
        Object tool = data.get("toolCallCount");
        if (tool instanceof Number) {
            summary.setToolCallCount(((Number) tool).intValue());
        }
        Object start = data.get("timeRangeStart");
        if (start instanceof Number) {
            summary.setTimeRangeStart(((Number) start).longValue());
        }
        Object end = data.get("timeRangeEnd");
        if (end instanceof Number) {
            summary.setTimeRangeEnd(((Number) end).longValue());
        }
        summary.setLastUserIntent((String) data.get("lastUserIntent"));
        summary.setLastActionResult((String) data.get("lastActionResult"));

        // 恢复 recentMessages
        Object recentObj = data.get("recentMessages");
        if (recentObj instanceof List) {
            List<Map<String, Object>> recentList = (List<Map<String, Object>>) recentObj;
            List<MessageHistorySummary.MessageSummaryEntry> entries = new ArrayList<>();
            for (Map<String, Object> entryMap : recentList) {
                MessageHistorySummary.MessageSummaryEntry entry = new MessageHistorySummary.MessageSummaryEntry();
                entry.setRole((String) entryMap.get("role"));
                entry.setContent((String) entryMap.get("content"));
                Object ts = entryMap.get("timestamp");
                if (ts instanceof Number) {
                    entry.setTimestamp(((Number) ts).longValue());
                }
                entry.setToolName((String) entryMap.get("toolName"));
                entries.add(entry);
            }
            summary.setRecentMessages(entries);
        }

        // 恢复 topicDistribution
        Object topicObj = data.get("topicDistribution");
        if (topicObj instanceof Map) {
            Map<String, Object> rawMap = (Map<String, Object>) topicObj;
            Map<String, Integer> topicMap = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : rawMap.entrySet()) {
                if (e.getValue() instanceof Number) {
                    topicMap.put(e.getKey(), ((Number) e.getValue()).intValue());
                }
            }
            summary.setTopicDistribution(topicMap);
        }

        return summary;
    }

    /**
     * 将 MessageHistorySummary 转为适合快照存储的 Map
     */
    public Map<String, Object> toMap(MessageHistorySummary summary) {
        if (summary == null) {
            return Collections.emptyMap();
        }

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sceneGroupId", summary.getSceneGroupId());
        map.put("totalMessageCount", summary.getTotalMessageCount());
        map.put("userMessageCount", summary.getUserMessageCount());
        map.put("assistantMessageCount", summary.getAssistantMessageCount());
        map.put("toolCallCount", summary.getToolCallCount());
        map.put("timeRangeStart", summary.getTimeRangeStart());
        map.put("timeRangeEnd", summary.getTimeRangeEnd());
        map.put("lastUserIntent", summary.getLastUserIntent());
        map.put("lastActionResult", summary.getLastActionResult());

        // recentMessages
        List<Map<String, Object>> recentList = new ArrayList<>();
        if (summary.getRecentMessages() != null) {
            for (MessageHistorySummary.MessageSummaryEntry entry : summary.getRecentMessages()) {
                Map<String, Object> entryMap = new LinkedHashMap<>();
                entryMap.put("role", entry.getRole());
                entryMap.put("content", entry.getContent());
                entryMap.put("timestamp", entry.getTimestamp());
                if (entry.getToolName() != null) {
                    entryMap.put("toolName", entry.getToolName());
                }
                recentList.add(entryMap);
            }
        }
        map.put("recentMessages", recentList);

        // topicDistribution
        if (summary.getTopicDistribution() != null) {
            map.put("topicDistribution", new LinkedHashMap<>(summary.getTopicDistribution()));
        }

        return map;
    }

    // ===== 私有方法 =====

    private List<MessageHistorySummary.MessageSummaryEntry> extractRecentMessages(List<ConversationMemory.Message> messages) {
        int start = Math.max(0, messages.size() - MAX_RECENT_MESSAGES);
        List<ConversationMemory.Message> recent = messages.subList(start, messages.size());

        List<MessageHistorySummary.MessageSummaryEntry> entries = new ArrayList<>();
        for (ConversationMemory.Message msg : recent) {
            String content = msg.getContent();
            if (content != null && content.length() > MAX_CONTENT_LENGTH) {
                content = content.substring(0, MAX_CONTENT_LENGTH) + "...";
            }
            String toolName = null;
            if ("tool".equals(msg.getRole()) && msg.getMetadata() != null) {
                Object tn = msg.getMetadata().get("toolName");
                if (tn != null) {
                    toolName = tn.toString();
                }
            }
            entries.add(new MessageHistorySummary.MessageSummaryEntry(
                msg.getRole(), content, msg.getTimestamp(), toolName));
        }
        return entries;
    }

    private String extractLastUserIntent(List<ConversationMemory.Message> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ConversationMemory.Message msg = messages.get(i);
            if ("user".equals(msg.getRole()) && msg.getContent() != null) {
                String content = msg.getContent();
                return content.length() > MAX_CONTENT_LENGTH
                    ? content.substring(0, MAX_CONTENT_LENGTH) + "..."
                    : content;
            }
        }
        return null;
    }

    private String extractLastActionResult(List<ConversationMemory.Message> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ConversationMemory.Message msg = messages.get(i);
            if ("assistant".equals(msg.getRole()) && msg.getContent() != null) {
                String content = msg.getContent();
                return content.length() > MAX_CONTENT_LENGTH
                    ? content.substring(0, MAX_CONTENT_LENGTH) + "..."
                    : content;
            }
        }
        return null;
    }

    /**
     * 简单的关键词话题分布提取。
     * 从用户消息中提取高频词作为话题分布。
     */
    private Map<String, Integer> extractTopicDistribution(List<ConversationMemory.Message> messages) {
        Map<String, Integer> wordCount = new HashMap<>();

        for (ConversationMemory.Message msg : messages) {
            if (!"user".equals(msg.getRole()) || msg.getContent() == null) {
                continue;
            }
            // 简单分词：按空格和常见标点分割，过滤短词
            String[] words = msg.getContent().split("[\\s,，。.！!？?；;：:、]+");
            for (String word : words) {
                if (word.length() >= 2) {
                    wordCount.merge(word, 1, Integer::sum);
                }
            }
        }

        // 取前N个高频词
        return wordCount.entrySet().stream()
            .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
            .limit(MAX_TOPIC_ENTRIES)
            .collect(Collectors.toMap(
                Map.Entry::getKey,
                Map.Entry::getValue,
                (e1, e2) -> e1,
                LinkedHashMap::new));
    }
}
