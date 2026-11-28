package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 知识命中日志 —— 一次 kb_search 的检索结果快照，按 {@code messageId} 关联本轮助手回复。
 *
 * <p>反馈桥接（FeedbackKbBridge）据此把 chat 点赞/点踩回写到命中文档的质量分：
 * POSITIVE → {@code qualityScore +0.05}（上限 1.0）且 {@code adoptCount+1}；
 * NEGATIVE → {@code qualityScore -0.05}（下限 0），同一文档 NEGATIVE ≥3 次自动生成待复核候选。
 * 设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.6。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class KbHitLog {

    /** 命中日志 ID（UUID） */
    private String hitId;

    /** 关联的助手消息 ID（反馈按此回查） */
    private String messageId;

    /** 会话 ID */
    private String conversationId;

    /** 检索查询 */
    private String query;

    /** 知识库过滤（可为空 = 全域） */
    private String kbId;

    /** 命中文档 ID 列表 */
    private List<String> docIds;

    /**
     * 命中文档所属知识库（与 docIds 同序）。
     *
     * <p>★ T4-2：{@link #kbId} 仅在「单库检索」时非空，多库检索为空，
     * 反馈回写需要逐篇定位文档归属，故按序记录每篇的 kbId。存量日志该字段为空，
     * 桥接侧回退用 {@link #kbId}，仍无法定位时跳过并留痕。</p>
     */
    private List<String> kbIds;

    /** 命中相似度（与 docIds 同序） */
    private List<Double> scores;

    /** 关联反馈：POSITIVE / NEGATIVE（可空 = 尚未收到反馈） */
    private String feedbackType;

    /** 是否已消费（反馈已回写，防重复计分） */
    private boolean consumed;

    /** 创建时间 */
    private long createdAt;

    /** 扩展 */
    private Map<String, Object> metadata;

    public KbHitLog() {
        this.createdAt = System.currentTimeMillis();
    }

    public String getHitId() { return hitId; }
    public void setHitId(String hitId) { this.hitId = hitId; }

    public String getMessageId() { return messageId; }
    public void setMessageId(String messageId) { this.messageId = messageId; }

    public String getConversationId() { return conversationId; }
    public void setConversationId(String conversationId) { this.conversationId = conversationId; }

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }

    public List<String> getDocIds() { return docIds; }
    public void setDocIds(List<String> docIds) { this.docIds = docIds; }

    public List<String> getKbIds() { return kbIds; }
    public void setKbIds(List<String> kbIds) { this.kbIds = kbIds; }

    public List<Double> getScores() { return scores; }
    public void setScores(List<Double> scores) { this.scores = scores; }

    public String getFeedbackType() { return feedbackType; }
    public void setFeedbackType(String feedbackType) { this.feedbackType = feedbackType; }

    public boolean isConsumed() { return consumed; }
    public void setConsumed(boolean consumed) { this.consumed = consumed; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
