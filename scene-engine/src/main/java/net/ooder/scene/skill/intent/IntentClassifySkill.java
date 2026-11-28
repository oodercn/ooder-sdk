package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;
import net.ooder.scene.WorkMode;

/**
 * 意图分类器调用 - RAG未命中时执行
 */
@Component
public class IntentClassifySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_intent_classify"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String query = ctx.getQuery();
        String workMode = (String) ctx.getExtensions().get("_workMode");
        step.classifyIntent(query, workMode, res, ctx);
        return success();
    }
}
