package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * 决策网关 - 替代Step中的if/switch判断。
 * <p>返回分支名称，由{@link NlpStepWorkflow}路由到对应的后继节点。</p>
 *
 * <p>示例：architect模式降级判断</p>
 * <pre>
 * new DecisionGateway("architect_demotion") {
 *     public NodeResult execute(ctx, result) {
 *         if (WorkMode.is(ctx.getWorkMode(), WorkMode.ARCHITECT)
 *             &amp;&amp; "CREATE_CRUD".equals(result.getIntent())) {
 *             return NodeResult.branch(getNodeId(), "demote_to_grid");
 *         }
 *         return NodeResult.branch(getNodeId(), "skip");
 *     }
 * }
 * </pre>
 */
public interface DecisionGateway extends WorkflowNode {

    @Override
    default NodeType getNodeType() { return NodeType.GATEWAY; }

    /** 定义可选的分支名称列表（用于文档和验证） */
    default String[] getBranchNames() { return new String[]{"default", "skip"}; }
}
