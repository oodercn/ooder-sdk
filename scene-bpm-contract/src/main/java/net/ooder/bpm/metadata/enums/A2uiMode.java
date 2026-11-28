package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * A2UI模式枚举 — 定义A2UI界面渲染模式。
 */
public enum A2uiMode implements TypedEnum {

    FORM("FORM","表单模式","表单式界面"),
    LIST("LIST","列表模式","列表式界面"),
    MASTER_DETAIL("MASTER-DETAIL","主从模式","主子关系界面"),
    WIZARD("WIZARD","向导模式","分步向导界面"),
    TAB("TAB","标签模式","标签页界面");

    private final String code;
    private final String label;
    private final String description;

    A2uiMode(String code, String label, String description) {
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
    public static A2uiMode fromCode(String code) {
        for (A2uiMode v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static A2uiMode fromConfigValue(String value, A2uiMode defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        A2uiMode result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}