package net.ooder.sdk.context;

/**
 * 上下文契约违例异常。
 *
 * <p>用于「结构性违规」——即调用方违反契约（缺算子、层/算子不匹配、地址非法、不变式被破坏等）。
 * 该异常表示**代码缺陷**，不是可恢复的业务状态；可恢复状态（乐观锁冲突、幂等重放）用
 * {@link ApplyStatus} 表达，不抛异常。</p>
 *
 * <p>{@code code} 为稳定的机器可读标识（如 {@code I3}、{@code I7}、{@code address.key_null}），
 * 供门禁与告警聚合使用，不随文案变化。</p>
 */
public class ContextContractException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final String code;

    public ContextContractException(String code, String message) {
        super(message);
        this.code = code;
    }

    public ContextContractException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
