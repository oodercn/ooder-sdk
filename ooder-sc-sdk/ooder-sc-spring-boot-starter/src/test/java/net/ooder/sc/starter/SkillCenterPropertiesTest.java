package net.ooder.sc.starter;

import net.ooder.sc.spi.SkillCenterClient;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S5：属性绑定与"键族 ↔ 构造器"零漂移的单测（**脱离 Spring 上下文**，只用 spring-core）。
 *
 * <p>刻意不用 {@code spring-test} 的 {@code MockEnvironment} —— 全仓未引入 spring-test，
 * 避免为一个断言新增依赖（口径见 starter pom 注释）。</p>
 */
class SkillCenterPropertiesTest {

    /** 用 spring-core 的 MapPropertySource 造一个只读环境（等价 MockEnvironment 的最小用法）。 */
    private static StandardEnvironment env(String... kv) {
        StandardEnvironment e = new StandardEnvironment();
        Map<String, Object> m = new HashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        e.getPropertySources().addFirst(new MapPropertySource("test", m));
        return e;
    }

    @Test
    void defaults_match_documented_keys() {
        SkillCenterProperties p = new SkillCenterProperties();

        assertTrue(p.isEnabled(), "skill.center.enabled 缺省 true");
        assertTrue(p.isAutoStart(), "skill.center.auto-start 缺省 true");
        // ★ §33：role/peerType 缺省为 null，由装配期取值链解析（末级 END_AGENT）
        assertNull(p.getRole(), "缺省 null ⇒ 取 cluster 键（无损接管）");
        assertNull(p.getPeerType(), "缺省 null ⇒ 随角色解析");
        assertEquals(3_000, p.getConnectTimeoutMs());
        assertEquals(10_000, p.getReadTimeoutMs());

        assertEquals(30_000L, p.getCache().getTtlMs());
        assertEquals(5_000L, p.getCache().getNegativeTtlMs());
        assertTrue(p.getCache().isLocalAgentDerivation(), "L0 本地地址运算缺省开");

        assertEquals(5_000L, p.getAddress().getPollIntervalMs(), "B2 拉取周期缺省 5s");
        assertTrue(p.getAddress().isSseEnabled(), "B1 推送缺省开");
    }

    @Test
    void toBuilder_is_the_only_bridge_and_carries_node_name() {
        SkillCenterProperties p = new SkillCenterProperties();
        p.setUrl("http://center:8125");
        p.setNodeName("  studio-8104  ");
        p.getCache().setTtlMs(12_345L);

        SkillCenterClient client = p.toBuilder().build();
        assertNotNull(client);
        // nodeName 是唯一可直接观测的映射结果（其余为内部口径，见 §15 键表）
        assertEquals("studio-8104", client.access().nodeId(), "node-name 应去空格后生效");

        SkillCenterProperties blank = new SkillCenterProperties();
        blank.setUrl("http://center:8125");
        blank.setNodeName("   ");
        assertEquals("sc-node", blank.toBuilder().build().access().nodeId(),
                "空白 node-name 不覆盖 ⇒ 客户端按文档回落并告警");
    }

