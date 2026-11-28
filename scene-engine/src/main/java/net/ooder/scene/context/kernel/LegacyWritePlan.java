package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.MergeOp;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * legacy 写入的等价改写计划。
 *
 * <p>把「legacy 的一次整层写入」翻译为「新模型的哪个地址、哪个算子、什么载荷、
 * 以及等价语义下的期望结果」。影子比对即以 {@link #expectedValues()} /
 * {@link #expectedRefs()} 作为对照，因此比对是**严格**的（键集合 + 值 + 引用数）。</p>
 *
 * <p>{@link #expressible()} 为 false 时，{@link #reason()} 必须给出可读原因，
 * 由调用方记为语义缺口，不允许静默跳过。</p>
 */
public final class LegacyWritePlan {

    private final boolean expressible;
    private final String reason;
    private final String legacyLayer;
    private final ContextLayer layer;
    private final MergeOp op;
    private final ContextAddress address;
    private final Map<String, Object> payload;
    private final List<ContextRef> refs;
    private final Map<String, Object> expectedValues;
    private final List<ContextRef> expectedRefs;
    private final long seq;

    private LegacyWritePlan(boolean expressible,
                            String reason,
                            String legacyLayer,
                            ContextLayer layer,
                            MergeOp op,
                            ContextAddress address,
                            Map<String, Object> payload,
                            List<ContextRef> refs,
                            Map<String, Object> expectedValues,
                            List<ContextRef> expectedRefs,
                            long seq) {
        this.expressible = expressible;
        this.reason = reason;
        this.legacyLayer = legacyLayer;
        this.layer = layer;
        this.op = op;
        this.address = address;
        this.payload = payload == null ? Collections.<String, Object>emptyMap() : payload;
        this.refs = refs == null ? Collections.<ContextRef>emptyList() : refs;
        this.expectedValues = expectedValues == null ? Collections.<String, Object>emptyMap() : expectedValues;
        this.expectedRefs = expectedRefs == null ? Collections.<ContextRef>emptyList() : expectedRefs;
        this.seq = seq;
    }

    static LegacyWritePlan of(String legacyLayer,
                              ContextLayer layer,
                              MergeOp op,
                              ContextAddress address,
                              Map<String, Object> payload,
                              List<ContextRef> refs,
                              long seq) {
        return new LegacyWritePlan(true, null, legacyLayer, layer, op, address,
                payload, refs, payload, refs, seq);
    }

    static LegacyWritePlan notExpressible(String legacyLayer, ContextLayer layer, String reason) {
        return new LegacyWritePlan(false, reason, legacyLayer, layer, null, null, null, null, null, null, -1L);
    }

    public boolean expressible() {
        return expressible;
    }

    public String reason() {
        return reason;
    }

    public String legacyLayer() {
        return legacyLayer;
    }

    public ContextLayer layer() {
        return layer;
    }

    public MergeOp op() {
        return op;
    }

    public ContextAddress address() {
        return address;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    public List<ContextRef> refs() {
        return refs;
    }

    public Map<String, Object> expectedValues() {
        return expectedValues;
    }

    public List<ContextRef> expectedRefs() {
        return expectedRefs;
    }

    /** L4 追加序号；{@code -1} 表示非追加型。 */
    public long seq() {
        return seq;
    }

    /** 等价语义下的期望视图（严格比对基准）。 */
    public ContextView expectedView() {
        return new ContextView(address, layer, new LinkedHashMap<>(expectedValues), expectedRefs, 0L, null, true);
    }

    /**
     * 把改写计划装配为增量包（唯一写入单元）。
     *
     * <p>影子比对与内核权威写入共用此装配，保证两条路径产生的增量完全一致。</p>
     */
    public ContextDelta toDelta(String processInstId, String activityId) {
        if (!expressible) {
            throw new ContextContractException("plan.not_expressible",
                    "不可表达的 legacy 层无法装配增量: " + legacyLayer + " — " + reason);
        }
        return ContextDelta.builder()
                .address(address)
                .layer(layer)
                .op(op)
                .scope(LegacyLayerBridge.shadowScope(processInstId, activityId))
                .owner(LegacyLayerBridge.OWNER)
                .reason("等价改写: legacy " + legacyLayer + " 层写入"
                        + (seq > 0 ? " (seq=" + seq + ")" : ""))
                .payload(payload)
                .refs(refs)
                .deriveId()
                .build();
    }

    @Override
    public String toString() {
        return expressible
                ? "LegacyWritePlan{" + legacyLayer + " → " + layer + '/' + op + " @ " + address.toUri()
                        + (seq > 0 ? " seq=" + seq : "") + '}'
                : "LegacyWritePlan{UNSUPPORTED " + legacyLayer + ": " + reason + '}';
    }
}
