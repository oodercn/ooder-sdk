package net.ooder.sc.client.skillcenter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S4-c: {@link PeerTypeRoles} 角色归一与 SG 上报策略回归用例。
 */
class PeerTypeRolesTest {

    @Test
    @DisplayName("S4c-1 角色别名归一：SCENE_AGENT→MCP_AGENT，STUDIO_AGENT→ROUTE_AGENT")
    void canonicalAliases() {
        assertEquals("MCP_AGENT", PeerTypeRoles.canonicalBusinessRole("SCENE_AGENT"));
        assertEquals("ROUTE_AGENT", PeerTypeRoles.canonicalBusinessRole("STUDIO_AGENT"));
        assertEquals("MCP_AGENT", PeerTypeRoles.canonicalBusinessRole("scene_agent"));
    }

    @Test
    @DisplayName("S4c-2 3 业务角色与基础设施角色原样保留")
    void canonicalKeep() {
        assertEquals("MCP_AGENT", PeerTypeRoles.canonicalBusinessRole("MCP_AGENT"));
        assertEquals("ROUTE_AGENT", PeerTypeRoles.canonicalBusinessRole("ROUTE_AGENT"));
        assertEquals("END_AGENT", PeerTypeRoles.canonicalBusinessRole("END_AGENT"));
        assertEquals("VFS_STORE_AGENT", PeerTypeRoles.canonicalBusinessRole("VFS_STORE_AGENT"));
        assertEquals("KNOWLEDGE_AGENT", PeerTypeRoles.canonicalBusinessRole("KNOWLEDGE_AGENT"));
        assertEquals(null, PeerTypeRoles.canonicalBusinessRole(null));
    }

    @Test
    @DisplayName("S4c-3 SG 上报策略：仅 MCP_AGENT/ROUTE_AGENT")
    void reportsScenes() {
        assertTrue(PeerTypeRoles.reportsScenes("MCP_AGENT"));
        assertTrue(PeerTypeRoles.reportsScenes("ROUTE_AGENT"));
        assertTrue(PeerTypeRoles.reportsScenes("STUDIO_AGENT"));   // 归一后 = ROUTE_AGENT
        assertTrue(PeerTypeRoles.reportsScenes("SCENE_AGENT"));    // 归一后 = MCP_AGENT
        assertFalse(PeerTypeRoles.reportsScenes("END_AGENT"));
        assertFalse(PeerTypeRoles.reportsScenes("VFS_STORE_AGENT"));
        assertFalse(PeerTypeRoles.reportsScenes(null));
    }

    @Test
    @DisplayName("S4切口-1 能力串权威表：与下沉前逐字节等价（含别名键独立、回落值、大小写敏感）")
    void capabilitiesTable_golden() {
        assertEquals("mcp-server,bpm-engine,process-management", PeerTypeRoles.capabilities("MCP_AGENT"));
        assertEquals("mcp-server,bpm-engine,process-management", PeerTypeRoles.capabilities("BPM_AGENT"));
        assertEquals("vfs-service,file-management,route-relay", PeerTypeRoles.capabilities("ROUTE_AGENT"));
        assertEquals("vfs-store,chunk-storage,md5-dedup", PeerTypeRoles.capabilities("VFS_STORE_AGENT"));
        assertEquals("vfs-namenode,path-resolve,metadata", PeerTypeRoles.capabilities("VFS_NAMENODE_AGENT"));
        assertEquals("org-service,org-structure,user-roster", PeerTypeRoles.capabilities("ORG_AGENT"));
        assertEquals("knowledge-lucene,lucene-search,ingest,stats", PeerTypeRoles.capabilities("KNOWLEDGE_AGENT"));
        assertEquals("scene-engine,rad-scene", PeerTypeRoles.capabilities("SCENE_AGENT"),
                "别名键保持独立：不得先归一（否则会变成 mcp-server,... ⇒ 行为漂移）");
        assertEquals("studio,rad-scene,client", PeerTypeRoles.capabilities("STUDIO_AGENT"));
        assertEquals("test", PeerTypeRoles.capabilities("TEST_AGENT"));
        assertEquals("collab-im,event-router,message-index", PeerTypeRoles.capabilities("MESSAGE_AGENT"),
                "★ §31：以**线上在跑值**为准（原值 mqtt-broker,… 与生产不符）");
    }

    @Test
    @DisplayName("S4切口-2 能力串回落：未知/空/END_AGENT/大小写不同 ⇒ 默认值")
    void capabilitiesTable_fallback() {
        assertEquals("vfs-service,file-management", PeerTypeRoles.capabilities("END_AGENT"));
        assertEquals("vfs-service,file-management", PeerTypeRoles.capabilities("NOT_A_ROLE"));
        assertEquals("vfs-service,file-management", PeerTypeRoles.capabilities(null));
        assertEquals("vfs-service,file-management", PeerTypeRoles.capabilities("mcp_agent"),
                "精确匹配（大小写敏感），与下沉前一致");
        assertEquals(PeerTypeRoles.DEFAULT_CAPABILITIES, PeerTypeRoles.capabilities(null));
        assertEquals(11, PeerTypeRoles.capabilitiesTable().size(),
                "表项数锁定：新增角色须显式评估（防无意扩域）");
    }
}
