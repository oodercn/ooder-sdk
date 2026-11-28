package net.ooder.scene.skill.knowledge;

import java.util.Map;

/**
 * 知识缺口记录 —— 检索未命中（相似度低于阈值）时自动落库，用于驱动知识补录。
 *
 * <p>同 {@code query + sceneId} 聚合（{@code occurrences} 累加），
 * 可在缺口列表看到"用户反复问但知识库答不上来"的问题。
 * 设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2。</p>
 *
 * <p>状态机：{@code OPEN → DRAFTED（LLM 已起草候选）→ FILLED（候选已发布）}；
 * {@code → CLOSED}（人工判定无需补录）。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class KbGapReport {

    public static final String STATE_OPEN = "OPEN";
    public static final String STATE_DRAFTED = "DRAFTED";
    public static final String STATE_FILLED = "FILLED";
    public static final String STATE_CLOSED = "CLOSED";

    /** 缺口 ID（UUID） */
    private String gapId;

    /** 未命中的原始查询 */
    private String query;

    /** 发生场景 */
    private String sceneId;

    /** 最高相似度（&lt; threshold 触发落库） */
    private double topSimilarity;

    /** 状态：OPEN / DRAFTED / FILLED / CLOSED */
    private String state = STATE_OPEN;

    /** 起草后的候选回链 */
    private String candidateId;

    /** 重复出现次数（同 query 聚合） */
    private int occurrences = 1;

    /** 首次出现时间 */
    private long createdAt;

    /** 最近出现时间 */
    private long lastSeenAt;

    /** 扩展 */
    private Map<String, Object> metadata;

    public KbGapReport() {
        this.createdAt = System.currentTimeMillis();
        this.lastSeenAt = this.createdAt;
    }

    /** 再次命中同一缺口：出现次数 +1 并刷新最近时间 */
    public void touch() {
        this.occurrences++;
        this.lastSeenAt = System.currentTimeMillis();
    }

    public String getGapId() { return gapId; }
    public void setGapId(String gapId) { this.gapId = gapId; }

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }

    public double getTopSimilarity() { return topSimilarity; }
    public void setTopSimilarity(double topSimilarity) { this.topSimilarity = topSimilarity; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getCandidateId() { return candidateId; }
    public void setCandidateId(String candidateId) { this.candidateId = candidateId; }

    public int getOccurrences() { return occurrences; }
    public void setOccurrences(int occurrences) { this.occurrences = occurrences; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getLastSeenAt() { return lastSeenAt; }
    public void setLastSeenAt(long lastSeenAt) { this.lastSeenAt = lastSeenAt; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
