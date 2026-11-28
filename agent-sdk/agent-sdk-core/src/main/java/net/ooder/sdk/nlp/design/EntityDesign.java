package net.ooder.sdk.nlp.design;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Stage2: 实体建模与字段设计结果
 */
public class EntityDesign {
    private List<EntityDefinition> entities = new ArrayList<>();
    private boolean shouldDecompose;
    private String buildLevel;       // DDD/FULL/STANDARD/SIMPLE

    public static class EntityDefinition {
        private String moduleName;           // PascalCase
        private String moduleEnglishName;    // 与moduleName一致
        private String caption;              // 中文标题
        private String componentType;        // Form/Grid/NavTree/...
        private List<FieldDescriptor> fields = new ArrayList<>();
        private String apiBaseUrl;           // /api/{domain}/{entity}
        private List<EntityRelationship> relationships = new ArrayList<>();
        // ★ NavContainer 1:N 关系：右侧内容区子模块定义
        private List<Map<String, Object>> contentModules;
        // ★ 导航与内容区的数据流定义
        private List<Map<String, Object>> navInteractions;

        public EntityDefinition() {}

        public String getModuleName() { return moduleName; }
        public void setModuleName(String moduleName) { this.moduleName = moduleName; }
        public String getModuleEnglishName() { return moduleEnglishName; }
        public void setModuleEnglishName(String moduleEnglishName) { this.moduleEnglishName = moduleEnglishName; }
        public String getCaption() { return caption; }
        public void setCaption(String caption) { this.caption = caption; }
        public String getComponentType() { return componentType; }
        public void setComponentType(String componentType) { this.componentType = componentType; }
        public List<FieldDescriptor> getFields() { return fields; }
        public void setFields(List<FieldDescriptor> fields) { this.fields = fields; }
        public String getApiBaseUrl() { return apiBaseUrl; }
        public void setApiBaseUrl(String apiBaseUrl) { this.apiBaseUrl = apiBaseUrl; }
        public List<EntityRelationship> getRelationships() { return relationships; }
        public void setRelationships(List<EntityRelationship> relationships) { this.relationships = relationships; }
        public List<Map<String, Object>> getContentModules() { return contentModules; }
        public void setContentModules(List<Map<String, Object>> contentModules) { this.contentModules = contentModules; }
        public List<Map<String, Object>> getNavInteractions() { return navInteractions; }
        public void setNavInteractions(List<Map<String, Object>> navInteractions) { this.navInteractions = navInteractions; }

        /**
         * 便捷方法: 提取字段名列表
         */
        public List<String> extractFieldNames() {
            List<String> names = new ArrayList<>();
            for (FieldDescriptor fd : fields) {
                names.add(fd.getCaption());  // 中文显示名
            }
            return names;
        }

        /**
         * 便捷方法: 提取英文字段名列表
         */
        public List<String> extractEnglishFieldNames() {
            List<String> names = new ArrayList<>();
            for (FieldDescriptor fd : fields) {
                names.add(fd.getFieldName());
            }
            return names;
        }
    }

    public static class EntityRelationship {
        private String source;
        private String target;
        private String type;  // ONE_TO_MANY/MANY_TO_ONE/MANY_TO_MANY

        public EntityRelationship() {}
        public EntityRelationship(String source, String target, String type) {
            this.source = source; this.target = target; this.type = type;
        }

        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getTarget() { return target; }
        public void setTarget(String target) { this.target = target; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
    }

    public EntityDesign() {}

    public List<EntityDefinition> getEntities() { return entities; }
    public void setEntities(List<EntityDefinition> entities) { this.entities = entities; }
    public boolean isShouldDecompose() { return shouldDecompose; }
    public void setShouldDecompose(boolean shouldDecompose) { this.shouldDecompose = shouldDecompose; }
    public String getBuildLevel() { return buildLevel; }
    public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; }

    /**
     * 便捷方法: 获取第一个实体(单模块场景)
     */
    public EntityDefinition getPrimaryEntity() {
        return entities.isEmpty() ? null : entities.get(0);
    }
}
