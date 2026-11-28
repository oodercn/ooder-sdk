package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

public class DesignResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private String genJson;
    private String styleJson;
    private String designerJson;
    private Object designerResult;
    private String layoutSceneId;
    private String layoutTemplateId;
    private double layoutConfidence;
    private String componentKnowledgeDoc;
    private Map<String, Object> callbackMapping;
    private Map<String, Object> actionMapping;
    private String svgDiagramType;
    private String svgStyleIntent;
    private String svgEventIntent;
    private String svgBehaviorIntent;
    private double svgConfidence;
    private boolean svgValidationValid;
    private List<String> svgValidationErrors;
    private List<String> svgValidationWarnings;
    private boolean chartReportScene;
    private String chartCategory;
    private String chartEngineType;
    private boolean needsDataBinding;
    private boolean needsGrid;
    private boolean deepDesignMode;
    private boolean needsFourSeparationAudit;
    private boolean clsAuditEnabled;
    private String configGenSkipReason;
    private String configGenFallbackReason;
    private boolean forceLlmAnalysis;
    private boolean usedDefaultFields;
    private List<Map<String, Object>> events;
    private List<Map<String, Object>> actions;
    private Object component;
    private Map<String, Object> systemDesignDoc;
    private boolean needsLayout;
    private String navVariant;
    private String suggestedComponentType;
    private boolean systemTypeDowngradedByWorkMode;
    private String originalSystemType;
    private List<Map<String, Object>> crossModuleRelationships;
    private String compensationReason;
    private boolean llmIntentIntegrationApplied;
    private Map<String, Object> llmIntentIntegration;

    public DesignResult() {}

    public String getGenJson() { return genJson; }
    public void setGenJson(String v) { this.genJson = v; }
    public String getStyleJson() { return styleJson; }
    public void setStyleJson(String v) { this.styleJson = v; }
    public String getDesignerJson() { return designerJson; }
    public void setDesignerJson(String v) { this.designerJson = v; }
    public Object getDesignerResult() { return designerResult; }
    public void setDesignerResult(Object v) { this.designerResult = v; }
    public String getLayoutSceneId() { return layoutSceneId; }
    public void setLayoutSceneId(String v) { this.layoutSceneId = v; }
    public String getLayoutTemplateId() { return layoutTemplateId; }
    public void setLayoutTemplateId(String v) { this.layoutTemplateId = v; }
    public double getLayoutConfidence() { return layoutConfidence; }
    public void setLayoutConfidence(double v) { this.layoutConfidence = v; }
    public String getComponentKnowledgeDoc() { return componentKnowledgeDoc; }
    public void setComponentKnowledgeDoc(String v) { this.componentKnowledgeDoc = v; }
    public Map<String, Object> getCallbackMapping() { return callbackMapping; }
    public void setCallbackMapping(Map<String, Object> v) { this.callbackMapping = v; }
    public Map<String, Object> getActionMapping() { return actionMapping; }
    public void setActionMapping(Map<String, Object> v) { this.actionMapping = v; }
    public String getSvgDiagramType() { return svgDiagramType; }
    public void setSvgDiagramType(String v) { this.svgDiagramType = v; }
    public String getSvgStyleIntent() { return svgStyleIntent; }
    public void setSvgStyleIntent(String v) { this.svgStyleIntent = v; }
    public String getSvgEventIntent() { return svgEventIntent; }
    public void setSvgEventIntent(String v) { this.svgEventIntent = v; }
    public String getSvgBehaviorIntent() { return svgBehaviorIntent; }
    public void setSvgBehaviorIntent(String v) { this.svgBehaviorIntent = v; }
    public double getSvgConfidence() { return svgConfidence; }
    public void setSvgConfidence(double v) { this.svgConfidence = v; }
    public boolean isSvgValidationValid() { return svgValidationValid; }
    public void setSvgValidationValid(boolean v) { this.svgValidationValid = v; }
    public List<String> getSvgValidationErrors() { return svgValidationErrors; }
    public void setSvgValidationErrors(List<String> v) { this.svgValidationErrors = v; }
    public List<String> getSvgValidationWarnings() { return svgValidationWarnings; }
    public void setSvgValidationWarnings(List<String> v) { this.svgValidationWarnings = v; }
    public boolean isChartReportScene() { return chartReportScene; }
    public void setChartReportScene(boolean v) { this.chartReportScene = v; }
    public String getChartCategory() { return chartCategory; }
    public void setChartCategory(String v) { this.chartCategory = v; }
    public String getChartEngineType() { return chartEngineType; }
    public void setChartEngineType(String v) { this.chartEngineType = v; }
    public boolean isNeedsDataBinding() { return needsDataBinding; }
    public void setNeedsDataBinding(boolean v) { this.needsDataBinding = v; }
    public boolean isNeedsGrid() { return needsGrid; }
    public void setNeedsGrid(boolean v) { this.needsGrid = v; }
    public boolean isDeepDesignMode() { return deepDesignMode; }
    public void setDeepDesignMode(boolean v) { this.deepDesignMode = v; }
    public boolean isNeedsFourSeparationAudit() { return needsFourSeparationAudit; }
    public void setNeedsFourSeparationAudit(boolean v) { this.needsFourSeparationAudit = v; }
    public boolean isClsAuditEnabled() { return clsAuditEnabled; }
    public void setClsAuditEnabled(boolean v) { this.clsAuditEnabled = v; }
    public String getConfigGenSkipReason() { return configGenSkipReason; }
    public void setConfigGenSkipReason(String v) { this.configGenSkipReason = v; }
    public String getConfigGenFallbackReason() { return configGenFallbackReason; }
    public void setConfigGenFallbackReason(String v) { this.configGenFallbackReason = v; }
    public boolean isForceLlmAnalysis() { return forceLlmAnalysis; }
    public void setForceLlmAnalysis(boolean v) { this.forceLlmAnalysis = v; }
    public boolean isUsedDefaultFields() { return usedDefaultFields; }
    public void setUsedDefaultFields(boolean v) { this.usedDefaultFields = v; }
    public List<Map<String, Object>> getEvents() { return events; }
    public void setEvents(List<Map<String, Object>> v) { this.events = v; }
    public List<Map<String, Object>> getActions() { return actions; }
    public void setActions(List<Map<String, Object>> v) { this.actions = v; }
    public Object getComponent() { return component; }
    public void setComponent(Object v) { this.component = v; }
    public Map<String, Object> getSystemDesignDoc() { return systemDesignDoc; }
    public void setSystemDesignDoc(Map<String, Object> v) { this.systemDesignDoc = v; }
    public boolean isNeedsLayout() { return needsLayout; }
    public void setNeedsLayout(boolean v) { this.needsLayout = v; }
    public String getNavVariant() { return navVariant; }
    public void setNavVariant(String v) { this.navVariant = v; }
    public String getSuggestedComponentType() { return suggestedComponentType; }
    public void setSuggestedComponentType(String v) { this.suggestedComponentType = v; }
    public boolean isSystemTypeDowngradedByWorkMode() { return systemTypeDowngradedByWorkMode; }
    public void setSystemTypeDowngradedByWorkMode(boolean v) { this.systemTypeDowngradedByWorkMode = v; }
    public String getOriginalSystemType() { return originalSystemType; }
    public void setOriginalSystemType(String v) { this.originalSystemType = v; }
    public List<Map<String, Object>> getCrossModuleRelationships() { return crossModuleRelationships; }
    public void setCrossModuleRelationships(List<Map<String, Object>> v) { this.crossModuleRelationships = v; }
    public String getCompensationReason() { return compensationReason; }
    public void setCompensationReason(String v) { this.compensationReason = v; }
    public boolean isLlmIntentIntegrationApplied() { return llmIntentIntegrationApplied; }
    public void setLlmIntentIntegrationApplied(boolean v) { this.llmIntentIntegrationApplied = v; }
    public Map<String, Object> getLlmIntentIntegration() { return llmIntentIntegration; }
    public void setLlmIntentIntegration(Map<String, Object> v) { this.llmIntentIntegration = v; }

    @Override
    public String toString() {
        return "DesignResult{genJson=" + (genJson != null) + ", designerJson=" + (designerJson != null)
            + ", svgDiagramType=" + svgDiagramType + ", chartEngineType=" + chartEngineType
            + ", deepDesignMode=" + deepDesignMode + ", needsFourSeparationAudit=" + needsFourSeparationAudit
            + "}";
    }
}
