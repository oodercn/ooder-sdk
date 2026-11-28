package net.ooder.sdk.southbound.protocol.model;

/**
 * Agent 节点角色类型。
 * 2026-08-29 扩域：新增远程服务器拆分服务角色（G7），
 * 各角色对应能力描述见 aiserver AgentSdkConfig.buildCapabilities()。
 *
 * <p>★ S4-c(2026-10-11)：**业务执行体收敛为 3 角色**（{@code MCP_AGENT}/{@code ROUTE_AGENT}/{@code END_AGENT}，
 * 对齐 {@code docs/workflow-concept-alignment.md} §8.13 与 {@link RoleType}）；旧别名
 * {@code SCENE_AGENT}/{@code STUDIO_AGENT} **已移除** —— 二者实为绑定不同 Scene 定义的
 * {@code MCP_AGENT}/{@code ROUTE_AGENT}，由 {@code capability} + {@code scenes[]} 区分。
 * 基础设施节点角色保留。</p>
 */
public enum PeerType {
    /** 独立部署的业务执行体（有状态/独立账号）：mcp-server,bpm-engine,process-management */
    MCP_AGENT,
    /** ★ E5-1: BPM_AGENT 别名（bpm-server 实际上报角色，兼容 MCP_AGENT 语义） */
    BPM_AGENT,
    /** 内置/宿主中的路由与编排执行体（有状态/寄宿）：vfs-service,file-management,route-relay */
    ROUTE_AGENT,
    /** 无状态末端执行体：vfs-service,file-management */
    END_AGENT,
    /** VFS 存储节点（vfs-store-server 5341）：vfs-store,chunk-storage,md5-dedup */
    VFS_STORE_AGENT,
    /** VFS 命名节点（vfs-namenode-server 5342）：vfs-namenode,path-resolve,metadata */
    VFS_NAMENODE_AGENT,
    /** 组织节点（org-server 5332）：org-service,org-structure,user-roster */
    ORG_AGENT,
    /** 知识节点（lucene-server 5343）：knowledge-lucene,lucene-search,ingest,stats */
    KNOWLEDGE_AGENT,
    /** 测试节点（ooder-test 9006）：test */
    TEST_AGENT,
    /** ★ E5-1: MQTT 消息节点（EMQX broker）：mqtt-broker,event-router,message-queue */
    MESSAGE_AGENT,
    UNKNOWN
}
