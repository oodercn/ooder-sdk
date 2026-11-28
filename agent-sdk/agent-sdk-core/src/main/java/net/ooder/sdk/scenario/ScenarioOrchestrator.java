package net.ooder.sdk.scenario;

import java.util.List;
import java.util.Optional;

/**
 * 场景编排器接口 - 根据用户意图动态编排场景组的执行流程。
 * <p>
 * 替代现有的 NlpPipeline + NlpDesignOrchestrator 双轨架构，
 * 统一为基于场景组的编排模式。
 * <p>
 * 核心流程：
 * 1. 根据用户意图选择编排模式 (OrchestrationPattern)
 * 2. 按模式激活对应的场景组序列
 * 3. 组内步骤动态启用/禁用
 * 4. 组间上下文传递和累积
 * 5. 支持分阶段确认和失败恢复
 *
 * @since 2.5.0
 */
public interface ScenarioOrchestrator {

    /**
     * 同步编排执行
     *
     * @param context 场景上下文（必须包含 query）
     * @return 编排结果
     */
    ScenarioOrchestrationResult orchestrate(ScenarioContext context);

    /**
     * 同步编排执行（指定编排模式）
     *
     * @param context 场景上下文
     * @param pattern 编排模式
     * @return 编排结果
     */
    ScenarioOrchestrationResult orchestrate(ScenarioContext context, OrchestrationPattern pattern);

    /**
     * 异步编排执行
     *
     * @param context 场景上下文
     * @return 编排结果的 CompletableFuture
     */
    java.util.concurrent.CompletableFuture<ScenarioOrchestrationResult> orchestrateAsync(ScenarioContext context);

    /**
     * 仅执行意图理解阶段，返回编排模式
     * <p>对应 NlpPipeline.processIntentOnly()
     *
     * @param context 场景上下文
     * @return 推导出的编排模式
     */
    OrchestrationPattern resolvePattern(ScenarioContext context);

    /**
     * 获取所有已注册的场景组
     */
    List<ScenarioGroup> getGroups();

    /**
     * 获取指定场景组
     */
    Optional<ScenarioGroup> getGroup(String groupId);

    /**
     * 注册场景组
     */
    void registerGroup(ScenarioGroup group);

    /**
     * 注销场景组
     */
    void unregisterGroup(String groupId);

    /**
     * 添加编排监听器
     */
    void addListener(ScenarioOrchestrationListener listener);

    /**
     * 移除编排监听器
     */
    void removeListener(ScenarioOrchestrationListener listener);

    /**
     * 设置确认回调 - 用于交互式确认模式。
     * <p>
     * 当场景组执行结果标记为 needConfirm=true 时，编排器暂停并调用此回调，
     * 等待用户确认后才继续执行下一组。
     *
     * @param callback 确认回调接口
     */
    void setConfirmationCallback(ConfirmationCallback callback);

    /**
     * 确认回调接口 - 用于交互式确认模式。
     * <p>
     * 当场景组需要确认时（如设计阶段完成后），编排器调用此回调，
     * 由用户决定是否继续、修改或中止。
     */
    interface ConfirmationCallback {
        /**
         * 确认决策
         */
        enum Decision {
            /** 确认继续 */
            CONFIRM,
            /** 修改后继续（修改内容通过 ScenarioContext 传入） */
            MODIFY,
            /** 拒绝并中止编排 */
            REJECT,
            /** 重新执行当前场景组 */
            RERUN
        }

        /**
         * 请求确认
         *
         * @param groupId     场景组ID
         * @param context     当前上下文
         * @param groupResult 场景组执行结果
         * @return 确认决策
         */
        Decision confirm(String groupId, ScenarioContext context, ScenarioGroup.ScenarioGroupResult groupResult);
    }

    // ===== 内部类型 =====

    /**
     * 编排结果
     */
    class ScenarioOrchestrationResult {
        private final boolean success;
        private final String error;
        private final OrchestrationPattern pattern;
        private final ScenarioContext finalContext;
        private final long totalExecutionTimeMs;
        private final List<ScenarioGroup.ScenarioGroupResult> groupResults;

        public ScenarioOrchestrationResult(boolean success, String error,
                                           OrchestrationPattern pattern,
                                           ScenarioContext finalContext,
                                           long totalExecutionTimeMs,
                                           List<ScenarioGroup.ScenarioGroupResult> groupResults) {
            this.success = success;
            this.error = error;
            this.pattern = pattern;
            this.finalContext = finalContext;
            this.totalExecutionTimeMs = totalExecutionTimeMs;
            this.groupResults = groupResults;
        }

        public static ScenarioOrchestrationResult success(OrchestrationPattern pattern,
                                                           ScenarioContext finalContext,
                                                           long totalExecutionTimeMs,
                                                           List<ScenarioGroup.ScenarioGroupResult> groupResults) {
            return new ScenarioOrchestrationResult(true, null, pattern, finalContext, totalExecutionTimeMs, groupResults);
        }

        public static ScenarioOrchestrationResult failure(String error, OrchestrationPattern pattern) {
            return new ScenarioOrchestrationResult(false, error, pattern, null, 0, null);
        }

        // Getters
        public boolean isSuccess() { return success; }
        public String getError() { return error; }
        public OrchestrationPattern getPattern() { return pattern; }
        public ScenarioContext getFinalContext() { return finalContext; }
        public long getTotalExecutionTimeMs() { return totalExecutionTimeMs; }
        public List<ScenarioGroup.ScenarioGroupResult> getGroupResults() { return groupResults; }
    }

    /**
     * 编排监听器
     */
    interface ScenarioOrchestrationListener {

        /** 编排开始 */
        void onOrchestrationStarted(ScenarioContext context, OrchestrationPattern pattern);

        /** 场景组开始执行 */
        void onGroupStarted(String groupId, ScenarioContext context);

        /** 场景组执行完成 */
        void onGroupCompleted(String groupId, ScenarioGroup.ScenarioGroupResult result);

        /** 步骤开始执行 */
        void onStepStarted(String stepId, String groupId, ScenarioContext context);

        /** 步骤执行完成 */
        void onStepCompleted(String stepId, String groupId, ScenarioStep.StepResult result);

        /** 编排完成 */
        void onOrchestrationCompleted(ScenarioOrchestrationResult result);

        /** 编排失败 */
        void onOrchestrationFailed(String error, ScenarioContext context);
    }
}
