package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * NLP步骤内部工作流节点 - 复杂Step内部分解的最小执行单元。
 * <p>每个复杂Step的execute()方法可拆解为多个WorkflowNode，
 * 由{@link NlpStepWorkflow}按DAG顺序编排执行。</p>
 */
public interface WorkflowNode {

    /** 节点唯一ID，在Step内部唯一 */
    String getNodeId();

    /** 节点类型 */
    NodeType getNodeType();

    /** 是否启用（可基于上下文动态判断） */
    default boolean isEnabled(PipelineContext context, PipelineResult result) {
        return true;
    }

    /** 执行节点逻辑 */
    NodeResult execute(PipelineContext context, PipelineResult result);

    /** 节点类型枚举 */
    enum NodeType {
        /** 决策网关 - 根据条件路由到不同分支 */
        GATEWAY,
        /** 任务节点 - 执行具体操作 */
        TASK,
        /** 子流程节点 - 包含嵌套的子工作流 */
        SUBPROCESS,
        /** LLM调用节点 - 与大模型交互 */
        LLM_AGENT
    }
}
