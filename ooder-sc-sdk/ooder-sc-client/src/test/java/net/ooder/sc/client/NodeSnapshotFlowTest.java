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
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S3：**节点快照（{@code nodes()}）门面单测**（内存 HTTP 桩，无需中心）。
 *
 * <p>覆盖：端点、方法、**令牌口径（appClient 静态令牌，非 sessionToken）**、行解析、
 * 单节点便捷取、**读面不依赖登录**、非 2xx / 鉴权失败 / 形态不符一律**空列表且不外抛**；
 * 以及 ★§29 **读面探活**（失败可见、不阻断接入、无令牌不噪声）。</p>
 */
class NodeSnapshotFlowTest {

    // ==================== 记录型 HTTP 桩（与 UplinkFlowTest 同范式） ====================

    /**
     * 记录型桩。
     *
     * <p>{@code staticToken} 用于**模拟 {@code ScTransport} 的 appClient 令牌注入**：
     * 真实实现里 {@code get(path)} = {@code exchange(..., staticToken)}。桩据此记录 bearer，
     * 从而可断言"读面送的是 **app 令牌**"这一**易错点**（送错即中心 JDS_AUTH_FAILED）。</p>
     */
    private static final class Fake implements ScHttp {

        private final String staticToken;
        private final List<String> records = new ArrayList<String>();
        private final Map<String, ScResponse> responses = new ConcurrentHashMap<String, ScResponse>();

        Fake(String staticToken) {
            this.staticToken = staticToken;
        }

        Fake on(String method, String path, ScResponse r) {
            responses.put(method + " " + path, r);
            return this;
        }

        private ScResponse route(String method, String path, Map<String, Object> body, String bearer) {
            records.add(method + " " + path + " bearer=" + bearer);
            ScResponse r = responses.get(method + " " + path);
            if (r == null) {
                r = ScResponse.of(200, map("ok", Boolean.TRUE));
            }
            return r;
        }

        List<String> records() {
            return records;
        }

        @Override
        public ScResponse get(String path) {
            return route("GET", path, null, staticToken);
        }

        @Override
        public ScResponse get(String path, java.util.Map<String, String> extraHeaders) {
            return route("GET", path, null, staticToken);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            return route("POST", path, body, staticToken);
        }

        @Override
        public ScResponse put(String path, Map<String, Object> body) {
            return route("PUT", path, body, staticToken);
        }

        @Override
        public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
            return route(method, path, body, bearer);
        }

