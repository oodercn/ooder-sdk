package net.ooder.scene.skill.intent;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;
import net.ooder.scene.WorkMode;

/**
 * RAG命中判断 - Gateway节点，返回 hit/miss 分支
 */
@Component
public class RagCheckGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_rag_check"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"hit", "miss"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String query = ctx.getQuery();
        String workMode = (String) ctx.getExtensions().get("_workMode");
        boolean ragHit = step.queryIntentKnowledgeBase(query, res, workMode);
        ctx.getExtensions().put("_ragHit", ragHit);
        return ragHit ? branch("hit") : branch("miss");
    }
}
