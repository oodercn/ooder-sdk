package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class ApplyLlmResponseSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_apply_llm_response"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        String llmResponse = (String) ctx.getExtensions().get("_llmResponse");
        boolean forceLlm = Boolean.TRUE.equals(ctx.getExtensions().get("_llmForceOverwrite"));
        String triggerReason = (String) ctx.getExtensions().get("_llmTriggerReason");
        String intensifyLevel = (String) ctx.getExtensions().get("_llmIntensifyLevel");

        step.applyLlmResponse(res, llmResponse, forceLlm);
        res.getQualityResult().setLlmFallbackApplied(true);
        res.getQualityResult().setLlmFallbackReason(triggerReason);
        res.getQualityResult().setLlmIntensifyLevel(intensifyLevel);
        return success();
    }
}
