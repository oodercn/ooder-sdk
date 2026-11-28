package net.ooder.scene.flow.definition;

/**
 * 人工活动超时时长单位。
 *
 * <p>★ 2026-10-17：作为 {@link ActivityDefinition#getDurationUnit()} 的面板选项来源
 * （{@code @BpmField.enumClass}）。枚举 NAME 即持久化值（MINUTE/HOUR/DAY），
 * 与 {@code ResumeService#resolveTimeoutMs} 的解析口径一致。</p>
 */
public enum ActivityDurationUnit {

    MINUTE("分钟"),
    HOUR("小时"),
    DAY("天");

    private final String label;

    ActivityDurationUnit(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
