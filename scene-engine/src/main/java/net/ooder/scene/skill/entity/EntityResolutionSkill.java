package net.ooder.scene.skill.entity;

import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.step.EntityResolutionStep;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * 实体消解Skill — 将EntityResolutionStep桥接到SkillFlow管线。
 *
 * <p>★★★ Loop修复#14 (2026-07-28): 新建</p>
 * <p>根因: understand-subflow缺少entity_resolution活动，导致fieldEnglishNames/moduleEnglishName
 * 永远不被设置(ConfigGenerationStep收到EntityResult.fieldEnglishNames=null)，
 * NlpMetaBuilder只能用field1/field2等自动生成标识符，最终TreeGrid header为空数组[]</p>
 *
 * <p>在SkillFlow管线中的位置: understand-subflow的ee_field_inference(204)之后、
 * ee_chart_engine_route(205→207)之前，order=206</p>
 *
 * <p>产出: moduleEnglishName, fieldEnglishNames, fieldTypes, apiBaseUrl,
 * entityResolutionApplied, shouldDecompose, subModules, relationships</p>
 */
@Component
public class EntityResolutionSkill extends NlpSkillAdapter {

    private static final Logger log = LoggerFactory.getLogger(EntityResolutionSkill.class);

    @Override
    public String getSkillId() {
        return "ee_entity_resolution";
    }

    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        EntityResolutionStep step = getStep(EntityResolutionStep.class);
        if (step == null) {
            log.warn("[EntityResolutionSkill] EntityResolutionStep not found in ExtensionPointRegistry — SKIP");
            return failure("EntityResolutionStep not found");
        }

        try {
            // 调用EntityResolutionStep.execute() — 内部调用LLM进行实体消解
            // 设置: entityResult.fieldEnglishNames, moduleEnglishName, fieldTypes, apiBaseUrl 等
            step.execute(ctx, res);
            log.info("[EntityResolutionSkill] EntityResolutionStep executed: " +
                     "fieldEnglishNames={}, moduleEnglishName={}",
                     res.getEntityResult().getFieldEnglishNames(),
                     res.getEntityResult().getModuleEnglishName());
            return success();
        } catch (Exception e) {
            // EntityResolutionStep依赖LLM调用，可能失败 — 降级跳过而非阻塞流程
            log.warn("[EntityResolutionSkill] EntityResolutionStep failed (will degrade to auto-generated names): {}",
                     e.getMessage());
            return failure("entity_resolution_failed: " + e.getMessage());
        }
    }
}
