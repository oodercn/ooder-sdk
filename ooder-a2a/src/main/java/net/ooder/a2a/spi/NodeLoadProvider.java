package net.ooder.a2a.spi;

/**
 * ★ 2026-10-10（归一 A4）：**节点负载提供者**（L2 SPI）。
 *
 * <p>用于把「择优依据」从**发送侧本地计数**（{@code MessageRouter.agentLoad}，恒 0 的旧假实现）
 * 换成**中心归一后的真实负载**（{@code SC_NODE.LOAD_*}，由各节点经南北向心跳上报）。</p>
 *
 * <h3>为什么做成 SPI 而不是内置实现</h3>
 * <p>负载数据源在**中心**（skill-center），而协议层（{@code net.ooder.a2a.*}）不依赖任何中心客户端。
 * 按「归一策略：消费经既有远程协议」——由宿主（如 ooder-pro 经 {@code SkillCenterHttpClient}）
 * 实现本接口并注入，协议层只按 {@code nodeId} 取值。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li><b>可选</b>：未注入 ⇒ {@code MessageRouter} 回落 {@code AgentDescriptor.load} → 本地在办计数；</li>
 *   <li><b>best-effort</b>：实现方不得外抛（或由调用方兜底），取不到就返回 {@code null}，
 *       由调用方回落 —— 负载不可用**不得阻断**路由；</li>
 *   <li><b>值语义</b>：数值越小越空闲（综合负载，建议以在办任务数为主、CPU 为辅）。</li>
 * </ul>
 */
public interface NodeLoadProvider {

    /**
     * 取节点负载（越小越空闲）。
     *
     * @param nodeId 节点 ID（{@code <sysId>-<port>}）
     * @return 负载值；未知/不可用 → {@code null}（调用方回落其它来源）
     */
    Double loadOfNode(String nodeId);
}
