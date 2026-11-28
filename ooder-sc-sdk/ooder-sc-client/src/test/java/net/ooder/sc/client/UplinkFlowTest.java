package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.ScException;
import net.ooder.sc.spi.SkillCenterClient;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2：**上行上报（{@code uplink()}）门面单测**（内存 HTTP 桩，无需中心）。
 *
 * <p>覆盖：6 个 nodeClient 写端点的 **方法 + 路径 + 鉴权头**、报文透传、
 * 未登录**快速失败**、中心 {@code 400 errors[]} **透传**。</p>
 */
class UplinkFlowTest {

    // ==================== 记录型 HTTP 桩 ====================

    private static final class Fake implements ScHttp {

        private final List<String> records = new ArrayList<String>();
        private final Map<String, ScResponse> responses = new ConcurrentHashMap<String, ScResponse>();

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

    /** 已完成 register→activate→login 的客户端（不触发快照/订阅）。 */
    private static SkillCenterClient loggedIn(Fake http) {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125")
                .nodeName("it-node")
                .sseEnabled(false);
        SkillCenterClient c = new DefaultSkillCenterClient(b, http);
        c.access().register();
        c.access().activate();
        c.access().login();
        assertTrue(c.access().isLoggedIn(), "前置：应已登录");
        return c;
    }

    // ==================== 用例 ====================

    @Test
    void uplink_hits_protocol_endpoints_with_session_token() {
        Fake http = new Fake()
                .on("POST", "/api/sc/node/register",
                        ScResponse.of(200, map("nodeId", "it-node", "status", "REGISTERED")))
                .on("POST", "/api/sc/node/it-node/activate",
                        ScResponse.of(200, map("agentAccount", map("accountId", "it-node", "credential", "acc_x"))))
                .on("POST", "/api/sc/node/it-node/login", ScResponse.of(200, map("sessionToken", "scs_tok")));
        SkillCenterClient c = loggedIn(http);
        http.records().clear();

        Map<String, Object> skills = map("skills", List.of(map("skillId", "it-skill")));
        c.uplink().reportSkills(skills);
        c.uplink().reportScene(map("scenes", List.of(map("sceneId", "it-scene"))));
        c.uplink().reportKb(map("kbs", List.of(map("kbId", "it-kb"))));
        c.uplink().reportKbAddress(map("kbId", "it-kb", "nodeId", "it-node"));
        c.uplink().reportRoster(map("nodeId", "it-node", "agents", List.of(map("agentId", "it.agent"))));
        c.uplink().reportSummary(map("nodeId", "it-node", "context", map("k", "v")));

        List<String> rec = http.records();
        assertEquals(6, rec.size(), "应发生 6 次上报");
        assertEquals("PUT /api/sc/node/it-node/skills bearer=scs_tok", rec.get(0));
        assertEquals("POST /api/sc/node/report/scene bearer=scs_tok", rec.get(1));
        assertEquals("POST /api/sc/node/report/kb bearer=scs_tok", rec.get(2));
        assertEquals("POST /api/sc/node/report/kb-address bearer=scs_tok", rec.get(3));
        assertEquals("POST /api/sc/node/report/roster bearer=scs_tok", rec.get(4));
        assertEquals("POST /api/sc/node/report/summary bearer=scs_tok", rec.get(5));
    }

    @Test
    void uplink_without_login_fails_fast() {
        Fake http = new Fake();
        SkillCenterClient c = new DefaultSkillCenterClient(SkillCenterClientBuilder.builder()
                .endpoint("http://fake-center:8125").nodeName("it-node").sseEnabled(false), http);

        ScException e = assertThrows(ScException.class,
                () -> c.uplink().reportSkills(map("skills", Collections.emptyList())));
        assertEquals("NOT_LOGGED_IN", e.getErrorCode(), "未登录应快速失败而非静默 401");
        assertTrue(http.records().isEmpty(), "未登录不应发出请求");
    }

    @Test
    void uplink_surfaces_center_validation_errors() {
        Fake http = new Fake()
                .on("POST", "/api/sc/node/register",
                        ScResponse.of(200, map("nodeId", "it-node", "status", "REGISTERED")))
                .on("POST", "/api/sc/node/it-node/activate",
                        ScResponse.of(200, map("agentAccount", map("accountId", "it-node", "credential", "acc_x"))))
                .on("POST", "/api/sc/node/it-node/login", ScResponse.of(200, map("sessionToken", "scs_tok")))
                .on("PUT", "/api/sc/node/it-node/skills",
                        ScResponse.of(400, map("ok", Boolean.FALSE, "errorCode", "INVALID_PARAM",
                                "errors", List.of("skills[0].skillId 必填"))));
        SkillCenterClient c = loggedIn(http);

        ScException e = assertThrows(ScException.class,
                () -> c.uplink().reportSkills(map("skills", List.of(map("name", "缺 skillId")))));
        assertEquals("UPLINK_FAILED", e.getErrorCode());
        assertNotNull(e.getMessage());
        assertTrue(e.getMessage().contains("skills[0].skillId"), "异常应含中心 errors 明细: " + e.getMessage());
    }
}
