package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 断言模式枚举 — 定义测试断言匹配方式。
 */
public enum AssertionMode implements TypedEnum {

    EXACT("EXACT","精确匹配","完全等于期望值"),
    CONTAINS("CONTAINS","包含匹配","包含期望值"),
    REGEX("REGEX","正则匹配","正则表达式匹配"),
    JSON_PATH("JSON_PATH","JSON路径","JSON Path表达式匹配");

    private final String code;
    private final String label;
    private final String description;

    AssertionMode(String code, String label, String description) {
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
    public static AssertionMode fromCode(String code) {
        for (AssertionMode v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static AssertionMode fromConfigValue(String value, AssertionMode defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        AssertionMode result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}