package net.ooder.scene.flow;

import net.ooder.scene.flow.dto.ExecutionResultDTO;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 统一流程执行引擎接口
 *
 * <p>抽象本地Skill执行(SkillEngine)和跨节点BPM执行(BpmEngine)的统一接口。</p>
 *
 * <p>实现策略：</p>
 * <ul>
 *   <li>SkillFlowExecutionEngine - 本地JVM内执行，调用ScenarioOrchestrator/BuildPipelineSkill</li>
 *   <li>BpmFlowExecutionAdapter - 代理到aiserver的WorkflowEngine，跨节点执行</li>
 * </ul>
 */
public interface FlowExecutionEngine {

    /**
     * 引擎类型
     */
    enum EngineType {
        LOCAL,   // 本地JVM内执行 (SkillEngine)
        REMOTE   // 远程跨节点执行 (BpmEngine)
    }

    /**
     * 执行状态
     */
    enum ExecutionStatus {
        PENDING, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED, TIMEOUT, ARCHIVED
    }

    /**
     * 获取引擎类型
     */
    EngineType getEngineType();

    /**
     * 启动流程执行
     *
     * @param flowDefinitionId 流程定义ID (编排模式ID或BPM流程定义ID)
     * @param context 执行上下文参数
     * @return 执行ID
     */
    CompletableFuture<String> startExecution(String flowDefinitionId, Map<String, Object> context);

    /**
     * 获取执行状态
     */
    ExecutionStatus getStatus(String executionId);

    /**
     * 暂停执行
     */
    boolean pause(String executionId);

    /**
     * 恢复执行
     */
    boolean resume(String executionId);

    /**
     * 停止执行
     */
    boolean stop(String executionId);

    /**
     * 获取执行进度 (0.0-1.0)
     */
    double getProgress(String executionId);

    /**
     * 获取当前执行步骤
     */
    String getCurrentStep(String executionId);

    /**
     * 获取执行结果
     */
    ExecutionResultDTO getResult(String executionId);

    /**
     * 是否支持该流程定义
     */
    boolean supports(String flowDefinitionId);
}
