package net.ooder.scene.validation;

import java.util.*;

public class ValidationResult {

    public enum ValidationSeverity { ERROR, WARNING, INFO }
    public enum ValidationDimension { PROPERTIES, STYLES, EVENTS, BEHAVIORS }

    private boolean passed = true;
    private int overallScore = 100;
    private int propertiesScore = 100;
    private int stylesScore = 100;
    private int eventsScore = 100;
    private int behaviorsScore = 100;
    private List<ValidationIssue> issues = new ArrayList<>();
    private boolean llmValidationRequested = false;
    private String summary = "";

    public void addIssues(List<ValidationIssue> issues) {
        this.issues.addAll(issues);
    }

    public void calculateScores() {
        int pDeduct = 0, sDeduct = 0, eDeduct = 0, bDeduct = 0;
        boolean hasError = false;

        for (ValidationIssue issue : issues) {
            int penalty = issue.severity == ValidationSeverity.ERROR ? 15 : 5;
            switch (issue.dimension) {
                case PROPERTIES: pDeduct += penalty; break;
                case STYLES: sDeduct += penalty; break;
                case EVENTS: eDeduct += penalty; break;
                case BEHAVIORS: bDeduct += penalty; break;
            }
            if (issue.severity == ValidationSeverity.ERROR) hasError = true;
        }

        propertiesScore = Math.max(0, 100 - pDeduct);
        stylesScore = Math.max(0, 100 - sDeduct);
        eventsScore = Math.max(0, 100 - eDeduct);
        behaviorsScore = Math.max(0, 100 - bDeduct);
        overallScore = (propertiesScore + stylesScore + eventsScore + behaviorsScore) / 4;
        passed = !hasError && overallScore >= 60;

        summary = String.format("总分:%d 属性:%d 样式:%d 事件:%d 行为:%d 错误:%d 警告:%d",
            overallScore, propertiesScore, stylesScore, eventsScore, behaviorsScore,
            issues.stream().filter(i -> i.severity == ValidationSeverity.ERROR).count(),
            issues.stream().filter(i -> i.severity == ValidationSeverity.WARNING).count());
    }

    public boolean isPassed() {
        return passed;
    }

    public void setPassed(boolean passed) {
        this.passed = passed;
    }

    public int getOverallScore() {
        return overallScore;
    }

    public void setOverallScore(int overallScore) {
        this.overallScore = overallScore;
    }

    public int getPropertiesScore() {
        return propertiesScore;
    }

    public void setPropertiesScore(int propertiesScore) {
        this.propertiesScore = propertiesScore;
    }

    public int getStylesScore() {
        return stylesScore;
    }

    public void setStylesScore(int stylesScore) {
        this.stylesScore = stylesScore;
    }

    public int getEventsScore() {
        return eventsScore;
    }

    public void setEventsScore(int eventsScore) {
        this.eventsScore = eventsScore;
    }

    public int getBehaviorsScore() {
        return behaviorsScore;
    }

    public void setBehaviorsScore(int behaviorsScore) {
        this.behaviorsScore = behaviorsScore;
    }

    public List<ValidationIssue> getIssues() {
        return issues;
    }

    public void setIssues(List<ValidationIssue> issues) {
        this.issues = issues;
    }

    public boolean isLlmValidationRequested() {
        return llmValidationRequested;
    }

    public void setLlmValidationRequested(boolean llmValidationRequested) {
        this.llmValidationRequested = llmValidationRequested;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String summary) {
        this.summary = summary;
    }
}
