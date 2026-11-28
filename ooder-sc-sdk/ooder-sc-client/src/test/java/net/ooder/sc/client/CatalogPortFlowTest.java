package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScStream;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.catalog.ReadResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S3：**目录读面（{@code catalog()}）门面单测**（内存 HTTP 桩，无需中心）。
 *
 * <p>覆盖：九端点路径与方法、**令牌口径（appClient 静态令牌；admin 层另送
 * X-Cluster-Admin-Token）**、状态保全（非 2xx ⇒ {@code ok=false + status}，不外抛）、
 * 本地异常折算（{@code LOCAL_UNREACHABLE} ⇒ status=0 + errorCode）、**形态保全**
 * （body 原样透传）、null 参数不进查询串。</p>
 */
class CatalogPortFlowTest {

    // ==================== 记录型 HTTP 桩（与 NodeSnapshotFlowTest 同范式） ====================

    /** 记录型桩（额外记录 GET 附加头，供 admin 层头断言）。 */
    private static final class Fake implements ScHttp {

        private final String staticToken;
        private final List<String> records = new ArrayList<String>();
        private final Map<String, ScResponse> responses = new ConcurrentHashMap<String, ScResponse>();
        private final Map<String, Map<String, String>> extraHeaderRecords =
                new ConcurrentHashMap<String, Map<String, String>>();
        /** 非 null ⇒ GET 时抛出（模拟传输类异常）。 */
        private volatile RuntimeException getFailure;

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

        Map<String, String> extraHeadersOf(String method, String path) {
            Map<String, String> h = extraHeaderRecords.get(method + " " + path);
            return h == null ? new LinkedHashMap<String, String>() : h;
        }

        @Override
        public ScResponse get(String path) {
            RuntimeException f = getFailure;
            if (f != null) {
                throw f;
            }
            return route("GET", path, null, staticToken);
        }

        @Override
        public ScResponse get(String path, Map<String, String> extraHeaders) {
            RuntimeException f = getFailure;
            if (f != null) {
                throw f;
            }
            extraHeaderRecords.put("GET " + path,
                    extraHeaders == null ? new LinkedHashMap<String, String>() : extraHeaders);
            return route("GET", path, null, staticToken);
        }

