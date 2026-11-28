package net.ooder.scene.skill.validation;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.ClsValidationStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class ResolveScenarioSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "cv_resolve_scenario"; }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        ClsValidationStep step = getStep(ClsValidationStep.class);
        if (step == null) {
            return failure("ClsValidationStep not found");
        }
        ctx.getExtensions().put("_query", ctx.getQuery());
        ctx.getExtensions().put("_genJson", res.getGenJson());
        ctx.getExtensions().put("_componentType", res.getComponentType());

        String componentType = (String) ctx.getExtensions().get("_componentType");
        String scenario = step.resolveScenario(componentType, res);
        ctx.getExtensions().put("_scenario", scenario);

        // ★ 设置 _scenarioChecklist 和 _fullChecklist（与原 ClsValidationStep T1 节点对齐）
        ClsValidationStep.ScenarioChecklist scenarioChecklist = step.getScenarioChecklistFromConfig(scenario);
        ctx.getExtensions().put("_scenarioChecklist", scenarioChecklist);

        List<String> fullChecklist = new ArrayList<>(step.getUniversalChecklistFromConfig());
        if (scenarioChecklist != null && scenarioChecklist.getItems() != null) {
            fullChecklist.addAll(scenarioChecklist.getItems());
        }
        ctx.getExtensions().put("_fullChecklist", fullChecklist);

        log.info("[ResolveScenarioSkill] scenario={}, fullChecklist.size={}", scenario, fullChecklist.size());
        return success();
    }
}
