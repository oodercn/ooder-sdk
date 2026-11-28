package net.ooder.a2a.spi;

/**
 * ★ 2026-10-11（SC_NODE 接入）：**节点坐标目录端口**（L2 SPI）。
 *
 * <p>把「执行体 → 承载节点」的**中心权威**解析（技能中心 {@code SC_NODE}）接进协议寻址，
 * 补足 {@link AgentDirectoryPort} 只读**本地名册**、无 nodeId 时定向投递落 {@code UNDELIVERABLE} 的缺口。</p>
 *
 * <h3>为什么做成 SPI 而不是内置实现</h3>
 * <p>节点坐标权威在**中心**（skill-center），而协议层（{@code net.ooder.a2a.*}）不依赖任何中心客户端。
 * 按「归一策略：消费经既有远程协议」——由宿主（如 ooder-pro 经 {@code SkillCenterHttpClient} + {@code POST /api/sc/app/resolve}）
 * 实现本接口并注入；协议层只按 {@code agentId} 取 nodeId。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li><b>可选</b>：未注入 ⇒ 仅用本地 {@link AgentDirectoryPort} 的 {@code descriptor.nodeId}（现状）；</li>
 *   <li><b>best-effort</b>：实现方不得外抛（或由调用方兜底），取不到就返回 {@code null}，由调用方回落；</li>
 *   <li><b>优先级</b>：显式 {@code targetNodeId} &gt; 本地目录 &gt; 本中心端口（中心仅在本地无坐标时兜底）。</li>
 * </ul>
 */
public interface NodeDirectoryPort {

    /**
     * 按执行体 ID 取承载节点 ID（{@code SC_NODE} 权威）。
     *
     * @param agentId 执行体 ID
     * @return 节点 ID；未知/中心不可用 → {@code null}（调用方回落）
     */
    String nodeIdOfAgent(String agentId);
}
