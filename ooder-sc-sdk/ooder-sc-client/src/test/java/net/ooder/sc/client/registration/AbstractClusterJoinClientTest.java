package net.ooder.sc.client.registration;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S4 主干：{@link AbstractClusterJoinClient} 单测（**加法式引入**，不改 4 份外壳）。
 *
 * <p>覆盖骨架的每条通道：无基址跳过 / 令牌入网(login) / 直注册(registerNode) / join-link /
 * 三段式引导(onboard→落盘→login) / 心跳调度与容错 / 停机置离线 / 能力串委派。</p>
 *
 * <p>协议层用记录型替身（{@link ClusterRegistrationClient} 是 {@code final}，不可子类化）。</p>
 */
class AbstractClusterJoinClientTest {

    /** 记录型协议替身。 */
    private static final class Recorder implements AbstractClusterJoinClient.Protocol {

        final List<String> calls = Collections.synchronizedList(new ArrayList<String>());
        final List<Map<String, Object>> bodies = Collections.synchronizedList(new ArrayList<Map<String, Object>>());
        final AtomicInteger heartbeats = new AtomicInteger();
        volatile boolean heartbeatThrows;
        volatile String activateToken = "nt_from_activate";

        Map<String, Object> lastBody() {
            return bodies.isEmpty() ? null : bodies.get(bodies.size() - 1);
        }

        long countOf(String call) {
            long n = 0;
            for (String c : calls) {
                if (call.equals(c)) {
                    n++;
                }
            }
            return n;
        }

        private int record(String call, Map<String, Object> body) {
            calls.add(call);
            if (body != null) {
                bodies.add(body);
            }
            return 200;
        }

        @Override
        public int registerNode(Map<String, Object> node) {
            return record("registerNode", node);
        }

        @Override
        public int join(Map<String, Object> body) {
            return record("join", body);
        }

        @Override
        public int registerAccount(Map<String, Object> body) {
            return record("registerAccount", body);
        }

        @Override
        public String activate(Map<String, Object> body) {
            record("activate", body);
            return activateToken;
        }

        @Override
        public int login(Map<String, Object> body) {
            return record("login", body);
        }

        @Override
        public int heartbeat(String nodeId) {
            calls.add("heartbeat");
            if (heartbeatThrows) {
                throw new IllegalStateException("模拟心跳故障");
            }
            heartbeats.incrementAndGet();
            return 200;
        }

        @Override
        public int markOffline(String nodeId) {
            calls.add("markOffline");
            return 200;
        }
    }

    /** 可编程外壳。 */
    private static final class TestJoin extends AbstractClusterJoinClient {

        private final Recorder recorder;
        private final boolean able;

        TestJoin(Config cfg, Recorder recorder, boolean able) {
            super(cfg);
            this.recorder = recorder;
            this.able = able;
        }

        @Override
        protected Protocol createProtocol(String baseUrl) {
            return recorder;
        }

        @Override
        protected boolean enabled() {
            return able;
        }

        @Override
        protected String resolveIp() {
            return "10.0.0.9";
        }

        @Override
        protected void onJoined() {
            // 本测试不接入真实技能中心（避免网络副作用）；SC 接入由既有 reporter 测试覆盖
        }
    }

    private static AbstractClusterJoinClient.Config base(String role) {
        return new AbstractClusterJoinClient.Config()
                .bootstrapUrl("http://127.0.0.1:5340/")
                .applicationName("im-ai")
                .role(role)
                .nodeName("im-9010")
                .servicePort(9010)
                .heartbeatIntervalMs(60_000L);
    }

