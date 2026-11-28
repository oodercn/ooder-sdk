package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

public class IntegrationResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private boolean saved;
    private String className;
    private String modulePath;
    private Map<String, Object> buildData;
    private Object integrationResult;
    private boolean isMultiModule;
    private int moduleCount;
    private List<Map<String, Object>> moduleSpecs;
    private List<Map<String, Object>> subModules;
    private List<String> savedModules;
    private String openMode;
    private boolean designerAvailable;
    private boolean viewClassExists;
    private String refreshStrategy;
    private Object debugResult;
    private Object postProcessResult;
    private boolean integrationFailed;
    private String integrationError;
    private Map<String, Object> moduleIntegration;
    private boolean integrationApplied;
    private List<Map<String, Object>> menuIntegration;
    private List<Map<String, Object>> crossModuleRelationships;
    private Map<String, Object> applicationAggregation;
    private boolean applicationAggregationApplied;
    private String appId;
    private boolean intentIntegrationReady;
    private boolean applicationAggregationFailed;
    private String applicationAggregationError;
    private boolean buildVerified;
    private List<String> compileErrors;

    public IntegrationResult() {}

    public boolean isSaved() { return saved; }
    public void setSaved(boolean v) { this.saved = v; }
    public String getClassName() { return className; }
    public void setClassName(String v) { this.className = v; }
    public String getModulePath() { return modulePath; }
    public void setModulePath(String v) { this.modulePath = v; }
    public Map<String, Object> getBuildData() { return buildData; }
    public void setBuildData(Map<String, Object> v) { this.buildData = v; }
    public Object getIntegrationResult() { return integrationResult; }
    public void setIntegrationResult(Object v) { this.integrationResult = v; }
    public boolean isMultiModule() { return isMultiModule; }
    public void setMultiModule(boolean v) { this.isMultiModule = v; }
    public int getModuleCount() { return moduleCount; }
    public void setModuleCount(int v) { this.moduleCount = v; }
    public List<Map<String, Object>> getModuleSpecs() { return moduleSpecs; }
    public void setModuleSpecs(List<Map<String, Object>> v) { this.moduleSpecs = v; }
    public List<Map<String, Object>> getSubModules() { return subModules; }
    public void setSubModules(List<Map<String, Object>> v) { this.subModules = v; }
    public List<String> getSavedModules() { return savedModules; }
    public void setSavedModules(List<String> v) { this.savedModules = v; }
    public String getOpenMode() { return openMode; }
    public void setOpenMode(String v) { this.openMode = v; }
    public boolean isDesignerAvailable() { return designerAvailable; }
    public void setDesignerAvailable(boolean v) { this.designerAvailable = v; }
    public boolean isViewClassExists() { return viewClassExists; }
    public void setViewClassExists(boolean v) { this.viewClassExists = v; }
    public String getRefreshStrategy() { return refreshStrategy; }
    public void setRefreshStrategy(String v) { this.refreshStrategy = v; }
    public Object getDebugResult() { return debugResult; }
    public void setDebugResult(Object v) { this.debugResult = v; }
    public Object getPostProcessResult() { return postProcessResult; }
    public void setPostProcessResult(Object v) { this.postProcessResult = v; }
    public boolean isIntegrationFailed() { return integrationFailed; }
    public void setIntegrationFailed(boolean v) { this.integrationFailed = v; }
    public String getIntegrationError() { return integrationError; }
    public void setIntegrationError(String v) { this.integrationError = v; }
    public Map<String, Object> getModuleIntegration() { return moduleIntegration; }
    public void setModuleIntegration(Map<String, Object> v) { this.moduleIntegration = v; }
    public boolean isIntegrationApplied() { return integrationApplied; }
    public void setIntegrationApplied(boolean v) { this.integrationApplied = v; }
    public List<Map<String, Object>> getMenuIntegration() { return menuIntegration; }
    public void setMenuIntegration(List<Map<String, Object>> v) { this.menuIntegration = v; }
    public List<Map<String, Object>> getCrossModuleRelationships() { return crossModuleRelationships; }
    public void setCrossModuleRelationships(List<Map<String, Object>> v) { this.crossModuleRelationships = v; }
    public Map<String, Object> getApplicationAggregation() { return applicationAggregation; }
    public void setApplicationAggregation(Map<String, Object> v) { this.applicationAggregation = v; }
    public boolean isApplicationAggregationApplied() { return applicationAggregationApplied; }
    public void setApplicationAggregationApplied(boolean v) { this.applicationAggregationApplied = v; }
    public String getAppId() { return appId; }
    public void setAppId(String v) { this.appId = v; }
    public boolean isIntentIntegrationReady() { return intentIntegrationReady; }
    public void setIntentIntegrationReady(boolean v) { this.intentIntegrationReady = v; }
    public boolean isApplicationAggregationFailed() { return applicationAggregationFailed; }
    public void setApplicationAggregationFailed(boolean v) { this.applicationAggregationFailed = v; }
    public String getApplicationAggregationError() { return applicationAggregationError; }
    public void setApplicationAggregationError(String v) { this.applicationAggregationError = v; }
    public boolean isBuildVerified() { return buildVerified; }
    public void setBuildVerified(boolean v) { this.buildVerified = v; }
    public List<String> getCompileErrors() { return compileErrors; }
    public void setCompileErrors(List<String> v) { this.compileErrors = v; }

    @Override
    public String toString() {
        return "IntegrationResult{className=" + className + ", saved=" + saved
            + ", integrationApplied=" + integrationApplied
            + ", buildVerified=" + buildVerified
            + ", appId=" + appId + "}";
    }
}
