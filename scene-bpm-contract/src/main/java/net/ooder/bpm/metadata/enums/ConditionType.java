package net.ooder.bpm.metadata.enums;

/**
 * 路由条件类型枚举 — 对齐 bpm-property-spec-manual 第三章路由级属性。
 *
 * <p>阶段6新增（缺口#15），用于 Transition.conditionType 字段。</p>
 */
public enum ConditionType implements TypedEnum {

    /** 表达式条件 — 需评估 condition 字段的 SpEL 表达式 */
    EXPRESSION("EXPRESSION", "表达式", "需评估 condition 字段的 SpEL 表达式"),
    /** 无条件总是通过 — condition 字段为空时自动匹配 */
    ALWAYS("ALWAYS", "总是通过", "condition 字段为空时自动匹配"),
    /** 默认兜底分支 — 当所有 EXPRESSION 条件都不匹配时走此分支 */
    DEFAULT("DEFAULT", "默认兜底", "当所有 EXPRESSION 条件都不匹配时走此分支");

    private final String code;
    private final String label;
    private final String description;

    ConditionType(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @Override
    public String getCode() { return code; }

    @Override
    public String getLabel() { return label; }

    @Override
    public String getDescription() { return description; }

    public static ConditionType fromCode(String code) {
        if (code == null) return EXPRESSION;
        for (ConditionType t : values()) {
            if (t.code.equalsIgnoreCase(code)) return t;
        }
        return EXPRESSION;
    }
}
