package net.ooder.sc.client.internal;

import net.ooder.sc.spi.address.AddressKeys;
import net.ooder.sc.spi.address.AddressResolverPort;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 地址缓存（**L0 倒排 + L1 正向 + L2 负缓存 + 版本位**）。
 *
 * <table border="1">
 *   <tr><th>层</th><th>内容</th><th>键</th><th>TTL</th></tr>
 *   <tr><td>L0</td><td>{@code agents}：agent → 承载节点</td><td>{@code nodeId|accountId}</td><td>随 rev / TTL</td></tr>
 *   <tr><td>L1</td><td>正向解析结果</td><td>{@code nodeId|accountId|capability}</td><td>30s</td></tr>
 *   <tr><td>L2</td><td>负缓存（确知无此地址）</td><td>同上</td><td>5s</td></tr>
 *   <tr><td>版本</td><td>{@code rev}（中心地址版本）</td><td>—</td><td>—</td></tr>
 * </table>
 *
 * <h3>★ 本地地址运算（省回源的关键）</h3>
 * <p>L0 由接入快照（{@code /address/snapshot}）与每次成功解析回填。当请求为
 * {@code nodeId+accountId(+capability)} 且 L0 已知该 agent 的承载节点时，
 * **可直接在本地得出目标**（{@code matchedBy=local-agent}）—— 因为 agent→node 的映射是"一本账"，
 * capability 只是该 agent 内的选择器。</p>
 *
 * <h3>失效语义</h3>
 * <p>按 {@code addrKey} **精准失效**（{@link #invalidateByChangeKey(String)}，
 * 口径 = {@link AddressKeys}）；仅在"事件无键明细"时才 {@link #invalidateAll()}。</p>
 */
public final class AgentAddressCache {

    /** L1/L2 条目。 */
    private static final class Entry {
        final ResolvedTarget target;   // null ⇒ 负缓存（MISS）
        final long at;
        final long ttlMs;

        Entry(ResolvedTarget target, long ttlMs) {
            this.target = target;
            this.at = System.currentTimeMillis();
            this.ttlMs = ttlMs;
        }

        boolean fresh() {
            return System.currentTimeMillis() - at < Math.max(500L, ttlMs);
        }
    }

    private final Map<String, Entry> cache = new ConcurrentHashMap<String, Entry>();
    /** L0 倒排：{@code nodeId|accountId} → agent 坐标（承载节点）。 */
    private final Map<String, ResolvedTarget> agents = new ConcurrentHashMap<String, ResolvedTarget>();

    private final long positiveTtlMs;
    private final long negativeTtlMs;
    private final boolean localAgentDerivation;

    private final AtomicLong hit = new AtomicLong();
    private final AtomicLong localHit = new AtomicLong();
    private final AtomicLong negativeHit = new AtomicLong();
    private final AtomicLong miss = new AtomicLong();
    private final AtomicLong fetch = new AtomicLong();
    private final AtomicLong fetchFailed = new AtomicLong();
    private final AtomicLong snapshotLoaded = new AtomicLong();
    private final AtomicLong invalidated = new AtomicLong();

    public AgentAddressCache(long positiveTtlMs, long negativeTtlMs) {
        this(positiveTtlMs, negativeTtlMs, true);
    }

    public AgentAddressCache(long positiveTtlMs, long negativeTtlMs, boolean localAgentDerivation) {
        this.positiveTtlMs = positiveTtlMs <= 0L ? 30_000L : positiveTtlMs;
        this.negativeTtlMs = negativeTtlMs <= 0L ? 5_000L : negativeTtlMs;
        this.localAgentDerivation = localAgentDerivation;
    }

    /** 查询结果类型（把"未命中"与"命中但为负"区分开）。 */
    public enum Lookup {
        /** 命中正向。 */
        HIT,
        /** 命中负缓存（确知无此地址）。 */
        NEGATIVE,
        /** 未命中/已过期 —— 需要回源。 */
        MISS
    }

    // ==================== L1 / L2 ====================

    public Lookup lookup(String key, ResolvedTarget[] out) {
        Entry e = cache.get(key);
        if (e == null || !e.fresh()) {
            miss.incrementAndGet();
            return Lookup.MISS;
        }
        if (e.target == null) {
            negativeHit.incrementAndGet();
            return Lookup.NEGATIVE;
        }
        hit.incrementAndGet();
        out[0] = e.target;
        return Lookup.HIT;
    }

    /** 本地地址运算（L0）：{@code nodeId+accountId(+capability)} 且 agent 承载节点已知时，直接得出目标。 */
    public ResolvedTarget deriveLocal(AgentAddress addr) {
        if (!localAgentDerivation || addr == null || !addr.hasNode() || !addr.hasAccount()) {
            return null;
        }
        ResolvedTarget agent = agents.get(addr.getNodeId() + "|" + addr.getAccountId());
        if (agent == null || !agent.isOnline()) {
            return null;
        }
        // 该 agent 的承载节点已知 ⇒ 目标节点即为其承载节点（capability 只是 agent 内的选择器）
        ResolvedTarget t = ResolvedTarget.raw(addr.key(), agent.getNodeId(), addr.getAccountId(),
                addr.hasCapability() ? addr.getCapability() : null, agent.getWebUrl(),
                "local-agent", agent.getRev(), agent.getStatus());
        if (!t.isDeliverable()) {
            return null;
        }
        localHit.incrementAndGet();
        cache.put(addr.key(), new Entry(t, positiveTtlMs));
        return t;
    }

    public void putHit(String key, ResolvedTarget target) {
        if (target == null) {
            return;
        }
        cache.put(key, new Entry(target, positiveTtlMs));
        // 解析成功 ⇒ 回填 L0（agent → 承载节点）
        if (key != null && target.getNodeId() != null && target.getAccountId() != null) {
            agents.put(target.getNodeId() + "|" + target.getAccountId(), target);
        }
    }

    public void putMiss(String key) {
        cache.put(key, new Entry(null, negativeTtlMs));
    }

    // ==================== 快照（接入预热） ====================

    /**
     * 灌入地址快照。
     *
     * @param rows 快照行（{@code {key,nodeId,accountId,webUrl,status}}）
     * @param rev  快照对应的中心地址版本
     * @return 实际灌入条数
     */
    public int loadSnapshot(List<Map<String, Object>> rows, long rev) {
        if (rows == null) {
            return 0;
        }
        int n = 0;
        for (Map<String, Object> r : rows) {
            if (r == null) {
                continue;
            }
            String nodeId = str(r.get("nodeId"));
            String accountId = str(r.get("accountId"));
            if (nodeId == null || accountId == null) {
                continue;
            }
            ResolvedTarget t = ResolvedTarget.raw(str(r.get("key")) == null
                            ? nodeId + "|" + accountId + "|*" : str(r.get("key")),
                    nodeId, accountId, null, str(r.get("webUrl")), "snapshot", rev, str(r.get("status")));
            agents.put(nodeId + "|" + accountId, t);
            cache.put(nodeId + "|" + accountId + "|*", new Entry(t, positiveTtlMs));
            n++;
        }
        if (n > 0) {
            snapshotLoaded.addAndGet(n);
        }
        return n;
    }

    /** L0 已知 agent 数。 */
    public int agentCount() {
        return agents.size();
    }

    // ==================== 失效 ====================

    /** 精准失效（单键）。 */
    public void invalidate(String key) {
        if (key != null && cache.remove(key) != null) {
            invalidated.incrementAndGet();
        }
    }

    /**
     * 按**变更键**失效（通知回调的唯一入口）。
     *
     * <p>口径见 {@link AddressKeys}：agent 级变更 ⇒ 该 agent 的全部能力键失效；
     * 节点级变更 ⇒ 该节点全部地址失效（含 L0）。</p>
     *
     * @return 失效条目数
     */
    public int invalidateByChangeKey(String changeKey) {
        if (changeKey == null || changeKey.trim().isEmpty()) {
            invalidateAll();
            return 0;
        }
        int n = 0;
        for (String k : new ArrayList<String>(cache.keySet())) {
            if (AddressKeys.matches(k, changeKey)) {
                cache.remove(k);
                n++;
            }
        }
        for (String k : new ArrayList<String>(agents.keySet())) {
            // L0 键为 nodeId|accountId ⇒ 用 agent 级形态参与匹配
            if (AddressKeys.matches(k + "|*", changeKey)) {
                agents.remove(k);
                n++;
            }
        }
        if (n > 0) {
            invalidated.addAndGet(n);
        }
        return n;
    }

    /** 全量失效（仅在"变更事件无键明细"时使用）。 */
    public void invalidateAll() {
        int n = cache.size() + agents.size();
        cache.clear();
        agents.clear();
        if (n > 0) {
            invalidated.addAndGet(n);
        }
    }

    // ==================== 统计 ====================

    public void countFetch() {
        fetch.incrementAndGet();
    }

    public void countFetchFailed() {
        fetchFailed.incrementAndGet();
    }

    /** 扩展统计（含本地派生命中、快照、失效）。 */
    public Stats statsEx() {
        return new Stats(hit.get(), localHit.get(), negativeHit.get(), miss.get(),
                fetch.get(), fetchFailed.get(), cache.size(), agents.size(),
                snapshotLoaded.get(), invalidated.get());
    }

    public AddressResolverPort.CacheStats stats() {
        return new AddressResolverPort.CacheStats(
                hit.get() + localHit.get(), miss.get(), negativeHit.get(),
                fetch.get(), fetchFailed.get(), cache.size());
    }

    public int size() {
        return cache.size();
    }

    /** 详细统计快照（SDK 自有；{@code toString} 供接入自检打印）。 */
    public static final class Stats {
        private final long hit;
        private final long localHit;
        private final long negativeHit;
        private final long miss;
        private final long fetch;
        private final long fetchFailed;
        private final int size;
        private final int agents;
        private final long snapshotLoaded;
        private final long invalidated;

        Stats(long hit, long localHit, long negativeHit, long miss, long fetch, long fetchFailed,
              int size, int agents, long snapshotLoaded, long invalidated) {
            this.hit = hit;
            this.localHit = localHit;
            this.negativeHit = negativeHit;
            this.miss = miss;
            this.fetch = fetch;
            this.fetchFailed = fetchFailed;
            this.size = size;
            this.agents = agents;
            this.snapshotLoaded = snapshotLoaded;
            this.invalidated = invalidated;
        }

        public long getHit() {
            return hit;
        }

        public long getLocalHit() {
            return localHit;
        }

        public long getNegativeHit() {
            return negativeHit;
        }

        public long getMiss() {
            return miss;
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

        public int getAgents() {
            return agents;
        }

        public long getSnapshotLoaded() {
            return snapshotLoaded;
        }

        public long getInvalidated() {
            return invalidated;
        }

        /** 命中率（含本地派生；分母 = hit + localHit + negativeHit + miss）。 */
        public double hitRatio() {
            long total = hit + localHit + negativeHit + miss;
            return total == 0L ? 0.0d : (double) (hit + localHit + negativeHit) / (double) total;
        }

        @Override
        public String toString() {
            return "Stats{cache=" + size + ", agents=" + agents + ", hit=" + hit + ", localHit=" + localHit
                    + ", negativeHit=" + negativeHit + ", miss=" + miss + ", fetch=" + fetch
                    + ", fetchFailed=" + fetchFailed + ", snapshot=" + snapshotLoaded
                    + ", invalidated=" + invalidated
                    + ", hitRatio=" + String.format("%.3f", hitRatio()) + '}';
        }
    }

    private static String str(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
