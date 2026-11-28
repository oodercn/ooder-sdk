package net.ooder.domain.spi.authz;

/**
 * 执行体 → 专业域解析端口（★ 2026-10-17 P3）。
 *
 * <p>为什么需要：A2A 入站只知道 {@code toAgentId}（如 {@code fin.reimburse}），
 * 而 PDP 需要**目标专业域**才能取到该域的基线声明。该映射必须由**接收方**解析
 * （不能信任调用方自报目标域，否则可伪造成低保护域绕过门阀）。</p>
 *
 * <p>实现方：{@code ooder-authz-core} 的 {@link DomainRegistry}（由 B 层
 * {@code domain.yaml} 的 {@code namespace} 建立索引）。</p>
 */
public interface AgentDomainPort {

    /**
     * 解析执行体所属专业域。
     *
     * @param agentId 执行体标识（{@code <namespace>.<capability>}）
     * @return 专业域 id；未登记返回 {@code null}（调用方按默认拒绝处理）
     */
    String domainOfAgent(String agentId);
}
