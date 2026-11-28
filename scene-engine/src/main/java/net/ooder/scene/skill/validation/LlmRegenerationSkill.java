package net.ooder.scene.skill.validation;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ClsValidationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class LlmRegenerationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_llm_regeneration"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ClsValidationStep step = getStep(ClsValidationStep.class);
        if (step == null) {
            return failure("ClsValidationStep not found");
        }
        String scenario = (String) ctx.getExtensions().get("_scenario");
        @SuppressWarnings("unchecked")
        List<String> fullChecklist = (List<String>) ctx.getExtensions().get("_fullChecklist");
        @SuppressWarnings("unchecked")
        Map<String, Object> ruleResult = (Map<String, Object>) ctx.getExtensions().get("_ruleResult");
        @SuppressWarnings("unchecked")
        Map<String, Object> llmResult = (Map<String, Object>) ctx.getExtensions().get("_llmResult");

        LlmProvider provider = step.getLlmProvider();
        if (provider != null) {
            step.attemptLlmRegeneration(provider, ctx, res, fullChecklist, scenario, ruleResult, llmResult);
        }
        return success();
    }
}
