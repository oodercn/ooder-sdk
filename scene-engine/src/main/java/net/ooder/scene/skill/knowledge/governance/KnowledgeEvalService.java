package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbEvalCase;
import net.ooder.scene.skill.knowledge.KbEvalRun;

import java.util.List;
import java.util.Map;

/**
 * 知识库评测服务 —— 测试集抽样 → 检索回测 → 命中率/低分报告 → 缺口标记（T4-1）。
 *
 * <p>为什么需要单独一层：知识库只有「能检索」是不够的，必须能回答
 * <b>「检索到底准不准、哪些文档永远检索不到」</b>——否则补充/重构知识只能靠体感。
 * 本服务把这件事固化为<b>可复跑、可比较</b>的运行记录（{@link KbEvalRun}）。</p>
 *
 * <p><b>触发方式仅两种</b>（设计约束 §6，禁止自动调度，避免并发覆盖）：</p>
 * <ul>
 *   <li>{@link KbEvalRun#TRIGGER_MANUAL} —— 人工/接口手动跑</li>
 *   <li>{@link KbEvalRun#TRIGGER_POST_INGEST} —— 入库后触发（发布活动调用）</li>
 * </ul>
 *
 * <p><b>两段式 API</b>：既是「一次跑完」的便捷入口 {@link #run(String, int, String)}，
 * 也把 5 个阶段拆成独立方法，供 {@code kb-eval-pipeline} 流程按活动逐个驱动
 * （抽查用例 / 补边界用例 / 检索回测 / 汇总报告 / 缺口标记）。</p>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2 / §2.5.2。</p>
 *
 * @author ooder
 * @since 2.4 (T4-1)
 */
public interface KnowledgeEvalService {

    /** 评测报告中的指标键：命中率@1 */
    String METRIC_HIT_RATE_1 = "hitRate@1";
    /** 评测报告中的指标键：命中率@3 */
    String METRIC_HIT_RATE_3 = "hitRate@3";
    /** 评测报告中的指标键：平均相似度 */
    String METRIC_AVG_SIMILARITY = "avgSimilarity";
    /** 评测报告中的指标键：低分/未命中期望文档（去重） */
    String METRIC_LOW_SCORE_DOCS = "lowScoreDocs";
    /** 评测报告中的指标键：用例数 */
    String METRIC_CASE_COUNT = "caseCount";

    /**
     * 一次跑完：抽样 → 检索回测 → 汇总报告 → 缺口标记，并持久化 {@link KbEvalRun}。
     *
     * @param kbId    被评测知识库
     * @param limit   用例上限（&lt;=0 取默认 20）
     * @param trigger {@link KbEvalRun#TRIGGER_MANUAL} / {@link KbEvalRun#TRIGGER_POST_INGEST}；空值按 manual
     * @return 运行记录（state=DONE 或 FAILED；FAILED 时 {@code error} 必带原因）
     */
    KbEvalRun run(String kbId, int limit, String trigger);

    /**
     * 新建一次运行并落盘（state=RUNNING）—— 供 {@code kb-eval-pipeline} 按活动分段落盘使用。
     *
     * @return 新运行记录（runId 已生成）
     */
    KbEvalRun startRun(String kbId, String trigger);

    /** 保存运行记录（流程逐活动驱动时，每个活动结束调用一次）。 */
    void saveRun(KbEvalRun run);

    /**
     * 阶段 1：抽样生成测试用例。
     *
     * <p>口径：以文档标题为问题、文档自身为期望命中（标题即用户最可能的检索式）；
     * 文档无标题时取正文首句。知识库为空返回空列表（调用方须显式留痕，不得当成"通过"）。</p>
     */
    List<KbEvalCase> sampleCases(String kbId, int limit);

    /** 阶段 2：补边界用例 —— 对未被抽样覆盖的文档追加用例（低频文档必抽）。 */
    List<KbEvalCase> genBoundaryCases(String kbId, List<KbEvalCase> existing, int limit);

    /** 阶段 3：逐条检索回测，写 {@code hitDocIds/hitRank/similarity/passed}（不改库，不落命中日志）。 */
    KbEvalRun retrieveTest(KbEvalRun run, int topK);

    /** 阶段 4：汇总指标（hitRate@1/@3、avgSimilarity、lowScoreDocs）写回 {@code run.metrics}。 */
    KbEvalRun scoreReport(KbEvalRun run);

    /**
     * 阶段 5：缺口标记 —— 未命中用例登记为知识缺口（按 query+scene 幂等聚合）。
     *
     * @return 本次登记/命中的缺口数；无缺口服务可用时返回 0 并留痕
     */
    int gapMark(KbEvalRun run);

    /** 按 ID 取运行记录。 */
    KbEvalRun findRun(String runId);

    /** 某知识库的运行记录（按时间倒序）。 */
    List<KbEvalRun> listRuns(String kbId);

    /** 全部运行记录（按时间倒序）。 */
    List<KbEvalRun> listAllRuns();

    /** 某知识库最近一次运行（无则 null）。 */
    KbEvalRun latestRun(String kbId);

    /** 运行记录 → 可序列化视图（供 REST 输出，避免直接暴露内部用例明细时体积过大）。 */
    Map<String, Object> toView(KbEvalRun run, boolean withCases);
}
