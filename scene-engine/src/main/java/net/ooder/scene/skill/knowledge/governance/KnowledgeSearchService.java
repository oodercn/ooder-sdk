package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbHitLog;
import net.ooder.scene.skill.knowledge.KnowledgeSearchResult;

import java.util.ArrayList;
import java.util.List;

/**
 * 知识检索服务 —— 统一检索入口 + 命中日志（反馈桥接的数据基础）。
 *
 * <p>为什么要单独一层：检索不只是"调 search"，它同时要负责</p>
 * <ol>
 *   <li>跨知识库合并（按分数降序截断 topK）</li>
 *   <li>落 {@link KbHitLog} —— 把「本轮回复引用了哪些知识」固化成可回查的事实，
 *       否则 {@code /api/studio/chat/feedback} 的点赞/点踩无法定位到具体文档（T4-2 反馈调分的前置）</li>
 *   <li>真实注入时累加文档 {@code usageCount}（去重探测等内部检索不计入）</li>
 * </ol>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.3 / §2.6。</p>
 *
 * @author ooder
 * @since 2.4 (T1-3)
 */
public interface KnowledgeSearchService {

    /** 检索命令 */
    class SearchCommand {
        private String query;
        private List<String> kbIds;
        private String conversationId;
        private String messageId;
        private String sceneId;
        private int topK = 5;
        private Float threshold;
        private String searchType = "HYBRID";

        public String getQuery() { return query; }
        public void setQuery(String query) { this.query = query; }

        public List<String> getKbIds() { return kbIds; }
        public void setKbIds(List<String> kbIds) { this.kbIds = kbIds; }

        public String getConversationId() { return conversationId; }
        public void setConversationId(String conversationId) { this.conversationId = conversationId; }

        public String getMessageId() { return messageId; }
        public void setMessageId(String messageId) { this.messageId = messageId; }

        public String getSceneId() { return sceneId; }
        public void setSceneId(String sceneId) { this.sceneId = sceneId; }

        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }

        public Float getThreshold() { return threshold; }
        public void setThreshold(Float threshold) { this.threshold = threshold; }

        public String getSearchType() { return searchType; }
        public void setSearchType(String searchType) { this.searchType = searchType; }
    }

    /** 检索结果（含命中日志回执与降级说明） */
    class SearchOutcome {
        private List<KnowledgeSearchResult> results = new ArrayList<>();
        private String hitLogId;
        private double topSimilarity;
        private boolean knowledgeServiceAvailable;
        private String note;

        public List<KnowledgeSearchResult> getResults() { return results; }
        public void setResults(List<KnowledgeSearchResult> results) { this.results = results; }

        public String getHitLogId() { return hitLogId; }
        public void setHitLogId(String hitLogId) { this.hitLogId = hitLogId; }

        public double getTopSimilarity() { return topSimilarity; }
        public void setTopSimilarity(double topSimilarity) { this.topSimilarity = topSimilarity; }

        public boolean isKnowledgeServiceAvailable() { return knowledgeServiceAvailable; }
        public void setKnowledgeServiceAvailable(boolean knowledgeServiceAvailable) {
            this.knowledgeServiceAvailable = knowledgeServiceAvailable;
        }

        public String getNote() { return note; }
        public void setNote(String note) { this.note = note; }
    }

    /**
     * 执行检索并记录命中日志。
     *
     * @param command 检索命令（query 必填）
     * @return 检索结果（知识服务不可用时 {@code knowledgeServiceAvailable=false} 且带 note 说明）
     */
    SearchOutcome search(SearchCommand command);

    /**
     * 按助手消息 ID 查命中日志（反馈桥接主查询路径）。
     *
     * @param messageId 助手消息 ID
     * @return 命中日志，不存在返回 null
     */
    KbHitLog findHitLogByMessageId(String messageId);

    /**
     * 按会话查命中日志。
     *
     * @param conversationId 会话 ID
     * @return 命中日志列表
     */
    List<KbHitLog> listHitLogsByConversation(String conversationId);

    /**
     * 删除某会话的全部命中日志（会话删除闭环）。
     *
     * @param conversationId 会话 ID
     */
    void deleteHitLogsByConversation(String conversationId);
}
