package net.ooder.scene.skill.config;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ConfigGenerationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

/**
 * 场景路由 - Gateway节点，返回 SVGPaper/DEEP_LAYOUT/CHART_REPORT/default
 */
@Component
public class SceneRouteGatewaySkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cg_scene_route"; }

    @Override
    public boolean isGateway() { return true; }

    @Override
    public String[] getBranchNames() { return new String[]{"SVGPaper", "DEEP_LAYOUT", "CHART_REPORT", "default"}; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ConfigGenerationStep step = getStep(ConfigGenerationStep.class);
        if (step == null) {
            return failure("ConfigGenerationStep not found");
        }
        String branch = step.resolveSceneRoute(ctx, res);
        return branch(branch);
    }
}
