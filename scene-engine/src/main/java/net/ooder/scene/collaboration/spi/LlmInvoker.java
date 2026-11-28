package net.ooder.scene.collaboration.spi;

import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;

import java.util.Map;

/**
 * LLM 调用器 SPI — 触发 LLM 执行协同任务
 *
 * <p>本接口属于协同方案的外部协作接口，由具备 LLM 调用能力的模块实现
 * （如 aiserver 的 LLM 调度服务）。在未接入实际 LLM 调用时，
 * 使用 {@link NoOpLlmInvoker} 空桩实现。</p>
 *
 * <h3>调用时机：</h3>
 * <ul>
 *   <li>{@link net.ooder.scene.collaboration.UnifiedCollaborationService#createCollaborationTask}
 *       在创建 LLM 类型任务后，调用 {@link #invoke} 触发 LLM 执行</li>
 *   <li>LLM 返回结果后，通过回调更新 Todo 状态并触发路由推进</li>
 * </ul>
 *
 * <h3>与现有 LLM 调度的关系：</h3>
 * <p>aiserver 已有 LLM 调度能力（SkillFlowEngine / ViewFirstOrchestrator 等），
 * 本接口是协同场景下的轻量入口，不重复实现 LLM 调度，而是作为协同服务与
 * LLM 调度之间的适配层。</p>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.2 (P2.5 阶段 — 外部协作接口空桩)
 */
public interface LlmInvoker {

    /**
     * 调用 LLM 执行任务
     *
     * @param llm       LLM 办理人信息（含 model/endpoint/protocol）
     * @param prompt    任务提示词
     * @param context   上下文（含历史消息、流程实例信息等）
     * @return LLM 任务ID（用于后续状态查询和回调匹配）
     */
    String invoke(AssigneeInfo llm, String prompt, Map<String, Object> context);

    /**
     * 查询 LLM 任务状态
     *
     * @param llmTaskId LLM 任务ID
     * @return 状态：PENDING / GENERATING / COMPLETED / FAILED
     */
    String checkStatus(String llmTaskId);

    /**
     * 取消 LLM 任务
     *
     * @param llmTaskId LLM 任务ID
     * @return 是否取消成功
     */
    boolean cancelTask(String llmTaskId);

    /**
     * 获取 LLM 输出结果
     *
     * @param llmTaskId LLM 任务ID
     * @return 结果 Map（包含 output/tokensUsed/latencyMs 等）
     */
    Map<String, Object> getResult(String llmTaskId);
}
