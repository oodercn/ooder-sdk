package net.ooder.scene.core.activation.executor;

import net.ooder.scene.core.activation.model.ActivationProcess;
import net.ooder.scene.core.spi.ActivationStepExecutor;
import net.ooder.scene.core.template.ActivationStepConfig;
import net.ooder.sdk.api.agent.EnhancedActivationStepExecutor;

import java.util.HashMap;
import java.util.Map;

public class EnhancedActivationStepExecutorAdapter implements ActivationStepExecutor {

    private final EnhancedActivationStepExecutor delegate;

    public EnhancedActivationStepExecutorAdapter(EnhancedActivationStepExecutor delegate) {
        this.delegate = delegate;
    }

    @Override
    public String getStepType() {
        return delegate.getStepType();
    }

    @Override
    public boolean canExecute(ActivationStepConfig stepConfig) {
        return delegate.canExecute(convertToMap(stepConfig));
    }

    @Override
    public StepResult execute(ActivationStepConfig stepConfig,
                               ActivationProcess process,
                               Map<String, Object> context) {
        Map<String, Object> stepConfigMap = convertToMap(stepConfig);
        Map<String, Object> processMap = convertProcessToMap(process);

        delegate.beforeExecute(stepConfigMap, processMap, context);

        EnhancedActivationStepExecutor.StepResult enhancedResult = delegate.execute(
            stepConfigMap, processMap, context);

        delegate.afterExecute(stepConfigMap, processMap, context, enhancedResult);

        if (enhancedResult.isSuccess()) {
            return StepResult.success(enhancedResult.getMessage(), enhancedResult.getData());
        } else {
            return StepResult.failure("STEP_FAILED", enhancedResult.getMessage());
        }
    }

    @Override
    public boolean supportsAutoExecute() {
        return true;
    }

    public EnhancedActivationStepExecutor getDelegate() {
        return delegate;
    }

    private Map<String, Object> convertToMap(ActivationStepConfig config) {
        if (config == null) return new HashMap<>();
        Map<String, Object> map = new HashMap<>();
        map.put("stepId", config.getStepId());
        map.put("stepName", config.getStepName() != null ? config.getStepName() : config.getName());
        map.put("stepType", config.getStepType());
        map.put("order", config.getOrder());
        map.put("skippable", config.isSkippable());
        map.put("required", config.isRequired());
        map.put("autoExecute", config.isAutoExecute());
        map.put("executorType", config.getExecutorType());
        if (config.getPrivateCapabilities() != null) {
            map.put("privateCapabilities", config.getPrivateCapabilities());
        }
        if (config.getConfig() != null) {
            map.putAll(config.getConfig());
        }
        return map;
    }

    private Map<String, Object> convertProcessToMap(ActivationProcess process) {
        if (process == null) return new HashMap<>();
        Map<String, Object> map = new HashMap<>();
        map.put("processId", process.getProcessId());
        map.put("templateId", process.getTemplateId());
        map.put("userId", process.getUserId());
        map.put("roleId", process.getRoleId());
        map.put("status", process.getStatus() != null ? process.getStatus().name() : "UNKNOWN");
        return map;
    }
}
