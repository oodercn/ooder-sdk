package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

@Component
public class LlmIntentIntegrationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_llm_intent_integration"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        step.tryLlmIntentIntegration(ctx.getQuery(), res);
        return success();
    }
}
