package net.ooder.sdk.nlp.context;

import net.ooder.sdk.nlp.context.skill.*;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * Pipeline强类型结果容器
 * 替代原NlpPipelineResult中的Map<String,Object> metadata/entities
 */
public class PipelineResult implements Serializable {
    private static final long serialVersionUID = 1L;

    private boolean success;
    private String error;

    private final IntentResult intentResult;
    private final EntityResult entityResult;
    private final DesignResult designResult;
    private final QualityResult qualityResult;
    private final IntegrationResult integrationResult;

    /** 扩展字段：承载尚未归类的临时数据（如_agentRouteResult, _skillExecutionResults等） */
    private final Map<String, Object> extensions = new HashMap<>();

    public PipelineResult() {
        this.intentResult = new IntentResult();
        this.entityResult = new EntityResult();
        this.designResult = new DesignResult();
        this.qualityResult = new QualityResult();
        this.integrationResult = new IntegrationResult();
    }

    // ===== 静态工厂 =====
    public static PipelineResult success() {
        PipelineResult r = new PipelineResult();
        r.success = true;
        return r;
    }

    public static PipelineResult failure(String error) {
        PipelineResult r = new PipelineResult();
        r.success = false;
        r.error = error;
        return r;
    }

    // ===== 分层结果访问 =====
    public IntentResult getIntentResult() { return intentResult; }
    public EntityResult getEntityResult() { return entityResult; }
    public DesignResult getDesignResult() { return designResult; }
    public QualityResult getQualityResult() { return qualityResult; }
    public IntegrationResult getIntegrationResult() { return integrationResult; }

    // ===== 状态 =====
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean v) { this.success = v; }
    public String getError() { return error; }
    public void setError(String v) { this.error = v; }

    // ===== 便捷委托方法（非兼容，而是常用快捷方式） =====
    public String getIntent() { return intentResult.getIntent(); }
    public void setIntent(String v) { intentResult.setIntent(v); }
    public String getComponentType() { return intentResult.getComponentType(); }
    public void setComponentType(String v) { intentResult.setComponentType(v); }
    public String getModuleName() { return entityResult.getModuleName(); }
    public void setModuleName(String v) { entityResult.setModuleName(v); }
    public String getCaption() { return entityResult.getCaption(); }
    public void setCaption(String v) { entityResult.setCaption(v); }
    public double getConfidence() { return intentResult.getConfidence(); }
    public void setConfidence(double v) { intentResult.setConfidence(v); }
    public String getGenJson() { return designResult.getGenJson(); }
    public void setGenJson(String v) { designResult.setGenJson(v); }
    public String getStyleJson() { return designResult.getStyleJson(); }
    public void setStyleJson(String v) { designResult.setStyleJson(v); }
    public Object getDesignerResult() { return designResult.getDesignerResult(); }
    public void setDesignerResult(Object v) { designResult.setDesignerResult(v); }
    public Object getIntegrationResultData() { return integrationResult.getIntegrationResult(); }
    public void setIntegrationResultData(Object v) { integrationResult.setIntegrationResult(v); }
    public boolean isSaved() { return integrationResult.isSaved(); }
    public void setSaved(boolean v) { integrationResult.setSaved(v); }
    public String getClassName() { return integrationResult.getClassName(); }
    public void setClassName(String v) { integrationResult.setClassName(v); }
    public String getSystemName() { return entityResult.getSystemName(); }
    public void setSystemName(String v) { entityResult.setSystemName(v); }
    public boolean isMultiModule() { return integrationResult.isMultiModule(); }
    public void setMultiModule(boolean v) { integrationResult.setMultiModule(v); }
    public java.util.List<String> getFields() { return entityResult.getFieldsAsString(); }
    public void setFields(java.util.List<String> v) { entityResult.setFieldsAsString(v); }
    public java.util.Map<String, Object> getEntities() { return entityResult.getEntities(); }
    public void setEntities(java.util.Map<String, Object> v) { entityResult.setEntities(v); }
    public String getModulePath() { return integrationResult.getModulePath(); }
    public void setModulePath(String v) { integrationResult.setModulePath(v); }
    public java.util.List<String> getSavedModules() { return integrationResult.getSavedModules(); }
    public void setSavedModules(java.util.List<String> v) { integrationResult.setSavedModules(v); }
    public String getOpenMode() { return integrationResult.getOpenMode(); }
    public void setOpenMode(String v) { integrationResult.setOpenMode(v); }
    public boolean isDesignerAvailable() { return integrationResult.isDesignerAvailable(); }
    public void setDesignerAvailable(boolean v) { integrationResult.setDesignerAvailable(v); }
    public boolean isViewClassExists() { return integrationResult.isViewClassExists(); }
    public void setViewClassExists(boolean v) { integrationResult.setViewClassExists(v); }
    public String getRefreshStrategy() { return integrationResult.getRefreshStrategy(); }
    public void setRefreshStrategy(String v) { integrationResult.setRefreshStrategy(v); }
    public Object getDebugResult() { return integrationResult.getDebugResult(); }
    public void setDebugResult(Object v) { integrationResult.setDebugResult(v); }
    public Object getPostProcessResult() { return integrationResult.getPostProcessResult(); }
    public void setPostProcessResult(Object v) { integrationResult.setPostProcessResult(v); }
    public String getDesignerJson() { return designResult.getDesignerJson(); }
    public void setDesignerJson(String v) { designResult.setDesignerJson(v); }
    public String getLayoutSceneId() { return designResult.getLayoutSceneId(); }
    public void setLayoutSceneId(String v) { designResult.setLayoutSceneId(v); }
    public java.util.List<java.util.Map<String, Object>> getEvents() { return designResult.getEvents(); }
    public void setEvents(java.util.List<java.util.Map<String, Object>> v) { designResult.setEvents(v); }
    public java.util.List<java.util.Map<String, Object>> getActions() { return designResult.getActions(); }
    public void setActions(java.util.List<java.util.Map<String, Object>> v) { designResult.setActions(v); }
    public Object getComponent() { return designResult.getComponent(); }
    public void setComponent(Object v) { designResult.setComponent(v); }

    // ===== 扩展字段 =====
    public Map<String, Object> getExtensions() { return extensions; }
    public Object getExtension(String key) { return extensions.get(key); }
    public void putExtension(String key, Object value) { extensions.put(key, value); }

    @Override
    public String toString() {
        return "PipelineResult{success=" + success + ", intent=" + intentResult + ", className=" + integrationResult.getClassName() + "}";
    }
}
