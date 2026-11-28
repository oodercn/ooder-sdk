package net.ooder.scene.step;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.IntegrationResult;
import net.ooder.sdk.nlp.context.skill.QualityResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.pipeline.NlpProjectIntegrator;
import net.ooder.scene.SceneServiceLocator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

public class ProjectIntegrationStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ProjectIntegrationStep.class);

    @Override
    public String getStepName() {
        return "project_integration";
    }

    @Override
    public int getOrder() {
        return 50;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // ★ 场景路由驱动: SCG-ARCHITECT-PREVIEW 场景组跳过项目集成（替代硬编码 designerOnly）
        if ("SCG-ARCHITECT-PREVIEW".equals(context.getSceneGroupId())) {
            return false;
        }
        // 兼容旧路径: designerOnly flag
        if (context.isDesignerOnly()) {
            return false;
        }
        String projectName = context.getProjectName();
        return projectName != null && !projectName.isEmpty();
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String projectName = context.getProjectName();
        boolean autoSave = context.isAutoSave();

        // ★ 防御性修复：跨组传递时 previousResult.moduleName 可能为 null
        // 从 context 中回填（PipelineStepAdapter.fillConfigFromAccumulatedData 已将 accumulatedData 写入 context）
        if (previousResult.getModuleName() == null || previousResult.getModuleName().isEmpty()) {
            String configModuleName = context.getModuleName();
            if (configModuleName != null && !configModuleName.isEmpty()) {
                previousResult.setModuleName(configModuleName);
                log.info("[ProjectIntegrationStep] 从context回填moduleName: {}", configModuleName);
            }
        }
        // ★ 防御性修复：回填 componentType
        if (previousResult.getComponentType() == null || previousResult.getComponentType().isEmpty()) {
            String configComponentType = context.getComponentType();
            if (configComponentType != null && !configComponentType.isEmpty()) {
                previousResult.setComponentType(configComponentType);
                log.info("[ProjectIntegrationStep] 从context回填componentType: {}", configComponentType);
            }
        }
        // ★ 防御性修复：回填 caption
        if (previousResult.getCaption() == null || previousResult.getCaption().isEmpty()) {
            String configCaption = context.getSkill().getEntityResult().getCaption();
            if (configCaption != null && !configCaption.isEmpty()) {
                previousResult.setCaption(configCaption);
                log.info("[ProjectIntegrationStep] 从context回填caption: {}", configCaption);
            }
        }
        // ★ 防御性修复：回填 fields
        if (previousResult.getFields() == null || previousResult.getFields().isEmpty()) {
            List<String> configFields = context.getSkill().getEntityResult().getFieldEnglishNames();
            if (configFields != null && !configFields.isEmpty()) {
                previousResult.setFields(configFields);
                log.info("[ProjectIntegrationStep] 从context回填fields: {}个字段", configFields.size());
            }
        }
        // ★ 防御性修复：回填 entities
        if (previousResult.getEntities() == null || previousResult.getEntities().isEmpty()) {
            Map<String, Object> configEntities = context.getSkill().getEntityResult().getEntities();
            if (configEntities != null && !configEntities.isEmpty()) {
                previousResult.setEntities(configEntities);
                log.info("[ProjectIntegrationStep] 从context回填entities: {}个实体", configEntities.size());
            }
        }
        // ★ 防御性修复：回填 genJson
        if (previousResult.getGenJson() == null || previousResult.getGenJson().isEmpty()) {
            String configGenJson = context.getSkill().getDesignResult().getGenJson();
            if (configGenJson != null && !configGenJson.isEmpty()) {
                previousResult.setGenJson(configGenJson);
                log.info("[ProjectIntegrationStep] 从context回填genJson: length={}", configGenJson.length());
            }
        }

        log.info("[ProjectIntegrationStep] 集成到项目: projectName={}, autoSave={}, moduleName={}, componentType={}",
            projectName, autoSave, previousResult.getModuleName(), previousResult.getComponentType());

        SceneServiceLocator pipeline = new SceneServiceLocator();
        NlpProjectIntegrator integrator = pipeline.getProjectIntegrator();

        if (integrator == null) {
            log.warn("[ProjectIntegrationStep] 无可用项目集成器");
            return previousResult;
        }

        NlpProjectIntegrator.NlpIntegrationResult integrationResult = integrator.integrate(previousResult, projectName, autoSave);
        previousResult.setIntegrationResultData(integrationResult);

        IntegrationResult ir = previousResult.getIntegrationResult();
        if (integrationResult != null && integrationResult.isSuccess()) {
            ir.setSaved(integrationResult.isSaved());
            ir.setSavedModules(integrationResult.getSavedModules());
            if (integrationResult.getModulePath() != null) {
                ir.setModulePath(integrationResult.getModulePath());
            }
            if (integrationResult.getClassName() != null) {
                ir.setClassName(integrationResult.getClassName());
            }
            if (integrationResult.getOpenMode() != null) {
                ir.setOpenMode(integrationResult.getOpenMode());
            }
            ir.setDesignerAvailable(integrationResult.isDesignerAvailable());
            ir.setViewClassExists(integrationResult.isViewClassExists());
            if (integrationResult.getRefreshStrategy() != null) {
                ir.setRefreshStrategy(integrationResult.getRefreshStrategy());
            }
            if (integrationResult.getDebugResult() != null) {
                ir.setDebugResult(integrationResult.getDebugResult());
            }
            if (integrationResult.getPostProcessResult() != null) {
                ir.setPostProcessResult(integrationResult.getPostProcessResult());
            }
        } else if (integrationResult != null && !integrationResult.isSuccess()) {
            previousResult.getQualityResult().setValidationFailed(true);
            ir.setIntegrationFailed(true);
            ir.setIntegrationError(integrationResult.getError());
            log.warn("[ProjectIntegrationStep] 集成失败，标记validationFailed=true: {}", integrationResult.getError());
        }

        return previousResult;
    }
}
