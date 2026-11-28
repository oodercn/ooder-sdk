package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.DocumentCreateRequest;
import net.ooder.scene.skill.knowledge.KnowledgeBaseService;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;
import net.ooder.scene.skill.knowledge.KnowledgeSearchRequest;
import net.ooder.scene.skill.knowledge.KnowledgeSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 知识候选池状态机服务实现。
 *
 * <p>依赖两条外部能力，均可缺失但会**留痕**而非静默：</p>
 * <ul>
 *   <li>{@link KbGovernanceStore}（必需）—— 候选持久化</li>
 *   <li>{@code KnowledgeBaseService}（可选）—— 语义去重检索 + 发布落库；
 *       未装配时 {@code submit} 仍可用（dedupInfo 标记 checked=false），
 *       但 {@code publish} 会**明确抛错**，避免"发布成功"的假象</li>
 * </ul>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.2 / §2.3。</p>
 *
 * @author ooder
 * @since 2.4 (T1-2)
 */
public class KnowledgeCandidateServiceImpl implements KnowledgeCandidateService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeCandidateServiceImpl.class);

    /** 发布后写入 Document 的来源标识 */
    public static final String DOC_SOURCE_CANDIDATE = "candidate";

    /** 去重检索截取的正文长度（避免超长 query） */
    private static final int DEDUP_CONTENT_SAMPLE = 200;

    private final KbGovernanceStore store;
    private final KnowledgeBaseService knowledgeBaseService;

    public KnowledgeCandidateServiceImpl(KbGovernanceStore store) {
        this(store, null);
    }

    public KnowledgeCandidateServiceImpl(KbGovernanceStore store, KnowledgeBaseService knowledgeBaseService) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    // ==================== 提交 ====================

    @Override
    public KnowledgeCandidate submit(KnowledgeCandidate candidate, Double dedupThreshold) {
        if (candidate == null) {
            throw new IllegalArgumentException("candidate 不能为空");
        }
        if (isBlank(candidate.getTitle())) {
            throw new IllegalArgumentException("候选标题不能为空");
        }
        if (isBlank(candidate.getContent())) {
            throw new IllegalArgumentException("候选内容不能为空");
        }
        if (isBlank(candidate.getCandidateId())) {
            candidate.setCandidateId(UUID.randomUUID().toString());
        }
        // 强制入口态：拒绝外部把候选直接塞成 APPROVED/PUBLISHED 绕过审核闸门
        candidate.setState(KnowledgeCandidate.STATE_PENDING);
        long now = System.currentTimeMillis();
        if (candidate.getCreatedAt() <= 0) {
            candidate.setCreatedAt(now);
        }
        candidate.setUpdatedAt(now);
        candidate.setDedupInfo(dedupCheck(candidate, dedupThreshold));

        store.saveCandidate(candidate);
        Object action = candidate.getDedupInfo() != null ? candidate.getDedupInfo().get("action") : null;
        log.info("[CandidateService] 候选已提交: id={}, kbId={}, source={}/{}, dedupAction={}",
                candidate.getCandidateId(), candidate.getKbId(), candidate.getSourceType(),
                candidate.getSourceRef(), action);
        return candidate;
    }

    /**
     * 语义去重检查。
     *
     * <p>不可用/异常时返回 {@code checked=false} + {@code reason}，**不阻断提交** ——
     * 去重是辅助判断，最终仍需人工审核；但异常必须留痕到 dedupInfo，避免调用方误以为"查过了没重复"。</p>
     */
    private Map<String, Object> dedupCheck(KnowledgeCandidate candidate, Double threshold) {
        Map<String, Object> info = new LinkedHashMap<>();
        double th = threshold != null ? threshold : DEFAULT_DEDUP_THRESHOLD;
        info.put("threshold", th);

        if (knowledgeBaseService == null) {
            info.put("checked", false);
            info.put("action", "unknown");
            info.put("reason", "知识库服务不可用，未执行去重");
            return info;
        }
        if (isBlank(candidate.getKbId())) {
            info.put("checked", false);
            info.put("action", "unknown");
            info.put("reason", "未指定目标知识库，未执行去重");
            return info;
        }

        List<Map<String, Object>> duplicates = new ArrayList<>();
        try {
            KnowledgeSearchRequest request = new KnowledgeSearchRequest();
            request.setQuery(buildDedupQuery(candidate));
            request.setTopK(3);
            request.setSearchType("SEMANTIC");
            request.setThreshold((float) th);
            List<KnowledgeSearchResult> results = knowledgeBaseService.search(candidate.getKbId(), request);
            if (results != null) {
                for (KnowledgeSearchResult r : results) {
                    if (r == null || r.getScore() < th) {
                        continue;
                    }
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("docId", r.getDocId());
                    d.put("title", r.getTitle());
                    d.put("similarity", (double) r.getScore());
                    duplicates.add(d);
                }
            }
        } catch (Exception e) {
            info.put("checked", false);
            info.put("action", "unknown");
            info.put("reason", "去重检索异常: " + e.getMessage());
            log.warn("[CandidateService] 去重检索异常（不阻断提交）: kbId={}, err={}",
                    candidate.getKbId(), e.getMessage());
            return info;
        }

        info.put("checked", true);
        info.put("duplicates", duplicates);
        info.put("action", duplicates.isEmpty() ? "new" : "merge");
        return info;
    }

    private String buildDedupQuery(KnowledgeCandidate candidate) {
        String base = candidate.getTitle();
        String summary = !isBlank(candidate.getSummary()) ? candidate.getSummary() : candidate.getContent();
        if (!isBlank(summary)) {
            String sample = summary.length() > DEDUP_CONTENT_SAMPLE
                    ? summary.substring(0, DEDUP_CONTENT_SAMPLE) : summary;
            base = base + " " + sample;
        }
        return base;
    }

    // ==================== 查询 ====================

    @Override
    public KnowledgeCandidate get(String candidateId) {
        return store.findCandidateById(candidateId);
    }

    @Override
    public List<KnowledgeCandidate> listByState(String state) {
        return store.findCandidatesByState(state);
    }

    @Override
    public List<KnowledgeCandidate> listByKb(String kbId) {
        return store.findCandidatesByKb(kbId);
    }

    // ==================== 审核 ====================

    @Override
    public KnowledgeCandidate review(String candidateId, String action, String reviewer, String comment,
                                     String targetKbId, Map<String, Object> modifiedFields) {
        KnowledgeCandidate c = store.findCandidateById(candidateId);
        if (c == null) {
            throw new IllegalArgumentException("候选不存在: " + candidateId);
        }
        if (KnowledgeCandidate.STATE_PUBLISHED.equals(c.getState())) {
            throw new IllegalStateException("候选已发布，不可重复审核: " + candidateId);
        }

        applyModifications(c, modifiedFields);

        String act = action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
        if (ACTION_APPROVE.equals(act)) {
            c.approve(reviewer, targetKbId, comment);
            if (modifiedFields != null && !modifiedFields.isEmpty() && c.getReviewInfo() != null) {
                c.getReviewInfo().put("modifiedFields", modifiedFields);
            }
        } else if (ACTION_REJECT.equals(act)) {
            c.reject(reviewer, comment);
            if (modifiedFields != null && !modifiedFields.isEmpty() && c.getReviewInfo() != null) {
                c.getReviewInfo().put("modifiedFields", modifiedFields);
            }
        } else {
            throw new IllegalArgumentException("非法审核动作: " + action + "（应为 approve / reject）");
        }

        store.saveCandidate(c);
        log.info("[CandidateService] 候选已审核: id={}, action={}, reviewer={}, kbId={}",
                candidateId, act, reviewer, c.getKbId());
        return c;
    }

    /** 应用审核修订（仅允许改标题/正文/摘要/标签；其余字段不可改，保证来源可追溯）。 */
    private void applyModifications(KnowledgeCandidate c, Map<String, Object> modifiedFields) {
        if (modifiedFields == null || modifiedFields.isEmpty()) {
            return;
        }
        Object title = modifiedFields.get("title");
        if (title instanceof String && !isBlank((String) title)) {
            c.setTitle((String) title);
        }
        Object content = modifiedFields.get("content");
        if (content instanceof String && !isBlank((String) content)) {
            c.setContent((String) content);
        }
        Object summary = modifiedFields.get("summary");
        if (summary instanceof String) {
            c.setSummary((String) summary);
        }
        Object tags = modifiedFields.get("tags");
        if (tags instanceof List) {
            List<String> tagList = new ArrayList<>();
            for (Object t : (List<?>) tags) {
                if (t != null) {
                    tagList.add(String.valueOf(t));
                }
            }
            c.setTags(tagList);
        }
    }

    // ==================== 发布 ====================

    @Override
    public Document publish(String candidateId, String reviewer) {
        KnowledgeCandidate c = store.findCandidateById(candidateId);
        if (c == null) {
            throw new IllegalArgumentException("候选不存在: " + candidateId);
        }
        if (!KnowledgeCandidate.STATE_APPROVED.equals(c.getState())) {
            throw new IllegalStateException("候选未通过审核（当前状态=" + c.getState()
                    + "），不可发布: " + candidateId);
        }
        if (isBlank(c.getKbId())) {
            throw new IllegalStateException("候选未指定目标知识库，不可发布: " + candidateId);
        }
        if (knowledgeBaseService == null) {
            throw new IllegalStateException("知识库服务不可用，无法发布候选: " + candidateId);
        }

        DocumentCreateRequest request = new DocumentCreateRequest();
        request.setTitle(c.getTitle());
        request.setContent(c.getContent());
        request.setTags(c.getTags());
        request.setSource(DOC_SOURCE_CANDIDATE);
        request.setCategory(resolveCategory(c));
        request.setCandidateId(c.getCandidateId());
        request.setLineage(buildLineage(c, reviewer));
        request.setQualityScore(Document.DEFAULT_QUALITY_SCORE);
        request.setVersion(1);

        Document doc = knowledgeBaseService.addDocument(c.getKbId(), request);
        c.markPublished();
        store.saveCandidate(c);
        log.info("[CandidateService] 候选已发布: id={}, docId={}, kbId={}, reviewer={}",
                candidateId, doc != null ? doc.getDocId() : null, c.getKbId(), reviewer);
        return doc;
    }

    /** 分类取自候选 metadata.category，缺省按领域知识 (domain)。 */
    private String resolveCategory(KnowledgeCandidate c) {
        if (c.getMetadata() != null) {
            Object v = c.getMetadata().get("category");
            if (v != null && !isBlank(String.valueOf(v))) {
                return String.valueOf(v);
            }
        }
        return Document.CATEGORY_DOMAIN;
    }

    /** 血缘快照：让发布的文档始终可回溯到「哪条候选、哪个来源、谁审核的」。 */
    private Map<String, Object> buildLineage(KnowledgeCandidate c, String reviewer) {
        Map<String, Object> lineage = new LinkedHashMap<>();
        lineage.put("sourceType", c.getSourceType());
        lineage.put("sourceRef", c.getSourceRef());
        lineage.put("candidateId", c.getCandidateId());
        lineage.put("reviewer", reviewer);
        if (c.getMetadata() != null && c.getMetadata().get("createdBy") != null) {
            lineage.put("createdBy", c.getMetadata().get("createdBy"));
        }
        lineage.put("candidateCreatedAt", c.getCreatedAt());
        lineage.put("publishedAt", System.currentTimeMillis());
        return lineage;
    }

    // ==================== 过期与统计 ====================

    @Override
    public int expireStale(long maxAgeMillis) {
        if (maxAgeMillis <= 0) {
            throw new IllegalArgumentException("maxAgeMillis 必须为正数");
        }
        long cutoff = System.currentTimeMillis() - maxAgeMillis;
        int expired = 0;
        for (KnowledgeCandidate c : store.findCandidatesByState(KnowledgeCandidate.STATE_PENDING)) {
            if (c.getCreatedAt() > 0 && c.getCreatedAt() < cutoff) {
                c.setState(KnowledgeCandidate.STATE_EXPIRED);
                c.setUpdatedAt(System.currentTimeMillis());
                store.saveCandidate(c);
                expired++;
            }
        }
        if (expired > 0) {
            log.info("[CandidateService] 过期清理: {} 条 PENDING 候选置为 EXPIRED (maxAge={}ms)",
                    expired, maxAgeMillis);
        }
        return expired;
    }

    @Override
    public void delete(String candidateId) {
        store.deleteCandidate(candidateId);
    }

    @Override
    public Map<String, Object> funnel() {
        int pending = store.countCandidatesByState(KnowledgeCandidate.STATE_PENDING);
        int approved = store.countCandidatesByState(KnowledgeCandidate.STATE_APPROVED);
        int rejected = store.countCandidatesByState(KnowledgeCandidate.STATE_REJECTED);
        int published = store.countCandidatesByState(KnowledgeCandidate.STATE_PUBLISHED);
        int expired = store.countCandidatesByState(KnowledgeCandidate.STATE_EXPIRED);
        int total = store.countCandidatesByState(null);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", total);
        m.put("pending", pending);
        m.put("approved", approved);
        m.put("rejected", rejected);
        m.put("published", published);
        m.put("expired", expired);
        m.put("publishRate", total > 0 ? round4((double) published / total) : 0.0);
        return m;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
