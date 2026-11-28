package net.ooder.scene.workflow.impl;

import net.ooder.sdk.api.agent.Agent;
import net.ooder.sdk.api.agent.SceneAgent;
import net.ooder.sdk.api.agent.WorkerAgent;
import net.ooder.scene.event.SceneEventPublisher;
import net.ooder.scene.event.SceneEventType;
import net.ooder.scene.event.workflow.WorkflowEvent;
import net.ooder.scene.workflow.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
// T28: illegal upward import removed

/**
 * 工作流引擎实现
 *
 * <p>轻量级内存工作流执行引擎，支持同步/异步执行、步骤依赖、条件执行等功能。</p>
 *
 * @author SE Team
 * @version 3.1.0
 * @since 3.1.0
 */
public class WorkflowEngineImpl implements WorkflowEngine {
    
    private static final Logger log = LoggerFactory.getLogger(WorkflowEngineImpl.class);
    
    private final Map<String, WorkflowDefinition> workflows = new ConcurrentHashMap<>();
    private final Map<String, EngineExecution> executions = new ConcurrentHashMap<>();
    private final ExecutorService executorService;
    private final AgentResolver agentResolver;
    private final SceneEventPublisher eventPublisher;

    /** 人工确认回调（可空，为空时保持向后兼容行为） */
    private HumanConfirmCallback humanConfirmCallback;
    
    public WorkflowEngineImpl() {
        this(null, null);
    }
    
    public WorkflowEngineImpl(SceneEventPublisher eventPublisher) {
        this(eventPublisher, null);
    }
    
    public WorkflowEngineImpl(AgentResolver agentResolver) {
        this(null, agentResolver);
    }
    
    public WorkflowEngineImpl(SceneEventPublisher eventPublisher, AgentResolver agentResolver) {
        this.executorService = Executors.newCachedThreadPool();
        this.eventPublisher = eventPublisher;
        this.agentResolver = agentResolver != null ? agentResolver : new DefaultAgentResolver();
    }

    /**
     * 设置人工确认回调
     *
     * <p>当工作流步骤进入 PAUSED 状态且 humanConfirmRequired=true 时，
     * 若回调已设置，则通过回调等待人工确认；否则保持原有行为直接返回 EngineResult.paused()。</p>
     *
     * @param callback 人工确认回调（可 null）
     */
    public void setHumanConfirmCallback(HumanConfirmCallback callback) {
        this.humanConfirmCallback = callback;
    }
    
    @Override
    public EngineResult execute(String workflowId, WorkflowContext context) {
        WorkflowDefinition definition = workflows.get(workflowId);
        if (definition == null) {
            throw new IllegalArgumentException("Workflow not found: " + workflowId);
        }
        return execute(definition, context);
    }
    
    @Override
    public CompletableFuture<EngineResult> executeAsync(String workflowId, WorkflowContext context) {
        return CompletableFuture.supplyAsync(() -> execute(workflowId, context), executorService);
    }
    
