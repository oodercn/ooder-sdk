package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NLP步骤内部DAG编排器 - 在单个Step的execute()内运行节点序列。
 *
 * <p>设计原则：</p>
 * <ul>
 *   <li>轻量级：不依赖外部WorkflowEngine，仅用List+分支路由</li>
 *   <li>可观测：每个节点执行状态和耗时自动记录</li>
 *   <li>渐进式：Step可逐步从execute()迁移到节点化，新旧代码共存</li>
 * </ul>
 *
 * <p>使用示例：</p>
 * <pre>
 * NlpStepWorkflow workflow = NlpStepWorkflow.builder("intent_classification")
 *     .addNode(new ConsumeAgentRoute())
 *     .addNode(new DetectLlmTrigger())
 *     .addGateway("rag_check", (ctx, res) -&gt; {
 *         return ragHit ? NodeResult.branch("rag_check", "hit") : NodeResult.branch("rag_check", "miss");
 *     })
 *     .addNode("rag_check:hit", new ApplyWorkModeFilter())
 *     .addNode("rag_check:miss", new IntentClassify())
 *     .addNode(new DesignerDemotionGateway())
 *     .addNode(new DetermineBuildLevel())
 *     .build();
 *
 * PipelineResult result = workflow.execute(context, previousResult);
 * </pre>
 */
public class NlpStepWorkflow {

    private static final Logger log = LoggerFactory.getLogger(NlpStepWorkflow.class);

    private final String stepName;
    private final List<WorkflowNode> nodes;                    // 全局节点（无条件执行）
    private final Map<String, List<WorkflowNode>> branchNodes; // 分支节点（条件执行）
    private final Map<String, NodeResult> executionTrace;      // 执行追踪

    private NlpStepWorkflow(String stepName, List<WorkflowNode> nodes,
                            Map<String, List<WorkflowNode>> branchNodes) {
        this.stepName = stepName;
        this.nodes = Collections.unmodifiableList(nodes);
        this.branchNodes = Collections.unmodifiableMap(branchNodes);
        this.executionTrace = new ConcurrentHashMap<>();
    }

    /**
     * 执行工作流
     */
    public PipelineResult execute(PipelineContext context, PipelineResult result) {
        executionTrace.clear();
        long workflowStart = System.currentTimeMillis();

        for (int i = 0; i < nodes.size(); i++) {
            WorkflowNode node = nodes.get(i);
            long nodeStart = System.currentTimeMillis();

            if (!node.isEnabled(context, result)) {
                log.debug("[NlpStepWorkflow:{}] 节点{}已禁用，跳过", stepName, node.getNodeId());
                executionTrace.put(node.getNodeId(), NodeResult.skip(node.getNodeId()));
                continue;
            }

            try {
                NodeResult nodeResult = node.execute(context, result);
                long elapsed = System.currentTimeMillis() - nodeStart;
                nodeResult = new NodeResult(nodeResult.getNodeId(), nodeResult.isSuccess(),
                    nodeResult.getGatewayBranch(), nodeResult.getError(), elapsed);
                executionTrace.put(node.getNodeId(), nodeResult);

                log.info("[NlpStepWorkflow:{}] 节点{}执行完成: success={}, branch={}, time={}ms",
                    stepName, node.getNodeId(), nodeResult.isSuccess(),
                    nodeResult.getGatewayBranch(), elapsed);

                // 处理Gateway分支路由
                if (node instanceof DecisionGateway && nodeResult.getGatewayBranch() != null) {
                    String branchKey = node.getNodeId() + ":" + nodeResult.getGatewayBranch();
                    List<WorkflowNode> branchNodeList = branchNodes.get(branchKey);
                    if (branchNodeList != null) {
                        for (WorkflowNode branchNode : branchNodeList) {
                            if (branchNode.isEnabled(context, result)) {
                                long branchStart = System.currentTimeMillis();
                                NodeResult branchResult = branchNode.execute(context, result);
                                long branchElapsed = System.currentTimeMillis() - branchStart;
                                executionTrace.put(branchNode.getNodeId(), branchResult);
                                log.info("[NlpStepWorkflow:{}] 分支节点{}执行完成: time={}ms",
                                    stepName, branchNode.getNodeId(), branchElapsed);
                            }
                        }
                    }
                }

                // 处理LlmCallNode分支路由
                if (node instanceof LlmCallNode && nodeResult.getGatewayBranch() != null) {
                    String branchKey = node.getNodeId() + ":" + nodeResult.getGatewayBranch();
                    List<WorkflowNode> branchNodeList = branchNodes.get(branchKey);
                    if (branchNodeList != null) {
                        for (WorkflowNode branchNode : branchNodeList) {
                            if (branchNode.isEnabled(context, result)) {
                                branchNode.execute(context, result);
                                executionTrace.put(branchNode.getNodeId(), NodeResult.success(branchNode.getNodeId()));
                            }
                        }
                    }
                }

            } catch (Exception e) {
                log.warn("[NlpStepWorkflow:{}] 节点{}执行异常: {}", stepName, node.getNodeId(), e.getMessage());
                executionTrace.put(node.getNodeId(), NodeResult.failure(node.getNodeId(), e.getMessage()));
                // 非致命异常继续执行后续节点
            }
        }

        long totalElapsed = System.currentTimeMillis() - workflowStart;
        log.info("[NlpStepWorkflow:{}] 工作流执行完成: nodes={}, time={}ms",
            stepName, executionTrace.size(), totalElapsed);

        return result;
    }

    /** 获取执行追踪 */
    public Map<String, NodeResult> getExecutionTrace() {
        return Collections.unmodifiableMap(executionTrace);
    }

    public static Builder builder(String stepName) {
        return new Builder(stepName);
    }

    public static class Builder {
        private final String stepName;
        private final List<WorkflowNode> nodes = new ArrayList<>();
        private final Map<String, List<WorkflowNode>> branchNodes = new LinkedHashMap<>();

        private Builder(String stepName) {
            this.stepName = stepName;
        }

        public Builder addNode(WorkflowNode node) {
            nodes.add(node);
            return this;
        }

        /** 添加DecisionGateway（Lambda便捷方式） */
        public Builder addGateway(String gatewayId, DecisionGateway gateway) {
            nodes.add(gateway);
            return this;
        }

        /** 添加分支节点（当gateway选择该分支时执行） */
        public Builder addNode(String branchKey, WorkflowNode node) {
            branchNodes.computeIfAbsent(branchKey, k -> new ArrayList<>()).add(node);
            return this;
        }

        public NlpStepWorkflow build() {
            return new NlpStepWorkflow(stepName, nodes, branchNodes);
        }
    }
}
