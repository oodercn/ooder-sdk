package net.ooder.scene.step;

import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class ModuleDecompositionStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ModuleDecompositionStep.class);

    @Override
    public String getStepName() {
        return "module_decomposition";
    }

    @Override
    public int getOrder() {
        return 25;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        // ★ 将 sceneGroupId 注入 context，供分解后的子模块关联 SceneGroup
        String sceneGroupId = context.getSceneGroupId();
        // sceneGroupId 已在 context 中，无需额外注入

        Map<String, Object> systemDesignDoc = previousResult.getIntentResult().getSystemDesignDoc();
        if (systemDesignDoc != null && systemDesignDoc.containsKey("modules")) {
            return decomposeFromSystemDesign(context, previousResult, systemDesignDoc);
        }

        if (previousResult.getEntities() == null) {
            log.info("[ModuleDecompositionStep] 无实体信息，跳过");
            return previousResult;
        }

        Boolean shouldDecompose = null;
        if (previousResult.getIntentResult().isShouldDecompose()) {
            shouldDecompose = true;
        }

        if (shouldDecompose == null || !shouldDecompose) {
            log.info("[ModuleDecompositionStep] LLM判定为单模块，跳过分解 (shouldDecompose={})", shouldDecompose);
            return previousResult;
        }

        Object subModulesObj = previousResult.getEntityResult().getSubModules();
        if (!(subModulesObj instanceof List) || ((List<?>) subModulesObj).isEmpty()) {
            log.info("[ModuleDecompositionStep] shouldDecompose=true 但无subModules，跳过分解");
            return previousResult;
        }

        List<Map<String, Object>> subModules = (List<Map<String, Object>>) subModulesObj;
        List<ModuleSpec> modules = buildModuleSpecs(subModules);

        return applyDecomposition(previousResult, modules);
    }

    @SuppressWarnings("unchecked")
    private PipelineResult decomposeFromSystemDesign(PipelineContext context, PipelineResult previousResult, Map<String, Object> systemDesignDoc) {
        List<Map<String, Object>> moduleDefs = (List<Map<String, Object>>) systemDesignDoc.get("modules");
        List<Map<String, Object>> relationships = (List<Map<String, Object>>) systemDesignDoc.get("relationships");
        String buildLevel = (String) systemDesignDoc.getOrDefault("buildLevel", "DDD");

        log.info("[ModuleDecompositionStep] 从系统设计文档分解: modules={}, relationships={}, buildLevel={}",
            moduleDefs.size(), relationships != null ? relationships.size() : 0, buildLevel);

        List<ModuleSpec> modules = new ArrayList<>();
        for (Map<String, Object> modDef : moduleDefs) {
            String type = (String) modDef.getOrDefault("componentType", "FormLayout");
            String name = (String) modDef.getOrDefault("moduleName", modDef.getOrDefault("englishName", "Module"));
            String cap = (String) modDef.getOrDefault("caption", name);
            String desc = (String) modDef.getOrDefault("description", cap);

            ModuleSpec spec = new ModuleSpec(type, name, cap, desc);
            spec.setBuildLevel(buildLevel);

            if (relationships != null) {
                List<Map<String, Object>> moduleRels = new ArrayList<>();
                for (Map<String, Object> rel : relationships) {
                    String source = (String) rel.getOrDefault("source", "");
                    String target = (String) rel.getOrDefault("target", "");
                    if (source.equalsIgnoreCase(name) || target.equalsIgnoreCase(name)) {
                        moduleRels.add(rel);
                    }
                }
                if (!moduleRels.isEmpty()) {
                    spec.setRelationships(moduleRels);
                }
            }

            modules.add(spec);
        }

        previousResult.getIntegrationResult().setCrossModuleRelationships(relationships);
        return applyDecomposition(previousResult, modules);
    }

    private List<ModuleSpec> buildModuleSpecs(List<Map<String, Object>> subModules) {
        List<ModuleSpec> modules = new ArrayList<>();
        for (Map<String, Object> sm : subModules) {
            String type = sm.getOrDefault("componentType", "FormLayout").toString();
            String name = sm.getOrDefault("englishName", sm.getOrDefault("moduleName", sm.getOrDefault("name", "Module"))).toString();
            String cap = sm.getOrDefault("caption", name).toString();
            String desc = sm.getOrDefault("description", cap).toString();
            modules.add(new ModuleSpec(type, name, cap, desc));
        }
        return modules;
    }

    private PipelineResult applyDecomposition(PipelineResult previousResult, List<ModuleSpec> modules) {
        if (modules.isEmpty()) {
            log.info("[ModuleDecompositionStep] 子模块列表为空，跳过分解");
            return previousResult;
        }

        log.info("[ModuleDecompositionStep] 分解为 {} 个模块: {}",
            modules.size(),
            modules.stream().map(ModuleSpec::toString).reduce((a, b) -> a + ", " + b).orElse(""));

        previousResult.setMultiModule(true);
        previousResult.getIntegrationResult().setModuleCount(modules.size());
        previousResult.getIntegrationResult().setModuleSpecs(modules.stream().map(this::toMap).collect(java.util.stream.Collectors.toList()));
        previousResult.getIntentResult().setPipelineStage("MODULE_DECOMPOSITION");

        ModuleSpec primaryModule = modules.get(0);
        if (previousResult.getComponentType() == null) {
            previousResult.setComponentType(primaryModule.getComponentType());
        }
        if (previousResult.getCaption() == null) {
            previousResult.setCaption(primaryModule.getCaption());
        }
        if (previousResult.getModuleName() == null) {
            previousResult.setModuleName(primaryModule.getModuleName());
        }

        return previousResult;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> toMap(ModuleSpec spec) {
        Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("componentType", spec.getComponentType());
        map.put("moduleName", spec.getModuleName());
        map.put("caption", spec.getCaption());
        map.put("description", spec.getDescription());
        map.put("packageName", spec.getPackageName());
        map.put("buildLevel", spec.getBuildLevel());
        if (spec.getRelationships() != null) {
            map.put("relationships", spec.getRelationships());
        }
        return map;
    }

    public static class ModuleSpec {
        private String componentType;
        private String moduleName;
        private String caption;
        private String description;
        private String packageName;
        private String buildLevel;
        private List<Map<String, Object>> relationships;

        public ModuleSpec() {}

        public ModuleSpec(String componentType, String moduleName, String caption, String description) {
            this.componentType = componentType;
            this.moduleName = moduleName;
            this.caption = caption;
            this.description = description;
            this.packageName = moduleName != null ? moduleName.toLowerCase() : null;
        }

        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public String getModuleName() { return moduleName; }
        public void setModuleName(String moduleName) {
            this.moduleName = moduleName;
            if (this.packageName == null && moduleName != null) {
                this.packageName = moduleName.toLowerCase();
            }
        }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getPackageName() { return packageName; }
        public void setPackageName(String packageName) { this.packageName = packageName; }
        public String getBuildLevel() { return buildLevel; }
        public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; }
        public List<Map<String, Object>> getRelationships() { return relationships; }
        public void setRelationships(List<Map<String, Object>> relationships) { this.relationships = relationships; }

        @Override
        public String toString() {
            return caption + "(" + componentType + ",pkg=" + packageName + ")";
        }
    }
}
