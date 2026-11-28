package net.ooder.scene;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class NlpStepFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(NlpStepFailureHandler.class);

    private final Map<String, StepFailureStrategy> stepStrategies = new ConcurrentHashMap<>();
    private final Map<String, Integer> stepRetryCounts = new ConcurrentHashMap<>();
    private final int defaultMaxRetries;

    public NlpStepFailureHandler() {
        this(1);
    }

    public NlpStepFailureHandler(int defaultMaxRetries) {
        this.defaultMaxRetries = defaultMaxRetries;
        initDefaultStrategies();
    }

    private void initDefaultStrategies() {
        stepStrategies.put("system_design", StepFailureStrategy.FATAL);
        stepStrategies.put("intent_classification", StepFailureStrategy.RECOVERABLE);
        stepStrategies.put("entity_extraction", StepFailureStrategy.RECOVERABLE);
        stepStrategies.put("entity_resolution", StepFailureStrategy.SKIPABLE);
        stepStrategies.put("module_decomposition", StepFailureStrategy.RECOVERABLE);
        stepStrategies.put("config_generation", StepFailureStrategy.RECOVERABLE);
        stepStrategies.put("llm_fallback", StepFailureStrategy.FATAL);
        stepStrategies.put("design_bridge", StepFailureStrategy.SKIPABLE);
        stepStrategies.put("cls_audit", StepFailureStrategy.SKIPABLE);
        stepStrategies.put("cls_validation", StepFailureStrategy.RECOVERABLE);
        stepStrategies.put("project_integration", StepFailureStrategy.FATAL);
        stepStrategies.put("module_integration", StepFailureStrategy.RECOVERABLE);
    }

    public void registerStrategy(String stepName, StepFailureStrategy strategy) {
        stepStrategies.put(stepName, strategy);
    }

    public void registerStrategy(String stepName, StepFailureStrategy strategy, int maxRetries) {
        stepStrategies.put(stepName, strategy);
        stepRetryCounts.put(stepName, maxRetries);
    }

    public StepFailureStrategy getStrategy(String stepName) {
        return stepStrategies.getOrDefault(stepName, StepFailureStrategy.RECOVERABLE);
    }

    public int getMaxRetries(String stepName) {
        return stepRetryCounts.getOrDefault(stepName, defaultMaxRetries);
    }

    public FailureDecision handleFailure(String stepName, String errorMessage, Exception exception, int attemptCount) {
        StepFailureStrategy strategy = getStrategy(stepName);
        int maxRetries = getMaxRetries(stepName);

        log.warn("[NlpStepFailureHandler] 步骤失败: step={}, strategy={}, attempt={}/{}, error={}",
            stepName, strategy, attemptCount, maxRetries + 1, errorMessage);

        switch (strategy) {
            case FATAL:
                log.error("[NlpStepFailureHandler] FATAL步骤失败，终止管道: step={}", stepName);
                return FailureDecision.abort(errorMessage);

            case RECOVERABLE:
                if (attemptCount <= maxRetries) {
                    log.info("[NlpStepFailureHandler] RECOVERABLE步骤重试: step={}, attempt={}", stepName, attemptCount);
                    return FailureDecision.retry();
                }
                log.warn("[NlpStepFailureHandler] RECOVERABLE步骤重试耗尽，标记降级: step={}", stepName);
                return FailureDecision.fallback(stepName, errorMessage);

            case SKIPABLE:
                log.info("[NlpStepFailureHandler] SKIPABLE步骤跳过: step={}", stepName);
                return FailureDecision.skip(stepName, errorMessage);

            default:
                return FailureDecision.fallback(stepName, errorMessage);
        }
    }

    public static class FailureDecision {
        public enum Action { ABORT, RETRY, FALLBACK, SKIP }

        public final Action action;
        public final String stepName;
        public final String errorMessage;
        public final boolean shouldAbort;
        public final boolean shouldRetry;
        public final boolean shouldFallback;
        public final boolean shouldSkip;

        private FailureDecision(Action action, String stepName, String errorMessage) {
            this.action = action;
            this.stepName = stepName;
            this.errorMessage = errorMessage;
            this.shouldAbort = action == Action.ABORT;
            this.shouldRetry = action == Action.RETRY;
            this.shouldFallback = action == Action.FALLBACK;
            this.shouldSkip = action == Action.SKIP;
        }

        public static FailureDecision abort(String errorMessage) {
            return new FailureDecision(Action.ABORT, null, errorMessage);
        }

        public static FailureDecision retry() {
            return new FailureDecision(Action.RETRY, null, null);
        }

        public static FailureDecision fallback(String stepName, String errorMessage) {
            return new FailureDecision(Action.FALLBACK, stepName, errorMessage);
        }

        public static FailureDecision skip(String stepName, String errorMessage) {
            return new FailureDecision(Action.SKIP, stepName, errorMessage);
        }
    }
}
