package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;
import net.ooder.scene.WorkMode;

/**
 * RAG命中后workMode过滤
 */
@Component
public class ApplyWorkModeFilterSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_apply_workmode_filter"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String workMode = (String) ctx.getExtensions().get("_workMode");
        step.applyWorkModeIntentFilter(res, workMode);
        return success();
    }
}
