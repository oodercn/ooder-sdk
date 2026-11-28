package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 知识库评测运行记录 —— 命中率 / 相似度回归 + 低分文档标记。
 *
 * <p>触发方式仅两种：{@code manual}（人工手动跑）与 {@code post_ingest}（入库后触发）。
 * **禁止自动调度**（设计约束 §6），避免并发覆盖。
 * 设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2 / §2.5.2。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public class KbEvalRun {

    public static final String STATE_RUNNING = "RUNNING";
    public static final String STATE_DONE = "DONE";
    public static final String STATE_FAILED = "FAILED";

    public static final String TRIGGER_MANUAL = "manual";
    public static final String TRIGGER_POST_INGEST = "post_ingest";

    /** 运行 ID（UUID） */
    private String runId;

    /** 被评测知识库 */
    private String kbId;

    /** 测试用例 */
    private List<KbEvalCase> cases;

    /** 指标：{@code {hitRate@1, hitRate@3, avgSimilarity, lowScoreDocs:[docId]}} */
    private Map<String, Object> metrics;

    /** 状态：RUNNING / DONE / FAILED */
    private String state = STATE_RUNNING;

    /** 触发方式：manual / post_ingest */
    private String trigger = TRIGGER_MANUAL;

    /** 创建时间 */
    private long createdAt;

    /** 完成时间 */
    private long finishedAt;

    /** 失败原因（state=FAILED 时） */
    private String error;

    public KbEvalRun() {
        this.createdAt = System.currentTimeMillis();
    }

    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }

    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }

    public List<KbEvalCase> getCases() { return cases; }
    public void setCases(List<KbEvalCase> cases) { this.cases = cases; }

    public Map<String, Object> getMetrics() { return metrics; }
    public void setMetrics(Map<String, Object> metrics) { this.metrics = metrics; }

    public String getState() { return state; }
    public void setState(String state) { this.state = state; }

    public String getTrigger() { return trigger; }
    public void setTrigger(String trigger) { this.trigger = trigger; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getFinishedAt() { return finishedAt; }
    public void setFinishedAt(long finishedAt) { this.finishedAt = finishedAt; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
}
