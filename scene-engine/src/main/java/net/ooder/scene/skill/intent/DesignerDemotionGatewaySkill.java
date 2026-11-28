package net.ooder.scene.skill.intent;

import net.ooder.scene.WorkMode;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import org.springframework.stereotype.Component;

/**
 * Designer模式降级判断 - Gateway节点，返回 crud_demoted/system_demoted/skip
 */
@Component
public class DesignerDemotionGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_designer_demotion"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"crud_demoted", "system_demoted", "skip"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String workMode = (String) ctx.getExtensions().get("_workMode");
        String query = ctx.getQuery();
        IntentResult intentResult = res.getIntentResult();
        String currentIntent = res.getIntent();

        if (WorkMode.is(workMode, WorkMode.ARCHITECT) && "CREATE_CRUD".equals(currentIntent)) {
            if (!step.hasSystemLevelSignal(query)) {
                String originalIntent = currentIntent;
                res.setIntent("CREATE_GRID");
                intentResult.setOriginalIntent(originalIntent);
                intentResult.setDowngradedByWorkMode(true);
                step.dispatchIntentToScene("CREATE_GRID", res, query, workMode, ctx);
                return branch("crud_demoted");
            }
        }
        if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
            if ("CREATE_NAV_SYSTEM".equals(currentIntent)) {
                res.setIntent("CREATE_NAV");
                intentResult.setOriginalIntent(currentIntent);
                intentResult.setDowngradedByWorkMode(true);
                step.dispatchIntentToScene("CREATE_NAV", res, query, workMode, ctx);
                return branch("system_demoted");
            } else if ("FULL_CRUD_SYSTEM".equals(currentIntent)) {
                res.setIntent("CREATE_GRID");
                intentResult.setOriginalIntent(currentIntent);
                intentResult.setDowngradedByWorkMode(true);
                step.dispatchIntentToScene("CREATE_GRID", res, query, workMode, ctx);
                return branch("system_demoted");
            }
        }
        return branch("skip");
    }
}
