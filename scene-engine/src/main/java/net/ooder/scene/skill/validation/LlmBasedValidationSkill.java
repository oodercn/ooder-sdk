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
public class LlmBasedValidationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_llm_based_validation"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ClsValidationStep step = getStep(ClsValidationStep.class);
        if (step == null) {
            return failure("ClsValidationStep not found");
        }
        String query = (String) ctx.getExtensions().get("_query");
        String genJson = (String) ctx.getExtensions().get("_genJson");
        String scenario = (String) ctx.getExtensions().get("_scenario");
        @SuppressWarnings("unchecked")
        List<String> fullChecklist = (List<String>) ctx.getExtensions().get("_fullChecklist");

        LlmProvider provider = step.getLlmProvider();
        Map<String, Object> llmResult = null;
        boolean llmPassed = true;

        if (provider != null) {
            try {
                llmResult = step.llmBasedValidation(provider, query, genJson, res, fullChecklist, scenario);
                if (llmResult != null) {
                    llmPassed = Boolean.TRUE.equals(llmResult.get("passed"));
                }
            } catch (Exception e) {
                // non-fatal
            }
        }

        ctx.getExtensions().put("_llmResult", llmResult);
        ctx.getExtensions().put("_llmPassed", llmPassed);
        return success();
    }
}
