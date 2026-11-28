package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;
import java.util.Map;

public class IntentResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private String intent;
    private double confidence;
    private String originalIntent;
    private String componentType;
    private String injectedComponentType;
    private boolean inCurrentPage;
    private boolean isBpmIntent;
    private String targetScene;
    private String sceneType;
    private boolean skipModuleRouting;
    private boolean shouldDecompose;
    private AgentSuggested agentSuggested;
    private String pipelineStage;
    private boolean systemDesignApplied;
    private boolean llmTriggerDetected;
    private boolean ragHit;
    private double ragScore;
    private String ragSourceDocId;
    private boolean downgradedByWorkMode;
    private boolean needLlmCompensation;
    private String originalComponentType;
    private String systemType;
    private Map<String, Object> systemDesignDoc;
    private Map<String, Object> sceneDispatch;
    private String conversationTitle;

    public IntentResult() {}

    public static class AgentSuggested implements Serializable {
        private static final long serialVersionUID = 1L;
        private String intent;
        private String componentType;
        private double confidence;

        public AgentSuggested() {}
        public String getIntent() { return intent; }
        public void setIntent(String v) { this.intent = v; }
        public String getComponentType() { return componentType; }
        public void setComponentType(String v) { this.componentType = v; }
        public double getConfidence() { return confidence; }
        public void setConfidence(double v) { this.confidence = v; }
    }

    public String getIntent() { return intent; }
    public void setIntent(String v) { this.intent = v; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double v) { this.confidence = v; }
    public String getOriginalIntent() { return originalIntent; }
    public void setOriginalIntent(String v) { this.originalIntent = v; }
    public String getComponentType() { return componentType; }
    public void setComponentType(String v) { this.componentType = v; }
    public String getInjectedComponentType() { return injectedComponentType; }
    public void setInjectedComponentType(String v) { this.injectedComponentType = v; }
    public boolean isInCurrentPage() { return inCurrentPage; }
    public void setInCurrentPage(boolean v) { this.inCurrentPage = v; }
    public boolean isBpmIntent() { return isBpmIntent; }
    public void setBpmIntent(boolean v) { this.isBpmIntent = v; }
    public String getTargetScene() { return targetScene; }
    public void setTargetScene(String v) { this.targetScene = v; }
    public String getSceneType() { return sceneType; }
    public void setSceneType(String v) { this.sceneType = v; }
    public boolean isSkipModuleRouting() { return skipModuleRouting; }
    public void setSkipModuleRouting(boolean v) { this.skipModuleRouting = v; }
    public boolean isShouldDecompose() { return shouldDecompose; }
    public void setShouldDecompose(boolean v) { this.shouldDecompose = v; }
    public AgentSuggested getAgentSuggested() { return agentSuggested; }
    public void setAgentSuggested(AgentSuggested v) { this.agentSuggested = v; }
    public String getPipelineStage() { return pipelineStage; }
    public void setPipelineStage(String v) { this.pipelineStage = v; }
    public boolean isSystemDesignApplied() { return systemDesignApplied; }
    public void setSystemDesignApplied(boolean v) { this.systemDesignApplied = v; }
    public boolean isLlmTriggerDetected() { return llmTriggerDetected; }
    public void setLlmTriggerDetected(boolean v) { this.llmTriggerDetected = v; }
    public boolean isRagHit() { return ragHit; }
    public void setRagHit(boolean v) { this.ragHit = v; }
    public double getRagScore() { return ragScore; }
    public void setRagScore(double v) { this.ragScore = v; }
    public String getRagSourceDocId() { return ragSourceDocId; }
    public void setRagSourceDocId(String v) { this.ragSourceDocId = v; }
    public boolean isDowngradedByWorkMode() { return downgradedByWorkMode; }
    public void setDowngradedByWorkMode(boolean v) { this.downgradedByWorkMode = v; }
    public boolean isNeedLlmCompensation() { return needLlmCompensation; }
    public void setNeedLlmCompensation(boolean v) { this.needLlmCompensation = v; }
    public String getOriginalComponentType() { return originalComponentType; }
    public void setOriginalComponentType(String v) { this.originalComponentType = v; }
    public String getSystemType() { return systemType; }
    public void setSystemType(String v) { this.systemType = v; }
    public Map<String, Object> getSystemDesignDoc() { return systemDesignDoc; }
    public void setSystemDesignDoc(Map<String, Object> v) { this.systemDesignDoc = v; }
    public Map<String, Object> getSceneDispatch() { return sceneDispatch; }
    public void setSceneDispatch(Map<String, Object> v) { this.sceneDispatch = v; }
    public String getConversationTitle() { return conversationTitle; }
    public void setConversationTitle(String v) { this.conversationTitle = v; }

    @Override
    public String toString() {
        return "IntentResult{intent=" + intent + ", componentType=" + componentType
            + ", confidence=" + confidence + ", pipelineStage=" + pipelineStage
            + ", systemDesignApplied=" + systemDesignApplied + ", llmTriggerDetected=" + llmTriggerDetected
            + ", ragHit=" + ragHit + ", ragScore=" + ragScore
            + ", downgradedByWorkMode=" + downgradedByWorkMode
            + ", needLlmCompensation=" + needLlmCompensation
            + ", systemType=" + systemType + "}";
    }
}
