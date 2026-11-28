package net.ooder.sc.spi.address;

import java.util.List;

/**
 * ★ 寻址端口（**唯一"投给谁"入口**，契约层）。
 *
 * <p>语义（对齐契约 §13.4，六态运算）：</p>
 * <ul>
 *   <li>{@link #resolve(AgentAddress)} —— **P0 未命中不回退**（不静默换目标），返回 {@code null}；</li>
 *   <li>{@link #resolveCandidates(AgentAddress)} —— P2–P4 的候选集（组播/择一）；</li>
 *   <li>本地缓存优先（L0 倒排 + L1 正向 + L2 负缓存），仅在未命中/版本落后时回源中心；</li>
 *   <li>中心不可达 ⇒ <b>不阻断</b>：TTL 兜底，必要时返回已缓存结果或 {@code null}。</li>
 * </ul>
 *
 * <p><b>红线</b>：实现方（{@code ooder-sc-client}）是**唯一实现**；
 * 消费方不得在本地自建目录作为权威（禁止第二寻址口）。</p>
 */
public interface AddressResolverPort {

    /**
     * 解析唯一目标。
     *
     * @return 命中返回目标；**未命中返回 {@code null}**（调用方须显式处理，不得静默回退）
     */
    ResolvedTarget resolve(AgentAddress addr);

    /**
     * 解析候选集（P2/P3/P4；也兼容 P0/P1 —— 此时集合至多 1 条）。
     */
    List<ResolvedTarget> resolveCandidates(AgentAddress addr);

    /**
     * 精准失效（供 {@link AddressNotifyPort} 回调使用）。
     *
     * @param addressKey {@link AgentAddress#key()}
     */
    void invalidate(String addressKey);

    /**
     * 全量失效（仅在"变更事件无键明细"时使用；日常应走 {@link #invalidate(String)}）。
     */
    void invalidateAll();

    /** 缓存统计（可观测：命中/未命中/回源/当前条数）。 */
    CacheStats stats();

    /** 缓存统计快照。 */
    final class CacheStats {
        private final long hit;
        private final long miss;
        private final long negativeHit;
        private final long fetch;
        private final long fetchFailed;
        private final int size;

        public CacheStats(long hit, long miss, long negativeHit, long fetch, long fetchFailed, int size) {
            this.hit = hit;
            this.miss = miss;
            this.negativeHit = negativeHit;
            this.fetch = fetch;
            this.fetchFailed = fetchFailed;
            this.size = size;
        }

        public long getHit() {
            return hit;
        }

        public long getMiss() {
            return miss;
        }

        public long getNegativeHit() {
            return negativeHit;
        }

        public long getFetch() {
            return fetch;
        }

        public long getFetchFailed() {
            return fetchFailed;
        }

        public int getSize() {
            return size;
        }

        /** 命中率（分母为 hit+negativeHit+miss）。 */
        public double hitRatio() {
            long total = hit + negativeHit + miss;
            return total == 0L ? 0.0d : (double) (hit + negativeHit) / (double) total;
        }

        @Override
        public String toString() {
            return "CacheStats{hit=" + hit + ", negativeHit=" + negativeHit + ", miss=" + miss
                    + ", fetch=" + fetch + ", fetchFailed=" + fetchFailed
                    + ", size=" + size + ", hitRatio=" + String.format("%.3f", hitRatio()) + '}';
        }
    }
}
