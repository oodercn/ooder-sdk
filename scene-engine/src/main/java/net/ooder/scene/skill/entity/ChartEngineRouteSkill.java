package net.ooder.scene.skill.entity;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.EntityExtractionStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class ChartEngineRouteSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_chart_engine_route"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        EntityExtractionStep step = getStep(EntityExtractionStep.class);
        if (step == null) {
            return failure("EntityExtractionStep not found");
        }
        step.resolveChartEngineType(res, ctx.getQuery());
        return success();
    }
}
