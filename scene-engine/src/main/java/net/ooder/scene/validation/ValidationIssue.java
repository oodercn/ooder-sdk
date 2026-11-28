package net.ooder.scene.validation;

public class ValidationIssue {
    public ValidationResult.ValidationSeverity severity;
    public ValidationResult.ValidationDimension dimension;
    public String ruleId;
    public String message;
    public String suggestion;

    public static ValidationIssue error(ValidationResult.ValidationDimension dim, String ruleId, String msg) {
        ValidationIssue issue = new ValidationIssue();
        issue.severity = ValidationResult.ValidationSeverity.ERROR;
        issue.dimension = dim;
        issue.ruleId = ruleId;
        issue.message = msg;
        return issue;
    }

    public static ValidationIssue warning(ValidationResult.ValidationDimension dim, String ruleId, String msg) {
        ValidationIssue issue = new ValidationIssue();
        issue.severity = ValidationResult.ValidationSeverity.WARNING;
        issue.dimension = dim;
        issue.ruleId = ruleId;
        issue.message = msg;
        return issue;
    }

    public static ValidationIssue info(ValidationResult.ValidationDimension dim, String ruleId, String msg) {
        ValidationIssue issue = new ValidationIssue();
        issue.severity = ValidationResult.ValidationSeverity.INFO;
        issue.dimension = dim;
        issue.ruleId = ruleId;
        issue.message = msg;
        return issue;
    }
}
