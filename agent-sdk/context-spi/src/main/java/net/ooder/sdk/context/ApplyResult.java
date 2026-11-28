package net.ooder.sdk.context;

/**
 * 上下文迭代结果。
 *
 * <p>{@link #view()} 是**结果视图**：{@code APPLIED}/{@code REPLAYED} 时为写入后的视图，
 * {@code CONFLICT}/{@code REJECTED} 时为当前（未变更的）视图。{@link #detail()} 在非成功状态下
 * 给出机器可读原因，供告警聚合与门禁断言。</p>
 */
public final class ApplyResult {

    private final ApplyStatus status;
    private final ContextView view;
    private final String detail;

    private ApplyResult(ApplyStatus status, ContextView view, String detail) {
        this.status = status;
        this.view = view;
        this.detail = detail;
    }

    public static ApplyResult applied(ContextView view) {
        return new ApplyResult(ApplyStatus.APPLIED, view, null);
    }

    public static ApplyResult replayed(ContextView view) {
        return new ApplyResult(ApplyStatus.REPLAYED, view, "delta already applied");
    }

    public static ApplyResult conflict(ContextView view, String detail) {
        return new ApplyResult(ApplyStatus.CONFLICT, view, detail);
    }

    public static ApplyResult rejected(ContextView view, String detail) {
        return new ApplyResult(ApplyStatus.REJECTED, view, detail);
    }

    public ApplyStatus status() {
        return status;
    }

    public ContextView view() {
        return view;
    }

    public String detail() {
        return detail;
    }

    /** 是否产生了有效结果（已应用或幂等重放）。 */
    public boolean isOk() {
        return status == ApplyStatus.APPLIED || status == ApplyStatus.REPLAYED;
    }

    @Override
    public String toString() {
        return "ApplyResult{" + status + (detail == null ? "" : ", " + detail) + '}';
    }
}
