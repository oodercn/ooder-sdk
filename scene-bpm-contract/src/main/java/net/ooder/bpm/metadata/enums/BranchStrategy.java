package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 分支策略枚举 — 定义流程分支的选择方式。
 */
public enum BranchStrategy implements TypedEnum {

    PRIORITY("PRIORITY","优先级","按优先级顺序匹配"),
    CONDITION("CONDITION","条件","按条件表达式匹配"),
    RANDOM("RANDOM","随机","随机选择一条分支");

    private final String code;
    private final String label;
    private final String description;

    BranchStrategy(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() { return code; }

    @Override
    public String getLabel() { return label; }

    @Override
    public String getDescription() { return description; }

    @JsonCreator
    public static BranchStrategy fromCode(String code) {
        for (BranchStrategy v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static BranchStrategy fromConfigValue(String value, BranchStrategy defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        BranchStrategy result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}