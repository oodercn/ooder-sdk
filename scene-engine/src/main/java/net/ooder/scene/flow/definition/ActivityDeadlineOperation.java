package net.ooder.scene.flow.definition;

/**
 * 人工活动到期处理办法。
 *
 * <p>★ 2026-10-17：作为 {@link ActivityDefinition#getDeadlineOperation()} 的面板选项来源
 * （{@code @BpmField.enumClass}）。枚举 NAME 即持久化值，与旧引擎
 * {@code ActivityDefDeadLineOperation} 的 type 取值对齐（DEFAULT/DELAY/TAKEBACK/SURROGATE），
 * 由 {@code ResumeService#suggestDeadlineAction} 消费为运维建议。</p>
 */
public enum ActivityDeadlineOperation {

    DEFAULT("仅告警"),
    DELAY("建议延期"),
    TAKEBACK("建议收回"),
    SURROGATE("建议代办");

    private final String label;

    ActivityDeadlineOperation(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
