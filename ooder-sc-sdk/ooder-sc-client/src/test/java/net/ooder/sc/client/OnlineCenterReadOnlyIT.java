package net.ooder.sc.client;

import net.ooder.sc.client.skillcenter.PeerTypeRoles;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * ★★ **线上中心「只读」验证**（默认不跑；**绝不写**）· 2026-10-13
 *
 * <h3>为什么必须单独一个类（而不是复用 RealCenterIT）</h3>
 * <p>线上中心的鉴权口径与开发态**不同**：线上**已装配** {@code JdsClusterAuthPort}
 * （{@code SharedTokenJdsAuthPort}）⇒ appClient 读面会**真验票**；而开发态因该端口未装配，
 * 过滤器降级为"**仅校验 token 存在**" ⇒ **恰好掩盖令牌类型错**（§28 实测）。
 * 故需要一个能指向**线上**的验证；而 {@code RealCenterIT} 会 register/activate/login
 * （**写**：节点+执行体入库）⇒ 不可对线上跑。</p>
 *
 * <h3>安全约束（硬性）</h3>
 * <ul>
 *   <li><b>不调 {@code start()}</b>、不 {@code register/activate/login/heartbeat} ⇒ 全程**零写**；</li>
 *   <li>只走 appClient 读面：{@code GET /api/sc/app/nodes}、{@code POST /api/sc/app/resolve}
 *       （后者语义为**查询**，中心侧无副作用）；</li>
 *   <li>令牌经**环境变量**注入 ⇒ **不入库**。</li>
 * </ul>
 *
 * <h3>启用（经 SSH 端口转发，避免暴露中心端口）</h3>
 * <pre>
 *   plink -L 18125:127.0.0.1:8125 ... -N ubuntu@&lt;host&gt;
 *   set SC_ONLINE_URL=http://127.0.0.1:18125
 *   set SC_ONLINE_TOKEN=&lt;app 令牌（见 _deploy/_sc-auth.conf 的 SKILL_CENTER_TOKEN）&gt;
 *   mvn -f ooder-sc-sdk/pom.xml test -Dtest=OnlineCenterReadOnlyIT
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "SC_ONLINE_URL", matches = ".+")
class OnlineCenterReadOnlyIT {

    /** 只读客户端：**刻意不 start()**（start 会 register/activate/login = 写）。 */
    private static SkillCenterClient readOnly(String token) {
        return SkillCenterClientBuilder.builder()
                .endpoint(System.getenv("SC_ONLINE_URL"))
                .token(token)
                .nodeName("ro-probe")
                .sseEnabled(false)
                .build();
    }

    private static String appToken() {
        return System.getenv("SC_ONLINE_TOKEN");
    }

    @Test
    void online_appclient_read_face_works_with_app_token() {
        assumeTrue(appToken() != null && !appToken().isEmpty(), "需 SC_ONLINE_TOKEN");
        SkillCenterClient c = readOnly(appToken());
        try {
            List<Map<String, Object>> nodes = c.nodes().nodes();
            System.out.println("[RO] 线上节点数 = " + nodes.size());
            assertFalse(nodes.isEmpty(),
                    "app 令牌应能读到节点快照；为空 ⇒ appClient 读面/令牌/认证面有问题（§28 类故障）");

            int withNodeId = 0;
            int withLoad = 0;
            for (Map<String, Object> n : nodes) {
                if (n.get("nodeId") != null) {
                    withNodeId++;
                }
                if (n.get("loadActive") != null || n.get("loadCpu") != null || n.get("loadMem") != null) {
                    withLoad++;
                }
            }
            assertEquals(nodes.size(), withNodeId, "每行都应含 nodeId（形态核对）");
            assertTrue(withLoad > 0, "线上应至少有节点上报过负载字段（负载择优的数据源）");
            System.out.println("[RO] 带负载字段的节点 = " + withLoad + "/" + nodes.size());

            String first = String.valueOf(nodes.get(0).get("nodeId"));
            assertNotNull(c.nodes().node(first), "单节点便捷取应命中: " + first);
            assertNull(c.nodes().node("__no_such_node__"), "未命中应 null");
            System.out.println("[RO] 样例行 = " + nodes.get(0));
        } finally {
            c.close();
        }
    }

