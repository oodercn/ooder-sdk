package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.SkillCenterClient;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * ★ §32：**注册必须上报能力串**（"无损接管"的前提）· 2026-10-13
 *
 * <p>中心 {@code upsertNode} 对 {@code SC_NODE.CAPABILITIES} 是
 * {@code CAPABILITIES=VALUES(CAPABILITIES)} —— **无条件覆盖**（无 {@code COALESCE}，与
 * {@code SC_SKILL} 不同）⇒ 注册不送会**清空**线上能力列；送错则**改写**能力串
 * （§31 实测：{@code ROUTE_AGENT} 的线上值由 {@code ooder-rad} 插件按配置产出，与 SDK 角色表不同）。</p>
 */
class RegisterCapabilitiesFlowTest {

    /** 只关心 {@code POST /api/sc/node/register} 的请求体。 */
    private static final class Recorder implements ScHttp {

        private final List<Map<String, Object>> bodies = new ArrayList<Map<String, Object>>();

        Map<String, Object> first() {
            return bodies.get(0);
        }

        @Override
        public ScResponse get(String path) {
            throw new UnsupportedOperationException("本用例不应走 GET: " + path);
        }

        @Override
        public ScResponse get(String path, java.util.Map<String, String> extraHeaders) {
            throw new UnsupportedOperationException("本用例不应走 GET: " + path);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            bodies.add(body);
            Map<String, Object> ok = new LinkedHashMap<String, Object>();
            ok.put("nodeId", body == null ? null : body.get("nodeId"));
            ok.put("status", "REGISTERED");
            return ScResponse.of(200, ok);
        }

        @Override
        public ScResponse put(String path, Map<String, Object> body) {
            throw new UnsupportedOperationException("本用例不应走 PUT: " + path);
        }

        @Override
        public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
            bodies.add(body);
            Map<String, Object> ok = new LinkedHashMap<String, Object>();
            ok.put("nodeId", body == null ? null : body.get("nodeId"));
            ok.put("status", "REGISTERED");
            return ScResponse.of(200, ok);
        }

        @Override
        public ScStream stream(String path) {
            throw new UnsupportedOperationException("本用例不应建流");
        }
    }

    private static SkillCenterClient client(Recorder http, String role, String capabilities) {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125").nodeName("it-node")
                .role(role).peerType(role).sseEnabled(false);
        if (capabilities != null) {
            b = b.capabilities(capabilities);
        }
        return new DefaultSkillCenterClient(b, http);
    }

    @Test
    void register_sends_role_table_capabilities_by_default() {
        Recorder http = new Recorder();
        client(http, "MCP_AGENT", null).access().register();

        assertEquals(List.of("mcp-server", "bpm-engine", "process-management"),
                http.first().get("capabilities"),
                "未显式配置 ⇒ 按角色表推导（**绝不为空** ⇒ 不会清空中心 CAPABILITIES 列）");
    }

    @Test
    void register_sends_explicit_capabilities_verbatim() {
        Recorder http = new Recorder();
        // ★ 无损接管场景：ROUTE_AGENT 在线上由 ooder-rad 插件按配置产出该串
        client(http, "ROUTE_AGENT", "rad-studio,nlp-engine,design-service").access().register();

        assertEquals(List.of("rad-studio", "nlp-engine", "design-service"),
                http.first().get("capabilities"),
                "显式配置优先 ⇒ 接管后能力串与既有生产者一致（不改写线上值）");
    }

    @Test
    void register_never_sends_empty_capabilities_even_for_unknown_role() {
        Recorder http = new Recorder();
        client(http, "NOT_A_ROLE", null).access().register();

        Object caps = http.first().get("capabilities");
        assertFalse(caps == null, "★ 绝不能不发（否则中心会清空 CAPABILITIES）");
        assertEquals(List.of("vfs-service", "file-management"), caps, "未知角色 ⇒ 回落默认值");
    }
}
