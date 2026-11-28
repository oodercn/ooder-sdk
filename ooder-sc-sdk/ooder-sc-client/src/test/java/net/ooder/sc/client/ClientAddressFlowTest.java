package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2b 端到端接线单测（**内存 HTTP 桩，不需要中心/网络**）。
 *
 * <p>覆盖：五步接入 → 快照预热 → B2 拉取应用变更 → 精准失效 → L0 本地运算省回源 → 404 退回 TTL。</p>
 */
class ClientAddressFlowTest {

    // ==================== 内存 HTTP 桩 ====================

    private static final class FakeHttp implements ScHttp {

        private final List<String> calls = new CopyOnWriteArrayList<String>();
        private final Map<String, ScResponse> byPath = new ConcurrentHashMap<String, ScResponse>();
        private final Deque<ScResponse> changeQueue = new ArrayDeque<ScResponse>();
        private final AtomicInteger resolveCalls = new AtomicInteger();

        FakeHttp on(String path, ScResponse resp) {
            byPath.put(path, resp);
            return this;
        }

        FakeHttp enqueueChanges(ScResponse resp) {
            changeQueue.add(resp);
            return this;
        }

        int resolveCalls() {
            return resolveCalls.get();
        }

        boolean called(String pathPrefix) {
            for (String c : calls) {
                if (c.startsWith(pathPrefix)) {
                    return true;
                }
            }
            return false;
        }

        private ScResponse route(String method, String path, Map<String, Object> body, String bearer) {
            calls.add(path);
            String pure = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            if (pure.startsWith("/api/sc/app/resolve")) {
                resolveCalls.incrementAndGet();
            }
            if (pure.startsWith("/api/sc/app/address/changes")) {
                ScResponse q = changeQueue.poll();
                if (q != null) {
                    return q;
                }
            }
            ScResponse r = byPath.get(path);
            if (r != null) {
                return r;
            }
            r = byPath.get(pure);
            return r != null ? r : ScResponse.of(404, Collections.<String, Object>emptyMap());
        }

        @Override
        public ScResponse get(String path) {
            return route("GET", path, null, null);
        }

        @Override
        public ScResponse get(String path, java.util.Map<String, String> extraHeaders) {
            return route("GET", path, null, null);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            return route("POST", path, body, null);
        }

        @Override
        public ScResponse put(String path, Map<String, Object> body) {
            return route("PUT", path, body, null);
        }

        @Override
        public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
            return route(method, path, body, bearer);
        }

        @Override
        public ScStream stream(String path) {
            calls.add(path);
            // 本用例集刻意关闭 SSE（builder.sseEnabled(false)）⇒ 走 B2 轮询路径
            throw new IllegalStateException("SSE 已关闭（桩）");
        }
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static FakeHttp baseFake(ScResponse changesResponse) {
        return new FakeHttp()
                .on("/api/sc/node/register",
                        ScResponse.of(200, map("nodeId", "studio-9999", "status", "REGISTERED")))
                .on("/api/sc/node/studio-9999/activate",
                        ScResponse.of(200, map(
                                "agentAccount", map("accountId", "studio-9999", "credential", "acc_test"),
                                "bootstrap", map(
                                        "addressRev", 7L,
                                        "addressSnapshotPath", "/api/sc/app/address/snapshot",
                                        "addressChangesPath", "/api/sc/app/address/changes",
                                        "notifyChannels", List.of("changes", "heartbeat")))))
                .on("/api/sc/node/studio-9999/login",
                        ScResponse.of(200, map("sessionToken", "scs_test")))
                .on("/api/sc/app/address/snapshot",
                        ScResponse.of(200, map("rev", 7L, "count", 1, "addresses", List.of(
                                map("key", "studio-8104|fin.bank-statement|*",
                                        "nodeId", "studio-8104",
                                        "accountId", "fin.bank-statement",
                                        "webUrl", "http://10.0.0.14:8104",
                                        "status", "ONLINE")))))
                .on("/api/sc/app/resolve",
                        ScResponse.of(200, map("matched", true, "nodeId", "studio-8104",
                                "agentId", "fin.bank-statement", "matchedBy", "agentId")))
                .enqueueChanges(changesResponse);
    }

    private static SkillCenterClient newClient(FakeHttp http, long pollMs) {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125")
                .nodeName("studio-9999")
                .addressPollIntervalMs(pollMs)
                // 本用例集验证 B2/B3/B4 路径，故关闭 B1（SSE 由 ClientSseFlowTest 专测）
                .sseEnabled(false);
        return new DefaultSkillCenterClient(b, http);
    }

