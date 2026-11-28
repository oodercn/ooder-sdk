package net.ooder.scene.skill.validation;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ClsValidationStep;
import net.ooder.scene.validation.ValidationResult;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class HierarchicalValidationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_hierarchical_validation"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ClsValidationStep step = getStep(ClsValidationStep.class);
        if (step == null) {
            return failure("ClsValidationStep not found");
        }
        String componentType = (String) ctx.getExtensions().get("_componentType");
        String scenario = (String) ctx.getExtensions().get("_scenario");

        ValidationResult hierarchicalResult = step.hierarchicalValidation(ctx, res, componentType, scenario);

        boolean rulePassed = Boolean.TRUE.equals(ctx.getExtensions().get("_rulePassed"));
        Boolean auditPassedObj = (Boolean) ctx.getExtensions().get("_auditPassed");
        boolean auditPassed = auditPassedObj != null ? auditPassedObj : true;

        step.computeOverallPassed(ctx, res, rulePassed, auditPassed, hierarchicalResult);
        return success();
    }
}