    @Test
    void skips_when_no_bootstrap_url() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(new AbstractClusterJoinClient.Config()
                .applicationName("im-ai").role("MESSAGE_AGENT").nodeName("im-9010"), r, true);
        j.start();
        try {
            assertFalse(j.isRunning(), "无基址 ⇒ 不接入");
            assertTrue(r.calls.isEmpty(), "无基址 ⇒ 不应发起任何协议调用: " + r.calls);
        } finally {
            j.stop();
        }
    }

    @Test
    void disabled_shell_does_nothing() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("MESSAGE_AGENT"), r, false);
        j.start();
        assertFalse(j.isRunning(), "enabled()=false ⇒ 不接入（外壳的 agentEnabled 开关）");
        assertTrue(r.calls.isEmpty());
    }

    @Test
    void token_login_path_sends_expected_body_and_capabilities() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("MESSAGE_AGENT").nodeToken("nt_configured"), r, true);
        j.start();
        try {
            assertTrue(j.isRunning());
            assertEquals(1L, r.countOf("login"), "有 nt_ ⇒ 走 login（令牌即身份）");
            assertEquals(0L, r.countOf("registerNode"), "有 nt_ ⇒ 不应走直注册");

            Map<String, Object> body = r.lastBody();
            assertNotNull(body);
            assertEquals("im-9010", body.get("nodeId"));
            assertEquals("MESSAGE_AGENT", body.get("role"));
            assertEquals("MESSAGE_AGENT", body.get("nodeType"));
            assertEquals("nt_configured", body.get("token"));
            assertEquals("9010", body.get("servicePort"));
            assertEquals("10.0.0.9", body.get("ipAddress"));
            // ★ 能力串唯一来源 = SDK 权威表（§31 归并后的线上实值）
            assertEquals("collab-im,event-router,message-index", body.get("capabilities"));
            assertEquals("node-im-9010", j.getAccount(), "未配 account ⇒ node-<nodeId>");
        } finally {
            j.stop();
        }
    }

    @Test
    void direct_register_path_when_no_token() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("MCP_AGENT"), r, true);
        j.start();
        try {
            assertEquals(1L, r.countOf("registerNode"), "无 nt_ 且无 ticket ⇒ 直注册");
            Map<String, Object> body = r.lastBody();
            assertNotNull(body);
            assertEquals("mcp-server,bpm-engine,process-management", body.get("capabilities"),
                    "能力串应按角色表推导（MCP_AGENT）");
        } finally {
            j.stop();
        }
    }

    @Test
    void join_link_path_used_when_configured() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("ROUTE_AGENT")
                .joinLink("http://x/join?token=jt_123&clusterId=c1"), r, true);
        j.start();
        try {
            assertEquals(1L, r.countOf("join"), "配了 join-link ⇒ 走一次性 token 加入");
            assertEquals(0L, r.countOf("registerNode"));
            assertEquals("jt_123", r.lastBody().get("token"), "应从 join-link 中提取 token");
            assertNotNull(r.lastBody().get("node"), "join 体应含节点描述");
        } finally {
            j.stop();
        }
    }

    @Test
    void onboarding_path_persists_token_then_logs_in(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        Path tokenFile = tmp.resolve("sub/node.token");
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("ORG_AGENT")
                .onboardingTicket("tkt_1").nodeTokenFile(tokenFile.toString()), r, true);
        j.start();
        try {
            assertEquals(1L, r.countOf("registerAccount"), "三段式①register");
            assertEquals(1L, r.countOf("activate"), "三段式②activate");
            assertEquals(1L, r.countOf("login"), "三段式③login（用签发到手的令牌）");
            assertEquals(0L, r.countOf("registerNode"), "引导成功后不应再直注册");

            assertTrue(Files.exists(tokenFile), "nt_ 应落盘到配置的令牌文件");
            assertEquals("nt_from_activate",
                    new String(Files.readAllBytes(tokenFile), StandardCharsets.UTF_8).trim());
            assertEquals("nt_from_activate", r.lastBody().get("token"),
                    "login 应使用刚签发的令牌");
        } finally {
            j.stop();
        }
    }

    @Test
    void heartbeat_is_scheduled_and_survives_protocol_failure() throws Exception {
        Recorder r = new Recorder();
        r.heartbeatThrows = true;   // ★ 协议层直接抛 ⇒ 基类必须吞掉，否则任务被永久取消
        TestJoin j = new TestJoin(base("BBS_AGENT").nodeToken("nt_x").heartbeatIntervalMs(40L), r, true);
        j.start();
        try {
            Thread.sleep(400L);
            long hb = r.countOf("heartbeat");
            assertTrue(hb >= 3, "心跳应周期性触发（吞异常后仍继续），实际=" + hb);
            assertTrue(j.isRunning(), "心跳故障不得使接入状态翻转");
        } finally {
            j.stop();
        }
        long afterStop = r.countOf("heartbeat");
        Thread.sleep(200L);
        assertEquals(afterStop, r.countOf("heartbeat"), "stop() 后心跳应停止");
    }

    @Test
    void stop_marks_offline_once() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("MESSAGE_AGENT").nodeToken("nt_x"), r, true);
        j.start();
        j.stop();
        j.stop();   // 幂等
        assertEquals(1L, r.countOf("markOffline"), "停机应置离线且仅一次（幂等）");
        assertFalse(j.isRunning());
    }

    @Test
    void capabilities_are_delegated_to_peer_type_roles() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("ROUTE_AGENT").nodeToken("nt_x"), r, true);
        j.start();
        try {
            assertEquals("vfs-service,file-management,route-relay", r.lastBody().get("capabilities"),
                    "ROUTE_AGENT 应按 SDK 表（线上该角色由 ooder-rad 配置产出，启用时须显式下发，见 §31/§32）");
        } finally {
            j.stop();
        }
    }

    @Test
    void node_id_derived_from_app_and_port_when_node_name_absent() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(new AbstractClusterJoinClient.Config()
                .bootstrapUrl("http://127.0.0.1:5340").applicationName("lucene-server")
                .role("KNOWLEDGE_AGENT").resolvedPort(8203).nodeToken("nt_x"), r, true);
        j.start();
        try {
            assertEquals("lucene-server-8203", j.getNodeId(), "nodeName 缺省 ⇒ <app>-<port>");
            assertEquals("lucene-server-8203", r.lastBody().get("nodeId"));
        } finally {
            j.stop();
        }
    }

    @Test
    void auth_headers_carry_admin_and_optional_node_token() {
        Recorder r = new Recorder();
        TestJoin j = new TestJoin(base("ORG_AGENT").adminToken("adm_1").nodeToken("nt_x"), r, true);
        j.start();
        try {
            Map<String, String> h = j.authHeaders(true);
            assertEquals("adm_1", h.get(AbstractClusterJoinClient.HEADER_ADMIN_TOKEN), "管理令牌随请求携带");
            assertEquals("im-9010", h.get(AbstractClusterJoinClient.HEADER_NODE_ID));
            assertEquals("nt_x", h.get(AbstractClusterJoinClient.HEADER_NODE_TOKEN),
                    "有 nt_ ⇒ 附节点身份头");

            Map<String, String> noNode = j.authHeaders(false);
            assertEquals("adm_1", noNode.get(AbstractClusterJoinClient.HEADER_ADMIN_TOKEN));
            assertFalse(noNode.containsKey(AbstractClusterJoinClient.HEADER_NODE_TOKEN),
                    "引导/兼容路径（withNodeToken=false）不附节点令牌");
        } finally {
            j.stop();
        }
    }
}
