package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class ConsumeAgentRouteSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_consume_agent_route"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        step.consumeAgentRoute(ctx, res);
        return success();
    }
}
