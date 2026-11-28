package net.ooder.sc.client.internal;

import net.ooder.sc.spi.address.AddressKeys;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2b：地址缓存（L0 本地运算 / L1 正向 / L2 负缓存 / 精准失效）单测。
 */
class AgentAddressCacheTest {

    private static List<Map<String, Object>> snapshot() {
        List<Map<String, Object>> rows = new ArrayList<Map<String, Object>>();
        Map<String, Object> r = new LinkedHashMap<String, Object>();
        r.put("key", "studio-8104|fin.bank-statement|*");
        r.put("nodeId", "studio-8104");
        r.put("accountId", "fin.bank-statement");
        r.put("webUrl", "http://10.0.0.14:8104");
        r.put("status", "ONLINE");
        rows.add(r);
        return rows;
    }

    @Test
    void snapshot_primes_l0_and_enables_local_derivation() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        assertEquals(1, cache.loadSnapshot(snapshot(), 7L));
        assertEquals(1, cache.agentCount());

        // P0（node+account+capability）⇒ 本地可算（capability 只是 agent 内选择器）
        ResolvedTarget t = cache.deriveLocal(
                AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
        assertNotNull(t);
        assertEquals("studio-8104", t.getNodeId());
        assertEquals("local-agent", t.getMatchedBy());
        assertEquals("http://10.0.0.14:8104", t.getWebUrl());
        assertEquals(1L, cache.statsEx().getLocalHit());
    }

    @Test
    void offline_agent_is_not_derived_locally() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        List<Map<String, Object>> rows = snapshot();
        rows.get(0).put("status", "OFFLINE");
        cache.loadSnapshot(rows, 7L);
        assertNull(cache.deriveLocal(AgentAddress.of("studio-8104", "fin.bank-statement", "x")));
    }

    @Test
    void node_level_change_invalidates_whole_node_including_l0() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        cache.loadSnapshot(snapshot(), 7L);
        assertNotNull(cache.deriveLocal(AgentAddress.of("studio-8104", "fin.bank-statement", "x")));

        int n = cache.invalidateByChangeKey(AddressKeys.node("studio-8104"));
        assertEquals(0, cache.agentCount());
        assertNull(cache.deriveLocal(AgentAddress.of("studio-8104", "fin.bank-statement", "x")));
        assertTrue(n >= 1, "应至少失效 L0 条目");

        // 其它节点不受影响
        cache.loadSnapshot(snapshot(), 7L);
        cache.invalidateByChangeKey(AddressKeys.node("studio-8108"));
        assertEquals(1, cache.agentCount());
    }

    @Test
    void agent_level_change_invalidates_only_that_agent() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        cache.loadSnapshot(snapshot(), 7L);
        int n = cache.invalidateByChangeKey(AddressKeys.agent("studio-8104", "fin.bank-statement"));
        assertEquals(0, cache.agentCount());
        assertTrue(n >= 1);
    }

    @Test
    void negative_cache_is_consulted_and_expires() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        String key = AgentAddress.of("studio-8104", "fin.x", "x").key();
        cache.putMiss(key);
        ResolvedTarget[] out = new ResolvedTarget[1];
        assertEquals(AgentAddressCache.Lookup.NEGATIVE, cache.lookup(key, out));
        assertNull(out[0]);
        cache.invalidate(key);
        assertEquals(AgentAddressCache.Lookup.MISS, cache.lookup(key, out));
    }

    @Test
    void successful_resolve_backfills_l0() {
        AgentAddressCache cache = new AgentAddressCache(30_000L, 5_000L);
        AgentAddress addr = AgentAddress.of("studio-8014", "fin.voucher", "voucher");
        cache.putHit(addr.key(), ResolvedTarget.of(addr, "studio-8014", "fin.voucher",
                "http://10.0.0.14:8014", "agentId", 9L));
        assertEquals(1, cache.agentCount());
        assertNotNull(cache.deriveLocal(AgentAddress.of("studio-8014", "fin.voucher", "other")));
    }

}
