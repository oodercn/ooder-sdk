package net.ooder.scene.skill.intent;

import net.ooder.scene.WorkMode;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.IntentClassificationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import org.springframework.stereotype.Component;

@Component
public class DetermineBuildLevelSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ic_determine_build_level"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        IntentClassificationStep step = getStep(IntentClassificationStep.class);
        if (step == null) {
            return failure("IntentClassificationStep not found");
        }
        String query = ctx.getQuery();
        String workMode = (String) ctx.getExtensions().get("_workMode");
        IntentResult intentResult = res.getIntentResult();
        EntityResult entityResult = res.getEntityResult();
        DesignResult designResult = res.getDesignResult();

        String buildLevel = step.determineBuildLevel(query);

        if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
            boolean inCurrentPage = step.detectCurrentPageIntent(query, ctx, res);
            if (inCurrentPage) {
                buildLevel = "SIMPLE";
                intentResult.setInCurrentPage(true);
                intentResult.setShouldDecompose(false);
                intentResult.setSkipModuleRouting(true);
                String injectedComponentType = step.inferComponentTypeForInjection(query);
                if (injectedComponentType != null) {
                    res.setComponentType(injectedComponentType);
                    intentResult.setInjectedComponentType(injectedComponentType);
                }
            }
        }

        if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
            boolean isBpmIntent = step.detectBpmIntent(query);
            if (isBpmIntent) {
                intentResult.setBpmIntent(true);
                intentResult.setTargetScene("bpm");
                intentResult.setSkipModuleRouting(true);
                intentResult.setShouldDecompose(false);
                buildLevel = "SIMPLE";
            }
        }

        buildLevel = step.capBuildLevelByViewType(buildLevel, entityResult.getEntities(), query);
        ctx.getExtensions().put("_buildLevel", buildLevel);

        if (!"FULL".equals(buildLevel) && !"DDD".equals(buildLevel)) {
            if (step.detectAmbiguousLevelSignal(query)) {
                intentResult.setNeedLlmCompensation(true);
                designResult.setCompensationReason("ambiguous_level_signal");
            }
        }

        return success();
    }
}
