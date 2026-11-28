package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2c：**B1（SSE 推送）端到端单测** —— 用可注入的 {@link ScStream} 回放帧，无需真实网络。
 *
 * <p>覆盖：SSE 建流成功 ⇒ 进入推送模式；推送帧应用（精准失效 + 回源）；
 * SSE 不可用 ⇒ 回退 B2 轮询；只读 hello 帧只对账 rev 不失效。</p>
 */
class ClientSseFlowTest {

    // ==================== 内存桩 ====================

    private static final class FakeStream implements ScStream {
        private final List<Map<String, Object>> frames;
        private volatile boolean closed;

        FakeStream(List<Map<String, Object>> frames) {
            this.frames = frames;
        }

        @Override
        public void consume(Consumer<Map<String, Object>> onEvent) throws Exception {
            for (Map<String, Object> f : frames) {
                if (closed) {
                    return;
                }
                onEvent.accept(f);
            }
            // 真实 SSE 建连后会一直阻塞（直到服务端 timeout 或本地 close）；
            // 桩同样阻塞，避免"流瞬间结束 ⇒ 立即降级"的竞态。
            while (!closed) {
                Thread.sleep(20L);
            }
        }

        @Override
        public void close() {
            closed = true;
        }

        boolean isClosed() {
            return closed;
        }
    }

    private static final class Fake implements ScHttp {
        private final Map<String, ScResponse> byPath = new ConcurrentHashMap<String, ScResponse>();
        private final List<String> calls = new CopyOnWriteArrayList<String>();
        private final AtomicInteger resolveCalls = new AtomicInteger();
        private volatile ScStream stream;
        private volatile boolean streamAvailable = true;

        Fake on(String path, ScResponse r) {
            byPath.put(path, r);
            return this;
        }

        Fake withStream(ScStream s) {
            this.stream = s;
            return this;
        }

        Fake withoutStream() {
            this.streamAvailable = false;
            return this;
        }

        int resolveCalls() {
            return resolveCalls.get();
        }

        private ScResponse route(String path) {
            calls.add(path);
            String pure = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
            if (pure.startsWith("/api/sc/app/resolve")) {
                resolveCalls.incrementAndGet();
            }
            ScResponse r = byPath.get(path);
            if (r == null) {
                r = byPath.get(pure);
            }
            return r != null ? r : ScResponse.of(404, Collections.<String, Object>emptyMap());
        }

        @Override
        public ScResponse get(String path) {
            return route(path);
        }

        @Override
        public ScResponse get(String path, java.util.Map<String, String> extraHeaders) {
            return route(path);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            return route(path);
        }

        @Override
        public ScResponse put(String path, Map<String, Object> body) {
            return route(path);
        }

        @Override
        public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
            return route(path);
        }

