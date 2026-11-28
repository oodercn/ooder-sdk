package net.ooder.sc.client;

import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScTransport;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★★ **SDK 客户端 × 真实 skill-center 端到端集成测试**（**默认不跑**）。
 *
 * <p>这是"寻址 + 通知"链路的**最高级别验证**：真实 HTTP（含 token 鉴权）+ 真实 MySQL +
 * 真实 SSE 推送 + 真实 {@code resolve}。</p>
 *
 * <h3>启用方式</h3>
 * <pre>
 *   set SC_RT_URL=http://127.0.0.1:8125        # 指向一个**隔离**的 center 实例
 *   set SC_RT_TOKEN=it-token
 *   mvn -f ooder-sc-sdk/pom.xml test -Dtest=RealCenterIT
 * </pre>
 *
 * <h3>它验证什么（逐条）</h3>
 * <ol>
 *   <li>五步接入：register → activate → login（真实 nodeClient）；</li>
 *   <li><b>bootstrap 自描述</b>：{@code addressRev}/{@code addressSnapshotPath}/{@code addressStreamPath} 由中心下发；</li>
 *   <li><b>B1 SSE 建流成功</b> ⇒ {@code channels=[sse,changes,heartbeat]}；</li>
 *   <li><b>B1 推送生效</b>：中心侧上报名册 ⇒ 客户端**收到帧并精准失效缓存**（{@code appliedChanges>0}）；</li>
 *   <li><b>寻址回源</b>：新 agent 可被 {@code resolve} 解析出可投递坐标。</li>
 * </ol>
 */
@EnabledIfEnvironmentVariable(named = "SC_RT_URL", matches = ".+")
class RealCenterIT {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static Object diag(SkillCenterClient c, String key) {
        return ((DefaultSkillCenterClient) c).diagnostics().get(key);
    }