        @Override
        public ScResponse post(String path, Map<String, Object> body) {
            records.add("POST-BODY " + path + " " + body);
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

    /** 未登录即可用的客户端（读面不依赖登录；注入内存桩；只 build 不 start —— 只读面铁律）。 */
    private SkillCenterClient client(Fake fake, String appToken) {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint("http://sc.test:8125")
                .token(appToken)
                .nodeName("console-ai")
                .sseEnabled(false);
        return new DefaultSkillCenterClient(b, fake);
        // ★ 刻意不 start()：目录读面属 appClient 读面，绝不 register/activate/login
    }

    // ==================== 用例 ====================

    @Test
    void nine_endpoints_paths_and_static_app_token() {
        Fake fake = new Fake("app-token-1");
        SkillCenterClient sc = client(fake, "app-token-1");

        sc.catalog().skills(null, null, null);
        sc.catalog().skills("bank-statement", "fin.agent", "studio-8104");
        sc.catalog().catalogView();
        sc.catalog().agents();
        sc.catalog().nodes();
        sc.catalog().skillChanges(501L);
        sc.catalog().categories();
        sc.catalog().scenes();

        List<String> r = fake.records();
        assertEquals(8, r.size());
        assertTrue(r.contains("GET /api/sc/app/skills bearer=app-token-1"), "空参 ⇒ 无查询串: " + r);
        assertTrue(r.contains("GET /api/sc/app/skills?capability=bank-statement&agentId=fin.agent"
                + "&nodeId=studio-8104 bearer=app-token-1"), "三条件组合: " + r);
        assertTrue(r.contains("GET /api/sc/app/catalog bearer=app-token-1"));
        assertTrue(r.contains("GET /api/sc/app/agents bearer=app-token-1"));
        assertTrue(r.contains("GET /api/sc/app/nodes bearer=app-token-1"));
        assertTrue(r.contains("GET /api/sc/app/skills/changes?since=501 bearer=app-token-1"));
        assertTrue(r.contains("GET /api/sc/app/categories bearer=app-token-1"));
        assertTrue(r.contains("GET /api/v1/scenes bearer=app-token-1"), "SDK 兼容面亦送静态令牌");
        // ★ 令牌口径：全部是**静态 app 令牌**，绝无 sessionToken（本客户端未登录，天然可证）
        for (String line : r) {
            assertFalse(line.contains("session-token"), "读面不得携带 sessionToken: " + line);
        }
    }

    @Test
    void skill_params_null_or_blank_are_skipped() {
        Fake fake = new Fake("t");
        SkillCenterClient sc = client(fake, "t");
        sc.catalog().skills("  ", "", null);
        assertEquals(1, fake.records().size());
        assertEquals("GET /api/sc/app/skills bearer=t", fake.records().get(0), "空白参数不进查询串");
    }

    @Test
    void admin_stats_carries_cluster_admin_header_only_when_present() {
        Fake fake = new Fake("app-token-1");
        SkillCenterClient sc = client(fake, "app-token-1");

        sc.catalog().adminStats("admin-secret");
        Map<String, String> h1 = fake.extraHeadersOf("GET", "/api/sc/admin/stats");
        assertEquals("admin-secret", h1.get("X-Cluster-Admin-Token"), "管理令牌显式入头");

        sc.catalog().adminStats(null);
        sc.catalog().adminStats("   ");
        Map<String, String> h2 = fake.extraHeadersOf("GET", "/api/sc/admin/stats");
        assertFalse(h2.containsKey("X-Cluster-Admin-Token"), "空令牌 ⇒ 不带头（如实降级由上游 401 呈现）");
    }

    @Test
    void resolve_is_raw_passthrough_post() {
        Fake fake = new Fake("app-token-1");
        fake.on("POST", "/api/sc/app/resolve",
                ScResponse.of(200, map("matched", Boolean.TRUE, "multicast", Boolean.TRUE,
                        "matchedBy", "skills-multicast")));
        SkillCenterClient sc = client(fake, "app-token-1");

        Map<String, Object> body = map("skills", java.util.Arrays.asList("a2a-parallel-collaboration"));
        ReadResult r = sc.catalog().resolve(body);
        assertTrue(r.isOk());
        assertEquals(200, r.getStatus());
        assertEquals("skills-multicast", r.getBody().get("matchedBy"), "形态保全：中心原始字段直接透传");
        assertEquals("POST-BODY /api/sc/app/resolve " + body, fake.records().get(0), "body 原样透传");
        assertEquals("POST /api/sc/app/resolve bearer=app-token-1", fake.records().get(1),
                "静态 app 令牌（非 sessionToken）");

        // null body ⇒ 空对象（不送 null）
        sc.catalog().resolve(null);
        assertEquals("POST-BODY /api/sc/app/resolve {}", fake.records().get(2));
    }

    @Test
    void non_2xx_is_reported_not_thrown() {
        Fake fake = new Fake("app-token-1");
        fake.on("GET", "/api/sc/app/nodes",
                ScResponse.of(401, map("ok", Boolean.FALSE, "errorCode", "JDS_AUTH_FAILED")));
        SkillCenterClient sc = client(fake, "app-token-1");

        ReadResult r = sc.catalog().nodes();
        assertFalse(r.isOk(), "非 2xx ⇒ 状态保全（不静默为空、不外抛）");
        assertEquals(401, r.getStatus());
        assertEquals("JDS_AUTH_FAILED", r.getBody().get("errorCode"));
    }

    @Test
    void local_failure_is_folded_with_status_zero() {
        Fake fake = new Fake("app-token-1");
        fake.getFailure = net.ooder.sc.spi.ScException.timeout("http://sc.test:8125/api/sc/app/catalog");
        SkillCenterClient sc = client(fake, "app-token-1");

        ReadResult r = sc.catalog().catalogView();
        assertFalse(r.isOk());
        assertEquals(0, r.getStatus(), "本地连接类异常 ⇒ status=0");
        assertEquals("LOCAL_TIMEOUT", r.getBody().get("errorCode"));
    }

    @Test
    void read_face_works_without_start() {
        Fake fake = new Fake("app-token-1");
        SkillCenterClient sc = client(fake, "app-token-1");

        assertFalse(sc.access().isLoggedIn(), "未登录（只读铁律：不 start）");
        ReadResult r = sc.catalog().nodes();
        assertTrue(r.isOk(), "读面不依赖登录（appClient 凭静态令牌）");
        assertTrue(fake.records().get(0).startsWith("GET /api/sc/app/nodes bearer=app-token-1"));
    }
}
