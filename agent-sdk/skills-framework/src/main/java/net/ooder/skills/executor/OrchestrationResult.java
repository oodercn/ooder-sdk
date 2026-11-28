package net.ooder.skills.executor;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ S3-二期 三-1(2026-10-07)：**一轮编排结果**（编排族契约的出参载体）。
 *
 * <p>与 {@link OrchestrationRequest} 同因：纯 JDK 类型，不引用任何层的私有类型
 * （见该类注释的依赖方向说明）。</p>
 */
public final class OrchestrationResult implements Serializable {

    private static final long serialVersionUID = 1L;

    private final boolean handled;
    private final String text;
    private final String failureReason;
    private final Map<String, Object> metadata;

    private OrchestrationResult(boolean handled, String text, String failureReason,
                                Map<String, Object> metadata) {
        this.handled = handled;
        this.text = text;
        this.failureReason = failureReason;
        this.metadata = metadata == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
    }

    /** 已被本编排体受理（返回给用户的可读文本见 {@link #text()}）。 */
    public static OrchestrationResult handled(String text, Map<String, Object> metadata) {
        return new OrchestrationResult(true, text, null, metadata);
    }

    public static OrchestrationResult handled(String text) {
        return handled(text, null);
    }

    /** 未被受理（调用方按"零死局"回退到其他链路）；{@code reason} 为可读原因。 */
    public static OrchestrationResult notHandled(String reason) {
        return new OrchestrationResult(false, null, reason, null);
    }

    public boolean isHandled() {
        return handled;
    }

    /** 用户可见文本（仅 {@code handled=true} 时有意义）。 */
    public String text() {
        return text;
    }

    /** 未受理原因（仅 {@code handled=false} 时有意义）。 */
    public String failureReason() {
        return failureReason;
    }

    /** 元数据（各层自行解释；契约不解读）。 */
    public Map<String, Object> metadata() {
        return metadata;
    }

    @Override
    public String toString() {
        return handled ? "OrchestrationResult{handled, textLen=" + (text == null ? 0 : text.length()) + "}"
                : "OrchestrationResult{notHandled: " + failureReason + "}";
    }
}
