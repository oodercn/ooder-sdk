package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

import java.util.Map;

/**
 * LLM调用节点 - 封装与大模型的交互逻辑。
 * <p>将prompt构建、流式调用、响应解析拆分为独立节点，
 * 支持prompt模板外部化和调用策略配置。</p>
 */
public interface LlmCallNode extends ActionNode {

    @Override
    default NodeType getNodeType() { return NodeType.LLM_AGENT; }

    /** 解析prompt键名（用于从知识库获取prompt模板） */
    String resolvePromptKey(PipelineContext context, PipelineResult result);

    /** 构建prompt上下文变量 */
    default Map<String, Object> buildPromptVariables(PipelineContext context, PipelineResult result) {
        return new java.util.HashMap<>();
    }

    /** 解析LLM响应并更新result */
    void applyResponse(PipelineContext context, PipelineResult result, String llmResponse);
}