    @Test
    void online_wrong_token_yields_empty_best_effort() {
        // 线上已装配 JDSServer 认证 ⇒ 非 app 令牌必然被拒（§28 的失败形态）；
        // 而读面 best-effort ⇒ 表现为空表且**不外抛**（不是报错）
        SkillCenterClient c = readOnly("bogus-not-the-app-token");
        try {
            assertTrue(c.nodes().nodes().isEmpty(),
                    "错误令牌 ⇒ 线上 JDS_AUTH_FAILED ⇒ best-effort 空表（不外抛）");
        } finally {
            c.close();
        }
    }

    @Test
    void online_resolve_returns_deliverable_coordinate() {
        SkillCenterClient c = readOnly(appToken());
        try {
            List<Map<String, Object>> nodes = c.nodes().nodes();
            String accountId = null;
            for (Map<String, Object> n : nodes) {
                Object a = n.get("accountId");
                if (a != null && !String.valueOf(a).trim().isEmpty()) {
                    accountId = String.valueOf(a).trim();
                    break;
                }
            }
            assumeTrue(accountId != null, "线上暂无可用 accountId（节点未激活）");

            ResolvedTarget rt = c.directory().resolve(
                    AgentAddress.accountWide(accountId, AgentAddress.WILDCARD));
            System.out.println("[RO] resolve(accountWide " + accountId + ") = "
                    + (rt == null ? "null" : (rt.getNodeId() + " / " + rt.getWebUrl())));
            // 节点账户 ≠ 执行体账户 ⇒ 此处**允许 null**（不构成失败）；强断言见下一条按能力寻址
            assertTrue(rt == null || rt.getNodeId() != null, "命中时应含 nodeId（可投递坐标）");
        } finally {
            c.close();
        }
    }

    // ==================== ★ §31 线上 role→capabilities 对账（棘轮式，只读） ====================

    /** 与 SDK {@code PeerTypeRoles} 表**已知一致**的角色 ⇒ 硬断言（任一侧变化即失败，强制有意识决策）。 */
    private static final List<String> CONSISTENT_ROLES = List.of(
            "BPM_AGENT", "KNOWLEDGE_AGENT", "ORG_AGENT", "VFS_NAMENODE_AGENT", "VFS_STORE_AGENT");

    /**
     * 已知**分歧**（非缺陷，但**不得静默**）：
     * <ul>
     *   <li>{@code ROUTE_AGENT} / {@code END_AGENT} —— 线上能力串由 {@code ooder-rad} 插件的
     *       <b>配置</b>产出（{@code ooder.cluster.registration.capabilities}），**不经过**角色表；</li>
     *   <li>{@code MESSAGE_AGENT} —— {@code im-ai} 的 {@code ImClusterJoinClient} <b>硬编码第二份映射</b>
     *       （{@code collab-im,event-router,message-index}）⇒ S4 归并项（合并前须决断，盲改会改变 im 上报值）。</li>
     * </ul>
     */
    private static final List<String> KNOWN_DIVERGENT_ROLES = List.of(
            "ROUTE_AGENT", "END_AGENT", "MESSAGE_AGENT");

