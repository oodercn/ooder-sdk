package net.ooder.sdk.nlp.context.skill;

import java.io.Serializable;
import java.util.List;
import java.util.Map;

public class QualityResult implements Serializable {
    private static final long serialVersionUID = 1L;
    private boolean needLlmFallback;
    private boolean llmFallbackSkipped;
    private String compensationReason;
    private String configGenSkipReason;
    private String clsAuditSkipped;
    private boolean clsAuditPassed;
    private double clsAuditScore;
    private double clsAuditPropertiesScore;
    private double clsAuditStylesScore;
    private double clsAuditEventsScore;
    private double clsAuditBehaviorsScore;
    private String clsAuditSummary;
    private Object clsAuditIssues;
    private List<String> clsAuditFailures;
    private String clsAuditError;
    private String clsAuditFailureReason;
    private boolean needLlmReGeneration;
    private boolean validationFailed;
    private boolean llmFallbackApplied;
    private String llmFallbackReason;
    private String llmFallbackError;
    private String llmIntensifyLevel;
    private List<String> previousValidationFailures;
    private List<String> previousValidationSuggestions;
    private boolean validationLoopActive;
    private Map<String, Object> clsValidation;
    private String validationScenario;
    private String validationScenarioName;
    private boolean rulePassed;
    private boolean llmPassed;
    private boolean auditPassed;
    private boolean viewClassCreationNeeded;
    private boolean hierarchicalValidationPassed;
    private double hierarchicalValidationScore;
    private double hierarchicalPropertiesScore;
    private double hierarchicalEventsScore;
    private double hierarchicalBehaviorsScore;
    private String hierarchicalValidationSummary;
    private boolean regenerated;
    private boolean revalidationPassed;
    private boolean regeneratedByValidation;
    private List<String> regenerationFailures;

    public QualityResult() {}

