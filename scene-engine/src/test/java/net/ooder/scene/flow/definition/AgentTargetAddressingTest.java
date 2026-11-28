package net.ooder.scene.flow.definition;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11（S1/G1）：{@link AgentTargetAddressing} 映射与"命中率"回归用例。
 *
 * <p>锁定契约：{@code domain}=命名空间 + {@code role}=能力段 ⇒ {@code "{domain}.{role}"}（agentId）；
 * 显式 capability 优先；无声明 ⇒ null。</p>
 */
class AgentTargetAddressingTest {

    /** 名册真源（workspace/finance/.../agents.yaml）中的执行体 agentId（namespace=fin）。 */
    private static final List<String> FINANCE_ROSTER = Arrays.asList(
            "fin.bank-statement", "fin.reimburse", "fin.invoice-recon",
            "fin.ledger-aging", "fin.tax", "fin.voucher-fill");

    @Test
    @DisplayName("G1-1 domain+role ⇒ {domain}.{role}（agentId 形态）")
    void domainPlusRole() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");
        cfg.put("role", "bank-statement");

        assertEquals("fin.bank-statement", AgentTargetAddressing.resolveKey(cfg, null));
    }

    @Test
    @DisplayName("G1-2 嵌套 agentTarget 形态等价于扁平键")
    void nestedAgentTarget() {
        Map<String, Object> target = new HashMap<>();
        target.put("domain", "fin");
        target.put("role", "tax");
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("agentTarget", target);

        assertEquals("fin.tax", AgentTargetAddressing.resolveKey(cfg, null));
    }

    @Test
    @DisplayName("G1-3 显式 capabilityId 优先于 role/domain（存量零回归）")
    void explicitCapabilityWins() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("capabilityId", "legacy-cap");
        cfg.put("domain", "fin");
        cfg.put("role", "tax");

        assertEquals("legacy-cap", AgentTargetAddressing.resolveKey(cfg, null));
    }

    @Test
    @DisplayName("G1-4 capabilityRefs[0] 优先于 agentTarget.capability 之外的 role/domain")
    void capabilityRefsWins() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("role", "tax");

        assertEquals("ref-cap", AgentTargetAddressing.resolveKey(cfg, Arrays.asList("ref-cap")));
    }

    @Test
    @DisplayName("G1-5 仅 role ⇒ role（能力段）")
    void roleOnly() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("role", "bank-statement");

        assertEquals("bank-statement", AgentTargetAddressing.resolveKey(cfg, null));
    }

    @Test
    @DisplayName("G1-6 仅 domain ⇒ domain（弱寻址）")
    void domainOnly() {
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("domain", "fin");

        assertEquals("fin", AgentTargetAddressing.resolveKey(cfg, null));
    }

    @Test
    @DisplayName("G1-7 无任何声明 ⇒ null")
    void none() {
        assertNull(AgentTargetAddressing.resolveKey(new HashMap<>(), null));
        assertNull(AgentTargetAddressing.resolveKey(null, null));
    }

    @Test
    @DisplayName("G1-8 命中率：domain=fin + role=<能力段> ⇒ 名册 agentId（6/6 命中）")
    void rosterHitRate() {
        int hit = 0;
        for (String agentId : FINANCE_ROSTER) {
            String capability = agentId.substring(agentId.indexOf('.') + 1);
            Map<String, Object> cfg = new HashMap<>();
            cfg.put("domain", "fin");
            cfg.put("role", capability);

            String key = AgentTargetAddressing.resolveKey(cfg, null);
            assertEquals(agentId, key, "应映射为名册 agentId: " + agentId);
            assertTrue(AgentTargetAddressing.isAgentIdKey(key), "应为 agentId 形态: " + key);
            hit++;
        }
        assertEquals(FINANCE_ROSTER.size(), hit, "全部名册执行体应命中");
    }

    @Test
    @DisplayName("G1-9 agentId 形态判定：scene 键不误判")
    void isAgentIdKeyGuard() {
        assertTrue(AgentTargetAddressing.isAgentIdKey("fin.bank-statement"));
        assertFalse(AgentTargetAddressing.isAgentIdKey("bank-statement-convert-scene"));
        assertFalse(AgentTargetAddressing.isAgentIdKey("bank-statement"));
        assertFalse(AgentTargetAddressing.isAgentIdKey(""));
        assertFalse(AgentTargetAddressing.isAgentIdKey(null));
    }
}
