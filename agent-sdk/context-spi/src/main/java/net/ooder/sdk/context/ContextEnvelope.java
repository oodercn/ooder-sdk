package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 上下文信封：三轴同构的唯一载体（对话轮次轴 / 流程执行轴 / 协同轴）。
 *
 * <p>一次跨轴传递 = 一个信封；信封内的所有增量必须共享同一 {@code correlationId}
 * （不变式 I5 的信封级校验），据此可反查三轴全景。</p>
 */
public final class ContextEnvelope {

    private final String envelopeId;
    private final ContextScope scope;
    private final List<ContextDelta> deltas;
    private final long at;

    private ContextEnvelope(String envelopeId, ContextScope scope, List<ContextDelta> deltas, long at) {
        if (envelopeId == null || envelopeId.trim().isEmpty()) {
            throw new ContextContractException("envelope.id_blank", "信封缺少 envelopeId");
        }
        if (scope == null) {
            throw new ContextContractException("envelope.scope_null", "信封缺少作用域");
        }
        if (deltas == null || deltas.isEmpty()) {
            throw new ContextContractException("envelope.empty", "信封不含任何增量");
        }
        List<ContextDelta> copy = new ArrayList<>(deltas.size());
        for (ContextDelta delta : deltas) {
            if (delta == null) {
                throw new ContextContractException("envelope.delta_null", "信封含空增量");
            }
            if (!scope.correlationId().equals(delta.scope().correlationId())) {
                throw new ContextContractException("I5",
                        "信封内增量 correlationId 不一致: " + delta.scope().correlationId()
                                + " != " + scope.correlationId());
            }
            copy.add(delta);
        }
        this.envelopeId = envelopeId.trim();
        this.scope = scope;
        this.deltas = Collections.unmodifiableList(copy);
        this.at = at;
    }

    public static ContextEnvelope of(String envelopeId, ContextScope scope, List<ContextDelta> deltas, long at) {
        return new ContextEnvelope(envelopeId, scope, deltas, at);
    }

    public static ContextEnvelope of(ContextScope scope, List<ContextDelta> deltas) {
        String id = "env_" + MergeFunctions.sha256Hex(
                scope.correlationId() + "|" + deltas.size() + "|"
                        + scope.conversationId() + "|" + scope.processInstId() + "|" + scope.taskId());
        return new ContextEnvelope(id, scope, deltas, System.currentTimeMillis());
    }

    public String envelopeId() {
        return envelopeId;
    }

    public ContextScope scope() {
        return scope;
    }

    public List<ContextDelta> deltas() {
        return deltas;
    }

    public long at() {
        return at;
    }

    @Override
    public String toString() {
        return "ContextEnvelope{" + envelopeId + ", corr=" + scope.correlationId()
                + ", deltas=" + deltas.size() + '}';
    }
}
