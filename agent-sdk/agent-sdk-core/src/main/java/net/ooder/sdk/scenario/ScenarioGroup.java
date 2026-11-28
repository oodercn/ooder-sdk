package net.ooder.sdk.scenario;

import java.util.List;
import java.util.Map;

/**
 * 场景组接口 - 场景编排的逻辑分组单元。
 * <p>
 * 将端到端流程分解为5大场景组：
 * - SG-UNDERSTAND (理解组): 意图识别+实体建模
 * - SG-DESIGN (设计组): 架构设计+四分离
 * - SG-GENERATE (生成组): 配置+元数据+桥接
 * - SG-QUALITY (质量组): 审计+校验+兜底
 * - SG-INTEGRATE (集成组): 项目+模块+构建
 * <p>
 * 每个场景组包含一组 ScenarioStep，步骤间可串行或并行执行，
 * 组内步骤可根据上下文动态启用/禁用。
 *
 * @since 2.5.0
 */
public interface ScenarioGroup {

    /**
     * 场景组ID
     * <p>如: SG-UNDERSTAND, SG-DESIGN 等
     */
    String getGroupId();

    /**
     * 场景组显示名称
     */
    String getDisplayName();

    /**
     * 场景组描述
     */
    String getDescription();

    /**
     * 获取组内所有步骤（按 order 排序）
     */
    List<ScenarioStep> getSteps();

    /**
     * 动态启用判断
     * <p>根据编排模式和上下文决定本组是否需要执行
     *
     * @param context 场景上下文
     * @return true=需要执行, false=跳过整组
     */
    boolean isEnabled(ScenarioContext context);

    /**
     * 执行场景组
     * <p>组内步骤按 order 串行执行，支持条件激活和失败处理
     *
     * @param context 场景上下文
     * @return 场景组执行结果
     */
    ScenarioGroupResult execute(ScenarioContext context);

    /**
     * 获取组内并行分组定义
     * <p>返回 int[][]，每个 int[] 内的步骤可并行执行
     * <p>对齐 NlpPipeline.PARALLEL_GROUPS 的设计
     */
    int[][] getParallelGroups();

    // ===== 内部类型 =====

    /**
     * 场景组执行结果
     */
    class ScenarioGroupResult {
        private final String groupId;
        private final boolean success;
        private final String error;
        private final Map<String, ScenarioStep.StepResult> stepResults;
        private final Map<String, Object> outputData;
        private final long totalExecutionTimeMs;
        private final boolean needConfirm;

        public ScenarioGroupResult(String groupId, boolean success, String error,
                                   Map<String, ScenarioStep.StepResult> stepResults,
                                   Map<String, Object> outputData,
                                   long totalExecutionTimeMs, boolean needConfirm) {
            this.groupId = groupId;
            this.success = success;
            this.error = error;
            this.stepResults = stepResults;
            this.outputData = outputData;
            this.totalExecutionTimeMs = totalExecutionTimeMs;
            this.needConfirm = needConfirm;
        }

        public static ScenarioGroupResult success(String groupId,
                                                   Map<String, ScenarioStep.StepResult> stepResults,
                                                   Map<String, Object> outputData,
                                                   long totalExecutionTimeMs) {
            return new ScenarioGroupResult(groupId, true, null, stepResults, outputData, totalExecutionTimeMs, false);
        }

        public static ScenarioGroupResult needsConfirmation(String groupId,
                                                             Map<String, ScenarioStep.StepResult> stepResults,
                                                             Map<String, Object> outputData,
                                                             long totalExecutionTimeMs) {
            return new ScenarioGroupResult(groupId, true, null, stepResults, outputData, totalExecutionTimeMs, true);
        }

        public static ScenarioGroupResult failure(String groupId, String error) {
            return new ScenarioGroupResult(groupId, false, error, null, null, 0, false);
        }

        public static ScenarioGroupResult skipped(String groupId) {
            return new ScenarioGroupResult(groupId, true, null, null, null, 0, false);
        }

        // Getters
        public String getGroupId() { return groupId; }
        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public Map<String, ScenarioStep.StepResult> getStepResults() { return stepResults; }
        public Map<String, Object> getOutputData() { return outputData; }
        public long getTotalExecutionTimeMs() { return totalExecutionTimeMs; }
        public boolean isNeedConfirm() { return needConfirm; }
    }
}