    public boolean isNeedLlmFallback() { return needLlmFallback; }
    public void setNeedLlmFallback(boolean v) { this.needLlmFallback = v; }
    public boolean isLlmFallbackSkipped() { return llmFallbackSkipped; }
    public void setLlmFallbackSkipped(boolean v) { this.llmFallbackSkipped = v; }
    public String getCompensationReason() { return compensationReason; }
    public void setCompensationReason(String v) { this.compensationReason = v; }
    public String getConfigGenSkipReason() { return configGenSkipReason; }
    public void setConfigGenSkipReason(String v) { this.configGenSkipReason = v; }
    public String getClsAuditSkipped() { return clsAuditSkipped; }
    public void setClsAuditSkipped(String v) { this.clsAuditSkipped = v; }
    public boolean isClsAuditPassed() { return clsAuditPassed; }
    public void setClsAuditPassed(boolean v) { this.clsAuditPassed = v; }
    public double getClsAuditScore() { return clsAuditScore; }
    public void setClsAuditScore(double v) { this.clsAuditScore = v; }
    public double getClsAuditPropertiesScore() { return clsAuditPropertiesScore; }
    public void setClsAuditPropertiesScore(double v) { this.clsAuditPropertiesScore = v; }
    public double getClsAuditStylesScore() { return clsAuditStylesScore; }
    public void setClsAuditStylesScore(double v) { this.clsAuditStylesScore = v; }
    public double getClsAuditEventsScore() { return clsAuditEventsScore; }
    public void setClsAuditEventsScore(double v) { this.clsAuditEventsScore = v; }
    public double getClsAuditBehaviorsScore() { return clsAuditBehaviorsScore; }
    public void setClsAuditBehaviorsScore(double v) { this.clsAuditBehaviorsScore = v; }
    public String getClsAuditSummary() { return clsAuditSummary; }
    public void setClsAuditSummary(String v) { this.clsAuditSummary = v; }
    public Object getClsAuditIssues() { return clsAuditIssues; }
    public void setClsAuditIssues(Object v) { this.clsAuditIssues = v; }
    public List<String> getClsAuditFailures() { return clsAuditFailures; }
    public void setClsAuditFailures(List<String> v) { this.clsAuditFailures = v; }
    public String getClsAuditError() { return clsAuditError; }
    public void setClsAuditError(String v) { this.clsAuditError = v; }
    public String getClsAuditFailureReason() { return clsAuditFailureReason; }
    public void setClsAuditFailureReason(String v) { this.clsAuditFailureReason = v; }
    public boolean isNeedLlmReGeneration() { return needLlmReGeneration; }
    public void setNeedLlmReGeneration(boolean v) { this.needLlmReGeneration = v; }
    public boolean isValidationFailed() { return validationFailed; }
    public void setValidationFailed(boolean v) { this.validationFailed = v; }
    public boolean isLlmFallbackApplied() { return llmFallbackApplied; }
    public void setLlmFallbackApplied(boolean v) { this.llmFallbackApplied = v; }
    public String getLlmFallbackReason() { return llmFallbackReason; }
    public void setLlmFallbackReason(String v) { this.llmFallbackReason = v; }
    public String getLlmFallbackError() { return llmFallbackError; }
    public void setLlmFallbackError(String v) { this.llmFallbackError = v; }
    public String getLlmIntensifyLevel() { return llmIntensifyLevel; }
    public void setLlmIntensifyLevel(String v) { this.llmIntensifyLevel = v; }
    public List<String> getPreviousValidationFailures() { return previousValidationFailures; }
    public void setPreviousValidationFailures(List<String> v) { this.previousValidationFailures = v; }
    public List<String> getPreviousValidationSuggestions() { return previousValidationSuggestions; }
    public void setPreviousValidationSuggestions(List<String> v) { this.previousValidationSuggestions = v; }
    public boolean isValidationLoopActive() { return validationLoopActive; }
    public void setValidationLoopActive(boolean v) { this.validationLoopActive = v; }
    public Map<String, Object> getClsValidation() { return clsValidation; }
    public void setClsValidation(Map<String, Object> v) { this.clsValidation = v; }
    public String getValidationScenario() { return validationScenario; }
    public void setValidationScenario(String v) { this.validationScenario = v; }
    public String getValidationScenarioName() { return validationScenarioName; }
    public void setValidationScenarioName(String v) { this.validationScenarioName = v; }
    public boolean isRulePassed() { return rulePassed; }
    public void setRulePassed(boolean v) { this.rulePassed = v; }
    public boolean isLlmPassed() { return llmPassed; }
    public void setLlmPassed(boolean v) { this.llmPassed = v; }
    public boolean isAuditPassed() { return auditPassed; }
    public void setAuditPassed(boolean v) { this.auditPassed = v; }
    public boolean isViewClassCreationNeeded() { return viewClassCreationNeeded; }
    public void setViewClassCreationNeeded(boolean v) { this.viewClassCreationNeeded = v; }
    public boolean isHierarchicalValidationPassed() { return hierarchicalValidationPassed; }
    public void setHierarchicalValidationPassed(boolean v) { this.hierarchicalValidationPassed = v; }
    public double getHierarchicalValidationScore() { return hierarchicalValidationScore; }
    public void setHierarchicalValidationScore(double v) { this.hierarchicalValidationScore = v; }
    public double getHierarchicalPropertiesScore() { return hierarchicalPropertiesScore; }
    public void setHierarchicalPropertiesScore(double v) { this.hierarchicalPropertiesScore = v; }
    public double getHierarchicalEventsScore() { return hierarchicalEventsScore; }
    public void setHierarchicalEventsScore(double v) { this.hierarchicalEventsScore = v; }
    public double getHierarchicalBehaviorsScore() { return hierarchicalBehaviorsScore; }
    public void setHierarchicalBehaviorsScore(double v) { this.hierarchicalBehaviorsScore = v; }
    public String getHierarchicalValidationSummary() { return hierarchicalValidationSummary; }
    public void setHierarchicalValidationSummary(String v) { this.hierarchicalValidationSummary = v; }
    public boolean isRegenerated() { return regenerated; }
    public void setRegenerated(boolean v) { this.regenerated = v; }
    public boolean isRevalidationPassed() { return revalidationPassed; }
    public void setRevalidationPassed(boolean v) { this.revalidationPassed = v; }
    public boolean isRegeneratedByValidation() { return regeneratedByValidation; }
    public void setRegeneratedByValidation(boolean v) { this.regeneratedByValidation = v; }
    public List<String> getRegenerationFailures() { return regenerationFailures; }
    public void setRegenerationFailures(List<String> v) { this.regenerationFailures = v; }

    @Override
    public String toString() {
        return "QualityResult{needLlmFallback=" + needLlmFallback
            + ", llmFallbackSkipped=" + llmFallbackSkipped
            + ", configGenSkipReason=" + configGenSkipReason
            + ", clsAuditPassed=" + clsAuditPassed + ", clsAuditScore=" + clsAuditScore
            + ", auditPassed=" + auditPassed + ", validationFailed=" + validationFailed
            + ", llmFallbackApplied=" + llmFallbackApplied
            + ", hierarchicalValidationPassed=" + hierarchicalValidationPassed
            + ", regenerated=" + regenerated + "}";
    }
}