    @Override
    public EngineResult execute(WorkflowDefinition definition, WorkflowContext context) {
        String executionId = generateExecutionId(definition.getWorkflowId());
        EngineExecution execution = new EngineExecution(executionId, definition.getWorkflowId());
        executions.put(executionId, execution);
        
        long startTime = System.currentTimeMillis();
        log.info("Starting workflow execution: {} [{}]", definition.getName(), executionId);
        
        publishAuditEvent(SceneEventType.WORKFLOW_EXECUTED, definition.getWorkflowId(), 
            definition.getName(), executionId, null, "started", null, true);
        
        try {
            context.setVariables(definition.getVariables());
            
            List<WorkflowStep> sortedSteps = topologicalSort(definition.getSteps());
            
            for (WorkflowStep step : sortedSteps) {
                if (!context.canExecuteStep(step)) {
                    log.warn("Step {} dependencies not satisfied, skipping", step.getStepId());
                    long stepStart = System.currentTimeMillis();
                    context.setStepResult(step.getStepId(), 
                        WorkflowContext.StepResult.skipped(step.getStepId(), 
                            "Dependencies not satisfied", stepStart, System.currentTimeMillis()));
                    continue;
                }
                
                if (!evaluateCondition(step, context)) {
                    log.debug("Step {} condition not met, skipping", step.getStepId());
                    long stepStart = System.currentTimeMillis();
                    context.setStepResult(step.getStepId(),
                        WorkflowContext.StepResult.skipped(step.getStepId(),
                            "Condition not met", stepStart, System.currentTimeMillis()));
                    continue;
                }
                
                execution.setCurrentStepId(step.getStepId());
                WorkflowContext.StepResult stepResult = executeStep(step, context);
                context.setStepResult(step.getStepId(), stepResult);
                
                if (stepResult.getStatus() == WorkflowContext.StepStatus.FAILED) {
                    if (definition.getConfig().isFailFast()) {
                        log.error("Step {} failed, stopping workflow: {}", 
                            step.getStepId(), stepResult.getErrorMessage());
                        execution.setEndTime(System.currentTimeMillis());
                        publishAuditEvent(SceneEventType.WORKFLOW_FAILED, definition.getWorkflowId(), 
                            definition.getName(), executionId, null, "failed", 
                            stepResult.getErrorMessage(), false);
                        return EngineResult.failure(executionId, definition.getWorkflowId(),
                            stepResult.getErrorMessage(), context.getStepResults(),
                            startTime, System.currentTimeMillis());
                    }
                }
                
                if (stepResult.getStatus() == WorkflowContext.StepStatus.PAUSED) {
                    log.info("Step {} paused, checking for human confirm callback", step.getStepId());

                    // 如果设置了人工确认回调，通过回调等待用户确认
                    if (humanConfirmCallback != null) {
                        try {
                            boolean confirmed = humanConfirmCallback.onStepPaused(
                                step.getStepId(), stepResult.getErrorMessage());

                            if (confirmed) {
                                // 用户确认通过，继续执行后续步骤（本步骤标记为已完成）
                                log.info("Step {} human confirmed, continuing workflow", step.getStepId());
                                long stepStart = context.getStepResults().get(step.getStepId()) != null
                                    ? context.getStepResults().get(step.getStepId()).getStartTime()
                                    : startTime;
                                context.setStepResult(step.getStepId(),
                                    WorkflowContext.StepResult.success(step.getStepId(), "Human confirmed",
                                        stepStart, System.currentTimeMillis()));
                                continue;
                            } else {
                                // 用户拒绝，取消工作流
                                log.info("Step {} human rejected, cancelling workflow", step.getStepId());
                                execution.setEndTime(System.currentTimeMillis());
                                publishAuditEvent(SceneEventType.WORKFLOW_CANCELLED, definition.getWorkflowId(),
                                    definition.getName(), executionId, step.getStepId(), "cancelled",
                                    "Human rejected at step: " + step.getStepId(), false);
                                return EngineResult.failure(executionId, definition.getWorkflowId(),
                                    "Workflow cancelled: human rejected at step " + step.getStepId(),
                                    context.getStepResults(), startTime, System.currentTimeMillis());
                            }
                        } catch (Exception e) {
                            log.error("Human confirm callback failed for step {}: {}",
                                step.getStepId(), e.getMessage());
                            // 回调异常时降级为原有行为：直接暂停
                            execution.setEndTime(System.currentTimeMillis());
                            return EngineResult.paused(executionId, definition.getWorkflowId(),
                                "Workflow paused: " + stepResult.getErrorMessage(), context.getStepResults(),
                                startTime, System.currentTimeMillis());
                        }
                    }

                    // 无回调时保持向后兼容：直接返回 PAUSED 结果
                    execution.setEndTime(System.currentTimeMillis());
                    return EngineResult.paused(executionId, definition.getWorkflowId(),
                        "Workflow paused: " + stepResult.getErrorMessage(), context.getStepResults(),
                        startTime, System.currentTimeMillis());
                }
                
                if (step.getOutput() != null && stepResult.getOutput() != null) {
                    context.setVariable(step.getOutput(), stepResult.getOutput());
                }
            }
            
            execution.setEndTime(System.currentTimeMillis());
            Map<String, Object> outputs = extractOutputs(definition, context);
            
            log.info("Workflow execution completed: {} [{}]", definition.getName(), executionId);
            publishAuditEvent(SceneEventType.WORKFLOW_COMPLETED, definition.getWorkflowId(), 
                definition.getName(), executionId, null, "completed", null, true);
            return EngineResult.success(executionId, definition.getWorkflowId(),
                context.getStepResults(), outputs, startTime, System.currentTimeMillis());
                
        } catch (Exception e) {
            log.error("Workflow execution failed: {} [{}]", definition.getName(), executionId, e);
            execution.setEndTime(System.currentTimeMillis());
            publishAuditEvent(SceneEventType.WORKFLOW_FAILED, definition.getWorkflowId(), 
                definition.getName(), executionId, null, "failed", e.getMessage(), false);
            return EngineResult.failure(executionId, definition.getWorkflowId(),
                e.getMessage(), context.getStepResults(), startTime, System.currentTimeMillis());
        }
    }
    
    @Override
    public CompletableFuture<EngineResult> executeAsync(WorkflowDefinition definition, WorkflowContext context) {
        return CompletableFuture.supplyAsync(() -> execute(definition, context), executorService);
    }
    
