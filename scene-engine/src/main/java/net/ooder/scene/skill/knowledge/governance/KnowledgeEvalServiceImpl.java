package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.KbEvalCase;
import net.ooder.scene.skill.knowledge.KbEvalRun;
import net.ooder.scene.skill.knowledge.KnowledgeBaseService;
import net.ooder.scene.skill.knowledge.KnowledgeSearchRequest;
import net.ooder.scene.skill.knowledge.KnowledgeSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 知识库评测服务实现（T4-1）。
 *
 * <p><b>依赖口径（可缺失但必须留痕，不静默）</b>：</p>
 * <ul>
 *   <li>{@link KbGovernanceStore}（必需）—— 运行记录持久化</li>
 *   <li>{@link KnowledgeBaseService}（可选）—— 文档抽样 + 检索回测；未装配时 {@link #run} 直接置 FAILED 并写明原因</li>
 *   <li>{@link KnowledgeGapService}（可选）—— 缺口标记；缺失时指标照常产出，仅不登记缺口（留痕）</li>
 * </ul>
 *
 * <p><b>关键口径</b>：</p>
 * <ol>
 *   <li>检索回测绕过命中日志（{@code threshold=-1} 取原始排序）——评测不是"真实注入"，不得污染 usage/hit 统计</li>
 *   <li>{@code hitRate@K = 期望文档排名 ≤ K 的用例占比}；{@code hitRank=0} 表示未命中（含返回集为空）</li>
 *   <li>低分文档 = 「未命中」或「最高相似度 &lt; {@link #LOW_SCORE_THRESHOLD}」用例的期望文档（去重）</li>
 *   <li>用例生成以文档标题为问题（标题即最可能的检索式），正文首句兜底</li>
 * </ol>
 *
 * @author ooder
 * @since 2.4 (T4-1)
 */
public class KnowledgeEvalServiceImpl implements KnowledgeEvalService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeEvalServiceImpl.class);

    /** 缺口登记的 scene 标识（评测缺口与运行时缺口分域，便于治理时区分） */
    public static final String EVAL_SCENE_ID = "kb-eval";

    /** 默认用例上限 */
    private static final int DEFAULT_LIMIT = 20;

    /** 回测 topK（hitRate@3 需要前 3 名） */
    private static final int DEFAULT_TOP_K = 3;

    /** 低分阈值：最高相似度低于该值即视为"检索不到"（MockEmbedding 下随机向量偏低，故取保守小值） */
    private static final double LOW_SCORE_THRESHOLD = 0.30d;

    private final KbGovernanceStore store;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeGapService gapService;

    public KnowledgeEvalServiceImpl(KbGovernanceStore store) {
        this(store, null, null);
    }

    public KnowledgeEvalServiceImpl(KbGovernanceStore store, KnowledgeBaseService knowledgeBaseService,
                                    KnowledgeGapService gapService) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
        this.knowledgeBaseService = knowledgeBaseService;
        this.gapService = gapService;
    }

    // ==================== 一次跑完 ====================

    @Override
    public KbEvalRun run(String kbId, int limit, String trigger) {
        KbEvalRun run = new KbEvalRun();
        run.setRunId(UUID.randomUUID().toString());
        run.setKbId(kbId);
        run.setTrigger(isBlank(trigger) ? KbEvalRun.TRIGGER_MANUAL : trigger);
        if (isBlank(kbId)) {
            return fail(run, "kbId 不能为空");
        }
        if (knowledgeBaseService == null) {
            return fail(run, "KnowledgeBaseService 未装配，无法评测（请检查知识库持久化配置）");
        }
        int cap = limit > 0 ? limit : DEFAULT_LIMIT;
        try {
            store.saveEvalRun(run); // RUNNING 落盘，异常中断也可追溯
            List<KbEvalCase> cases = sampleCases(kbId, cap);
            List<KbEvalCase> all = new ArrayList<>(cases);
            all.addAll(genBoundaryCases(kbId, cases, cap));
            run.setCases(all);
            if (all.isEmpty()) {
                return fail(run, "知识库无可用文档，无法生成评测用例: kbId=" + kbId);
            }
            retrieveTest(run, DEFAULT_TOP_K);
            scoreReport(run);
            gapMark(run);
            run.setState(KbEvalRun.STATE_DONE);
            run.setFinishedAt(System.currentTimeMillis());
            store.saveEvalRun(run);
            log.info("[KnowledgeEval] 评测完成: runId={}, kbId={}, cases={}, metrics={}",
                run.getRunId(), kbId, all.size(), run.getMetrics());
            return run;
        } catch (Exception e) {
            log.error("[KnowledgeEval] 评测失败: runId={}, kbId={}, err={}", run.getRunId(), kbId, e.getMessage(), e);
            return fail(run, e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    private KbEvalRun fail(KbEvalRun run, String error) {
        run.setState(KbEvalRun.STATE_FAILED);
        run.setError(error);
        run.setFinishedAt(System.currentTimeMillis());
        try {
            store.saveEvalRun(run);
        } catch (Exception ignore) {
            // 落盘失败不覆盖原错误
        }
        log.warn("[KnowledgeEval] 评测未完成: runId={}, kbId={}, reason={}", run.getRunId(), run.getKbId(), error);
        return run;
    }

    // ==================== 运行记录（流程逐活动驱动用） ====================

    @Override
    public KbEvalRun startRun(String kbId, String trigger) {
        KbEvalRun run = new KbEvalRun();
        run.setRunId(UUID.randomUUID().toString());
        run.setKbId(kbId);
        run.setTrigger(isBlank(trigger) ? KbEvalRun.TRIGGER_MANUAL : trigger);
        store.saveEvalRun(run);
        log.info("[KnowledgeEval] 评测运行已建立: runId={}, kbId={}, trigger={}",
            run.getRunId(), kbId, run.getTrigger());
        return run;
    }

    @Override
    public void saveRun(KbEvalRun run) {
        if (run != null) {
            store.saveEvalRun(run);
        }
    }

    // ==================== 阶段 1：抽样 ====================
    @Override
    public List<KbEvalCase> sampleCases(String kbId, int limit) {
        List<KbEvalCase> out = new ArrayList<>();
        if (knowledgeBaseService == null || isBlank(kbId)) {
            return out;
        }
        int cap = limit > 0 ? limit : DEFAULT_LIMIT;
        List<Document> docs = safeListDocuments(kbId);
        for (Document doc : docs) {
            if (out.size() >= cap) {
                break;
            }
            String question = questionOf(doc);
            if (question == null) {
                continue;
            }
            out.add(newCase(question, doc.getDocId()));
        }
        log.info("[KnowledgeEval] 样本用例生成: kbId={}, docs={}, cases={}", kbId, docs.size(), out.size());
        return out;
    }

    // ==================== 阶段 2：边界用例（低频文档必抽） ====================

    @Override
    public List<KbEvalCase> genBoundaryCases(String kbId, List<KbEvalCase> existing, int limit) {
        List<KbEvalCase> out = new ArrayList<>();
        if (knowledgeBaseService == null || isBlank(kbId)) {
            return out;
        }
        Set<String> covered = new LinkedHashSet<>();
        if (existing != null) {
            for (KbEvalCase c : existing) {
                if (c != null && c.getExpectedDocIds() != null) {
                    covered.addAll(c.getExpectedDocIds());
                }
            }
        }
        int cap = limit > 0 ? limit : DEFAULT_LIMIT;
        int added = 0;
        for (Document doc : safeListDocuments(kbId)) {
            if (added >= cap || doc.getDocId() == null || covered.contains(doc.getDocId())) {
                continue;
            }
            // 未被覆盖的文档（含低频文档）：用「正文首句 + 标题」构造更贴近口语的问法
            String body = firstSentence(doc.getContent());
            String question = body != null ? body : questionOf(doc);
            if (question == null) {
                continue;
            }
            out.add(newCase(question, doc.getDocId()));
            added++;
        }
        log.info("[KnowledgeEval] 边界用例生成: kbId={}, added={}", kbId, added);
        return out;
    }

    // ==================== 阶段 3：检索回测 ====================

    @Override
    public KbEvalRun retrieveTest(KbEvalRun run, int topK) {
        if (run == null || run.getCases() == null) {
            return run;
        }
        int k = topK > 0 ? topK : DEFAULT_TOP_K;
        for (KbEvalCase c : run.getCases()) {
            if (c == null || isBlank(c.getQuestion())) {
                continue;
            }
            try {
                KnowledgeSearchRequest request = new KnowledgeSearchRequest();
                request.setKbId(run.getKbId());
                request.setQuery(c.getQuestion());
                request.setSearchType("HYBRID");
                request.setTopK(k);
                // ★ 评测需要"原始排序"：threshold=-1 不做相似度过滤（否则低分结果被吞，hitRank 失真）
                request.setThreshold(-1.0f);
                List<KnowledgeSearchResult> results = knowledgeBaseService.search(run.getKbId(), request);
                List<String> hitDocIds = new ArrayList<>();
                double top = 0d;
                if (results != null) {
                    for (KnowledgeSearchResult r : results) {
                        if (r == null || r.getDocId() == null) {
                            continue;
                        }
                        hitDocIds.add(r.getDocId());
                        top = Math.max(top, (double) r.getScore());
                    }
                }
                c.setHitDocIds(hitDocIds);
                c.setSimilarity(top);
                c.setHitRank(rankOf(c.getExpectedDocIds(), hitDocIds));
                c.setPassed(c.getHitRank() > 0);
            } catch (Exception e) {
                // 单条用例失败不阻断整体评测，但必须留痕（hitRank=0 → 计入未命中，人工可见）
                log.warn("[KnowledgeEval] 用例回测失败: runId={}, caseId={}, err={}",
                    run.getRunId(), c.getCaseId(), e.getMessage());
                c.setHitDocIds(new ArrayList<>());
                c.setHitRank(0);
                c.setPassed(false);
            }
        }
        return run;
    }

    // ==================== 阶段 4：汇总报告 ====================

    @Override
    public KbEvalRun scoreReport(KbEvalRun run) {
        if (run == null) {
            return null;
        }
        List<KbEvalCase> cases = run.getCases() != null ? run.getCases() : new ArrayList<>();
        int n = cases.size();
        int hit1 = 0;
        int hit3 = 0;
        double simSum = 0d;
        int simCount = 0;
        Set<String> lowScoreDocs = new LinkedHashSet<>();
        List<Map<String, Object>> missDetail = new ArrayList<>();
        for (KbEvalCase c : cases) {
            if (c == null) {
                continue;
            }
            int rank = c.getHitRank();
            if (rank == 1) {
                hit1++;
            }
            if (rank >= 1 && rank <= DEFAULT_TOP_K) {
                hit3++;
            }
            simCount++;
            simSum += c.getSimilarity();
            boolean low = rank == 0 || c.getSimilarity() < LOW_SCORE_THRESHOLD;
            if (low) {
                if (c.getExpectedDocIds() != null) {
                    lowScoreDocs.addAll(c.getExpectedDocIds());
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("caseId", c.getCaseId());
                m.put("question", c.getQuestion());
                m.put("hitRank", rank);
                m.put("similarity", c.getSimilarity());
                m.put("expectedDocIds", c.getExpectedDocIds());
                missDetail.add(m);
            }
        }
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put(METRIC_CASE_COUNT, n);
        metrics.put(METRIC_HIT_RATE_1, n == 0 ? 0d : round(hit1 * 1.0d / n));
        metrics.put(METRIC_HIT_RATE_3, n == 0 ? 0d : round(hit3 * 1.0d / n));
        metrics.put(METRIC_AVG_SIMILARITY, simCount == 0 ? 0d : round(simSum / simCount));
        metrics.put(METRIC_LOW_SCORE_DOCS, new ArrayList<>(lowScoreDocs));
        metrics.put("lowScoreCount", missDetail.size());
        metrics.put("missCases", missDetail);
        metrics.put("topK", DEFAULT_TOP_K);
        metrics.put("lowScoreThreshold", LOW_SCORE_THRESHOLD);
        run.setMetrics(metrics);
        log.info("[KnowledgeEval] 报告汇总: runId={}, hitRate@1={}, hitRate@3={}, lowScoreDocs={}",
            run.getRunId(), metrics.get(METRIC_HIT_RATE_1), metrics.get(METRIC_HIT_RATE_3), lowScoreDocs.size());
        return run;
    }

    // ==================== 阶段 5：缺口标记 ====================

    @Override
    public int gapMark(KbEvalRun run) {
        if (run == null || run.getCases() == null || gapService == null) {
            if (gapService == null) {
                log.warn("[KnowledgeEval] KnowledgeGapService 未装配 —— 跳过缺口登记（报告指标不受影响）");
            }
            return 0;
        }
        int marked = 0;
        for (KbEvalCase c : run.getCases()) {
            if (c == null || c.getHitRank() > 0) {
                continue;
            }
            try {
                gapService.report(c.getQuestion(), EVAL_SCENE_ID, c.getSimilarity(), LOW_SCORE_THRESHOLD);
                marked++;
            } catch (Exception e) {
                log.warn("[KnowledgeEval] 缺口登记失败(跳过): question='{}', err={}", c.getQuestion(), e.getMessage());
            }
        }
        log.info("[KnowledgeEval] 缺口标记完成: runId={}, marked={}", run.getRunId(), marked);
        return marked;
    }

    // ==================== 查询 ====================

    @Override
    public KbEvalRun findRun(String runId) {
        return isBlank(runId) ? null : store.findEvalRunById(runId);
    }

    @Override
    public List<KbEvalRun> listRuns(String kbId) {
        return isBlank(kbId) ? store.findAllEvalRuns() : store.findEvalRunsByKb(kbId);
    }

    @Override
    public List<KbEvalRun> listAllRuns() {
        return store.findAllEvalRuns();
    }

    @Override
    public KbEvalRun latestRun(String kbId) {
        List<KbEvalRun> runs = listRuns(kbId);
        return runs.isEmpty() ? null : runs.get(0);
    }

    @Override
    public Map<String, Object> toView(KbEvalRun run, boolean withCases) {
        if (run == null) {
            return null;
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("runId", run.getRunId());
        view.put("kbId", run.getKbId());
        view.put("state", run.getState());
        view.put("trigger", run.getTrigger());
        view.put("createdAt", run.getCreatedAt());
        view.put("finishedAt", run.getFinishedAt());
        if (run.getError() != null) {
            view.put("error", run.getError());
        }
        view.put("metrics", run.getMetrics());
        if (withCases && run.getCases() != null) {
            List<Map<String, Object>> cases = new ArrayList<>();
            for (KbEvalCase c : run.getCases()) {
                if (c == null) {
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("caseId", c.getCaseId());
                m.put("question", c.getQuestion());
                m.put("expectedDocIds", c.getExpectedDocIds());
                m.put("hitDocIds", c.getHitDocIds());
                m.put("hitRank", c.getHitRank());
                m.put("similarity", c.getSimilarity());
                m.put("passed", c.isPassed());
                cases.add(m);
            }
            view.put("cases", cases);
        } else {
            view.put("caseCount", run.getCases() != null ? run.getCases().size() : 0);
        }
        return view;
    }

    // ==================== 内部 ====================

    private List<Document> safeListDocuments(String kbId) {
        try {
            List<Document> docs = knowledgeBaseService.listDocuments(kbId);
            return docs != null ? docs : new ArrayList<>();
        } catch (Exception e) {
            log.warn("[KnowledgeEval] 文档列表读取失败: kbId={}, err={}", kbId, e.getMessage());
            return new ArrayList<>();
        }
    }

    private KbEvalCase newCase(String question, String docId) {
        KbEvalCase c = new KbEvalCase();
        c.setCaseId(UUID.randomUUID().toString());
        c.setQuestion(question);
        List<String> expected = new ArrayList<>();
        if (docId != null) {
            expected.add(docId);
        }
        c.setExpectedDocIds(expected);
        return c;
    }

    private static String questionOf(Document doc) {
        if (doc == null) {
            return null;
        }
        if (!isBlank(doc.getTitle())) {
            return doc.getTitle().trim();
        }
        return firstSentence(doc.getContent());
    }

    /** 取正文首句（≤80 字）；无正文返回 null */
    private static String firstSentence(String content) {
        if (isBlank(content)) {
            return null;
        }
        String text = content.trim().replaceAll("\\s+", " ");
        int end = text.length();
        for (String sep : new String[]{"。", "！", "？", "\n", ". "}) {
            int i = text.indexOf(sep);
            if (i > 0 && i < end) {
                end = i;
            }
        }
        String s = text.substring(0, Math.min(end, 80)).trim();
        return s.isEmpty() ? null : s;
    }

    /** 期望文档在命中列表中的排名（1-based；0=未命中） */
    private static int rankOf(List<String> expected, List<String> hits) {
        if (expected == null || expected.isEmpty()) {
            return hits != null && !hits.isEmpty() ? 1 : 0;
        }
        if (hits == null || hits.isEmpty()) {
            return 0;
        }
        for (String exp : expected) {
            if (exp == null) {
                continue;
            }
            int idx = hits.indexOf(exp);
            if (idx >= 0) {
                return idx + 1;
            }
        }
        return 0;
    }

    private static double round(double v) {
        return Math.round(v * 10000d) / 10000d;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
