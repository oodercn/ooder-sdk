package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * 工作流节点执行结果
 */
public class NodeResult {

    private final String nodeId;
    private final boolean success;
    private final String gatewayBranch;  // GATEWAY节点：选择的分支名
    private final String error;
    private final long executionTimeMs;

    public NodeResult(String nodeId, boolean success, String gatewayBranch, String error, long executionTimeMs) {
        this.nodeId = nodeId;
        this.success = success;
        this.gatewayBranch = gatewayBranch;
        this.error = error;
        this.executionTimeMs = executionTimeMs;
    }

    public static NodeResult success(String nodeId) {
        return new NodeResult(nodeId, true, null, null, 0);
    }

    public static NodeResult success(String nodeId, long executionTimeMs) {
        return new NodeResult(nodeId, true, null, null, executionTimeMs);
    }

    /** Gateway节点选择分支 */
    public static NodeResult branch(String nodeId, String branchName) {
        return new NodeResult(nodeId, true, branchName, null, 0);
    }

    public static NodeResult failure(String nodeId, String error) {
        return new NodeResult(nodeId, false, null, error, 0);
    }

    public static NodeResult skip(String nodeId) {
        return new NodeResult(nodeId, true, "SKIP", null, 0);
    }

    public String getNodeId() { return nodeId; }
    public boolean isSuccess() { return success; }
    public String getGatewayBranch() { return gatewayBranch; }
    public String getError() { return error; }
    public long getExecutionTimeMs() { return executionTimeMs; }
    public boolean isBranch(String name) { return name != null && name.equals(gatewayBranch); }
}
