package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.KbHitLog;
import net.ooder.scene.skill.knowledge.KnowledgeBaseService;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ T4-2(2026-09-15)：反馈 → 质量分桥接。
 *
 * <p>把 chat 的点赞/点踩回写到「本轮回复实际引用的知识」上，构成数据飞轮的反馈段：</p>
 * <pre>
 * kb_search 落 KbHitLog(docIds, kbIds, conversationId[, messageId])
 *     │
 * chat feedback(POSITIVE / NEGATIVE)
 *     ▼
 * FeedbackKbBridge：定位命中日志
 *   → POSITIVE：命中文档 qualityScore +0.05（上限 1.0），adoptCount +1
 *   → NEGATIVE：qualityScore -0.05（下限 0），同一文档累计 ≥3 次自动生成「待复核」候选
 * </pre>
 *
 * <p><b>定位口径（设计文档 §2.6 遗留项，此处落地）</b>：前端上行的 {@code interactionId} 是客户端
 * DOM 消息 id，后端写 KbHitLog 时拿不到该 id（{@code kb_search} 工具只能拿到会话 id），
 * 因此按两级定位：① {@code messageId} 精确命中；② 回退「会话 + 最近未消费 + 时间窗口内」
 * 取最新一条。窗口外的反馈**不回写**，避免把反馈误挂到历史轮次的检索上。</p>
 *
 * <p><b>幂等</b>：命中日志以 {@link KbHitLog#isConsumed()} 作为「已回写」标记；
 * 回写时把本次上行的客户端消息 id 回填到日志 {@code messageId}（日志原本为空），
 * 使同一轮的重复点赞/点踩走 messageId 精确命中 → {@code alreadyConsumed}，不会叠加打分。
 * 待复核候选以 {@code sourceRef = "feedback:" + docId} 去重，同一文档只产一次候选。</p>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.6 / T4-2。</p>
 *
 * @author ooder
 * @since 2.4 (T4-2)
 */
public class FeedbackKbBridge {

    private static final Logger log = LoggerFactory.getLogger(FeedbackKbBridge.class);

    /** 正面反馈：质量分增量 */
    public static final double POSITIVE_DELTA = 0.05;

    /** 负面反馈：质量分增量 */
    public static final double NEGATIVE_DELTA = -0.05;

    /** 质量分下限 */
    public static final double MIN_QUALITY = 0.0;

    /** 质量分上限 */
    public static final double MAX_QUALITY = 1.0;

    /** 同一文档累计负反馈达到该值 → 自动生成待复核候选 */
    public static final int NEGATIVE_REVIEW_THRESHOLD = 3;

    /** 反馈类型：正面 */
    public static final String TYPE_POSITIVE = "POSITIVE";

    /** 反馈类型：负面 */
    public static final String TYPE_NEGATIVE = "NEGATIVE";

    /** 定位方式：messageId 精确命中 */
    public static final String LOCATED_BY_MESSAGE_ID = "MESSAGE_ID";

    /** 定位方式：会话 + 最近未消费命中窗口 */
    public static final String LOCATED_BY_CONVERSATION_WINDOW = "CONVERSATION_WINDOW";

    /** 待复核候选的来源引用前缀（docId 级幂等） */
    private static final String REVIEW_SOURCE_PREFIX = "feedback:";

    /** 候选正文中的文档摘录长度 */
    private static final int EXCERPT_LEN = 200;

    /** 属性名：反馈定位时间窗口（毫秒） */
    public static final String WINDOW_PROPERTY = "kb.feedback.locate-window-ms";

    /** 默认定位窗口：10 分钟 */
    private static final long DEFAULT_LOCATE_WINDOW_MS = 10 * 60 * 1000L;

    private final KbGovernanceStore store;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeCandidateService candidateService;

    public FeedbackKbBridge(KbGovernanceStore store) {
        this(store, null, null);
    }

    public FeedbackKbBridge(KbGovernanceStore store, KnowledgeBaseService knowledgeBaseService,
                            KnowledgeCandidateService candidateService) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
        this.knowledgeBaseService = knowledgeBaseService;
        this.candidateService = candidateService;
    }

    // ==================== 对外入口 ====================

    /**
     * 回写一次会话反馈。
     *
     * <p>不抛异常：桥接失败不能影响既有反馈统计（{@code InteractionFeedbackService}）的落库；
     * 所有「未回写」的原因都写进 {@link BridgeOutcome#getNotes()}，避免静默。</p>
     *
     * @param command 反馈命令（feedbackType 必填）
     * @return 桥接结果
     */
    public BridgeOutcome recordFeedback(FeedbackCommand command) {
        BridgeOutcome outcome = new BridgeOutcome();
        if (command == null) {
            outcome.addNote("反馈命令为空，未做任何回写");
            return outcome;
        }
        String type = normalizeType(command.getFeedbackType());
        outcome.setFeedbackType(type);
        if (type == null) {
            outcome.addNote("反馈类型 '" + command.getFeedbackType() + "' 不参与质量分回写（仅 POSITIVE / NEGATIVE）");
            return outcome;
        }
        if (knowledgeBaseService == null) {
            outcome.addNote("知识库服务不可用（未装配 KnowledgeBaseService），反馈未回写质量分");
            log.warn("[FeedbackKbBridge] 知识库服务不可用，反馈未回写: conversationId={}, type={}",
                    command.getConversationId(), type);
            return outcome;
        }

        KbHitLog hitLog = locate(command, outcome);
        if (hitLog == null) {
            outcome.addNote("未定位到可回写的命中日志：messageId 未命中，且会话在 "
                    + (locateWindowMs() / 1000) + " 秒内没有未消费的命中日志");
            return outcome;
        }
        outcome.setHitLogId(hitLog.getHitId());
        if (hitLog.isConsumed()) {
            outcome.setAlreadyConsumed(true);
            outcome.addNote("命中日志已回写（防重复计分）：hitId=" + hitLog.getHitId());
            return outcome;
        }

        List<ScoredDoc> scoredDocs = new ArrayList<>();
        List<String> docIds = hitLog.getDocIds();
        if (docIds == null || docIds.isEmpty()) {
            outcome.addNote("本轮检索无命中文档，无可评分对象（命中日志已标记消费）");
        } else {
            for (int i = 0; i < docIds.size(); i++) {
                String docId = docIds.get(i);
                if (isBlank(docId)) {
                    continue;
                }
                String kbId = resolveKbId(hitLog, i);
                if (isBlank(kbId)) {
                    outcome.addNote("文档 " + docId + " 无法定位所属知识库（多库检索且日志未记录 kbIds），已跳过");
                    continue;
                }
                ScoredDoc scored = applyScore(kbId, docId, type, outcome);
                if (scored != null) {
                    scoredDocs.add(scored);
                }
            }
        }
        outcome.setScored(scoredDocs);

        // 消费标记 + 反馈类型留痕（同时也是 NEGATIVE 计数的唯一事实来源，须在计数前落库）
        // ★ 回填客户端消息 id：kb_search 工具拿不到助手消息 id，日志 messageId 常为空，
        //   绑定后同一轮重复点赞/点踩会走 messageId 精确命中 → alreadyConsumed，杜绝重复计分。
        if (isBlank(hitLog.getMessageId()) && !isBlank(command.getMessageId())) {
            hitLog.setMessageId(command.getMessageId());
        }
        hitLog.setFeedbackType(type);
        hitLog.setConsumed(true);
        store.saveHitLog(hitLog);

        if (TYPE_NEGATIVE.equals(type)) {
            for (ScoredDoc scored : scoredDocs) {
                int negativeCount = countNegativeFeedback(scored.getDocId());
                scored.setNegativeCount(negativeCount);
                if (negativeCount >= NEGATIVE_REVIEW_THRESHOLD) {
                    ensureReviewCandidate(scored.getKbId(), scored.getDocId(), negativeCount, command, outcome);
                }
            }
        }

        outcome.setApplied(true);
        log.info("[FeedbackKbBridge] 反馈已回写: hitId={}, locatedBy={}, type={}, scored={}, reviewCandidates={}",
                hitLog.getHitId(), outcome.getLocatedBy(), type, scoredDocs.size(),
                outcome.getReviewCandidateIds().size());
        return outcome;
    }

    // ==================== 内部实现 ====================

    /** 定位命中日志：messageId 精确命中优先，回退「会话 + 最近未消费 + 窗口内」。 */
    private KbHitLog locate(FeedbackCommand command, BridgeOutcome outcome) {
        if (!isBlank(command.getMessageId())) {
            KbHitLog hit = store.findHitLogByMessageId(command.getMessageId());
            if (hit != null) {
                outcome.setLocatedBy(LOCATED_BY_MESSAGE_ID);
                return hit;
            }
        }
        if (isBlank(command.getConversationId())) {
            return null;
        }
        long earliest = System.currentTimeMillis() - locateWindowMs();
        // findHitLogsByConversation 已按创建时间倒序：取窗口内最新的未消费日志即可
        for (KbHitLog h : store.findHitLogsByConversation(command.getConversationId())) {
            if (h == null || h.isConsumed()) {
                continue;
            }
            if (h.getCreatedAt() < earliest) {
                break;
            }
            outcome.setLocatedBy(LOCATED_BY_CONVERSATION_WINDOW);
            return h;
        }
        return null;
    }

    /** 文档所属知识库：优先取逐篇 kbIds，存量日志回退用 hitLog.kbId。 */
    private String resolveKbId(KbHitLog hitLog, int index) {
        List<String> kbIds = hitLog.getKbIds();
        if (kbIds != null && index < kbIds.size()) {
            String kbId = kbIds.get(index);
            if (!isBlank(kbId)) {
                return kbId;
            }
        }
        return hitLog.getKbId();
    }

    /** 单篇文档打分：读 → 改 → 落盘。 */
    private ScoredDoc applyScore(String kbId, String docId, String type, BridgeOutcome outcome) {
        Document doc;
        try {
            doc = knowledgeBaseService.getDocument(kbId, docId);
        } catch (Exception e) {
            outcome.addNote("读取文档失败 kbId=" + kbId + ", docId=" + docId + "：" + e.getMessage());
            log.warn("[FeedbackKbBridge] 读取文档失败: kbId={}, docId={}, err={}", kbId, docId, e.getMessage());
            return null;
        }
        if (doc == null) {
            outcome.addNote("文档不存在（可能已删除）kbId=" + kbId + ", docId=" + docId);
            return null;
        }

        ScoredDoc scored = new ScoredDoc();
        scored.setKbId(kbId);
        scored.setDocId(docId);
        scored.setTitle(doc.getTitle());

        double before = doc.getQualityScore();
        double after;
        boolean positive = TYPE_POSITIVE.equals(type);
        if (positive) {
            after = clampQuality(before + POSITIVE_DELTA);
            doc.incrementAdopt();
        } else {
            after = clampQuality(before + NEGATIVE_DELTA);
        }
        // 二分位取整后再落盘：±0.05 的二进制浮点累加会留下 0.55000000000000004 这类尾差，
        // 长期累积会让质量分不可读；质量分本身口径就是两位小数。
        after = round2(after);
        doc.setQualityScore(after);

        boolean saved;
        try {
            saved = knowledgeBaseService.updateDocument(doc);
        } catch (Exception e) {
            outcome.addNote("回写文档失败 kbId=" + kbId + ", docId=" + docId + "：" + e.getMessage());
            log.warn("[FeedbackKbBridge] 回写文档失败: kbId={}, docId={}, err={}", kbId, docId, e.getMessage());
            return null;
        }
        if (!saved) {
            outcome.addNote("文档未落盘（未启用持久化）kbId=" + kbId + ", docId=" + docId);
            return null;
        }

        scored.setQualityBefore(round2(before));
        scored.setQualityAfter(round2(after));
        scored.setAdoptCount(doc.getAdoptCount());
        return scored;
    }

    /** 该文档累计的负反馈次数（已消费且 feedbackType=NEGATIVE 的命中日志数）。 */
    private int countNegativeFeedback(String docId) {
        int count = 0;
        for (KbHitLog h : store.findAllHitLogs()) {
            if (h == null || !TYPE_NEGATIVE.equalsIgnoreCase(h.getFeedbackType())) {
                continue;
            }
            List<String> docIds = h.getDocIds();
            if (docIds != null && docIds.contains(docId)) {
                count++;
            }
        }
        return count;
    }

    /**
     * 负反馈达阈值 → 生成「待复核」候选（{@code sourceRef} 幂等，同一文档只产一次）。
     *
     * <p>只产候选不直接改知识内容：审核闸门是防污染的前提（设计文档 §2.6）。</p>
     */
    private void ensureReviewCandidate(String kbId, String docId, int negativeCount,
                                       FeedbackCommand command, BridgeOutcome outcome) {
        if (candidateService == null) {
            outcome.addNote("文档 " + docId + " 负反馈已达 " + negativeCount
                    + " 次，但候选服务不可用，未生成待复核候选");
            return;
        }
        String sourceRef = REVIEW_SOURCE_PREFIX + docId;
        try {
            List<KnowledgeCandidate> exists = store.findCandidatesBySource(KnowledgeCandidate.SOURCE_CHAT, sourceRef);
            if (exists != null && !exists.isEmpty()) {
                outcome.addReviewCandidateId(exists.get(0).getCandidateId());
                outcome.addNote("文档 " + docId + " 待复核候选已存在（" + exists.get(0).getCandidateId() + "），不重复生成");
                return;
            }
            Document doc = knowledgeBaseService.getDocument(kbId, docId);
            if (doc == null) {
                outcome.addNote("文档 " + docId + " 已不存在，未生成待复核候选");
                return;
            }
            String title = isBlank(doc.getTitle()) ? docId : doc.getTitle();
            KnowledgeCandidate candidate = new KnowledgeCandidate();
            candidate.setKbId(kbId);
            candidate.setTitle("[待复核] " + title);
            candidate.setSummary("累计 " + negativeCount + " 次会话负反馈（阈值 "
                    + NEGATIVE_REVIEW_THRESHOLD + "），需人工复核内容准确性");
            candidate.setContent(buildReviewContent(docId, title, negativeCount, doc, command));
            candidate.setTags(Arrays.asList("待复核", "负反馈"));
            candidate.setSourceType(KnowledgeCandidate.SOURCE_CHAT);
            candidate.setSourceRef(sourceRef);
            candidate.setState(KnowledgeCandidate.STATE_PENDING);
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("docId", docId);
            metadata.put("negativeCount", negativeCount);
            metadata.put("feedbackUser", command.getUserId());
            metadata.put("feedbackComment", command.getComment());
            metadata.put("detectedAt", System.currentTimeMillis());
            candidate.setMetadata(metadata);

            KnowledgeCandidate saved = candidateService.submit(candidate, null);
            outcome.addReviewCandidateId(saved.getCandidateId());
            log.info("[FeedbackKbBridge] 负反馈达阈值，已生成待复核候选: docId={}, negativeCount={}, candidateId={}",
                    docId, negativeCount, saved.getCandidateId());
        } catch (Exception e) {
            outcome.addNote("生成待复核候选失败 docId=" + docId + "：" + e.getMessage());
            log.error("[FeedbackKbBridge] 生成待复核候选失败: kbId={}, docId={}, err={}",
                    kbId, docId, e.getMessage(), e);
        }
    }

    private String buildReviewContent(String docId, String title, int negativeCount,
                                      Document doc, FeedbackCommand command) {
        StringBuilder sb = new StringBuilder();
        sb.append("## 待复核：会话负反馈累积\n\n");
        sb.append("- 文档：").append(title).append("（docId=").append(docId).append("）\n");
        sb.append("- 累计负反馈：").append(negativeCount).append(" 次（阈值 ")
                .append(NEGATIVE_REVIEW_THRESHOLD).append("）\n");
        sb.append("- 最近反馈人：").append(isBlank(command.getUserId()) ? "-" : command.getUserId()).append("\n");
        sb.append("- 最近反馈内容：").append(isBlank(command.getComment()) ? "-" : command.getComment()).append("\n");
        sb.append("- 触发命中日志：").append(isBlank(command.getConversationId()) ? "-" : command.getConversationId()).append("\n\n");
        sb.append("## 原文档摘录\n\n");
        sb.append(excerpt(doc.getContent()));
        sb.append("\n");
        return sb.toString();
    }

    private static String excerpt(String content) {
        if (isBlank(content)) {
            return "（原文为空）";
        }
        String trimmed = content.trim();
        return trimmed.length() <= EXCERPT_LEN ? trimmed : trimmed.substring(0, EXCERPT_LEN) + "…";
    }

    /** 反馈类型归一：大小写/空格容错，仅 POSITIVE、NEGATIVE 参与打分。 */
    private static String normalizeType(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        String v = raw.trim().toUpperCase();
        if (TYPE_POSITIVE.equals(v)) {
            return TYPE_POSITIVE;
        }
        if (TYPE_NEGATIVE.equals(v)) {
            return TYPE_NEGATIVE;
        }
        return null;
    }

    private static double clampQuality(double score) {
        if (score < MIN_QUALITY) {
            return MIN_QUALITY;
        }
        if (score > MAX_QUALITY) {
            return MAX_QUALITY;
        }
        return score;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static long locateWindowMs() {
        try {
            String v = System.getProperty(WINDOW_PROPERTY);
            if (v != null && !v.trim().isEmpty()) {
                long parsed = Long.parseLong(v.trim());
                if (parsed > 0) {
                    return parsed;
                }
            }
        } catch (Exception ignored) {
            // 配置非法时回落默认窗口，不阻断反馈
        }
        return DEFAULT_LOCATE_WINDOW_MS;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    // ==================== 命令 / 结果 ====================

    /** 反馈命令 */
    public static class FeedbackCommand {
        private String conversationId;
        private String messageId;
        private String feedbackType;
        private String userId;
        private String comment;

        public String getConversationId() { return conversationId; }
        public void setConversationId(String conversationId) { this.conversationId = conversationId; }

        public String getMessageId() { return messageId; }
        public void setMessageId(String messageId) { this.messageId = messageId; }

        public String getFeedbackType() { return feedbackType; }
        public void setFeedbackType(String feedbackType) { this.feedbackType = feedbackType; }

        public String getUserId() { return userId; }
        public void setUserId(String userId) { this.userId = userId; }

        public String getComment() { return comment; }
        public void setComment(String comment) { this.comment = comment; }
    }

    /** 桥接结果 */
    public static class BridgeOutcome {
        private String feedbackType;
        private boolean applied;
        private String locatedBy;
        private String hitLogId;
        private boolean alreadyConsumed;
        private List<ScoredDoc> scored = new ArrayList<>();
        private List<String> reviewCandidateIds = new ArrayList<>();
        private List<String> notes = new ArrayList<>();

        public String getFeedbackType() { return feedbackType; }
        public void setFeedbackType(String feedbackType) { this.feedbackType = feedbackType; }

        public boolean isApplied() { return applied; }
        public void setApplied(boolean applied) { this.applied = applied; }

        public String getLocatedBy() { return locatedBy; }
        public void setLocatedBy(String locatedBy) { this.locatedBy = locatedBy; }

        public String getHitLogId() { return hitLogId; }
        public void setHitLogId(String hitLogId) { this.hitLogId = hitLogId; }

        public boolean isAlreadyConsumed() { return alreadyConsumed; }
        public void setAlreadyConsumed(boolean alreadyConsumed) { this.alreadyConsumed = alreadyConsumed; }

        public List<ScoredDoc> getScored() { return scored; }
        public void setScored(List<ScoredDoc> scored) { this.scored = scored; }

        public List<String> getReviewCandidateIds() { return reviewCandidateIds; }
        public void addReviewCandidateId(String candidateId) {
            if (candidateId != null) {
                this.reviewCandidateIds.add(candidateId);
            }
        }

        public List<String> getNotes() { return notes; }
        public void addNote(String note) {
            if (note != null) {
                this.notes.add(note);
            }
        }
    }

    /** 单篇文档的打分结果 */
    public static class ScoredDoc {
        private String kbId;
        private String docId;
        private String title;
        private double qualityBefore;
        private double qualityAfter;
        private int adoptCount;
        private int negativeCount;

        public String getKbId() { return kbId; }
        public void setKbId(String kbId) { this.kbId = kbId; }

        public String getDocId() { return docId; }
        public void setDocId(String docId) { this.docId = docId; }

        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }

        public double getQualityBefore() { return qualityBefore; }
        public void setQualityBefore(double qualityBefore) { this.qualityBefore = qualityBefore; }

        public double getQualityAfter() { return qualityAfter; }
        public void setQualityAfter(double qualityAfter) { this.qualityAfter = qualityAfter; }

        public int getAdoptCount() { return adoptCount; }
        public void setAdoptCount(int adoptCount) { this.adoptCount = adoptCount; }

        public int getNegativeCount() { return negativeCount; }
        public void setNegativeCount(int negativeCount) { this.negativeCount = negativeCount; }
    }
}
