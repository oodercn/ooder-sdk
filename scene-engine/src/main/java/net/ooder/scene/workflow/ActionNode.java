package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * 任务节点 - 执行具体操作的原子单元。
 * <p>每个ActionNode应只做一件事：修改result的状态、调用外部服务、或执行数据转换。</p>
 *
 * <p>命名约定：动词+名词，如 ConsumeAgentRoute, DetectLlmTrigger, DetermineBuildLevel</p>
 */
public interface ActionNode extends WorkflowNode {

    @Override
    default NodeType getNodeType() { return NodeType.TASK; }
}
