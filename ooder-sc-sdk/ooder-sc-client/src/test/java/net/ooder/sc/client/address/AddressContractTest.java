package net.ooder.sc.client.address;

import net.ooder.sc.spi.address.AddressKeys;
import net.ooder.sc.spi.address.AgentAddress;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2a 契约单测：**地址文法**（{@link AgentAddress}）与**变更键口径**（{@link AddressKeys}）。
 *
 * <p>这两者是"中心 ↔ 消费端"唯一的约定面：中心生成变更键、消费端据此精准失效缓存；
 * 一旦口径漂移会导致"缓存永不失效"或"过度失效"。故以测试固化。</p>
 */
class AddressContractTest {

    // ==================== 地址文法 ====================

    @Test
    void address_parse_full() {
        AgentAddress a = AgentAddress.parse(
                "sc://studio-8104/fin.bank-statement/bank-statement?skill=bank-statement&v=42");
        assertEquals("studio-8104", a.getNodeId());
        assertEquals("fin.bank-statement", a.getAccountId());
        assertEquals("bank-statement", a.getCapability());
        assertEquals("bank-statement", a.getSkillId());
        assertEquals(42L, a.getRev());
    }

    @Test
    void address_parse_without_scheme_and_segments() {
        AgentAddress a = AgentAddress.parse("studio-8104");
        assertEquals("studio-8104", a.getNodeId());
        assertFalse(a.hasAccount());
        assertFalse(a.hasCapability());
    }

    @Test
    void address_rules_p0_to_p6() {
        assertEquals(AgentAddress.Rule.P0_EXACT,
                AgentAddress.of("n1", "fin.x", "x").rule());
        assertEquals(AgentAddress.Rule.P1_NODE_ACCOUNT,
                AgentAddress.of("n1", "fin.x").rule());
        assertEquals(AgentAddress.Rule.P2_NODE_CAPABILITY,
                AgentAddress.of("n1", null, "x").rule());
        assertEquals(AgentAddress.Rule.P2_NODE_CAPABILITY,
                AgentAddress.parse("sc://n1").rule());
        assertEquals(AgentAddress.Rule.P3_ACCOUNT_CAPABILITY,
                AgentAddress.accountWide("fin.x", "x").rule());
        assertEquals(AgentAddress.Rule.P4_CAPABILITY_ONLY,
                AgentAddress.capabilityOnly("x").rule());
        assertEquals(AgentAddress.Rule.P6_UNDELIVERABLE,
                AgentAddress.of(null, null, null).rule());
        assertEquals(AgentAddress.Rule.P6_UNDELIVERABLE,
                AgentAddress.accountWide("fin.x", null).rule());
    }

    @Test
    void address_key_is_stable() {
        assertEquals("studio-8104|fin.bank-statement|bank-statement",
                AgentAddress.of("studio-8104", "fin.bank-statement", "bank-statement").key());
        assertEquals("studio-8104|fin.bank-statement|*",
                AgentAddress.of("studio-8104", "fin.bank-statement").key());
    }

    // ==================== 变更键口径 ====================

    @Test
    void change_keys_format() {
        assertEquals("studio-8104|fin.bank-statement|*", AddressKeys.agent("studio-8104", "fin.bank-statement"));
        assertEquals("studio-8104|*|*", AddressKeys.node("studio-8104"));
        assertTrue(AddressKeys.isNodeLevel("studio-8104|*|*"));
        assertFalse(AddressKeys.isNodeLevel("studio-8104|fin.bank-statement|*"));
    }

    @Test
    void agent_level_change_invalidates_all_capabilities_of_that_agent() {
        String change = AddressKeys.agent("studio-8104", "fin.bank-statement");
        // 同 agent 下任意 capability ⇒ 命中
        assertTrue(AddressKeys.matches("studio-8104|fin.bank-statement|bank-statement", change));
        assertTrue(AddressKeys.matches("studio-8104|fin.bank-statement|another", change));
        assertTrue(AddressKeys.matches("studio-8104|fin.bank-statement|*", change));
        // 其它 agent / 其它节点 ⇒ 不命中
        assertFalse(AddressKeys.matches("studio-8104|fin.voucher|x", change));
        assertFalse(AddressKeys.matches("studio-8014|fin.bank-statement|bank-statement", change));
    }

    @Test
    void node_level_change_invalidates_whole_node() {
        String change = AddressKeys.node("studio-8104");
        assertTrue(AddressKeys.matches("studio-8104|fin.bank-statement|bank-statement", change));
        assertTrue(AddressKeys.matches("studio-8104|fin.voucher|voucher", change));
        assertTrue(AddressKeys.matches("studio-8104|*|*", change));
        assertFalse(AddressKeys.matches("studio-8108|fin.bank-statement|bank-statement", change));
    }

    @Test
    void exact_change_key_matches_only_itself() {
        String change = "studio-8104|fin.x|cap-a";
        assertTrue(AddressKeys.matches("studio-8104|fin.x|cap-a", change));
        assertFalse(AddressKeys.matches("studio-8104|fin.x|cap-b", change));
    }
}
