package net.ooder.sc.testkit;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import net.ooder.sc.client.DefaultSkillCenterClient;
import net.ooder.sc.client.SkillCenterClientBuilder;
import net.ooder.sc.spi.ScException;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S5-2：**测试桩自证** —— 真实客户端 ↔ 内存中心桩，全链无 MySQL、无外部服务。
 *
 * <p>覆盖：接入（register→activate→login）/ bootstrap / 寻址回源与负缓存 /
 * B1·SSE 与 B2 变更应用 / 心跳捎带 / 上行 6 端点 + 必填校验错误路径。</p>
 */
class FakeSkillCenterServerTest {

    private static final String NODE = "it-node-1";
    private static final String ACCT = "fin.bank-statement";

    private static SkillCenterClient client(FakeSkillCenterServer stub) {
        return SkillCenterClientBuilder.builder()
                .endpoint(stub.baseUrl())
                .token(stub.token())
                .nodeName(NODE)
                .sseEnabled(true)
                .addressPollIntervalMs(400L)
                .connectTimeoutMs(1_000)
                .readTimeoutMs(2_000)
                .cacheTtlMs(30_000L)
                .build();
    }

    private static void await(java.util.function.BooleanSupplier cond, long timeoutMs, String msg) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(25L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError("等待超时（" + timeoutMs + "ms）: " + msg);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("S5-2-1 接入全链 + bootstrap + SSE 建流")
    void onboard_and_sse() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = client(stub);
            try {
                sc.start();

                assertTrue(sc.access().isLoggedIn(), "应已登录（拿到 sessionToken）");
                assertEquals(NODE, sc.access().nodeId());
                assertEquals(NODE, sc.access().accountId(), "accountId 来自 activate 下发");
                assertEquals(stub.issuedSessionToken(NODE), sc.access().sessionToken());
                assertTrue(sc.bootstrap().size() >= 10,
                        "bootstrap 应含接入自描述字段，实际=" + sc.bootstrap().size());
                assertEquals("/api/sc/app/address/changes", sc.bootstrap().get("addressChangesPath"));
                assertTrue(sc.address().currentRev() >= 1L, "rev 应来自 bootstrap.addressRev");
                assertTrue(sc.address().isPushEnabled());
                await(() -> stub.sseSubscriberCount() >= 1, 3_000L, "应建立 B1 SSE 订阅");
                assertTrue(sc.address().activeChannels().contains("sse"),
                        "生效通道应含 sse，实际=" + sc.address().activeChannels());

                // 握手请求带 Bearer（nodeClient 写操作）
                assertTrue(stub.hasRequest("POST", "/api/sc/node/register"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/" + NODE + "/activate"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/" + NODE + "/login"));
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-2 寻址：nodeId 命中 / capability-only 命中 / 未命中负缓存 / 强制未命中")
    void resolve_paths() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            stub.registerCapability("bank-statement", NODE, ACCT);
            SkillCenterClient sc = client(stub);
            try {
                sc.start();

                ResolvedTarget t1 = sc.directory().resolve(AgentAddress.of(NODE, ACCT, "bank-statement"));
                assertNotNull(t1, "P0 直取应命中");
                assertEquals(NODE, t1.getNodeId());
                assertEquals(ACCT, t1.getAccountId());
                assertEquals("http://127.0.0.1:8104", t1.getWebUrl());

                // ★ §30/§36：capability-only 在真实中心是**组播候选集**（响应**无顶层 nodeId**）
                //   ⇒ 单点 resolve() 无唯一答案（返回 null）；候选集走 resolveCandidates()
                assertNull(sc.directory().resolve(AgentAddress.capabilityOnly("bank-statement")),
                        "组播 ⇒ 单点语义无唯一答案");
                List<ResolvedTarget> cands = sc.directory().resolveCandidates(
                        AgentAddress.capabilityOnly("bank-statement"));
                assertEquals(1, cands.size(), "桩内该能力仅 1 个提供者");
                assertEquals(NODE, cands.get(0).getNodeId());
                assertEquals("skills-multicast", cands.get(0).getMatchedBy(), "应保留中心 matchedBy");

                // 未命中 ⇒ 负缓存（第二次不再回源）
                assertNull(sc.directory().resolve(AgentAddress.of("no-node", "no-acct", "no-cap")));
                int before = stub.countRequests("POST", "/api/sc/app/resolve");
                assertNull(sc.directory().resolve(AgentAddress.of("no-node", "no-acct", "no-cap")));
                assertEquals(before, stub.countRequests("POST", "/api/sc/app/resolve"),
                        "负缓存生效：第二次不应回源");

                // 地址全空 ⇒ UNDELIVERABLE，不回源
                assertNull(sc.directory().resolve(AgentAddress.parse("sc://*/*")));

                // L0 本地地址运算：该 agent 的承载节点**已从上面得知** ⇒ 本地出结果、**不打中心**
                //（故即使中心侧强制拒绝也照样命中 —— 这正是"加速寻址"的设计）
                stub.setResolveMatched(false);
                ResolvedTarget local = sc.directory().resolve(AgentAddress.of(NODE, ACCT, "another-cap"));
                assertNotNull(local, "L0 本地运算应命中（agent→节点已知）");
                assertEquals("local-agent", local.getMatchedBy());
                int afterLocal = stub.countRequests("POST", "/api/sc/app/resolve");

                // 未知 agent + 中心拒绝 ⇒ 必须回源且未命中（负缓存）
                assertNull(sc.directory().resolve(AgentAddress.of("unknown-node", "unknown-acct", "cap")));
                assertEquals(afterLocal + 1, stub.countRequests("POST", "/api/sc/app/resolve"),
                        "未知 agent 应回源一次（中心拒绝 ⇒ 未命中）");
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-3 变更通道：B1 推送 / B2 拉取 均使 rev 前进并被应用")
    void change_channels() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = client(stub);
            try {
                sc.start();
                await(() -> stub.sseSubscriberCount() >= 1, 3_000L, "SSE 建流");

                long before = sc.address().currentRev();
                stub.emitChange(NODE + "|" + ACCT + "|*");
                await(() -> sc.address().currentRev() > before, 5_000L, "变更应使 rev 前进");
                assertTrue(stub.rev() >= sc.address().currentRev(), "本地 rev 不应超过中心 rev");

                // 心跳捎带 addressRev（B3）
                stub.bumpRev();
                Map<String, Object> hb = sc.access().heartbeat();
                assertNotNull(hb);
                await(() -> sc.address().currentRev() >= stub.rev(), 5_000L, "心跳捎带应使 rev 追平");
                assertTrue(stub.hasRequest("PUT", "/api/sc/node/" + NODE + "/heartbeat"));
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-4 上行 6 端点：路径/方法/Bearer 正确 + 中心 400 errors 透传")
    void uplink_paths_and_errors() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = client(stub);
            try {
                sc.start();

                Map<String, Object> ok = sc.uplink().reportSkills(map(
                        "skills", Collections.singletonList(map("skillId", "s1"))));
                assertEquals(1, ((Number) ok.get("applied")).intValue());

                sc.uplink().reportScene(map("scenes", Collections.singletonList(map("sceneId", "sc1"))));
                sc.uplink().reportKb(map("kbs", Collections.singletonList(map("kbId", "kb1"))));
                sc.uplink().reportKbAddress(map("kbId", "kb1", "nodeId", NODE));
                sc.uplink().reportRoster(map("nodeId", NODE,
                        "agents", Collections.singletonList(map("agentId", ACCT))));
                sc.uplink().reportSummary(map("nodeId", NODE, "context", map("k", "v")));

                assertTrue(stub.hasRequest("PUT", "/api/sc/node/" + NODE + "/skills"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/report/scene"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/report/kb"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/report/kb-address"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/report/roster"));
                assertTrue(stub.hasRequest("POST", "/api/sc/node/report/summary"));

                // Bearer 必须带上（nodeClient 写）
                List<FakeSkillCenterServer.Request> rs = stub.requests();
                for (FakeSkillCenterServer.Request r : rs) {
                    if (r.path.endsWith("/skills")) {
                        assertEquals("scs_fake_" + NODE, r.bearer, "上行应携带 sessionToken");
                    }
                }

                // 错误路径：中心 400 ⇒ ScTransport 解析错误信封，**错误码原样透传**、消息含 errors[]
                ScException e = assertThrows(ScException.class,
                        () -> sc.uplink().reportSkills(map("skills",
                                Collections.singletonList(map("name", "缺 skillId")))));
                assertEquals("INVALID_PARAM", e.getErrorCode(), "中心错误码应原样透传（便于按码分支处理）");
                assertTrue(e.getMessage().contains("skills[0].skillId"), "应含中心 errors: " + e.getMessage());
                assertFalse(stub.isRegistered("never-registered"));
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-6 SSE 断流自动重连（退避）+ 断流期变更追平 + 回到 B1 推送模式")
    void sse_reconnect_after_drop() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = client(stub);
            try {
                sc.start();
                await(() -> stub.sseSubscriberCount() >= 1, 3_000L, "首次 B1 建流");

                assertEquals(1, stub.dropSseStreams(), "应断开 1 条 SSE（模拟网络抖动）");

                // 断流期发生变更：此刻推送收不到，必须靠"重连前 B2 追平"补上
                long changed = stub.emitChange(NODE + "|" + ACCT + "|*");
                assertTrue(changed > 0);

                await(() -> stub.sseSubscriberCount() >= 1, 10_000L, "应自动重连 B1（退避 1s 起）");
                await(() -> sc.address().currentRev() >= changed, 6_000L, "断流期变更应被追平（不丢）");
                assertTrue(sc.address().activeChannels().contains("sse"),
                        "重连后应回到 B1 推送模式，实际=" + sc.address().activeChannels());
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-7 注册必送 capabilities（§32）+ 节点快照读面（§27）+ 探活 OK（§29）")
    void register_capabilities_nodes_and_probe() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            stub.registerCapability("bank-statement", NODE, ACCT);
            SkillCenterClient sc = SkillCenterClientBuilder.builder()
                    .endpoint(stub.baseUrl()).token(stub.token()).nodeName(NODE)
                    .role("MCP_AGENT").peerType("MCP_AGENT")     // ⇒ 能力串按角色表推导
                    .sseEnabled(false).connectTimeoutMs(1_000).readTimeoutMs(2_000)
                    .build();
            try {
                sc.start();

                // ① §32：注册**必送** capabilities（中心 upsertNode 是无条件覆盖 ⇒ 不送会清空能力列）
                String regBody = null;
                for (FakeSkillCenterServer.Request r : stub.requests()) {
                    if ("/api/sc/node/register".equals(r.path)) {
                        regBody = r.body;
                    }
                }
                assertNotNull(regBody, "应捕获 register 报文");
                JSONArray caps = JSON.parseObject(regBody).getJSONArray("capabilities");
                assertNotNull(caps, "★ 注册必须携带 capabilities: " + regBody);
                assertEquals(3, caps.size(), "应为角色表推导的 3 项: " + caps);
                assertEquals("mcp-server", caps.getString(0));
                assertEquals("process-management", caps.getString(2));

                // ② §27：节点快照读面（GET /api/sc/app/nodes）
                List<Map<String, Object>> nodes = sc.nodes().nodes();
                assertFalse(nodes.isEmpty(), "应读到节点快照");
                assertEquals(NODE, nodes.get(0).get("nodeId"));
                assertNotNull(nodes.get(0).get("loadActive"), "负载字段应透出（择优数据源）");
                assertNotNull(sc.nodes().node(NODE), "单节点便捷取应命中");
                // ★ §28 口径：读面必须送**静态 app 令牌**（送 sessionToken 会被中心拒 ⇒ 静默空表）
                for (FakeSkillCenterServer.Request r : stub.requests()) {
                    if ("/api/sc/app/nodes".equals(r.path)) {
                        assertEquals(stub.token(), r.bearer, "★ 读面应送静态 app 令牌");
                    }
                }

                // ③ §29：读面探活结论可见
                assertEquals("OK", String.valueOf(
                        ((DefaultSkillCenterClient) sc).diagnostics().get("appReadFace")));
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-8 错误 app 令牌 ⇒ 读面探活**可见失败**（§29 的本地镜像，防 §28 静默）")
    void wrong_app_token_is_visible() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = SkillCenterClientBuilder.builder()
                    .endpoint(stub.baseUrl()).token("wrong-token").nodeName(NODE)
                    .sseEnabled(false).connectTimeoutMs(1_000).readTimeoutMs(2_000)
                    .build();
            try {
                sc.start();   // ★ 不得抛：接入走 nodeClient(sessionToken)，与 app 令牌无关

                assertEquals("FAILED:401:TOKEN_REQUIRED", String.valueOf(
                                ((DefaultSkillCenterClient) sc).diagnostics().get("appReadFace")),
                        "★ 令牌错必须**可见**（否则就是 §28 那种静默失效）");
                assertTrue(sc.nodes().nodes().isEmpty(), "读面 best-effort ⇒ 空表、不外抛");
            } finally {
                sc.close();
            }
        }
    }

    // ==================== ★ 健壮性矩阵（把"线上不敢试"的边界在本地跑掉） ====================

    /** 只读客户端：**不 start**（读面本就不依赖登录，见 §27 修复）。 */
    private static SkillCenterClient readOnlyClient(FakeSkillCenterServer stub, int readTimeoutMs) {
        return SkillCenterClientBuilder.builder()
                .endpoint(stub.baseUrl()).token(stub.token()).nodeName(NODE)
                .sseEnabled(false).connectTimeoutMs(800).readTimeoutMs(readTimeoutMs)
                .build();
    }

    /** 读面的统一不变量：**恒空、不外抛**（best-effort 契约）。 */
    private static void assertReadFaceEmptyAndQuiet(SkillCenterClient sc, String label) {
        assertTrue(sc.nodes().nodes().isEmpty(), label + ": nodes() 应空表、不外抛");
        assertNull(sc.nodes().node(NODE), label + ": node() 应 null");
        assertNull(sc.directory().resolve(AgentAddress.of(NODE, ACCT, "cap")),
                label + ": resolve 应 null、不外抛");
        assertTrue(sc.directory().resolveCandidates(AgentAddress.capabilityOnly("cap")).isEmpty(),
                label + ": resolveCandidates 应空列表、不外抛");
    }

    @Test
    @DisplayName("S5-2-9 读面健壮性矩阵：读面 500 / 全量 500 / 网关坏页 / 超时 / 不可达 ⇒ 恒空不外抛")
    void read_face_robustness_matrix() {
        // ① **仅读面** 500（接入正常 ⇒ 与线上 §28/§29 场景同形）⇒ 探活应记 FAILED:500:FORCED_500
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            stub.setForceAppStatus(500);
            SkillCenterClient sc = readOnlyClient(stub, 2_000);
            try {
                sc.start();   // 接入走 nodeClient 面 ⇒ 不受读面故障影响
                assertEquals("FAILED:500:FORCED_500", String.valueOf(
                                ((DefaultSkillCenterClient) sc).diagnostics().get("appReadFace")),
                        "★ 读面失败必须**可见**（§29 的本地镜像）");
                assertReadFaceEmptyAndQuiet(sc, "仅读面 500");
            } finally {
                sc.close();
            }
        }

        // ② 全量 500（未 start）⇒ 读面恒空；接入应显式抛中心错误码
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.setForceStatus(500);
            SkillCenterClient sc = readOnlyClient(stub, 2_000);
            try {
                assertReadFaceEmptyAndQuiet(sc, "全量 500");
                ScException e = assertThrows(ScException.class, sc::start, "接入失败应显式抛");
                assertNotNull(e.getErrorCode(), "应带错误码: " + e.getMessage());
            } finally {
                sc.close();
            }
        }

        // ③ 网关坏页（非 JSON，502）⇒ 读面恒空；接入按状态码显式报错（解析容忍：非 2xx 不判 malformed）
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.setForceMalformed(true);
            SkillCenterClient sc = readOnlyClient(stub, 2_000);
            try {
                assertReadFaceEmptyAndQuiet(sc, "网关坏页");
                ScException e = assertThrows(ScException.class, sc::start);
                assertNotNull(e.getErrorCode());
            } finally {
                sc.close();
            }
        }

        // ④ 读超时（桩延迟 1200ms > 客户端 readTimeout 400ms）
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.setForceDelayMs(1_200L);
            SkillCenterClient sc = readOnlyClient(stub, 400);
            try {
                assertReadFaceEmptyAndQuiet(sc, "读超时");
                ScException e = assertThrows(ScException.class, sc::start);
                assertEquals("LOCAL_TIMEOUT", e.getErrorCode());
            } finally {
                sc.close();
            }
        }

        // ⑤ 不可达（端口无人监听）
        SkillCenterClient dead = SkillCenterClientBuilder.builder()
                .endpoint("http://127.0.0.1:1").token("t").nodeName(NODE)
                .sseEnabled(false).connectTimeoutMs(800).readTimeoutMs(800).build();
        try {
            assertReadFaceEmptyAndQuiet(dead, "中心不可达");
            ScException e = assertThrows(ScException.class, dead::start);
            assertEquals("LOCAL_UNREACHABLE", e.getErrorCode());
        } finally {
            dead.close();
        }
    }

    @Test
    @DisplayName("S5-2-10 写面契约：中心失败必须**显式报错**（与读面 best-effort 相反）")
    void write_face_fails_loudly() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = readOnlyClient(stub, 2_000);
            try {
                sc.start();
                stub.setForceStatus(500);      // 接入后再注入 ⇒ 写面必失败
                ScException e = assertThrows(ScException.class,
                        () -> sc.uplink().reportSkills(map("skills",
                                Collections.singletonList(map("skillId", "s1")))),
                        "写面失败必须显式抛（不得静默）");
                assertNotNull(e.getErrorCode(), "应带错误码: " + e.getMessage());
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-11 SSE 建流被拒（仅 stream 端点 503）⇒ 退化 B2，变更仍能应用")
    void sse_rejected_degrades_to_b2() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            stub.setForceStreamStatus(503);          // ★ 仅建流端点被拒
            SkillCenterClient sc = SkillCenterClientBuilder.builder()
                    .endpoint(stub.baseUrl()).token(stub.token()).nodeName(NODE)
                    .sseEnabled(true).addressPollIntervalMs(400L)
                    .connectTimeoutMs(1_000).readTimeoutMs(2_000).build();
            try {
                sc.start();   // ★ 不得抛：B1 失败应**降级**而非失败
                await(() -> sc.address().activeChannels().contains("changes"), 3_000L,
                        "B1 被拒 ⇒ 应回退 B2 轮询");
                assertFalse(sc.address().activeChannels().contains("sse"),
                        "B1 被拒 ⇒ 生效通道不应含 sse，实际=" + sc.address().activeChannels());
                // ★ 语义固化：isPushEnabled() = centerReady（"非纯 TTL 兜底"），**不是**"SSE 生效"
                assertTrue(sc.address().isPushEnabled(),
                        "中心仍可用（B2 生效）⇒ isPushEnabled 为 true；判断 SSE 请看 activeChannels()");
                long before = sc.address().currentRev();
                stub.emitChange(NODE + "|" + ACCT + "|*");
                await(() -> sc.address().currentRev() > before, 5_000L, "B2 应拉到变更（降级不失能）");
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-12 心跳（写面）失败显式抛出、且**不得使订阅停摆**")
    void heartbeat_failure_is_contained() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = readOnlyClient(stub, 2_000);
            try {
                sc.start();
                stub.setForceStatus(500);            // 之后一切请求失败
                ScException e = assertThrows(ScException.class, () -> sc.access().heartbeat(),
                        "心跳属**写面** ⇒ 失败应显式抛（由宿主兜底；调用方不得静默）");
                assertNotNull(e.getErrorCode(), "应带错误码: " + e.getMessage());

                // ★ 关键不变量：一次（或连续）心跳失败**不得**让订阅器停摆
                stub.setForceStatus(0);              // 解除注入
                long before = sc.address().currentRev();
                stub.emitChange(NODE + "|" + ACCT + "|*");
                await(() -> sc.address().currentRev() > before, 6_000L,
                        "心跳失败后订阅仍应工作（B2/TTL 未停摆）");
            } finally {
                sc.close();
            }
        }
    }

    @Test
    @DisplayName("S5-2-5 鉴权开关：关鉴权时 appClient 无需 token（便于二分定位问题）")
    void auth_switch() {
        try (FakeSkillCenterServer stub = FakeSkillCenterServer.start().setAuthRequired(false)) {
            stub.registerTarget(NODE, ACCT, "http://127.0.0.1:8104");
            SkillCenterClient sc = client(stub);
            try {
                sc.start();
                assertNotNull(sc.directory().resolve(AgentAddress.of(NODE, ACCT, "cap")));
            } finally {
                sc.close();
            }
        }
    }
}
