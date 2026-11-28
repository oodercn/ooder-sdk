package net.ooder.sdk.southbound.protocol.model;

/**
 * 业务执行体**规范 3 角色**（对齐 {@code docs/workflow-concept-alignment.md} §8.13 · S4-c）。
 *
 * <ul>
 *   <li>{@link #MCP_AGENT} —— 有状态/独立账号/独立部署；</li>
 *   <li>{@link #ROUTE_AGENT} —— 有状态/寄宿/内置（M 产品 Agent 或宿主）；</li>
 *   <li>{@link #END_AGENT} —— 无状态/无账号。</li>
 * </ul>
 *
 * <p>旧别名 {@code SCENE_AGENT}/{@code STUDIO_AGENT} 已收敛（见 {@link PeerType}）：它们是绑定不同
 * Scene 定义的 MCP/ROUTE，而非独立角色。</p>
 */
public enum RoleType {
    MCP_AGENT,
    ROUTE_AGENT,
    END_AGENT
}
