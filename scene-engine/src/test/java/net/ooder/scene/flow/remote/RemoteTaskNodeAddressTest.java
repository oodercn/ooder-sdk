package net.ooder.scene.flow.remote;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11（按节点寻址派发）：{@link RemoteTaskAdapter} 的**按调用指定节点基址**回归用例。
 *
 * <p>用 JDK {@code HttpServer} 起一个本地点，验证：</p>
 * <ol>
 *   <li>{@code submit(..., baseUrlOverride)} 打到**该基址**（而非全局 base）；</li>
 *   <li>{@code status(taskId, baseUrlOverride)} 同样打该基址；</li>
 *   <li>无基址且全局未配置 ⇒ 显式 {@code REMOTE_NOT_CONFIGURED}（不静默）；</li>
 *   <li>{@link RemoteAgentTaskWatcher} 台账**持久化并恢复** {@code baseUrl}（重启后轮询仍打对节点）。</li>
 * </ol>
 */
class RemoteTaskNodeAddressTest {

    @Test
    @DisplayName("NODE-1 submit/status 使用 baseUrlOverride 指定的节点地址")
    void submitAndStatusUseOverrideBase() throws Exception {
        List<String> paths = new CopyOnWriteArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            paths.add(ex.getRequestURI().getPath());
            String p = ex.getRequestURI().getPath();
            String body;
            if (p.endsWith("/submit")) {
                body = "{\"taskId\":\"t-1\",\"state\":\"ACCEPTED\"}";
            } else if (p.endsWith("/status")) {
                body = "{\"state\":\"COMPLETED\",\"progress\":1.0}";
            } else {
                body = "{}";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        server.start();
        int port = server.getAddress().getPort();
        String nodeBase = "http://127.0.0.1:" + port;
        try {
            RemoteTaskAdapter adapter = newAdapter("");   // 全局 base 为空（未配置）

            RemoteTaskAdapter.Handle h = adapter.submit("act-1", "agent-x", null,
                    new HashMap<>(), new HashMap<>(), new HashMap<>(), 1000, nodeBase);
            assertEquals("t-1", h.getTaskId());

            RemoteTaskAdapter.Status st = adapter.status("t-1", nodeBase);
            assertNotNull(st);
            assertEquals("COMPLETED", st.getState());

            assertTrue(paths.contains("/api/agent/task/submit"), "应命中节点 submit 端点: " + paths);
            assertTrue(paths.contains("/api/agent/task/t-1/status"), "应命中节点 status 端点: " + paths);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("NODE-2 无 override 且全局未配置 ⇒ 显式 REMOTE_NOT_CONFIGURED")
    void noOverrideNoGlobalFailsExplicitly() throws Exception {
        RemoteTaskAdapter adapter = newAdapter("");
        RemoteTaskAdapter.RemoteCallException ex = assertThrows(
                RemoteTaskAdapter.RemoteCallException.class,
                () -> adapter.submit("act", "agent", null, new HashMap<>(), new HashMap<>(), new HashMap<>(), 1000));
        assertEquals("REMOTE_NOT_CONFIGURED", ex.getCode());
    }

    @Test
    @DisplayName("NODE-3 看护台账持久化并恢复 baseUrl（重启后仍按节点轮询）")
    void watcherLedgerCarriesBaseUrl() throws Exception {
        java.nio.file.Path dir = Files.createTempDirectory("sc-watch-test");
        try {
            RemoteAgentTaskWatcher w1 = newWatcher(dir.toString());
            w1.register("t-x", "pi-1", "act-1", 60_000L, "http://10.0.0.9:8106");
            assertEquals(1, w1.pendingCount());

            // 模拟重启：新实例从台账恢复
            RemoteAgentTaskWatcher w2 = newWatcher(dir.toString());
            assertEquals(1, w2.pendingCount(), "重启后应从台账恢复待回填项");
            List<java.util.Map<String, Object>> snap = w2.snapshot();
            assertEquals(1, snap.size());
            assertEquals("http://10.0.0.9:8106", snap.get(0).get("baseUrl"),
                    "台账必须携带节点基址，否则重启后轮询会打错节点");
        } finally {
            deleteQuietly(dir);
        }
    }

    // ==================== 辅助 ====================

    private static RemoteTaskAdapter newAdapter(String globalBase) throws Exception {
        RemoteTaskAdapter a = new RemoteTaskAdapter();
        set(a, "baseUrl", globalBase);
        set(a, "source", "test");
        set(a, "connectTimeout", 2000);
        set(a, "submitTimeout", 2000);
        set(a, "pollTimeout", 2000);
        set(a, "defaultTimeoutMs", 5000L);
        return a;
    }

    private static RemoteAgentTaskWatcher newWatcher(String dataDir) throws Exception {
        RemoteAgentTaskWatcher w = new RemoteAgentTaskWatcher();
        set(w, "dataDir", dataDir);
        set(w, "watchEnabled", false);          // start() 仍会 recoverFromLedger，但不启动轮询线程
        set(w, "maxPending", 1000);
        w.start();                              // 初始化 ledgerFile（+ 恢复台账）
        return w;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static void deleteQuietly(java.nio.file.Path dir) {
        try (java.util.stream.Stream<java.nio.file.Path> s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignore) {
                    // 忽略
                }
            });
        } catch (Exception ignore) {
            // 忽略
        }
    }
}
