package net.ooder.sc.client.skillcenter;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ S4-c(2026-10-11)：**业务执行体角色收敛与归一**（对齐 {@code docs/workflow-concept-alignment.md} §8.13）。
 *
 * <h3>3 业务角色</h3>
 * <ul>
 *   <li>{@code MCP_AGENT} —— 有状态 / 独立账号 / 独立部署；</li>
 *   <li>{@code ROUTE_AGENT} —— 有状态 / 寄宿 / 内置（M 产品 Agent 或宿主）；</li>
 *   <li>{@code END_AGENT} —— 无状态 / 无账号。</li>
 * </ul>
 *
 * <h3>归一（阶段一：节点侧）</h3>
 * <p>旧的角色别名收敛为上述 3 角色：{@code SCENE_AGENT → MCP_AGENT}（独立服务）、
 * {@code STUDIO_AGENT → ROUTE_AGENT}（宿主内置）；基础设施角色（VFS/ORG/KNOWLEDGE/BPM/MESSAGE/TEST）
 * 原样保留。**这是节点侧的"定义归一"，非中心侧读入兼容垫片**（§8.13.5）。</p>
 */
public final class PeerTypeRoles {

    /** 业务执行体 3 角色（顺序即优先级展示顺序）。 */
    public static final List<String> BUSINESS_ROLES = Arrays.asList("MCP_AGENT", "ROUTE_AGENT", "END_AGENT");

    /** 需要**上报 SG（SceneGroup）**的角色（MCP/ROUTE）。 */
    public static final List<String> SCENE_REPORTING_ROLES = Arrays.asList("MCP_AGENT", "ROUTE_AGENT");

    /** 未知/空角色的能力**回落值**（协议既有口径，勿改）。 */
    public static final String DEFAULT_CAPABILITIES = "vfs-service,file-management";

    /**
     * ★ 2026-10-12（S4 最小切口）：**角色 → 能力串的唯一权威表**。
     *
     * <p>动因（实测）：该表此前在 {@code agent-sdk-core/sdk/cluster/agent/ClusterJoinClient}
     * 与 {@code vfs-core/vfs/cluster/ClusterJoinClient} 各存一份，**逐字节相同**（两份皆注明
     * "与 aiserver AgentSdkConfig.buildCapabilities 保持一致"）⇒ 属纯复制，收敛到本类。</p>
     *
     * <p><b>语义冻结（刻意不做归一化）</b>：本表按**原样精确匹配**（大小写敏感），且
     * <b>不</b>先经 {@link #canonicalBusinessRole} —— 因别名键（{@code SCENE_AGENT}/{@code STUDIO_AGENT}）
     * 的能力串与归一后的角色**不同**（前者 {@code scene-engine,rad-scene}，后者 {@code mcp-server,...}）。
     * 若先归一会**改变行为**，故保持与下沉前逐字节等价。</p>
     */
    private static final Map<String, String> CAPABILITIES;

    static {
        Map<String, String> m = new LinkedHashMap<String, String>();
        m.put("ROUTE_AGENT", "vfs-service,file-management,route-relay");
        m.put("MCP_AGENT", "mcp-server,bpm-engine,process-management");
        m.put("BPM_AGENT", "mcp-server,bpm-engine,process-management");
        m.put("VFS_STORE_AGENT", "vfs-store,chunk-storage,md5-dedup");
        m.put("VFS_NAMENODE_AGENT", "vfs-namenode,path-resolve,metadata");
        m.put("ORG_AGENT", "org-service,org-structure,user-roster");
        m.put("KNOWLEDGE_AGENT", "knowledge-lucene,lucene-search,ingest,stats");
        m.put("SCENE_AGENT", "scene-engine,rad-scene");
        m.put("STUDIO_AGENT", "studio,rad-scene,client");
        m.put("TEST_AGENT", "test");
        // ★ §31（2026-10-13）：以**线上在跑值**为准（im-ai `ImClusterJoinClient` 原硬编码此串，
        //   线上 im-9010 节点实测即此值）；原值 mqtt-broker,event-router,message-queue 与生产不符。
        m.put("MESSAGE_AGENT", "collab-im,event-router,message-index");
        CAPABILITIES = Collections.unmodifiableMap(m);
    }

    /** 只读视图（诊断/对账用）。 */
    public static Map<String, String> capabilitiesTable() {
        return CAPABILITIES;
    }

    /**
     * 角色 → 能力串（节点注册时上报的 {@code capabilities}）。
     *
     * <p>与原两份内联实现**逐字节等价**：精确匹配；未知/空 ⇒ {@link #DEFAULT_CAPABILITIES}。</p>
     */
    public static String capabilities(String role) {
        if (role == null) {
            return DEFAULT_CAPABILITIES;
        }
        String v = CAPABILITIES.get(role);
        return v == null ? DEFAULT_CAPABILITIES : v;
    }

    private PeerTypeRoles() {}

    /**
     * 角色别名归一（节点侧阶段一）：{@code SCENE_AGENT→MCP_AGENT}、{@code STUDIO_AGENT→ROUTE_AGENT}；
     * 其余（含基础设施角色）原样返回；空 → 空。
     */
    public static String canonicalBusinessRole(String role) {
        if (role == null) {
            return null;
        }
        String r = role.trim();
        if (r.isEmpty()) {
            return r;
        }
        if ("SCENE_AGENT".equalsIgnoreCase(r)) {
            return "MCP_AGENT";
        }
        if ("STUDIO_AGENT".equalsIgnoreCase(r)) {
            return "ROUTE_AGENT";
        }
        return r;
    }

    /** 该角色是否需要上报 SG（MCP_AGENT/ROUTE_AGENT ⇒ true；END_AGENT 与基础设施 ⇒ false）。 */
    public static boolean reportsScenes(String role) {
        String r = canonicalBusinessRole(role);
        if (r == null) {
            return false;
        }
        for (String s : SCENE_REPORTING_ROLES) {
            if (s.equalsIgnoreCase(r)) {
                return true;
            }
        }
        return false;
    }
}
