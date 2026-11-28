package net.ooder.scene.workflow;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.scenario.ScenarioContext;
import net.ooder.sdk.scenario.ScenarioStep;
import net.ooder.scene.adapter.PipelineStepAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.List;
import java.util.function.BiFunction;

/**
 * NLP SkillFlow节点 - 将Step内部工作流节点暴露为独立ScenarioStep。
 *
 * <p>每个复杂Step（如IntentClassificationStep）内部的T*节点，
 * 通过本类包装后可直接注册到ScenarioGroup中参与SG编排。</p>
 *
 * <p>命名约定：{step前缀}_{节点名}，如 ic_consume_agent_route</p>
 *
 * <p>BPMDesigner标准配置映射：</p>
 * <ul>
 *   <li>stepId → SkillFlow activityId</li>
 *   <li>groupId → SG-UNDERSTAND/SG-DESIGN/SG-GENERATE/SG-QUALITY/SG-INTEGRATE</li>
 *   <li>order → SkillFlow执行序号（百位=Step序号，十位=节点序号）</li>
 *   <li>failureStrategy → FATAL/RECOVERABLE/SKIPABLE</li>
 * </ul>
 */
public class NlpSkillFlowNode implements ScenarioStep {

    private static final Logger log = LoggerFactory.getLogger(NlpSkillFlowNode.class);

    private final String stepId;
    private final String groupId;
    private final int order;
    private final String displayName;
    private final String description;
    private final FailureStrategy failureStrategy;
    private final List<String> requiredCapabilities;
    private final List<String> producedOutputs;
    private final List<String> requiredInputs;
    private final BiFunction<PipelineContext, PipelineResult, NodeResult> executor;
    private final BiFunction<PipelineContext, PipelineResult, Boolean> enabledChecker;

    public NlpSkillFlowNode(String stepId, String groupId, int order, String displayName,
                            String description, FailureStrategy failureStrategy,
                            List<String> requiredCapabilities, List<String> producedOutputs,
                            List<String> requiredInputs,
                            BiFunction<PipelineContext, PipelineResult, NodeResult> executor,
                            BiFunction<PipelineContext, PipelineResult, Boolean> enabledChecker) {
        this.stepId = stepId;
        this.groupId = groupId;
        this.order = order;
        this.displayName = displayName;
        this.description = description;
        this.failureStrategy = failureStrategy != null ? failureStrategy : FailureStrategy.RECOVERABLE;
        this.requiredCapabilities = requiredCapabilities != null ? requiredCapabilities : Collections.singletonList("nlp." + stepId);
        this.producedOutputs = producedOutputs != null ? producedOutputs : Collections.emptyList();
        this.requiredInputs = requiredInputs != null ? requiredInputs : Collections.emptyList();
        this.executor = executor;
        this.enabledChecker = enabledChecker;
    }

    @Override
    public String getStepId() { return stepId; }

    @Override
    public String getGroupId() { return groupId; }

    @Override
    public int getOrder() { return order; }

    @Override
    public String getDisplayName() { return displayName; }

    @Override
    public boolean isEnabled(ScenarioContext context) {
        if (enabledChecker == null) return true;
        try {
            PipelineContext pipelineContext = PipelineStepAdapter.toPipelineContext(context);
            PipelineResult pipelineResult = PipelineStepAdapter.toPipelineResult(context.getStepResult(stepId));
            return enabledChecker.apply(pipelineContext, pipelineResult);
        } catch (Exception e) {
            log.debug("[NlpSkillFlowNode:{}] isEnabled检查异常，默认启用: {}", stepId, e.getMessage());
            return true;
        }
    }