    private WorkflowContext.StepResult executeStep(WorkflowStep step, WorkflowContext context) {
        long startTime = System.currentTimeMillis();
        log.debug("Executing step: {} [{}]", step.getName(), step.getStepId());
        
        // 检查是否需要人工确认
        if (step.isHumanConfirmRequired()) {
            step.setStatus(WorkflowStepStatus.PAUSED);
            log.warn("Step {} paused, waiting for human confirmation: {}", 
                step.getStepId(), step.getConfirmMessage());
            publishAuditEvent(SceneEventType.WORKFLOW_PAUSED, null, null, 
                null, step.getStepId(), "paused", step.getConfirmMessage(), true);
            return WorkflowContext.StepResult.paused(step.getStepId(), 
                step.getConfirmMessage(), startTime, System.currentTimeMillis());
        }
        
        try {
            Agent agent = agentResolver.resolve(step.getAgentId(), context.getSceneId());
            if (agent == null) {
                return WorkflowContext.StepResult.failure(step.getStepId(),
                    "Agent not found: " + step.getAgentId(), startTime, System.currentTimeMillis());
            }
            
            Map<String, Object> params = buildInputParams(step, context);
            
            CompletableFuture<Object> future;
            if (agent instanceof SceneAgent) {
                future = ((SceneAgent) agent).invokeCapabilityAsync(step.getCapId(), params);
            } else if (agent instanceof WorkerAgent) {
                future = ((WorkerAgent) agent).execute(step.getCapId(), params);
            } else {
                return WorkflowContext.StepResult.failure(step.getStepId(),
                    "Unsupported agent type: " + agent.getClass().getName(), 
                    startTime, System.currentTimeMillis());
            }
            
            Object result = future.get(
                step.getTimeout() != null ? step.getTimeout().getDuration() : 30000,
                TimeUnit.MILLISECONDS);
            
            log.debug("Step {} completed successfully", step.getStepId());
            return WorkflowContext.StepResult.success(step.getStepId(), result, 
                startTime, System.currentTimeMillis());
                
        } catch (TimeoutException e) {
            log.error("Step {} timed out", step.getStepId());
            return WorkflowContext.StepResult.failure(step.getStepId(),
                "Step timed out", startTime, System.currentTimeMillis());
        } catch (Exception e) {
            log.error("Step {} failed: {}", step.getStepId(), e.getMessage());
            return WorkflowContext.StepResult.failure(step.getStepId(),
                e.getMessage(), startTime, System.currentTimeMillis());
        }
    }
    
    private Map<String, Object> buildInputParams(WorkflowStep step, WorkflowContext context) {
        Map<String, Object> params = new HashMap<>();
        
        if (step.getInputs() != null) {
            for (Map.Entry<String, Object> entry : step.getInputs().entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String) {
                    value = resolveVariable((String) value, context);
                }
                params.put(entry.getKey(), value);
            }
        }
        
        Map<String, Object> configParams = step.getParams();
        if (configParams != null) {
            params.putAll(configParams);
        }
        
