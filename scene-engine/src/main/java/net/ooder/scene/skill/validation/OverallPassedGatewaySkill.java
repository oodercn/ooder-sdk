package net.ooder.scene.skill.validation;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

/**
 * 综合判定 - Gateway节点，返回 passed/failed
 */
@Component
public class OverallPassedGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_overall_passed"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"passed", "failed"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Boolean passed = (Boolean) ctx.getExtensions().get("_overallPassed");
        if (passed != null && passed) {
            return branch("passed");
        }
        return branch("failed");
    }
}
