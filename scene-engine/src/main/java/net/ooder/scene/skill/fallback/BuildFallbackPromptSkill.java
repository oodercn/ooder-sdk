package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class BuildFallbackPromptSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_build_fallback_prompt"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        String intensifyLevel = (String) ctx.getExtensions().get("_llmIntensifyLevel");
        String triggerReason = (String) ctx.getExtensions().get("_llmTriggerReason");
        String prompt = step.buildFallbackPrompt(ctx.getQuery(), res, ctx, intensifyLevel, triggerReason);
        ctx.getExtensions().put("_llmFallbackPrompt", prompt);
        return success();
    }
}
