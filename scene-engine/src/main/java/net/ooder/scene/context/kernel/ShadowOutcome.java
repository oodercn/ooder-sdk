package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ContextView;

/**
 * 一次影子比对的结果。
 *
 * <p>五种状态互斥且穷尽；{@link Kind#UNSUPPORTED} 是**显式可见的语义缺口**
 * （legacy 写入语义无法用新算子等价表达），不允许静默跳过。</p>
 */
public final class ShadowOutcome {

    public enum Kind {
        /** 内核未启用（mode=legacy），未做任何事。 */
        SKIPPED,
        /** 内核与 legacy 语义一致。 */
        MATCHED,
        /** 内核与 legacy 结果不一致（已告警，legacy 仍为权威）。 */
        MISMATCH,
        /** legacy 写入语义暂无等价算子（语义缺口，已计数）。 */
        UNSUPPORTED,
        /** 内核侧执行异常（已吞掉，不影响 legacy）。 */
        FAILED
    }

    private final Kind kind;
    private final String legacyLayer;
    private final String detail;
    private final ContextView kernelView;

    private ShadowOutcome(Kind kind, String legacyLayer, String detail, ContextView kernelView) {
        this.kind = kind;
        this.legacyLayer = legacyLayer;
        this.detail = detail;
        this.kernelView = kernelView;
    }

    public static ShadowOutcome skipped() {
        return new ShadowOutcome(Kind.SKIPPED, null, "kernel disabled", null);
    }

    public static ShadowOutcome matched(ContextView kernelView) {
        return new ShadowOutcome(Kind.MATCHED, null, null, kernelView);
    }

    public static ShadowOutcome mismatch(ContextView kernelView, String detail) {
        return new ShadowOutcome(Kind.MISMATCH, null, detail, kernelView);
    }

    public static ShadowOutcome unsupported(String legacyLayer, String reason) {
        return new ShadowOutcome(Kind.UNSUPPORTED, legacyLayer, reason, null);
    }

    public static ShadowOutcome failed(String detail) {
        return new ShadowOutcome(Kind.FAILED, null, detail, null);
    }

    public Kind kind() {
        return kind;
    }

    public String legacyLayer() {
        return legacyLayer;
    }

    public String detail() {
        return detail;
    }

    public ContextView kernelView() {
        return kernelView;
    }

    public boolean isMatched() {
        return kind == Kind.MATCHED;
    }

    @Override
    public String toString() {
        return "ShadowOutcome{" + kind + (legacyLayer == null ? "" : ", layer=" + legacyLayer)
                + (detail == null ? "" : ", " + detail) + '}';
    }
}
