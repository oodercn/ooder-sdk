package net.ooder.a2a.spi;

import java.util.List;

/**
 * ★ L2 执行体目录端口（2026-09-11 A2A 跨层重构）—— 协议层对"有哪些执行体"的唯一依赖。
 *
 * <p><b>分层意图</b>：A2A 协议层需要知道"有哪些 Agent、谁在线、能力是什么"（用于路由与执行端注册），
 * 但**不应**依赖任何一个具体目录实现。本端口把依赖倒置：</p>
 * <ul>
 *   <li>scene 侧实现：适配 {@code net.ooder.scene.agent.context.AgentContextManager}（scene 的 Agent 目录）；</li>
 *   <li>SDK 侧实现：适配 {@code net.ooder.sdk.agentdir.AgentRegistry}（L3 目录层）。</li>
 * </ul>
 *
 * <p><b>契约</b>：实现必须容错——查询失败返回空集合/ null，不得抛异常（协议栈不允许被目录故障拖垮）。
 * 所有实现均为可选注入（{@code @Autowired(required=false)}），缺失时协议栈降级为"无目录"模式。</p>
 */
public interface AgentDirectoryPort {

    /** 全部执行体；无目录实现时返回空集合。 */
    List<AgentDescriptor> listAgents();

    /** 按 ID 查单个执行体；不存在返回 null。 */
    AgentDescriptor find(String agentId);

    /** 是否在线（未知一律返回 false）。 */
    boolean isOnline(String agentId);
}