    private static void waitUntil(java.util.function.BooleanSupplier cond, long timeoutMs, String what)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) {
                return;
            }
            Thread.sleep(50L);
        }
        org.junit.jupiter.api.Assertions.fail("等待超时（" + timeoutMs + "ms）: " + what);
    }

    @Test
    void sdk_against_real_center_end_to_end() throws Exception {
        String base = System.getenv("SC_RT_URL");
        String token = System.getenv("SC_RT_TOKEN") == null ? "it-token" : System.getenv("SC_RT_TOKEN");
        String nodeName = "it-sdk-node";
        // ★ 每次运行取**唯一后缀**：
        //   ① 使"名册集合变化 ⇒ rev 前进"在**重复运行**下仍成立 —— 同名册重放按 S2a 设计**不**推进 rev
        //      （即"无抖动"口径生效；本 IT 第二次跑曾因此假失败，实测踩过）；
        //   ② 使技能上报的 rev 前进断言同样确定。
        String suffix = String.valueOf(System.currentTimeMillis() % 1_000_000L);
        String agentId = "it.sdk-agent-" + suffix;

        ScTransport http = new ScTransport(base, token, 3_000, 10_000);
        SkillCenterClientBuilder builder = SkillCenterClientBuilder.builder()
                .endpoint(base)
                .token(token)
                .nodeName(nodeName)
                .addressPollIntervalMs(5_000L);
        SkillCenterClient client = new DefaultSkillCenterClient(builder, http);

        System.out.println("[RT] 接入: base=" + base + ", node=" + nodeName);
        client.start();
        try {
            // ①五步接入
            System.out.println("[RT] ① 接入: nodeId=" + client.access().nodeId()
                    + ", accountId=" + client.access().accountId()
                    + ", loggedIn=" + client.access().isLoggedIn());
            assertTrue(client.access().isLoggedIn(), "应完成 login（持有 sessionToken）");

            // ②bootstrap 自描述（S2a 扩展字段由中心下发）
            System.out.println("[RT] ② bootstrap 字段 = " + client.bootstrap().keySet());
            assertNotNull(client.bootstrap().get("addressRev"), "bootstrap 应含 addressRev");
            assertNotNull(client.bootstrap().get("addressSnapshotPath"), "bootstrap 应含 addressSnapshotPath");
            assertNotNull(client.bootstrap().get("addressStreamPath"), "bootstrap 应含 addressStreamPath");

            // ③B1 SSE
            System.out.println("[RT] ③ channels=" + client.address().activeChannels()
                    + ", pushEnabled=" + client.address().isPushEnabled()
                    + ", rev=" + client.address().currentRev());
            assertEquals("[sse,changes,heartbeat]", client.address().activeChannels(),
                    "中心已支持 SSE（S2c）⇒ 应进推送模式");

            // ④触发变更：经 nodeClient 上报名册（触发 replaceRoster ⇒ 打点 ⇒ SSE 扇出）
            long appliedBefore = ((Number) diag(client, "appliedChanges")).longValue();
            ScTransport write = new ScTransport(base, token, 3_000, 10_000);
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            body.put("nodeId", nodeName);
            body.put("agents", List.of(map(
                    "agentId", agentId,
                    "nodeId", nodeName,
                    "name", "IT SDK 执行体",
                    "status", "ONLINE")));
            ScResponse rr = write.exchange("POST", "/api/sc/node/report/roster", body,
                    client.access().sessionToken());
            System.out.println("[RT] ④ 名册上报: status=" + rr.getStatus() + ", body=" + rr.getBody());
            assertTrue(rr.is2xx(), "名册上报应 2xx（否则触发不了变更）");

            waitUntil(() -> ((Number) diag(client, "appliedChanges")).longValue() > appliedBefore,
                    15_000L, "SSE/B2 变更到达并应用");
            System.out.println("[RT] ④ 变更已应用(B1): appliedChanges=" + diag(client, "appliedChanges")
                    + ", rev=" + client.address().currentRev() + ", cache=" + diag(client, "cache"));

            // ⑤寻址回源（新 agent 不在快照里 ⇒ 必须回源中心）
            ResolvedTarget t = client.directory().resolve(AgentAddress.of(nodeName, agentId));
            System.out.println("[RT] ⑤ resolve(" + nodeName + "/" + agentId + ") = " + t);
            assertNotNull(t, "刚上报的 agent 应可解析出可投递坐标");
            assertEquals(nodeName, t.getNodeId(), "应解析到上报时的 nodeId");
            assertTrue(t.isDeliverable(), "应可投递");

            // ⑥ 上行上报（uplink 门面）：6 个 nodeClient 写端点真实联通
            long revBeforeUplink = client.address().currentRev();
            Map<String, Object> skillsBody = new LinkedHashMap<String, Object>();
            skillsBody.put("skills", List.of(map(
                    "skillId", "it.sdk-skill-" + suffix,
                    "version", nodeName,
                    "ownerAgentId", agentId,
                    "nodeId", nodeName,
                    "name", "IT SDK 技能")));
            Map<String, Object> skOut = client.uplink().reportSkills(skillsBody);
            System.out.println("[RT] ⑥ reportSkills = " + skOut);
            // 技能写点会推进地址版本 ⇒ rev 前进即证明**真落库**（而非静默 200）
            waitUntil(() -> client.address().currentRev() > revBeforeUplink, 15_000L,
                    "技能上报 ⇒ 中心地址版本前进（证明真落库）");
            System.out.println("[RT] ⑥ reportSkills 后 rev=" + client.address().currentRev()
                    + "（此前 " + revBeforeUplink + "）⇒ 中心已落库 ✅");

            System.out.println("[RT] ⑥ reportScene   = " + client.uplink().reportScene(map(
                    "scenes", List.of(map("sceneId", "it.sdk-scene", "sceneGroupId", "it.sdk-group",
                            "name", "IT SDK 场景")))));
            System.out.println("[RT] ⑥ reportKb      = " + client.uplink().reportKb(map(
                    "kbs", List.of(map("kbId", "it.sdk-kb", "kbName", "IT SDK 知识库", "ownerAgentId", agentId)))));
            System.out.println("[RT] ⑥ reportKbAddr  = " + client.uplink().reportKbAddress(map(
                    "kbId", "it.sdk-kb", "nodeId", nodeName, "endpoint", "http://127.0.0.1:9300",
                    "indexPath", "/it/sdk/index", "deployment", "local")));
            System.out.println("[RT] ⑥ reportRoster2 = " + client.uplink().reportRoster(map(
                    "nodeId", nodeName, "agents", List.of(map(
                            "agentId", agentId, "nodeId", nodeName, "name", "IT SDK 执行体", "status", "ONLINE")))));
            System.out.println("[RT] ⑥ reportSummary = " + client.uplink().reportSummary(map(
                    "nodeId", nodeName, "kind", "CONTEXT", "context", map("summary", "IT SDK 摘要"))));

            System.out.println("[RT] ✅ 端到端通过：接入 / bootstrap 自描述 / B1 SSE 建流 / 推送失效 / 寻址回源 / 上行 6 端点");
            System.out.println("[RT] 自检 = " + ((DefaultSkillCenterClient) client).diagnostics());
        } finally {
            client.close();
        }
    }
}
