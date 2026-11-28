package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文增量包（唯一合法的写入单元）。
 *
 * <p>把「上下文更新」从副作用升级为一等公民：任何写入都必须是一个 {@code ContextDelta}，
 * 且必须显式声明 {@link MergeOp}、层归属、作用域与责任主体。</p>
 *
 * <p>必填项（缺一即构造失败，对应不变式 I1/I2/I5）：{@code deltaId}、{@code address}、
 * {@code layer}、{@code op}、{@code scope}（含 correlationId）、{@code owner}、{@code reason}。</p>
 */
public final class ContextDelta {

    /** 表示「不做乐观锁校验」的哨兵值。做读-改-写的调用方**必须**显式给出 baseVersion。 */
    public static final long ANY_VERSION = -1L;

    private final String deltaId;
    private final ContextAddress address;
    private final ContextLayer layer;
    private final MergeOp op;
    private final ContextScope scope;
    private final String owner;
    private final String reason;
    private final Map<String, Object> payload;
    private final List<ContextRef> refs;
    private final long baseVersion;
    private final long at;
    private final long ttlMs;
    private final String traceId;

    private ContextDelta(Builder builder) {
        // 层↔算子矩阵是契约的根本，最先校验（fail-fast）
        ContextLayer resolvedLayer = require(builder.layer, "layer");
        MergeOp resolvedOp = require(builder.op, "op");
        if (!resolvedLayer.allows(resolvedOp)) {
            throw new ContextContractException("I2",
                    "算子 " + resolvedOp + " 不允许用于层 " + resolvedLayer
                            + "（允许: " + resolvedLayer.allowedOps() + "）");
        }
        this.layer = resolvedLayer;
        this.op = resolvedOp;

        this.deltaId = requireText(builder.deltaId, "deltaId");
        this.address = require(builder.address, "address");
        this.scope = require(builder.scope, "scope");
        this.owner = requireText(builder.owner, "owner");
        this.reason = requireText(builder.reason, "reason");
        this.payload = builder.payload == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(builder.payload));
        this.refs = builder.refs == null
                ? Collections.<ContextRef>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(builder.refs));
        this.baseVersion = builder.baseVersion;
        this.at = builder.at;
        this.ttlMs = builder.ttlMs;
        this.traceId = builder.traceId;
    }

    private static <T> T require(T value, String field) {
        if (value == null) {
            throw new ContextContractException("delta." + field + "_null", "增量包缺少必填项: " + field);
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new ContextContractException("delta." + field + "_blank", "增量包缺少必填项: " + field);
        }
        return value.trim();
    }

    public static Builder builder() {
        return new Builder();
    }

    public String deltaId() {
        return deltaId;
    }

    public ContextAddress address() {
        return address;
    }

    public ContextLayer layer() {
        return layer;
    }

    public MergeOp op() {
        return op;
    }

    public ContextScope scope() {
        return scope;
    }

    public String owner() {
        return owner;
    }

    public String reason() {
        return reason;
    }

    public Map<String, Object> payload() {
        return payload;
    }

    public List<ContextRef> refs() {
        return refs;
    }

    public long baseVersion() {
        return baseVersion;
    }

    public long at() {
        return at;
    }

    public long ttlMs() {
        return ttlMs;
    }

    public String traceId() {
        return traceId;
    }

    /** 是否声明了乐观锁基线。 */
    public boolean hasVersionExpectation() {
        return baseVersion != ANY_VERSION;
    }

    /** 便于日志/审计的单行摘要。 */
    public String describe() {
        return "[" + op.code() + "/" + layer.key() + "] " + address.toUri()
                + " by " + owner + " reason=" + reason + " corr=" + scope.correlationId();
    }

    /**
     * 派生幂等键：同一作用域 + 地址 + 算子 + 载荷/引用 → 同一 deltaId。
     *
     * <p>调用方也可显式给出 deltaId；使用本方法时，重复提交相同内容会被识别为
     * {@link ApplyStatus#REPLAYED} 而不产生二次副作用。</p>
     */
    public static String deriveDeltaId(ContextScope scope,
                                       ContextAddress address,
                                       ContextLayer layer,
                                       MergeOp op,
                                       Map<String, Object> payload,
                                       List<ContextRef> refs) {
        if (scope == null || address == null || layer == null || op == null) {
            throw new ContextContractException("delta.derive_missing",
                    "派生 deltaId 需要 scope/address/layer/op 全部非空");
        }
        StringBuilder canonical = new StringBuilder();
        canonical.append("corr=").append(scope.correlationId())
                .append("|conv=").append(scope.conversationId())
                .append("|pid=").append(scope.processInstId())
                .append("|aid=").append(scope.activityInstId())
                .append("|task=").append(scope.taskId())
                .append("|addr=").append(address.toUri())
                .append("|layer=").append(layer.key())
                .append("|op=").append(op.code())
                .append("|fp=").append(MergeFunctions.fingerprint(payload, refs));
        return "dlt_" + MergeFunctions.sha256Hex(canonical.toString());
    }

    public static final class Builder {
        private String deltaId;
        private ContextAddress address;
        private ContextLayer layer;
        private MergeOp op;
        private ContextScope scope;
        private String owner;
        private String reason;
        private Map<String, Object> payload;
        private List<ContextRef> refs;
        private long baseVersion = ANY_VERSION;
        private long at = System.currentTimeMillis();
        private long ttlMs = 0L;
        private String traceId;

        public Builder deltaId(String deltaId) {
            this.deltaId = deltaId;
            return this;
        }

        public Builder address(ContextAddress address) {
            this.address = address;
            return this;
        }

        public Builder layer(ContextLayer layer) {
            this.layer = layer;
            return this;
        }

        public Builder op(MergeOp op) {
            this.op = op;
            return this;
        }

        public Builder scope(ContextScope scope) {
            this.scope = scope;
            return this;
        }

        public Builder owner(String owner) {
            this.owner = owner;
            return this;
        }

        public Builder reason(String reason) {
            this.reason = reason;
            return this;
        }

        public Builder payload(Map<String, Object> payload) {
            // 防御性拷贝：后续 put(...) 不得改动调用方的 Map
            this.payload = payload == null ? null : new LinkedHashMap<>(payload);
            return this;
        }

        public Builder put(String key, Object value) {
            if (this.payload == null) {
                this.payload = new LinkedHashMap<>();
            }
            this.payload.put(key, value);
            return this;
        }

        public Builder refs(List<ContextRef> refs) {
            this.refs = refs;
            return this;
        }

        public Builder addRef(ContextRef ref) {
            if (this.refs == null) {
                this.refs = new ArrayList<>();
            }
            this.refs.add(ref);
            return this;
        }

        public Builder baseVersion(long baseVersion) {
            this.baseVersion = baseVersion;
            return this;
        }

        public Builder at(long at) {
            this.at = at;
            return this;
        }

        public Builder ttlMs(long ttlMs) {
            this.ttlMs = ttlMs;
            return this;
        }

        public Builder traceId(String traceId) {
            this.traceId = traceId;
            return this;
        }

        /** 未显式给出 deltaId 时按内容派生（幂等）。 */
        public Builder deriveId() {
            this.deltaId = deriveDeltaId(scope, address, layer, op, payload, refs);
            return this;
        }

        public ContextDelta build() {
            return new ContextDelta(this);
        }
    }
}
