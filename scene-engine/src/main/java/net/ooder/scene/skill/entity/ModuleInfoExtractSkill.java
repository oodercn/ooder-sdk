package net.ooder.scene.skill.entity;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.EntityExtractionStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class ModuleInfoExtractSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_module_info_extract"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        EntityExtractionStep step = getStep(EntityExtractionStep.class);
        if (step == null) {
            return failure("EntityExtractionStep not found");
        }
        step.extractModuleInfo(res, ctx.getQuery());
        return success();
    }
}
