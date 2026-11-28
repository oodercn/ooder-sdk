package net.ooder.scene.skill.fallback;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.LlmFallbackStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

/**
 * 兜底需求判断 - Gateway节点，返回 yes/skip
 */
@Component
public class IsFallbackNeededGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "lf_is_fallback_needed"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"yes", "skip"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        LlmFallbackStep step = getStep(LlmFallbackStep.class);
        if (step == null) {
            return failure("LlmFallbackStep not found");
        }
        boolean needed = step.isFallbackNeeded(res);
        ctx.getExtensions().put("_llmFallbackNeeded", needed);
        return needed ? branch("yes") : branch("skip");
    }
}
