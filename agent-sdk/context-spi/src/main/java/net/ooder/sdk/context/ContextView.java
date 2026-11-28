package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 上下文视图（读结果 / 落盘载体的统一形态）。
 *
 * <p>不可变：构造时对 {@code values}/{@code refs} 做防御性拷贝。{@code version} 单调递增，
 * 用于乐观锁；{@code fingerprint} 是内容指纹，用于「内容未变则免写」与幂等判定。</p>
 *
 * <p>{@code layer} 允许为 {@code null} —— 仅出现在「地址不存在」的空视图上；
 * 已存在的视图必须带层（由 {@link MergeFunctions#apply} 从 {@link ContextDelta#layer()} 写入）。</p>
 */
public final class ContextView {

    /** 地址不存在时的版本号。 */
    public static final long NO_VERSION = 0L;

    private final ContextAddress address;
    private final ContextLayer layer;
    private final Map<String, Object> values;
    private final List<ContextRef> refs;
    private final long version;
    private final String fingerprint;
    private final boolean exists;

    public ContextView(ContextAddress address,
                       ContextLayer layer,
                       Map<String, Object> values,
                       List<ContextRef> refs,
                       long version,
                       String fingerprint,
                       boolean exists) {
        if (address == null) {
            throw new ContextContractException("view.address_null", "上下文视图缺少地址");
        }
        this.address = address;
        this.layer = layer;
        this.values = values == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(values));
        this.refs = refs == null
                ? Collections.<ContextRef>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(refs));
        this.version = version;
        this.fingerprint = fingerprint;
        this.exists = exists;
    }

    /** 地址不存在时的空视图。 */
    public static ContextView empty(ContextAddress address) {
        return new ContextView(address, null, Collections.<String, Object>emptyMap(),
                Collections.<ContextRef>emptyList(), NO_VERSION, null, false);
    }

    public ContextAddress address() {
        return address;
    }

    public ContextLayer layer() {
        return layer;
    }

    public Map<String, Object> values() {
        return values;
    }

    public List<ContextRef> refs() {
        return refs;
    }

    public long version() {
        return version;
    }

    public String fingerprint() {
        return fingerprint;
    }

    public boolean exists() {
        return exists;
    }

    public boolean has(String key) {
        return values.containsKey(key);
    }

    public Object get(String key) {
        return values.get(key);
    }

    /** 层归属；缺失时用调用方给定的层兜底。 */
    public ContextLayer layerOr(ContextLayer fallback) {
        return layer != null ? layer : fallback;
    }

    @Override
    public String toString() {
        return "ContextView{" + address.toUri() + ", layer=" + layer + ", version=" + version
                + ", exists=" + exists + ", keys=" + values.keySet() + ", refs=" + refs.size() + '}';
    }
}
