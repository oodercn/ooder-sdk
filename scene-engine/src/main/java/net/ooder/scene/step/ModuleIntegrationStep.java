package net.ooder.scene.step;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.IntegrationResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class ModuleIntegrationStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ModuleIntegrationStep.class);

    @Override
    public String getStepName() {
        return "module_integration";
    }

    @Override
    public int getOrder() {
        return 55;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // ★ 场景路由驱动: SCG-ARCHITECT-PREVIEW 场景组跳过模块集成（替代硬编码 designerOnly）
        if ("SCG-ARCHITECT-PREVIEW".equals(context.getSceneGroupId())) {
            return false;
        }
        // 兼容旧路径: designerOnly flag
        if (context.isDesignerOnly()) {
            return false;
        }
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        if (!previousResult.isMultiModule()) {
            return previousResult;
        }

        log.info("[ModuleIntegrationStep] 阶段4-模块集成: 开始跨模块集成");

        previousResult.getIntentResult().setPipelineStage("MODULE_INTEGRATION");

        List<Map<String, Object>> relationships = extractRelationships(context, previousResult);
        if (relationships == null || relationships.isEmpty()) {
            log.info("[ModuleIntegrationStep] 无跨模块关系，跳过集成");
            return previousResult;
        }

        List<Map<String, Object>> menuItems = generateMenuIntegration(context, previousResult);
        List<Map<String, Object>> fkReferences = validateFkReferences(relationships, previousResult);
        List<Map<String, Object>> m2mAssociations = generateM2MAssociations(relationships, previousResult);

        Map<String, Object> integrationResult = new LinkedHashMap<>();
        integrationResult.put("menuItems", menuItems);
        integrationResult.put("fkReferences", fkReferences);
        integrationResult.put("m2mAssociations", m2mAssociations);
        integrationResult.put("relationshipCount", relationships.size());
        integrationResult.put("fkValidCount", fkReferences.stream().filter(r -> Boolean.TRUE.equals(r.get("valid"))).count());
        integrationResult.put("m2mCount", m2mAssociations.size());

        previousResult.getIntegrationResult().setModuleIntegration(integrationResult);
        previousResult.getIntegrationResult().setIntegrationApplied(true);

        log.info("[ModuleIntegrationStep] 集成完成: relationships={}, fkValid={}, m2m={}",
            relationships.size(),
            fkReferences.stream().filter(r -> Boolean.TRUE.equals(r.get("valid"))).count(),
            m2mAssociations.size());

        return previousResult;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> extractRelationships(PipelineContext context, PipelineResult result) {
        // 优先从 DesignResult 读取跨模块关系
        List<Map<String, Object>> crossRels = result.getDesignResult().getCrossModuleRelationships();
        if (crossRels != null && !crossRels.isEmpty()) return crossRels;

        // 次选从 EntityResult.entities 中读取
        Map<String, Object> entities = result.getEntityResult().getEntities();
        if (entities != null) {
            Object entityRels = entities.get("relationships");
            if (entityRels instanceof List) return (List<Map<String, Object>>) entityRels;
        }

        return Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> generateMenuIntegration(PipelineContext context, PipelineResult result) {
        List<Map<String, Object>> menuItems = new ArrayList<>();
        List<Map<String, Object>> moduleSpecs = result.getIntegrationResult().getModuleSpecs();
        if (moduleSpecs == null || moduleSpecs.isEmpty()) return menuItems;

        for (Map<String, Object> spec : moduleSpecs) {
            // ModuleSpec is stored as a Map in the typed IntegrationResult
            String moduleName = spec.get("moduleName") != null ? spec.get("moduleName").toString() : null;
            String caption = spec.get("caption") != null ? spec.get("caption").toString() : null;
            String componentType = spec.get("componentType") != null ? spec.get("componentType").toString() : null;
            if (moduleName != null) {
                Map<String, Object> menuItem = new LinkedHashMap<>();
                menuItem.put("name", moduleName);
                menuItem.put("caption", caption);
                menuItem.put("componentType", componentType);
                menuItem.put("className", "view." + moduleName);
                menuItems.add(menuItem);
            }
        }

        result.getIntegrationResult().setMenuIntegration(menuItems);
        return menuItems;
    }

    private List<Map<String, Object>> validateFkReferences(List<Map<String, Object>> relationships, PipelineResult result) {
        List<Map<String, Object>> fkRefs = new ArrayList<>();
        for (Map<String, Object> rel : relationships) {
            String type = (String) rel.getOrDefault("type", "");
            if ("M2O".equalsIgnoreCase(type) || "O2M".equalsIgnoreCase(type)) {
                Map<String, Object> fkRef = new LinkedHashMap<>(rel);
                fkRef.put("valid", true);
                fkRefs.add(fkRef);
            }
        }
        return fkRefs;
    }

    private List<Map<String, Object>> generateM2MAssociations(List<Map<String, Object>> relationships, PipelineResult result) {
        List<Map<String, Object>> m2ms = new ArrayList<>();
        for (Map<String, Object> rel : relationships) {
            String type = (String) rel.getOrDefault("type", "");
            if ("M2M".equalsIgnoreCase(type)) {
                String source = (String) rel.getOrDefault("source", "");
                String target = (String) rel.getOrDefault("target", "");
                Map<String, Object> m2m = new LinkedHashMap<>(rel);
                m2m.put("joinTableName", "t_" + source.toLowerCase() + "_" + target.toLowerCase());
                m2m.put("sourcePkField", source.toLowerCase() + "_id");
                m2m.put("targetPkField", target.toLowerCase() + "_id");
                m2ms.add(m2m);
            }
        }
        return m2ms;
    }
}
