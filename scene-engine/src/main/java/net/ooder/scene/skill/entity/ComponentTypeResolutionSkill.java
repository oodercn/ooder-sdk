package net.ooder.scene.skill.entity;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.EntityExtractionStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class ComponentTypeResolutionSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_component_type_resolution"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        EntityExtractionStep step = getStep(EntityExtractionStep.class);
        if (step == null) {
            return failure("EntityExtractionStep not found");
        }
        step.resolveComponentType(res);
        return success();
    }
}
