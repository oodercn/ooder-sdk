package net.ooder.scene.skill.config;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ConfigGenerationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class PipelineDispatchSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cg_pipeline_dispatch"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ConfigGenerationStep step = getStep(ConfigGenerationStep.class);
        if (step == null) {
            return failure("ConfigGenerationStep not found");
        }
        step.componentPipelineDispatch(ctx, res);
        return success();
    }
}