        return params;
    }
    
    private Object resolveVariable(String value, WorkflowContext context) {
        if (value.startsWith("${") && value.endsWith("}")) {
            String varName = value.substring(2, value.length() - 1);
            if (varName.contains(".")) {
                String[] parts = varName.split("\\.");
                Object obj = context.getVariable(parts[0]);
                if (obj instanceof Map && parts.length > 1) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> map = (Map<String, Object>) obj;
                    return map.get(parts[1]);
                }
            }
            return context.getVariable(varName);
        }
        return value;
    }
    
    private boolean evaluateCondition(WorkflowStep step, WorkflowContext context) {
        if (step.getCondition() == null) {
            return true;
        }
        
        String expression = step.getCondition();
        if (expression == null || expression.isEmpty()) {
            return true;
        }
        
        Object value = resolveVariable(expression, context);
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        
        return value != null;
    }
    
    private List<WorkflowStep> topologicalSort(List<WorkflowStep> steps) {
        Map<String, WorkflowStep> stepMap = steps.stream()
            .collect(Collectors.toMap(WorkflowStep::getStepId, s -> s));
        
        Map<String, Integer> inDegree = new HashMap<>();
        for (WorkflowStep step : steps) {
            inDegree.putIfAbsent(step.getStepId(), 0);
            for (String dep : step.getDependsOn()) {
                inDegree.merge(step.getStepId(), 1, Integer::sum);
            }
        }
        
        Queue<String> queue = steps.stream()
            .filter(s -> inDegree.get(s.getStepId()) == 0)
            .map(WorkflowStep::getStepId)
            .collect(Collectors.toCollection(LinkedList::new));
        
        List<WorkflowStep> result = new ArrayList<>();
        while (!queue.isEmpty()) {
            String stepId = queue.poll();
            result.add(stepMap.get(stepId));
            
            for (WorkflowStep step : steps) {
                if (step.getDependsOn().contains(stepId)) {
                    int newDegree = inDegree.get(step.getStepId()) - 1;
                    inDegree.put(step.getStepId(), newDegree);
                    if (newDegree == 0) {
                        queue.add(step.getStepId());
                    }
                }
            }
        }
        
        if (result.size() < steps.size()) {
            List<String> cycleSteps = new ArrayList<>();
            for (WorkflowStep step : steps) {
                if (inDegree.getOrDefault(step.getStepId(), 0) > 0) {
                    cycleSteps.add(step.getStepId());
                }
            }
            throw new IllegalStateException("Workflow contains a cycle among steps: " + cycleSteps);
        }

        return result;
    }
    
    private Map<String, Object> extractOutputs(WorkflowDefinition definition, WorkflowContext context) {
        Map<String, Object> outputs = new HashMap<>();
        for (WorkflowStep step : definition.getSteps()) {
            if (step.getOutput() != null) {
                Object output = context.getStepOutput(step.getStepId());
                if (output != null) {
                    outputs.put(step.getOutput(), output);
                }
            }
        }
        return outputs;
    }
    
    private String generateExecutionId(String workflowId) {
        return workflowId + "-" + UUID.randomUUID().toString().substring(0, 8);
    }
    
    @Override
    public void registerWorkflow(WorkflowDefinition definition) {
        workflows.put(definition.getWorkflowId(), definition);
        log.info("Workflow registered: {}", definition.getWorkflowId());
        publishAuditEvent(SceneEventType.WORKFLOW_REGISTERED, definition.getWorkflowId(), 
            definition.getName(), null, null, "registered", null, true);
    }
    
    @Override
    public void unregisterWorkflow(String workflowId) {
        WorkflowDefinition definition = workflows.get(workflowId);
        String workflowName = definition != null ? definition.getName() : null;
        workflows.remove(workflowId);
        log.info("Workflow unregistered: {}", workflowId);
        publishAuditEvent(SceneEventType.WORKFLOW_UNREGISTERED, workflowId, workflowName, 
            null, null, "unregistered", null, true);
    }
    
    @Override
    public WorkflowDefinition getWorkflow(String workflowId) {
        return workflows.get(workflowId);
    }
    
    @Override
    public List<WorkflowDefinition> getAllWorkflows() {
        return new ArrayList<>(workflows.values());
    }
    
    @Override
    public void pause(String executionId) {
        log.info("Pausing workflow execution: {}", executionId);
        EngineExecution execution = executions.get(executionId);
        String workflowId = execution != null ? execution.getWorkflowId() : null;
        publishAuditEvent(SceneEventType.WORKFLOW_PAUSED, workflowId, null, executionId, null, "paused", null, true);
    }
    
    @Override
    public void resume(String executionId) {
        log.info("Resuming workflow execution: {}", executionId);
        EngineExecution execution = executions.get(executionId);
        String workflowId = execution != null ? execution.getWorkflowId() : null;
        publishAuditEvent(SceneEventType.WORKFLOW_RESUMED, workflowId, null, executionId, null, "resumed", null, true);
    }
    
    @Override
    public void cancel(String executionId) {
        log.info("Cancelling workflow execution: {}", executionId);
        EngineExecution execution = executions.remove(executionId);
        String workflowId = execution != null ? execution.getWorkflowId() : null;
        publishAuditEvent(SceneEventType.WORKFLOW_CANCELLED, workflowId, null, executionId, null, "cancelled", null, true);
    }
    
    @Override
    public EngineStatus getStatus(String executionId) {
        EngineExecution execution = executions.get(executionId);
        return execution != null ? execution.getStatus() : null;
    }
    
    @Override
    public List<EngineExecution> getActiveExecutions() {
        return new ArrayList<>(executions.values());
    }
    
    @Override
    public EngineExecution getExecution(String executionId) {
        return executions.get(executionId);
    }
    
    public interface AgentResolver {
        Agent resolve(String agentId, String sceneId);
    }
    
    private static class DefaultAgentResolver implements AgentResolver {
        @Override
        public Agent resolve(String agentId, String sceneId) {
            return null;
        }
    }
    
    @jakarta.annotation.PreDestroy
    public void shutdown() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(30, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException e) {
            executorService.shutdownNow();
        }
    }
    
    private void publishAuditEvent(SceneEventType eventType, String workflowId, String workflowName,
                                   String executionId, String operatorId, String status, 
                                   String errorMessage, boolean success) {
        if (eventPublisher != null) {
            WorkflowEvent event = WorkflowEvent.builder()
                .source(this)
                .eventType(eventType)
                .workflowId(workflowId)
                .workflowName(workflowName)
                .executionId(executionId)
                .operatorId(operatorId)
                .status(status)
                .errorMessage(errorMessage)
                .success(success)
                .build();
            eventPublisher.publish(event);
        }
    }
}
