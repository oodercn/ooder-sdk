package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 知识候选池条目 —— 数据飞轮「审核闸门」载体。
 *
 * <p>任何 LLM 产出（流程归档提炼 / 对话沉淀 / 上传 / 手工）**一律先入候选池**，
 * 经审核（采纳 / 修订 / 拒绝）后发布为 {@link Document} 并进入知识库。
 * 设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2 / §2.2。</p>
 *
 * <p>状态机：{@code PENDING → APPROVED → PUBLISHED}；{@code PENDING → REJECTED}；
 * {@code PUBLISHED → EXPIRED}（版本被取代）。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class KnowledgeCandidate {

    public static final String STATE_PENDING = "PENDING";
    public static final String STATE_APPROVED = "APPROVED";
    public static final String STATE_REJECTED = "REJECTED";
    public static final String STATE_PUBLISHED = "PUBLISHED";
    public static final String STATE_EXPIRED = "EXPIRED";

    public static final String SOURCE_FLOW_ARCHIVE = "flow_archive";
    public static final String SOURCE_CHAT = "chat";
    public static final String SOURCE_UPLOAD = "upload";
    public static final String SOURCE_MANUAL = "manual";

    /** 候选 ID（UUID） */
    private String candidateId;

    /** 目标知识库（可为空 → 审核时指定） */
    private String kbId;

    /** LLM 提炼的标题 */
    private String title;

    /** 提炼后的正文（Markdown） */
    private String content;

    /** LLM 自动打标 */
    private List<String> tags;

    /** 一句话摘要 */
    private String summary;

    /** 生成的测试问答对 {@code [{q, a}]}（供 kb-eval 使用） */
    private List<Map<String, Object>> qaPairs;

    /** 来源类型：flow_archive / chat / upload / manual */
    private String sourceType;

    /** 来源引用（processInstId / conversationId / filePath） */
    private String sourceRef;

    /** 去重结果：{@code {duplicates:[{docId, similarity}], action: none|merge|new}} */
    private Map<String, Object> dedupInfo;

    /** 状态机：PENDING / APPROVED / REJECTED / PUBLISHED / EXPIRED */
    private String state = STATE_PENDING;

    /** 审核信息：{@code {reviewer, reviewedAt, comment, modifiedFields}} */
    private Map<String, Object> reviewInfo;

    /** 创建时间 */
    private long createdAt;

    /** 更新时间 */
    private long updatedAt;

    /** 扩展 */
    private Map<String, Object> metadata;

    public KnowledgeCandidate() {
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = this.createdAt;
    }

    // ---- 业务方法 ----

    /** 是否处于待审核态（审核队列查询口径） */
    public boolean isPending() {
        return STATE_PENDING.equals(state);
    }

    /** 审核通过并绑定知识库（不改动 state，仅记录审核信息与目标库） */
    public void approve(String reviewer, String targetKbId, String comment) {
        this.state = STATE_APPROVED;
        if (targetKbId != null && !targetKbId.isEmpty()) this.kbId = targetKbId;
        Map<String, Object> info = new java.util.LinkedHashMap<>();
        info.put("reviewer", reviewer);
        info.put("reviewedAt", System.currentTimeMillis());
        info.put("comment", comment != null ? comment : "");
        this.reviewInfo = info;
        this.updatedAt = System.currentTimeMillis();
    }

    /** 拒绝 */
    public void reject(String reviewer, String comment) {
        this.state = STATE_REJECTED;
        Map<String, Object> info = new java.util.LinkedHashMap<>();
        info.put("reviewer", reviewer);
        info.put("reviewedAt", System.currentTimeMillis());
        info.put("comment", comment != null ? comment : "");
        this.reviewInfo = info;
        this.updatedAt = System.currentTimeMillis();
    }

    /** 标记已发布（发布为 Document 后回写） */
    public void markPublished() {
        this.state = STATE_PUBLISHED;
        this.updatedAt = System.currentTimeMillis();
    }

    // ---- Getters / Setters ----

    public String getCandidateId() { return candidateId; }
    public void setCandidateId(String candidateId) { this.candidateId = candidateId; }

    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }

    public List<Map<String, Object>> getQaPairs() { return qaPairs; }
    public void setQaPairs(List<Map<String, Object>> qaPairs) { this.qaPairs = qaPairs; }

    public String getSourceType() { return sourceType; }
    public void setSourceType(String sourceType) { this.sourceType = sourceType; }

    public String getSourceRef() { return sourceRef; }
    public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }

    public Map<String, Object> getDedupInfo() { return dedupInfo; }
    public void setDedupInfo(Map<String, Object> dedupInfo) { this.dedupInfo = dedupInfo; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public Map<String, Object> getReviewInfo() { return reviewInfo; }
    public void setReviewInfo(Map<String, Object> reviewInfo) { this.reviewInfo = reviewInfo; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
