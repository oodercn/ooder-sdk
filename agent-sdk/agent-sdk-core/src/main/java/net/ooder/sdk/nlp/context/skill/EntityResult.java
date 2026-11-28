package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

public class EntityResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private Map<String, Object> entities;
    private List<Map<String, Object>> fields;
    private String moduleName;
    private String caption;
    private String systemName;
    private String chartEngineType;
    /** SVG 引擎类型: SVG/MERMAID/PLANTUML/JSON (对齐 chartEngineType) */
    private String svgEngineType;
    private String originalQuery;
    private String moduleEnglishName;
    private List<String> fieldEnglishNames;
    private Map<String, String> fieldTypes;
    private String apiBaseUrl;
    private List<Map<String, Object>> subModules;
    private List<Map<String, Object>> relationships;
    private boolean entityResolutionApplied;
    private List<Map<String, Object>> contentModules;
    private List<Map<String, Object>> navInteractions;
    private Map<String, Object> navContainer;
    private String moduleViewType;
    private String panelType;
    private String borderType;
    private String imageClass;
    private boolean dynLoad;
    private boolean cache;
    private Map<String, Object> viewConfig;
    private Map<String, Object> lifecycleHooks;
    private String currentModuleName;
    private List<String> fieldsAsString;

    public EntityResult() {}

    public Map<String, Object> getEntities() { return entities; }
    public void setEntities(Map<String, Object> v) { this.entities = v; }
    public List<Map<String, Object>> getFields() { return fields; }
    public void setFields(List<Map<String, Object>> v) { this.fields = v; }
    public String getModuleName() { return moduleName; }
    public void setModuleName(String v) { this.moduleName = v; }
    public String getCaption() { return caption; }
    public void setCaption(String v) { this.caption = v; }
    public String getSystemName() { return systemName; }
    public void setSystemName(String v) { this.systemName = v; }
    public String getChartEngineType() { return chartEngineType; }
    public void setChartEngineType(String v) { this.chartEngineType = v; }
    public String getSvgEngineType() { return svgEngineType; }
    public void setSvgEngineType(String v) { this.svgEngineType = v; }
    public String getOriginalQuery() { return originalQuery; }
    public void setOriginalQuery(String v) { this.originalQuery = v; }
    public String getModuleEnglishName() { return moduleEnglishName; }
    public void setModuleEnglishName(String v) { this.moduleEnglishName = v; }
    public List<String> getFieldEnglishNames() { return fieldEnglishNames; }
    public void setFieldEnglishNames(List<String> v) { this.fieldEnglishNames = v; }
    public Map<String, String> getFieldTypes() { return fieldTypes; }
    public void setFieldTypes(Map<String, String> v) { this.fieldTypes = v; }
    public String getApiBaseUrl() { return apiBaseUrl; }
    public void setApiBaseUrl(String v) { this.apiBaseUrl = v; }
    public List<Map<String, Object>> getSubModules() { return subModules; }
    public void setSubModules(List<Map<String, Object>> v) { this.subModules = v; }
    public List<Map<String, Object>> getRelationships() { return relationships; }
    public void setRelationships(List<Map<String, Object>> v) { this.relationships = v; }
    public boolean isEntityResolutionApplied() { return entityResolutionApplied; }
    public void setEntityResolutionApplied(boolean v) { this.entityResolutionApplied = v; }
    public List<Map<String, Object>> getContentModules() { return contentModules; }
    public void setContentModules(List<Map<String, Object>> v) { this.contentModules = v; }
    public List<Map<String, Object>> getNavInteractions() { return navInteractions; }
    public void setNavInteractions(List<Map<String, Object>> v) { this.navInteractions = v; }
    public Map<String, Object> getNavContainer() { return navContainer; }
    public void setNavContainer(Map<String, Object> v) { this.navContainer = v; }
    public String getModuleViewType() { return moduleViewType; }
    public void setModuleViewType(String v) { this.moduleViewType = v; }
    public String getPanelType() { return panelType; }
    public void setPanelType(String v) { this.panelType = v; }
    public String getBorderType() { return borderType; }
    public void setBorderType(String v) { this.borderType = v; }
    public String getImageClass() { return imageClass; }
    public void setImageClass(String v) { this.imageClass = v; }
    public boolean isDynLoad() { return dynLoad; }
    public void setDynLoad(boolean v) { this.dynLoad = v; }
    public boolean isCache() { return cache; }
    public void setCache(boolean v) { this.cache = v; }
    public Map<String, Object> getViewConfig() { return viewConfig; }
    public void setViewConfig(Map<String, Object> v) { this.viewConfig = v; }
    public Map<String, Object> getLifecycleHooks() { return lifecycleHooks; }
    public void setLifecycleHooks(Map<String, Object> v) { this.lifecycleHooks = v; }
    public String getCurrentModuleName() { return currentModuleName; }
    public void setCurrentModuleName(String v) { this.currentModuleName = v; }
    public List<String> getFieldsAsString() { return fieldsAsString; }
    public void setFieldsAsString(List<String> v) { this.fieldsAsString = v; }

    @Override
    public String toString() {
        return "EntityResult{moduleName=" + moduleName + ", fields=" + (fields != null ? fields.size() : 0)
            + ", moduleEnglishName=" + moduleEnglishName
            + ", entityResolutionApplied=" + entityResolutionApplied
            + ", moduleViewType=" + moduleViewType + "}";
    }
}