        @Override
        public ScStream stream(String path) {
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

    /** 未登录即可用的客户端（读面不依赖登录）。 */
    private static SkillCenterClient appClient(Fake http, String appToken) {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125").nodeName("it-node").sseEnabled(false);
        if (appToken != null) {
            b = b.token(appToken);
        }
        return new DefaultSkillCenterClient(b, http);
    }

    // ==================== 用例 ====================

    @Test
    void nodes_uses_appclient_static_token_not_session_token() {
        Fake http = new Fake("app_tok").on("GET", "/api/sc/app/nodes",
                ScResponse.of(200, map("count", 2, "nodes", List.of(
                        map("nodeId", "n-8120", "loadActive", 2, "loadCpu", 10, "loadMem", 30),
                        map("nodeId", "n-8121", "loadActive", 0)))));
        // ★ 刻意**不登录**：appClient 读面凭静态令牌即可（若实现依赖 sessionToken 就会暴露）
        SkillCenterClient c = appClient(http, "app_tok");

        List<Map<String, Object>> nodes = c.nodes().nodes();

        assertEquals(1, http.records().size(), "应仅 1 次请求");
        assertEquals("GET /api/sc/app/nodes bearer=app_tok", http.records().get(0),
                "★ 读面必须送 **app 令牌**：送 sessionToken 会被中心 JDS_AUTH_FAILED 静默吞成空表");
        assertEquals(2, nodes.size());
        assertEquals("n-8120", nodes.get(0).get("nodeId"));
        assertEquals(2, nodes.get(0).get("loadActive"), "原始行须原样透出（不解释、不加权）");
        // 便捷取：命中 ⇒ 同一行；未命中/空参 ⇒ null
        assertEquals("n-8121", c.nodes().node("n-8121").get("nodeId"));
        assertNull(c.nodes().node("n-9999"), "未命中应返回 null");
        assertNull(c.nodes().node("  "), "空参应返回 null");
        assertNull(c.nodes().node(null), "null 入参应返回 null");
    }

    @Test
    void nodes_without_app_token_sends_no_header_and_stays_empty() {
        // 未配置 app 令牌 ⇒ 不带头（对齐 ScTransport 口径）；中心侧会拒绝，SDK 归一为空
        Fake http = new Fake(null).on("GET", "/api/sc/app/nodes",
                ScResponse.of(401, map("ok", Boolean.FALSE, "errorCode", "TOKEN_REQUIRED")));
        SkillCenterClient c = appClient(http, null);

        assertTrue(c.nodes().nodes().isEmpty(), "无令牌被拒 ⇒ 空列表（best-effort，不外抛）");
        assertEquals("GET /api/sc/app/nodes bearer=null", http.records().get(0),
                "未配置令牌时不应捏造 Authorization 头");
    }

    @Test
    void nodes_best_effort_on_auth_failure_error_or_malformed_body() {
        // ① 令牌类型错（中心 JDS_AUTH_FAILED）⇒ 空列表，不外抛 —— 这正是"送错令牌"的失败形态
        SkillCenterClient jds = appClient(new Fake("session_like").on("GET", "/api/sc/app/nodes",
                ScResponse.of(403, map("ok", Boolean.FALSE, "errorCode", "JDS_AUTH_FAILED"))), "session_like");
        assertTrue(jds.nodes().nodes().isEmpty(), "鉴权失败应空列表而非抛异常");

        // ② 中心 500 ⇒ 空列表，不外抛
        SkillCenterClient err = appClient(new Fake("app_tok").on("GET", "/api/sc/app/nodes",
                ScResponse.of(500, map("ok", Boolean.FALSE, "message", "服务内部错误"))), "app_tok");
        assertTrue(err.nodes().nodes().isEmpty(), "非 2xx 应空列表而非抛异常");

        // ③ 形态不符（nodes 非数组）⇒ 空列表，不外抛
        SkillCenterClient bad = appClient(new Fake("app_tok").on("GET", "/api/sc/app/nodes",
                ScResponse.of(200, map("nodes", "oops"))), "app_tok");
        assertTrue(bad.nodes().nodes().isEmpty(), "形态不符应空列表而非抛异常");
        assertNull(bad.nodes().node("n-1"), "形态不符时单节点取亦为 null");
    }

    // ==================== ★ §29 读面探活（start() 内） ====================

    /** 接入所需的最小桩（register/activate/login）。 */
    private static Fake withLogin(Fake http) {
        return http.on("POST", "/api/sc/node/register",
                        ScResponse.of(200, map("nodeId", "it-node", "status", "REGISTERED")))
                .on("POST", "/api/sc/node/it-node/activate",
                        ScResponse.of(200, map("agentAccount",
                                map("accountId", "it-node", "credential", "acc_x"))))
                .on("POST", "/api/sc/node/it-node/login",
                        ScResponse.of(200, map("sessionToken", "scs_tok")));
    }

    private static Object readFace(SkillCenterClient c) {
        return ((DefaultSkillCenterClient) c).diagnostics().get("appReadFace");
    }

    @Test
    void start_probe_ok_records_ok() {
        Fake http = withLogin(new Fake("app_tok")).on("GET", "/api/sc/app/nodes",
                ScResponse.of(200, map("count", 0, "nodes", List.of())));
        SkillCenterClient c = appClient(http, "app_tok");
        c.start();
        try {
            assertEquals("OK", readFace(c), "读面正常应记 OK（运维端点可见）");
        } finally {
            c.close();
        }
    }

    @Test
    void start_probe_auth_failure_is_visible_and_never_blocks() {
        Fake http = withLogin(new Fake("session_like")).on("GET", "/api/sc/app/nodes",
                ScResponse.of(403, map("ok", Boolean.FALSE, "errorCode", "JDS_AUTH_FAILED")));
        SkillCenterClient c = appClient(http, "session_like");

        c.start(); // ★ 不得抛：读面故障**不得阻断接入**（执行在本地）

        try {
            assertEquals("FAILED:403:JDS_AUTH_FAILED", readFace(c),
                    "★ 令牌/认证类故障必须**可见**（§28 那种静默失效的通用防线）");
        } finally {
            c.close();
        }
    }

    @Test
    void start_probe_skipped_without_app_token_and_no_extra_request() {
        Fake http = withLogin(new Fake(null));
        SkillCenterClient c = appClient(http, null);
        c.start();
        try {
            assertEquals("SKIPPED(no app token)", readFace(c));
            for (String rec : http.records()) {
                assertFalse(rec.startsWith("GET /api/sc/app/nodes"),
                        "未配置 app 令牌 ⇒ 不探活（避免噪声）: " + rec);
            }
        } finally {
            c.close();
        }
    }
}
