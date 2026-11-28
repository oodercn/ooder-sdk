package net.ooder.sdk.nlp.context;

import net.ooder.sdk.nlp.context.skill.SkillContext;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;

/**
 * Pipeline强类型上下文容器
 * 替代原NlpPipelineContext中的Map<String,Object> config/metadata
 */
public class PipelineContext implements Serializable {
    private static final long serialVersionUID = 1L;

    private final EnvironmentContext environment;
    private final SceneConfig scene;
    private final SkillContext skill;
    private final ConversationContext conversation;

    /** 扩展字段：承载尚未归类的临时数据（如_agentRouteResult, _skillExecutionResults等） */
    private final Map<String, Object> extensions = new HashMap<>();

    public PipelineContext() {
        this.environment = new EnvironmentContext();
        this.scene = new SceneConfig();
        this.skill = new SkillContext();
        this.conversation = new ConversationContext();
    }

    // ===== 分层访问 =====
    public EnvironmentContext getEnvironment() { return environment; }
    public SceneConfig getScene() { return scene; }
    public SkillContext getSkill() { return skill; }
    public ConversationContext getConversation() { return conversation; }

    // ===== 便捷方法（委托到子Context） =====
    public String getQuery() { return conversation.getQuery(); }
    public void setQuery(String v) { conversation.setQuery(v); }
    public String getWorkMode() { return scene.getWorkMode(); }
    public void setWorkMode(String v) { scene.setWorkMode(v); }
    public String getBuildLevel() { return scene.getBuildLevel(); }
    public void setBuildLevel(String v) { scene.setBuildLevel(v); }
    public String getIntent() { return skill.getIntentResult().getIntent(); }
    public void setIntent(String v) { skill.getIntentResult().setIntent(v); }
    public String getComponentType() { return skill.getIntentResult().getComponentType(); }
    public void setComponentType(String v) { skill.getIntentResult().setComponentType(v); }
    public String getModuleName() { return skill.getEntityResult().getModuleName(); }
    public void setModuleName(String v) { skill.getEntityResult().setModuleName(v); }
    public String getProjectName() { return scene.getProjectName(); }
    public void setProjectName(String v) { scene.setProjectName(v); }
    public String getSceneGroupId() { return scene.getSceneGroupId(); }
    public void setSceneGroupId(String v) { scene.setSceneGroupId(v); }
    public String getDomainId() { return environment.getDomainId(); }
    public void setDomainId(String v) { environment.setDomainId(v); }
    public String getDomainType() { return environment.getDomainType(); }
    public void setDomainType(String v) { environment.setDomainType(v); }
    public boolean isForceLlmAnalysis() { return environment.isForceLlmAnalysis(); }
    public void setForceLlmAnalysis(boolean v) { environment.setForceLlmAnalysis(v); }
    public String getLlmIntensifyLevel() { return environment.getLlmIntensifyLevel(); }
    public void setLlmIntensifyLevel(String v) { environment.setLlmIntensifyLevel(v); }
    public String getUserId() { return environment.getUserId(); }
    public void setUserId(String v) { environment.setUserId(v); }
    public String getSceneId() { return environment.getSceneId(); }
    public void setSceneId(String v) { environment.setSceneId(v); }
    public boolean isDesignerOnly() { return scene.isDesignerOnly(); }
    public void setDesignerOnly(boolean v) { scene.setDesignerOnly(v); }
    public boolean isAutoSave() { return scene.isAutoSave(); }
    public void setAutoSave(boolean v) { scene.setAutoSave(v); }
    public String getLlmProvider() { return environment.getLlmProvider(); }
    public void setLlmProvider(String v) { environment.setLlmProvider(v); }
    public String getOriginalQuery() { return conversation.getOriginalQuery(); }
    public void setOriginalQuery(String v) { conversation.setOriginalQuery(v); }
    public java.util.List<Object> getConversationHistory() { return conversation.getConversationHistory(); }
    public void setConversationHistory(java.util.List<Object> v) { conversation.setConversationHistory(v); }
    public java.util.Map<String, Object> getPreviousResult() { return conversation.getPreviousResult(); }
    public void setPreviousResult(java.util.Map<String, Object> v) { conversation.setPreviousResult(v); }

    // ===== 扩展字段 =====
    public Map<String, Object> getExtensions() { return extensions; }
    public Object getExtension(String key) { return extensions.get(key); }
    public void putExtension(String key, Object value) { extensions.put(key, value); }

    @Override
    public String toString() {
        return "PipelineContext{env=" + environment + ", scene=" + scene + ", intent=" + getIntent() + "}";
    }
}
