package net.ooder.scene.flow.spi;

/**
 * ★ 2026-10-11（执行体选择接入中心寻址）：**执行体解析结果**。
 *
 * <p>{@link ExecutionTargetResolver} 的返回值：由中心（技能中心 {@code SC_NODE}/{@code SC_AGENT}）解析出的
 * 执行体坐标。{@code agentId} 为实际派发目标；{@code nodeId} 供审计/可观测定位于承载节点。</p>
 */
public final class ExecutionTarget {

    /** 执行体（agent）ID —— 派发目标；可为 null（仅解析到节点）。 */
    private final String agentId;

    /** 承载节点 ID（{@code SC_NODE} 权威）；可空。 */
    private final String nodeId;

    /**
     * ★ 2026-10-11（按节点寻址派发）：承载节点的**可达基址**（{@code SC_NODE.WEB_URL}，缺则 {@code http://ip:port}）。
     * <p>执行体节点的北向端点 {@code /api/agent/task/**} 与该基址同端口同 context ⇒ 可直接作北向 base URL。</p>
     */
    private final String nodeUrl;

    /** 解析来源（如 {@code center} / {@code center-multicast} / {@code local}），供审计。 */
    private final String source;

    public ExecutionTarget(String agentId, String nodeId, String source) {
        this(agentId, nodeId, null, source);
    }

    public ExecutionTarget(String agentId, String nodeId, String nodeUrl, String source) {
        this.agentId = agentId;
        this.nodeId = nodeId;
        this.nodeUrl = nodeUrl;
        this.source = source;
    }

    public String getAgentId() {
        return agentId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getNodeUrl() {
        return nodeUrl;
    }

    public String getSource() {
        return source;
    }
}
