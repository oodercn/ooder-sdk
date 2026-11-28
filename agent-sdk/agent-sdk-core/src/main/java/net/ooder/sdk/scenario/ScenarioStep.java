package net.ooder.sdk.scenario;

import java.util.List;
import java.util.Map;

/**
 * 场景步骤接口 - 场景组编排的基本执行单元。
 * <p>
 * 统一抽象 NlpPipelineStep、DesignStage、A2uiSkill、BuildStep 等异构步骤，
 * 使其可在场景组内统一编排和动态激活。
 * <p>
 * 设计原则：
 * - 扩展场景组归属、能力声明、失败策略等元数据
 * - 支持 ScenarioContext 统一上下文传递
 *
 * @since 2.5.0
 */
public interface ScenarioStep {

    /**
     * 步骤唯一标识
     */
    String getStepId();

    /**
     * 所属场景组ID
     * <p>如: SG-UNDERSTAND, SG-DESIGN, SG-GENERATE, SG-QUALITY, SG-INTEGRATE
     */
    String getGroupId();

    /**
     * 组内执行顺序（升序）
     */
    int getOrder();

    /**
     * 步骤显示名称
     */
    String getDisplayName();

    /**
     * 动态启用判断
     * <p>根据上下文决定本步骤是否需要执行
     *
     * @param context 场景上下文
     * @return true=需要执行, false=跳过
     */
    boolean isEnabled(ScenarioContext context);

    /**
     * 执行步骤
     *
     * @param context        场景上下文（含前序步骤的累积结果）
     * @param previousResult 前一步骤的执行结果（可能为null）
     * @return 本步骤的执行结果
     */
    StepResult execute(ScenarioContext context, StepResult previousResult);

    /**
     * 失败策略
     * <p>对齐 scene-engine 的 StepFailureStrategy: FATAL/RECOVERABLE/SKIPABLE
     */
    FailureStrategy getFailureStrategy();

    /**
     * 本步骤所需的 Skill 能力列表
     * <p>用于与 SceneGroup.CapabilityBinding 对齐
     */
    List<String> getRequiredCapabilities();

    /**
     * 本步骤的产出物标识列表
     * <p>用于后续步骤的依赖声明
     */
    List<String> getProducedOutputs();

    /**
     * 本步骤依赖的输入标识列表
     * <p>用于编排器校验步骤间依赖完整性
     */
    List<String> getRequiredInputs();

    // ===== 内部类型 =====

    /**
     * 失败策略枚举
     * <p>对齐 scene-engine 的 StepFailureStrategy
     */
    enum FailureStrategy {
        /** 致命错误，终止整个场景编排 */
        FATAL,
        /** 可恢复，允许重试后降级 */
        RECOVERABLE,
        /** 可跳过，不影响后续步骤 */
        SKIPABLE
    }

    /**
     * 步骤执行结果
     */
    class StepResult {
        private final String stepId;
        private final boolean success;
        private final String error;
        private final Map<String, Object> data;
        private final long executionTimeMs;

        public StepResult(String stepId, boolean success, String error, Map<String, Object> data, long executionTimeMs) {
            this.stepId = stepId;
            this.success = success;
            this.error = error;
            this.data = data != null ? data : new java.util.HashMap<>();
            this.executionTimeMs = executionTimeMs;
        }

        public static StepResult success(String stepId, Map<String, Object> data) {
            return new StepResult(stepId, true, null, data, 0);
        }

        public static StepResult success(String stepId, Map<String, Object> data, long executionTimeMs) {
            return new StepResult(stepId, true, null, data, executionTimeMs);
        }

        public static StepResult failure(String stepId, String error) {
            return new StepResult(stepId, false, error, null, 0);
        }

        // Getters
        public String getStepId() { return stepId; }
        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public Map<String, Object> getData() { return data; }
        public long getExecutionTimeMs() { return executionTimeMs; }

        @SuppressWarnings("unchecked")
        public <T> T getData(String key) {
            return (T) data.get(key);
        }

        public void putData(String key, Object value) {
            data.put(key, value);
        }
    }
}