    @Test
    void online_role_capability_reconciliation() {
        SkillCenterClient c = readOnly(appToken());
        try {
            List<Map<String, Object>> nodes = c.nodes().nodes();
            assumeTrue(!nodes.isEmpty(), "线上无节点 ⇒ 无法对账");

            Set<String> seenRoles = new LinkedHashSet<String>();
            int identical = 0;
            int divergent = 0;
            for (Map<String, Object> n : nodes) {
                Object roleObj = n.get("role");
                if (roleObj == null || String.valueOf(roleObj).trim().isEmpty()) {
                    continue;
                }
                String role = String.valueOf(roleObj).trim();
                seenRoles.add(role);
                String online = capsOf(n);
                String table = PeerTypeRoles.capabilities(role);

                // ① 未知角色 ⇒ 失败（新角色必须显式评估是否纳入 SDK 表）
                assertTrue(PeerTypeRoles.capabilitiesTable().containsKey(role)
                                || KNOWN_DIVERGENT_ROLES.contains(role),
                        "线上出现**未知角色**（须评估是否纳入 PeerTypeRoles 表）: " + role
                                + " node=" + n.get("nodeId"));

                if (online.equals(table)) {
                    identical++;
                    System.out.println("[RO] ✅ " + role + " 一致: " + online);
                } else {
                    divergent++;
                    System.out.println("[RO] ⚠ " + role + " 分歧: 线上=[" + online + "] SDK表=[" + table + "]"
                            + (KNOWN_DIVERGENT_ROLES.contains(role) ? "（已知：见 §31）" : ""));
                    // ② 已知一致角色若变分歧 ⇒ 失败（棘轮：防表或生产者静默漂移）
                    assertFalse(CONSISTENT_ROLES.contains(role),
                            "★ 已知一致角色发生漂移（须有意识决策）: " + role
                                    + " 线上=[" + online + "] SDK表=[" + table + "]");
                }
            }
            System.out.println("[RO] 对账小结: 角色 " + seenRoles + "；一致节点 " + identical
                    + "；分歧节点 " + divergent + "（已知原因见文档 §31）");
            assertFalse(seenRoles.isEmpty(), "应至少解析出一个角色");
        } finally {
            c.close();
        }
    }

    private static String capsOf(Map<String, Object> node) {
        Object caps = node.get("capabilities");
        if (caps instanceof List) {
            StringBuilder sb = new StringBuilder();
            for (Object o : (List<?>) caps) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(o);
            }
            return sb.toString();
        }
        return "";
    }

    @Test
    void online_resolve_by_capability_returns_candidate_set() {
        // ★ 关键：中心的**组播**按 {@code SC_SKILL}（已注册技能/提供者）解析，
        //   **不是**节点的 {@code capabilities} 列（实测：skills=["mcp-server"] 返 0 候选，
        //   而 skills=["a2a-parallel-collaboration"] 返 4 候选）。故须指定**真实技能 id**：
        //     set SC_ONLINE_SKILL=a2a-parallel-collaboration
        String skill = System.getenv("SC_ONLINE_SKILL");
        if (skill == null || skill.trim().isEmpty()) {
            System.out.println("[RO] 未提供 SC_ONLINE_SKILL ⇒ 跳过组播断言（技能 id 随线上数据变化）");
        }
        assumeTrue(skill != null && !skill.trim().isEmpty(),
                "组播按已注册技能解析；请设 SC_ONLINE_SKILL=<线上真实技能 id>");

        SkillCenterClient c = readOnly(appToken());
        try {
            List<ResolvedTarget> cands = c.directory().resolveCandidates(
                    AgentAddress.capabilityOnly(skill.trim()));
            System.out.println("[RO] resolveCandidates(skill=" + skill + ") = " + cands.size() + " 个候选");
            for (ResolvedTarget t : cands) {
                System.out.println("[RO]   候选 nodeId=" + t.getNodeId() + " by=" + t.getMatchedBy());
            }
            assertFalse(cands.isEmpty(), "该技能应返回在线候选（线上确已注册该技能）");
            assertNotNull(cands.get(0).getNodeId(), "候选应含 nodeId");
            assertEquals("skills-multicast", cands.get(0).getMatchedBy(), "应保留中心口径 matchedBy");
            // 单点语义对组播**刻意**返回 null（契约：无唯一答案）—— 这正是修复前的"永远 null"，
            // 现已明确为**有意**行为，候选集请走 resolveCandidates()
            assertNull(c.directory().resolve(AgentAddress.capabilityOnly(skill.trim())),
                    "组播 ⇒ 单点无唯一答案 ⇒ null（契约如此，非缺陷）");
        } finally {
            c.close();
        }
    }
}
