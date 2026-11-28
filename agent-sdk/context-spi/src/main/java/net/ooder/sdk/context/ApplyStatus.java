package net.ooder.sdk.context;

/**
 * 一次上下文迭代的结果状态。
 *
 * <p>四种状态互斥且穷尽；**没有任何一种表示「静默忽略」** —— 冲突与拒绝都必须被调用方看见。</p>
 */
public enum ApplyStatus {

    /** 已应用（发生了实际写入或版本推进）。 */
    APPLIED("applied"),

    /** 幂等重放：同一 {@code deltaId} 已处理过，未产生二次副作用。 */
    REPLAYED("replayed"),

    /** 乐观锁冲突：baseVersion 与当前版本不符，可重试。 */
    CONFLICT("conflict"),

    /** 被拒绝（fail-closed）：层↔算子不匹配、不变式被破坏、段级写语义不允许等，**未写入任何内容**。 */
    REJECTED("rejected");

    private final String code;

    ApplyStatus(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
