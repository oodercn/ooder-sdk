package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;
import net.ooder.scene.WorkMode;

/**
 * Unknown降级 - Gateway节点，返回 continue/fallback
 */
@Component
public class UnknownFallbackGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_unknown_fallback"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"continue", "fallback"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String query = ctx.getQuery();
        String workMode = (String) ctx.getExtensions().get("_workMode");
        if ("unknown".equals(res.getIntent()) || res.getConfidence() <= 0.0) {
            try {
                String fallbackIntent = step.inferFallbackIntent(query);
                if (fallbackIntent != null && !"unknown".equals(fallbackIntent)) {
                    res.setIntent(fallbackIntent);
                    res.setConfidence(0.3);
                    step.dispatchIntentToScene(fallbackIntent, res, query, workMode, ctx);
                    return branch("fallback");
                }
            } catch (Exception e) {
                // non-fatal
            }
        }
        return branch("continue");
    }
}
