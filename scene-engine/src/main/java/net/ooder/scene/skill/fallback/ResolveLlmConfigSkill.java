package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class ResolveLlmConfigSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_resolve_llm_config"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        LlmProvider provider = step.getLlmProvider();
        Map<String, Object> llmConfig = step.resolveLlmConfig(ctx, "QUALITY");
        if (provider == null) {
            ctx.getExtensions().put("_llmProviderUnavailable", true);
            return success();
        }
        ctx.getExtensions().put("_llmProvider", provider);
        if (llmConfig != null) {
            ctx.getExtensions().put("_llmConfig", llmConfig);
        }
        return success();
    }
}
