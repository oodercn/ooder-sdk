package net.ooder.scene.skill.validation;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ClsValidationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class RuleBasedValidationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_rule_based_validation"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ClsValidationStep step = getStep(ClsValidationStep.class);
        if (step == null) {
            return failure("ClsValidationStep not found");
        }
        String genJson = (String) ctx.getExtensions().get("_genJson");
        String scenario = (String) ctx.getExtensions().get("_scenario");
        Map<String, Object> ruleResult = step.ruleBasedValidation(genJson, res, scenario);
        boolean rulePassed = Boolean.TRUE.equals(ruleResult.get("passed"));
        ctx.getExtensions().put("_ruleResult", ruleResult);
        ctx.getExtensions().put("_rulePassed", rulePassed);
        return success();
    }
}