    // ==================== 用例 ====================

    @Test
    void start_performs_five_step_onboarding_and_primes_snapshot() {
        FakeHttp http = baseFake(ScResponse.of(200, map("rev", 7L, "count", 0, "changes", Collections.emptyList())));
        SkillCenterClient client = newClient(http, 60_000L);
        client.start();
        try {
            assertTrue(http.called("/api/sc/node/register"), "应注册");
            assertTrue(http.called("/api/sc/node/studio-9999/activate"), "应激活");
            assertTrue(http.called("/api/sc/node/studio-9999/login"), "应登录");
            assertTrue(http.called("/api/sc/app/address/snapshot"), "应预热快照");
            assertTrue(http.called("/api/sc/app/address/changes"), "应拉取变更（B2）");
            assertTrue(client.access().isLoggedIn());
            assertNotNull(client.bootstrap().get("addressRev"));
        } finally {
            client.close();
        }
    }

    @Test
    void resolve_uses_l0_local_derivation_without_calling_center() {
        FakeHttp http = baseFake(ScResponse.of(200, map("rev", 7L, "count", 0, "changes", Collections.emptyList())));
        SkillCenterClient client = newClient(http, 60_000L);
        client.start();
        try {
            ResolvedTarget t = client.directory().resolve(
                    AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
            assertNotNull(t);
            assertEquals("studio-8104", t.getNodeId());
            assertEquals("local-agent", t.getMatchedBy(), "应走 L0 本地运算");
            assertEquals(0, http.resolveCalls(), "本地命中不应回源中心");
        } finally {
            client.close();
        }
    }

    @Test
    void b2_change_invalidates_cache_and_forces_refetch() throws Exception {
        FakeHttp http = baseFake(ScResponse.of(200, map("rev", 7L, "count", 0, "changes", Collections.emptyList())));
        // 第二轮拉取：节点级变更 ⇒ 整节点失效
        http.enqueueChanges(ScResponse.of(200, map("rev", 9L, "count", 1, "changes", List.of(
                map("rev", 8L, "nodeId", "studio-8104", "accountId", "", "kind", "delete",
                        "key", "studio-8104|*|*")))));

        SkillCenterClient client = newClient(http, 80L);
        client.start();
        try {
            // 等订阅器应用变更
            waitUntil(() -> ((DefaultSkillCenterClient) client).diagnostics()
                    .get("appliedChanges") instanceof Long
                    && (Long) ((DefaultSkillCenterClient) client).diagnostics().get("appliedChanges") > 0L, 3_000L);

            ResolvedTarget t = client.directory().resolve(
                    AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
            assertNotNull(t, "失效后应回源并重新命中");
            assertEquals("agentId", t.getMatchedBy(), "应来自中心 resolve（非本地派生）");
            assertTrue(http.resolveCalls() >= 1, "失效后应发生回源");
        } finally {
            client.close();
        }
    }

    @Test
    void changes_404_falls_back_to_ttl_mode() {
        FakeHttp http = baseFake(ScResponse.of(404, Collections.<String, Object>emptyMap()));
        SkillCenterClient client = newClient(http, 60_000L);
        client.start();
        try {
            assertFalse(client.address().isPushEnabled(), "404 ⇒ 应为 TTL 兜底模式");
            assertEquals("[ttl]", client.address().activeChannels());
            // 地址仍可用（TTL 兜底不阻断）
            ResolvedTarget t = client.directory().resolve(
                    AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
            assertNotNull(t, "TTL 兜底模式下 L0 仍应可用");
        } finally {
            client.close();
        }
    }

    @Test
    void heartbeat_piggyback_triggers_pull() {
        FakeHttp http = baseFake(ScResponse.of(200, map("rev", 7L, "count", 0, "changes", Collections.emptyList())));
        http.on("/api/sc/node/studio-9999/heartbeat", ScResponse.of(200, map("addressRev", 11L)));
        http.enqueueChanges(ScResponse.of(200, map("rev", 11L, "count", 0, "changes", Collections.emptyList())));
        SkillCenterClient client = newClient(http, 60_000L);
        client.start();
        try {
            client.access().heartbeat();
            assertEquals(11L, client.address().currentRev(), "心跳捎带 rev 应被采纳");
        } finally {
            client.close();
        }
    }

    // ==================== 工具 ====================

    private interface Cond {
        boolean ok();
    }

    private static void waitUntil(Cond c, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (c.ok()) {
                return;
            }
            Thread.sleep(30L);
        }
        assertNull(null, "等待条件超时（" + timeoutMs + "ms）");
    }
}
