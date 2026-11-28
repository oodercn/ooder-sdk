package net.ooder.sc.client.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S4-c: {@code peerType} 值域收敛（3 业务角色 + 基础设施）回归用例。
 */
class RegisterRequestPeerTypeTest {

    @Test
    @DisplayName("S4c-4 值域：含 3 业务角色，不含 SCENE_AGENT/STUDIO_AGENT")
    void peerTypeDomain() {
        List<String> types = RegisterRequest.PEER_TYPES;
        assertTrue(types.contains("MCP_AGENT"));
        assertTrue(types.contains("ROUTE_AGENT"));
        assertTrue(types.contains("END_AGENT"));
        // 基础设施保留
        assertTrue(types.contains("VFS_STORE_AGENT"));
        assertTrue(types.contains("KNOWLEDGE_AGENT"));
        // 旧别名移除
        assertFalse(types.contains("SCENE_AGENT"));
        assertFalse(types.contains("STUDIO_AGENT"));
    }

    @Test
    @DisplayName("S4c-5 校验：旧别名 peerType 被拒；3 角色与基础设施被接受")
    void validate() {
        RegisterRequest legacy = base();
        legacy.setPeerType("STUDIO_AGENT");
        assertTrue(legacy.validate().stream().anyMatch(e -> e.contains("peerType")));

        RegisterRequest ok = base();
        ok.setPeerType("ROUTE_AGENT");
        assertTrue(ok.validate().isEmpty(), "应通过: " + ok.validate());

        RegisterRequest infra = base();
        infra.setPeerType("KNOWLEDGE_AGENT");
        assertTrue(infra.validate().isEmpty());
    }

    private static RegisterRequest base() {
        RegisterRequest r = new RegisterRequest();
        r.setNodeId("node-1");
        r.setNodeName("node-1");
        return r;
    }
}
