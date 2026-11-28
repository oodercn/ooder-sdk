package net.ooder.sdk.nlp.design;

import java.util.ArrayList;
import java.util.List;

/**
 * Stage1: 意图理解与系统识别结果
 */
public class SystemIntent {
    private String systemType;       // NAV_BASED/CRUD_BASED/CHART_BASED/SINGLE_MODULE
    private String intent;           // CREATE_CRUD/CREATE_NAV_SYSTEM/CREATE_CHART_REPORT/CREATE_SVGPAPER/MODIFY_UI
    private double confidence;       // 0.0-1.0
    private String clarificationNeeded;  // 需要澄清的问题，null表示无需澄清
    private List<String> suggestedQuestions = new ArrayList<>();  // 建议的澄清问题
    private String systemName;       // 系统级时必填
    private String buildLevel;       // DDD/FULL/STANDARD/SIMPLE

    public boolean needsClarification() {
        return confidence < 0.7 || clarificationNeeded != null;
    }

    // 构造器 + getter/setter + toString
    public SystemIntent() {}

    public SystemIntent(String systemType, String intent, double confidence) {
        this.systemType = systemType;
        this.intent = intent;
        this.confidence = confidence;
    }

    public String getSystemType() { return systemType; }
    public void setSystemType(String systemType) { this.systemType = systemType; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public String getClarificationNeeded() { return clarificationNeeded; }
    public void setClarificationNeeded(String clarificationNeeded) { this.clarificationNeeded = clarificationNeeded; }
    public List<String> getSuggestedQuestions() { return suggestedQuestions; }
    public void setSuggestedQuestions(List<String> suggestedQuestions) { this.suggestedQuestions = suggestedQuestions; }
    public String getSystemName() { return systemName; }
    public void setSystemName(String systemName) { this.systemName = systemName; }
    public String getBuildLevel() { return buildLevel; }
    public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; }

    @Override
    public String toString() {
        return "SystemIntent{systemType=" + systemType + ", intent=" + intent +
               ", confidence=" + confidence + ", systemName=" + systemName + "}";
    }
}
