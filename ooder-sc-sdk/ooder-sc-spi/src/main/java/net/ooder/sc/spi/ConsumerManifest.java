package net.ooder.sc.spi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * ★ 消费端接入声明（{@code consumer.yaml} 的代码形态，契约层，零依赖）。
 *
 * <p>目的：把"接入合规"从口头约定变为**可声明、可自检、可门禁**（对应门禁 G8/G9）。</p>
 *
 * <pre>
 * consumer:
 *   consumerId: studio-8104
 *   subscribes: [address, skills, scenes]
 *   cache:  { ttlMs: 30000, negativeTtlMs: 5000, persist: true }
 *   degrade:{ mode: best-effort }
 * </pre>
 */
public final class ConsumerManifest {

    /** 可订阅面。 */
    public static final Set<String> KNOWN_SCOPES;

    static {
        Set<String> s = new LinkedHashSet<String>();
        s.add("address");
        s.add("skills");
        s.add("scenes");
        s.add("kb");
        s.add("nodes");
        Collections.unmodifiableSet(s);
        KNOWN_SCOPES = s;
    }

    private final String consumerId;
    private final Set<String> subscribes;
    private final long cacheTtlMs;
    private final long cacheNegativeTtlMs;
    private final boolean persist;
    private final String degradeMode;
    private final String addressingSource;
    private final String strategy;

    private ConsumerManifest(Builder b) {
        this.consumerId = b.consumerId;
        this.subscribes = Collections.unmodifiableSet(new LinkedHashSet<String>(b.subscribes));
        this.cacheTtlMs = b.cacheTtlMs;
        this.cacheNegativeTtlMs = b.cacheNegativeTtlMs;
        this.persist = b.persist;
        this.degradeMode = b.degradeMode;
        this.addressingSource = b.addressingSource;
        this.strategy = b.strategy;
    }

    public static Builder builder(String consumerId) {
        return new Builder(consumerId);
    }

    public String getConsumerId() {
        return consumerId;
    }

    public Set<String> getSubscribes() {
        return subscribes;
    }

    public long getCacheTtlMs() {
        return cacheTtlMs;
    }

    public long getCacheNegativeTtlMs() {
        return cacheNegativeTtlMs;
    }

    public boolean isPersist() {
        return persist;
    }

    public String getDegradeMode() {
        return degradeMode;
    }

    public String getAddressingSource() {
        return addressingSource;
    }

    public String getStrategy() {
        return strategy;
    }

    /**
     * 自检（启动期调用；返回空列表 = 合规）。
     *
     * <p>判据对应门禁：<b>G9 缓存存在</b>（声明了 subscribes 就必须有缓存口径）、
     * 订阅面取值合法、{@code consumerId} 非空。</p>
     */
    public List<String> validate() {
        List<String> errs = new ArrayList<String>();
        if (consumerId == null || consumerId.trim().isEmpty()) {
            errs.add("consumerId 必填");
        }
        for (String scope : subscribes) {
            if (!KNOWN_SCOPES.contains(scope)) {
                errs.add("subscribes 含未知面: " + scope + "（合法: " + KNOWN_SCOPES + "）");
            }
        }
        if (!subscribes.isEmpty() && cacheTtlMs <= 0L) {
            errs.add("声明了 subscribes 但 cacheTtlMs<=0 ⇒ 违反 G9（缓存存在）");
        }
        if (cacheNegativeTtlMs <= 0L) {
            errs.add("cacheNegativeTtlMs 必须为正（防穿透）");
        }
        if (degradeMode != null && !"best-effort".equals(degradeMode) && !"fail-fast".equals(degradeMode)) {
            errs.add("degrade.mode 仅支持 best-effort / fail-fast，实际=" + degradeMode);
        }
        return errs;
    }

    @Override
    public String toString() {
        return "ConsumerManifest{id=" + consumerId + ", subscribes=" + subscribes
                + ", ttlMs=" + cacheTtlMs + ", negTtlMs=" + cacheNegativeTtlMs
                + ", persist=" + persist + ", degrade=" + degradeMode + '}';
    }

    /** 可变构造器。 */
    public static final class Builder {
        private final String consumerId;
        private final Set<String> subscribes = new LinkedHashSet<String>();
        private long cacheTtlMs = 30_000L;
        private long cacheNegativeTtlMs = 5_000L;
        private boolean persist = true;
        private String degradeMode = "best-effort";
        private String addressingSource = "agents.yaml";
        private String strategy = "SINGLE";

        private Builder(String consumerId) {
            this.consumerId = consumerId;
        }

        public Builder subscribe(String... scopes) {
            if (scopes != null) {
                for (String s : scopes) {
                    if (s != null && !s.trim().isEmpty()) {
                        this.subscribes.add(s.trim());
                    }
                }
            }
            return this;
        }

        public Builder cacheTtlMs(long v) {
            this.cacheTtlMs = v;
            return this;
        }

        public Builder cacheNegativeTtlMs(long v) {
            this.cacheNegativeTtlMs = v;
            return this;
        }

        public Builder persist(boolean v) {
            this.persist = v;
            return this;
        }

        public Builder degradeMode(String v) {
            this.degradeMode = v;
            return this;
        }

        public Builder addressingSource(String v) {
            this.addressingSource = v;
            return this;
        }

        public Builder strategy(String v) {
            this.strategy = v;
            return this;
        }

        public ConsumerManifest build() {
            return new ConsumerManifest(this);
        }
    }
}
