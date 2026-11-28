package net.ooder.scene.flow;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * AGENT-LLM 委托接口 — Step(Skill)通过ActivityInst获取LLM的统一通道。
 *
 * <p>核心设计：</p>
 * <ul>
 *   <li>Step不再直接调用LlmProvider/UnifiedLlmService，而是通过此接口委托给ProcessEngine</li>
 *   <li>ProcessEngine负责：构建LLM执行环境、管理上下文、调用LLM、接收返回、驱动工具调用（小pip）</li>
 *   <li>Step只需关注业务逻辑：准备prompt、解析response、推进流程到下一个节点</li>
 * </ul>
 *
 * <h3>使用模式：</h3>
 * <pre>
 * // Step中获取LLM委托
 * LlmAgentDelegate llm = actInstance.getLlmDelegate();
 * if (llm != null && llm.isAvailable()) {
 *     LlmAgentDelegate.LlmResponse resp = llm.chat(prompt, params);
 *     // 解析resp并推进流程
 * }
 * </pre>
 *
 * <h3>三层调用关系：</h3>
 * <ol>
 *   <li>Level 1: Step直接委托 — chat/enhance/infer，适用于简单LLM调用</li>
 *   <li>Level 2: Step构建小pip — withTools()指定可用工具，ProcessEngine驱动FC-Loop</li>
 *   <li>Level 3: 完整子流程 — Step触发SUBPROCESS，由ProcessEngine驱动完整流程</li>
 * </ol>
 *
 * @author Ooder Team
 * @since 3.0.0
 */
public interface LlmAgentDelegate {

    // ===== Level 1: 直接委托 — 简单LLM调用 =====

    /**
     * 同步调用LLM
     *
     * @param prompt 提示词
     * @param params 参数（可含temperature、maxTokens等）
     * @return LLM响应
     */
    LlmResponse chat(String prompt, Map<String, Object> params);

    /**
     * 异步调用LLM
     *
     * @param prompt   提示词
     * @param params   参数
     * @param callback 流式回调
     */
    void chatStream(String prompt, Map<String, Object> params, LlmStreamCallback callback);

    /**
     * 带上下文调用LLM — ProcessEngine自动注入流程上下文（HISTORY+WORKING层）
     *
     * @param prompt 提示词
     * @param params 参数
     * @return LLM响应（含上下文注入）
     */
    LlmResponse chatWithContext(String prompt, Map<String, Object> params);

    // ===== Level 2: 构建小pip — Step指定工具集，ProcessEngine驱动FC-Loop =====

    /**
     * 创建带工具的LLM调用构建器
     *
     * @return 构建器
     */
    LlmCallBuilder withTools();

    // ===== Level 3: 触发子流程 — Step触发SUBPROCESS =====

    /**
     * 触发子流程
     *
     * @param subProcessDefId 子流程定义ID
     * @param inputContext    输入上下文
     * @return 子流程执行结果
     */
    SubProcessResult executeSubProcess(String subProcessDefId, Map<String, Object> inputContext);

    // ===== 通用能力 =====

    /**
     * LLM是否可用
     */
    boolean isAvailable();

    /**
     * 获取当前活动实例（用于访问VFS、流程上下文等）
     */
    ActivityInstance getActivityInstance();

    /**
     * 获取当前活动定义（用于读取配置、守卫参数等）
     */
    ActivityDefinition getActivityDefinition();

    /**
     * 获取流程级别的上下文数据（所有活动共享）
     */
    Map<String, Object> getProcessContext();

    /**
     * 将数据写入流程上下文（供后续活动消费）
     */
    void writeToProcessContext(String key, Object value);

    // ===== 内部模型 =====

    /**
     * LLM响应封装
     */
    class LlmResponse {
        private final String content;
        private final boolean success;
        private final String error;
        private final int tokenUsage;
        private final Map<String, Object> toolCalls;
        private final String finishReason;

        public LlmResponse(String content, boolean success, String error) {
            this(content, success, error, 0, null, null);
        }

        public LlmResponse(String content, boolean success, String error,
                            int tokenUsage, Map<String, Object> toolCalls, String finishReason) {
            this.content = content;
            this.success = success;
            this.error = error;
            this.tokenUsage = tokenUsage;
            this.toolCalls = toolCalls;
            this.finishReason = finishReason;
        }

        public static LlmResponse ok(String content) {
            return new LlmResponse(content, true, null);
        }

        public static LlmResponse ok(String content, int tokenUsage) {
            return new LlmResponse(content, true, null, tokenUsage, null, null);
        }

        public static LlmResponse ok(String content, int tokenUsage, Map<String, Object> toolCalls, String finishReason) {
            return new LlmResponse(content, true, null, tokenUsage, toolCalls, finishReason);
        }

        public static LlmResponse fail(String error) {
            return new LlmResponse(null, false, error);
        }

        /** 是否有工具调用请求 */
        public boolean hasToolCalls() {
            return toolCalls != null && !toolCalls.isEmpty();
        }

        public String getContent() { return content; }
        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public int getTokenUsage() { return tokenUsage; }
        public Map<String, Object> getToolCalls() { return toolCalls; }
        public String getFinishReason() { return finishReason; }
    }

    /**
     * LLM流式回调
     */
    interface LlmStreamCallback {
        void onNext(String token);
        void onComplete(LlmResponse response);
        void onError(Throwable error);
    }

    /**
     * 带工具的LLM调用构建器 — Level 2: Step构建小pip
     */
    interface LlmCallBuilder {
        /** 添加可用工具 */
        LlmCallBuilder addTool(String toolId, String description, Map<String, Object> schema);
        /** 添加多个可用工具 */
        LlmCallBuilder addTools(List<ToolDef> tools);
        /** 设置最大轮次（默认3） */
        LlmCallBuilder maxRounds(int maxRounds);
        /** 设置系统提示词 */
        LlmCallBuilder systemPrompt(String systemPrompt);
        /** 执行FC-Loop */
        LlmResponse execute(String userPrompt);
        /** 执行流式FC-Loop */
        void executeStream(String userPrompt, LlmStreamCallback callback);
    }

    /**
     * 工具定义
     */
    class ToolDef {
        private final String toolId;
        private final String description;
        private final Map<String, Object> schema;

        public ToolDef(String toolId, String description, Map<String, Object> schema) {
            this.toolId = toolId;
            this.description = description;
            this.schema = schema;
        }

        public String getToolId() { return toolId; }
        public String getDescription() { return description; }
        public Map<String, Object> getSchema() { return schema; }
    }

    /**
     * 子流程执行结果
     */
    class SubProcessResult {
        private final boolean success;
        private final Map<String, Object> outputContext;
        private final String error;

        public SubProcessResult(boolean success, Map<String, Object> outputContext, String error) {
            this.success = success;
            this.outputContext = outputContext;
            this.error = error;
        }

        public static SubProcessResult ok(Map<String, Object> outputContext) {
            return new SubProcessResult(true, outputContext, null);
        }

        public static SubProcessResult fail(String error) {
            return new SubProcessResult(false, null, error);
        }

        public boolean isSuccess() { return success; }
        public Map<String, Object> getOutputContext() { return outputContext; }
        public String getError() { return error; }
    }
}