        @Override
        public ScStream stream(String path) {
            calls.add(path);
            if (!streamAvailable) {
                throw new IllegalStateException("SSE 不可用（桩）");
            }
            return stream == null ? new FakeStream(Collections.<Map<String, Object>>emptyList()) : stream;
        }
    }

    // ==================== 工具 ====================

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static Fake baseFake() {
        return new Fake()
                .on("/api/sc/node/register",
                        ScResponse.of(200, map("nodeId", "studio-9999", "status", "REGISTERED")))
                .on("/api/sc/node/studio-9999/activate",
                        ScResponse.of(200, map("agentAccount", map("accountId", "studio-9999", "credential", "acc_test"),
                                "bootstrap", map("addressRev", 7L,
                                "addressSnapshotPath", "/api/sc/app/address/snapshot",
                                "addressChangesPath", "/api/sc/app/address/changes",
                                "addressStreamPath", "/api/sc/app/address/stream"))))
                .on("/api/sc/node/studio-9999/login", ScResponse.of(200, map("sessionToken", "scs_x")))
                .on("/api/sc/app/address/snapshot",
                        ScResponse.of(200, map("rev", 7L, "count", 1, "addresses", List.of(
                                map("key", "studio-8104|fin.bank-statement|*",
                                        "nodeId", "studio-8104",
                                        "accountId", "fin.bank-statement",
                                        "webUrl", "http://10.0.0.14:8104",
                                        "status", "ONLINE")))))
                .on("/api/sc/app/address/changes",
                        ScResponse.of(200, map("rev", 7L, "count", 0, "changes", Collections.emptyList())))
                .on("/api/sc/app/resolve",
                        ScResponse.of(200, map("matched", true, "nodeId", "studio-8104",
                                "agentId", "fin.bank-statement", "matchedBy", "agentId")));
    }

    private static SkillCenterClient newClient(Fake http) {
        return new DefaultSkillCenterClient(SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125")
                .nodeName("studio-9999")
                .addressPollIntervalMs(60_000L), http);
    }

    // ==================== 用例 ====================

    @Test
    void sse_available_enters_push_mode() throws Exception {
        Fake http = baseFake().withStream(new FakeStream(Collections.<Map<String, Object>>emptyList()));
        SkillCenterClient client = newClient(http);
        client.start();
        try {
            assertTrue(http.calls.contains("/api/sc/app/address/stream"), "应尝试建 SSE 流");
            assertEquals("[sse,changes,heartbeat]", client.address().activeChannels());
            assertTrue(client.address().isPushEnabled());
        } finally {
            client.close();
        }
    }

    @Test
    void sse_frame_invalidates_and_forces_refetch() throws Exception {
        // 帧：节点级变更（accountId 空）⇒ 整节点失效
        FakeStream frames = new FakeStream(List.of(
                map("rev", 9L, "nodeId", "studio-8104", "accountId", "", "kind", "delete",
                        "key", "studio-8104|*|*")));
        Fake http = baseFake().withStream(frames);
        SkillCenterClient client = newClient(http);
        client.start();
        try {
            waitUntil(() -> ((DefaultSkillCenterClient) client).diagnostics()
                    .get("appliedChanges") instanceof Long
                    && (Long) ((DefaultSkillCenterClient) client).diagnostics().get("appliedChanges") > 0L, 3_000L);

            ResolvedTarget t = client.directory().resolve(
                    AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
            assertNotNull(t, "失效后应回源重新命中");
            assertEquals("agentId", t.getMatchedBy(), "应来自中心 resolve（非本地派生）");
            assertTrue(http.resolveCalls() >= 1, "推送触发的失效应导致回源");
        } finally {
            client.close();
        }
    }

    @Test
    void hello_frame_only_reconciles_rev() throws Exception {
        FakeStream frames = new FakeStream(Collections.singletonList(
                map("rev", 12L, "since", 7L, "subscribers", 1)));
        Fake http = baseFake().withStream(frames);
        SkillCenterClient client = newClient(http);
        client.start();
        try {
            waitUntil(() -> client.address().currentRev() >= 12L, 3_000L);
            // hello 不触发失效 ⇒ 本地派生仍命中（不回源）
            ResolvedTarget t = client.directory().resolve(
                    AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement"));
            assertNotNull(t);
            assertEquals("local-agent", t.getMatchedBy(), "hello 帧不应造成失效");
            assertEquals(0, http.resolveCalls());
        } finally {
            client.close();
        }
    }

    @Test
    void sse_unavailable_falls_back_to_polling() throws Exception {
        Fake http = baseFake().withoutStream();
        SkillCenterClient client = newClient(http);
        client.start();
        try {
            assertEquals("[changes,heartbeat]", client.address().activeChannels(), "应回退 B2 轮询");
            assertFalse(((DefaultSkillCenterClient) client).diagnostics()
                    .get("channels").toString().contains("sse"));
        } finally {
            client.close();
        }
    }

    /**
     * ★ 回归：`close()` **不得被 SSE 长连接读阻塞**。
     *
     * <p>真实端到端曾暴露死锁：`stop()` 持订阅器监视器调用 `disconnect()`（等待读线程退出），
     * 而读线程退出时又需要该监视器 ⇒ 互等（线程转储已证）。修复为"锁外关闭 + 先关输入流"。</p>
     */
    @Test
    void close_returns_promptly_with_active_sse_stream() throws Exception {
        BlockingStream stream = new BlockingStream();
        Fake http = baseFake().withStream(stream);
        SkillCenterClient client = newClient(http);
        client.start();
        long t0 = System.currentTimeMillis();
        client.close();
        long cost = System.currentTimeMillis() - t0;
        assertTrue(cost < 3_000L, "close() 不应被 SSE 读阻塞（实测曾死锁），实际 " + cost + "ms");
        assertTrue(stream.isClosed(), "close() 应关闭流（打断阻塞读）");
    }

    /** consume 阻塞直到 close()（模拟真实 SSE 长连接）。 */
    private static final class BlockingStream implements ScStream {
        private final java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        private volatile boolean closed;

        @Override
        public void consume(Consumer<Map<String, Object>> onEvent) throws Exception {
            gate.await();
        }

        @Override
        public void close() {
            closed = true;
            gate.countDown();
        }

        boolean isClosed() {
            return closed;
        }
    }

    private interface Cond {
        boolean ok();
    }

    private static void waitUntil(Cond c, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (c.ok()) {
                return;
            }
            Thread.sleep(25L);
        }
        org.junit.jupiter.api.Assertions.fail("等待条件超时（" + timeoutMs + "ms）");
    }
}
