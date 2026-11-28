package net.ooder.sdk.nlp.design;

import java.util.ArrayList;
import java.util.List;

/**
 * 分级设计Stage的通用结果包装
 */
public class DesignStageResult<T> {
    private int stage;
    private String stageName;
    private boolean success;
    private String error;
    private T data;
    private List<ValidationIssue> validationIssues = new ArrayList<>();
    private boolean requiresConfirmation;
    private long llmTokensUsed;

    public static class ValidationIssue {
        private String field;       // 问题字段路径
        private String rule;        // 违反的规则名
        private Severity severity;  // ERROR/WARN/INFO
        private String message;     // 问题描述
        private String suggestion;  // 修复建议

        public enum Severity { ERROR, WARN, INFO }

        public ValidationIssue() {}

        public ValidationIssue(String field, String rule, Severity severity, String message, String suggestion) {
            this.field = field; this.rule = rule; this.severity = severity;
            this.message = message; this.suggestion = suggestion;
        }

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }
        public String getRule() { return rule; }
        public void setRule(String rule) { this.rule = rule; }
        public Severity getSeverity() { return severity; }
        public void setSeverity(Severity severity) { this.severity = severity; }
        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }
        public String getSuggestion() { return suggestion; }
        public void setSuggestion(String suggestion) { this.suggestion = suggestion; }
    }

    public DesignStageResult() {}

    public static <T> DesignStageResult<T> success(int stage, String stageName, T data) {
        DesignStageResult<T> r = new DesignStageResult<>();
        r.stage = stage; r.stageName = stageName; r.success = true; r.data = data;
        return r;
    }

    public static <T> DesignStageResult<T> failure(int stage, String stageName, String error) {
        DesignStageResult<T> r = new DesignStageResult<>();
        r.stage = stage; r.stageName = stageName; r.success = false; r.error = error;
        return r;
    }

    public boolean hasErrors() {
        return !success || validationIssues.stream().anyMatch(i -> i.severity == ValidationIssue.Severity.ERROR);
    }

    public int getStage() { return stage; }
    public void setStage(int stage) { this.stage = stage; }
    public String getStageName() { return stageName; }
    public void setStageName(String stageName) { this.stageName = stageName; }
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public T getData() { return data; }
    public void setData(T data) { this.data = data; }
    public List<ValidationIssue> getValidationIssues() { return validationIssues; }
    public void setValidationIssues(List<ValidationIssue> validationIssues) { this.validationIssues = validationIssues; }
    public boolean isRequiresConfirmation() { return requiresConfirmation; }
    public void setRequiresConfirmation(boolean requiresConfirmation) { this.requiresConfirmation = requiresConfirmation; }
    public long getLlmTokensUsed() { return llmTokensUsed; }
    public void setLlmTokensUsed(long llmTokensUsed) { this.llmTokensUsed = llmTokensUsed; }
}
