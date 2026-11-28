package net.ooder.sdk.nlp.pipeline;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * NLP Pipeline Step 接口
 * 每个步骤接收 PipelineContext 和 PipelineResult，返回更新后的 PipelineResult
 */
public interface NlpPipelineStep {

    String getStepName();

    int getOrder();

    default boolean isEnabled(PipelineContext context) {
        return true;
    }

    PipelineResult execute(PipelineContext context, PipelineResult previousResult);

    default String getGroupId() {
        return "SG-DEFAULT";
    }

    default String getFailureStrategy() {
        return "RECOVERABLE";
    }

    default List<String> getProducedOutputs() {
        return Collections.emptyList();
    }

    default List<String> getRequiredInputs() {
        return Collections.emptyList();
    }

    default String getDisplayName() {
        return getStepName();
    }

    default List<String> getSupportedWorkModes() {
        return Arrays.asList("architect");
    }
}