    @Override
    public StepResult execute(ScenarioContext context, StepResult previousResult) {
        PipelineContext pipelineContext = PipelineStepAdapter.toPipelineContext(context);
        PipelineResult pipelinePrevious = PipelineStepAdapter.toPipelineResult(previousResult);

        long startTime = System.currentTimeMillis();
        NodeResult nodeResult = executor.apply(pipelineContext, pipelinePrevious);
        long executionTime = System.currentTimeMillis() - startTime;

        // 回写结果到ScenarioContext
        PipelineStepAdapter.fromPipelineResult(pipelinePrevious, context);
        context.setPipelineContext(pipelineContext);

        StepResult result = new StepResult(
            stepId,
            nodeResult.isSuccess(),
            nodeResult.getError(),
            extractNodeData(nodeResult, pipelinePrevious),
            executionTime
        );
        context.putStepResult(stepId, result);

        log.info("[NlpSkillFlowNode:{}] 执行完成: success={}, branch={}, time={}ms",
            stepId, nodeResult.isSuccess(), nodeResult.getGatewayBranch(), executionTime);

        return result;
    }

    @Override
    public FailureStrategy getFailureStrategy() { return failureStrategy; }

    @Override
    public List<String> getRequiredCapabilities() { return requiredCapabilities; }

    @Override
    public List<String> getProducedOutputs() { return producedOutputs; }

    @Override
    public List<String> getRequiredInputs() { return requiredInputs; }

    private java.util.Map<String, Object> extractNodeData(NodeResult nodeResult, PipelineResult pipelineResult) {
        java.util.Map<String, Object> data = new java.util.HashMap<>();
        data.put("nodeId", nodeResult.getNodeId());
        data.put("success", nodeResult.isSuccess());
        if (nodeResult.getGatewayBranch() != null) {
            data.put("gatewayBranch", nodeResult.getGatewayBranch());
        }
        // 从PipelineResult提取标准字段
        if (pipelineResult.getIntent() != null) data.put("intent", pipelineResult.getIntent());
        if (pipelineResult.getComponentType() != null) data.put("componentType", pipelineResult.getComponentType());
        if (pipelineResult.getModuleName() != null) data.put("moduleName", pipelineResult.getModuleName());
        if (pipelineResult.getCaption() != null) data.put("caption", pipelineResult.getCaption());
        data.put("confidence", pipelineResult.getConfidence());
        return data;
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private String stepId;
        private String groupId;
        private int order;
        private String displayName;
        private String description;
        private FailureStrategy failureStrategy = FailureStrategy.RECOVERABLE;
        private List<String> requiredCapabilities;
        private List<String> producedOutputs;
        private List<String> requiredInputs;
        private BiFunction<PipelineContext, PipelineResult, NodeResult> executor;
        private BiFunction<PipelineContext, PipelineResult, Boolean> enabledChecker;

        public Builder stepId(String stepId) { this.stepId = stepId; return this; }
        public Builder groupId(String groupId) { this.groupId = groupId; return this; }
        public Builder order(int order) { this.order = order; return this; }
        public Builder displayName(String displayName) { this.displayName = displayName; return this; }
        public Builder description(String description) { this.description = description; return this; }
        public Builder failureStrategy(FailureStrategy failureStrategy) { this.failureStrategy = failureStrategy; return this; }
        public Builder requiredCapabilities(List<String> requiredCapabilities) { this.requiredCapabilities = requiredCapabilities; return this; }
        public Builder producedOutputs(List<String> producedOutputs) { this.producedOutputs = producedOutputs; return this; }
        public Builder requiredInputs(List<String> requiredInputs) { this.requiredInputs = requiredInputs; return this; }
        public Builder executor(BiFunction<PipelineContext, PipelineResult, NodeResult> executor) { this.executor = executor; return this; }
        public Builder enabledChecker(BiFunction<PipelineContext, PipelineResult, Boolean> enabledChecker) { this.enabledChecker = enabledChecker; return this; }

        public NlpSkillFlowNode build() {
            return new NlpSkillFlowNode(stepId, groupId, order, displayName, description,
                failureStrategy, requiredCapabilities, producedOutputs, requiredInputs,
                executor, enabledChecker);
        }
    }
}
