package net.ooder.sdk.nlp.context;

import java.io.Serializable;

public class SceneConfig implements Serializable {
    private static final long serialVersionUID = 1L;
    private String sceneGroupId;
    private String orchestrationPattern;
    private String workMode;
    private String buildLevel;
    private String buildTier;
    private boolean designerOnly;
    private boolean designerAvailable;
    private boolean viewClassExists;
    private boolean hasCompile;
    private String projectName;
    private boolean autoSave;
    private String openMode;
    private String refreshStrategy;
    private String sceneGroup;

    public SceneConfig() {}

    // 标准getter/setter
    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String v) { this.sceneGroupId = v; }
    public String getOrchestrationPattern() { return orchestrationPattern; }
    public void setOrchestrationPattern(String v) { this.orchestrationPattern = v; }
    public String getWorkMode() { return workMode; }
    public void setWorkMode(String v) { this.workMode = v; }
    public String getBuildLevel() { return buildLevel; }
    public void setBuildLevel(String v) { this.buildLevel = v; }
    public String getBuildTier() { return buildTier; }
    public void setBuildTier(String v) { this.buildTier = v; }
    public boolean isDesignerOnly() { return designerOnly; }
    public void setDesignerOnly(boolean v) { this.designerOnly = v; }
    public boolean isDesignerAvailable() { return designerAvailable; }
    public void setDesignerAvailable(boolean v) { this.designerAvailable = v; }
    public boolean isViewClassExists() { return viewClassExists; }
    public void setViewClassExists(boolean v) { this.viewClassExists = v; }
    public boolean isHasCompile() { return hasCompile; }
    public void setHasCompile(boolean v) { this.hasCompile = v; }
    public String getProjectName() { return projectName; }
    public void setProjectName(String v) { this.projectName = v; }
    public boolean isAutoSave() { return autoSave; }
    public void setAutoSave(boolean v) { this.autoSave = v; }
    public String getOpenMode() { return openMode; }
    public void setOpenMode(String v) { this.openMode = v; }
    public String getRefreshStrategy() { return refreshStrategy; }
    public void setRefreshStrategy(String v) { this.refreshStrategy = v; }

    @Override
    public String toString() {
        return "SceneConfig{sceneGroupId=" + sceneGroupId + ", workMode=" + workMode + ", buildLevel=" + buildLevel + ", projectName=" + projectName + "}";
    }
}