    @Test
    void role_peer_type_capabilities_follow_lossless_takeover_chain() {
        // ★ §33：与既有生产者（ooder-rad 插件的配置键）同源 ⇒ 启用 SDK 不会改写中心
        //   SC_NODE 的 ROLE / PEER_TYPE / CAPABILITIES（三者均为无条件覆盖）
        SkillCenterProperties p = new SkillCenterProperties();
        StandardEnvironment e = env("ooder.cluster.registration.role", "ROUTE_AGENT",
                "ooder.cluster.registration.capabilities", "rad-studio,nlp-engine,design-service");

        assertEquals("ROUTE_AGENT", SkillCenterAutoConfiguration.resolveRole(p, e),
                "缺省 ⇒ 取 ooder.cluster.registration.role（无损）");
        assertEquals("ROUTE_AGENT", SkillCenterAutoConfiguration.resolvePeerType(p, e, "ROUTE_AGENT"),
                "peerType 缺省 ⇒ 随角色");
        assertEquals("rad-studio,nlp-engine,design-service",
                SkillCenterAutoConfiguration.resolveCapabilities(p, e),
                "缺省 ⇒ 取 ooder.cluster.registration.capabilities（无损）");

        // 显式配置优先
        p.setRole("MCP_AGENT");
        p.setPeerType("MCP_AGENT");
        p.setCapabilities("a,b");
        assertEquals("MCP_AGENT", SkillCenterAutoConfiguration.resolveRole(p, e), "显式优先");
        assertEquals("MCP_AGENT", SkillCenterAutoConfiguration.resolvePeerType(p, e, "ROUTE_AGENT"));
        assertEquals("a,b", SkillCenterAutoConfiguration.resolveCapabilities(p, e), "显式优先");

        // 末级兜底：role 非 null（注册必带），capabilities 为 null（交客户端按角色表推导）
        SkillCenterProperties blank = new SkillCenterProperties();
        assertEquals("END_AGENT", SkillCenterAutoConfiguration.resolveRole(blank, env()),
                "末级兜底非 null ⇒ 注册必带 role");
        assertNull(SkillCenterAutoConfiguration.resolveCapabilities(blank, env()),
                "无配置 ⇒ null（客户端按角色表推导，仍非空）");
    }

    @Test
    void capabilities_is_the_lossless_takeover_prerequisite() {
        // ★ §32：中心 upsertNode 对 SC_NODE.CAPABILITIES 是**无条件覆盖** ⇒ 接管时必须送出
        //   与既有生产者**相同**的能力串，否则会改写线上能力列。
        SkillCenterProperties p = new SkillCenterProperties();
        p.setUrl("http://center:8125");
        assertNull(p.toBuilder().capabilities(), "未配置 ⇒ 交客户端按角色表推导（非空）");

        p.setCapabilities("  rad-studio,nlp-engine,design-service  ");
        assertEquals("rad-studio,nlp-engine,design-service", p.toBuilder().capabilities(),
                "显式配置须去空格后原样映射到 builder（无损接管必配）");
    }

    @Test
    void resolveNodeName_follows_documented_chain() {
        SkillCenterProperties p = new SkillCenterProperties();

        // ① 显式配置优先
        p.setNodeName("explicit-1");
        assertEquals("explicit-1", SkillCenterAutoConfiguration.resolveNodeName(p,
                env("ooder.cluster.node-name", "cluster-1", "spring.application.name", "app",
                        "server.port", "8104")));

        // ② 回退 ooder.cluster.node-name
        p.setNodeName(null);
        assertEquals("cluster-1", SkillCenterAutoConfiguration.resolveNodeName(p,
                env("ooder.cluster.node-name", "cluster-1", "spring.application.name", "app",
                        "server.port", "8104")));

        // ③ 回退 <spring.application.name>-<server.port>
        assertEquals("studio-8104", SkillCenterAutoConfiguration.resolveNodeName(p,
                env("spring.application.name", "studio", "server.port", "8104")));

        // ④ 端口未知：不拼半成品后缀
        assertEquals("studio", SkillCenterAutoConfiguration.resolveNodeName(p,
                env("spring.application.name", "studio")));

        // ⑤ 全空：返回 null（交客户端告警并回落）
        assertNull(SkillCenterAutoConfiguration.resolveNodeName(p, env()));
        assertNull(SkillCenterAutoConfiguration.resolveNodeName(p, (Environment) null));

        // ⑥ peerType **解析后**值域不为空（防 §附A 校验失败）—— 属性缺省为 null，由取值链兜底
        assertFalse(SkillCenterAutoConfiguration
                .resolvePeerType(new SkillCenterProperties(), env(),
                        SkillCenterAutoConfiguration.resolveRole(new SkillCenterProperties(), env()))
                .isEmpty());
        assertFalse(SkillCenterAutoConfiguration
                .resolveRole(new SkillCenterProperties(), env()).isEmpty());
    }
}
