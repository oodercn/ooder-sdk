package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * A2UI模板枚举 — 定义A2UI界面渲染模板类型。
 */
public enum A2uiTemplate implements TypedEnum {

    DEFAULT("DEFAULT","默认模板","默认A2UI界面模板"),
    COMPACT("COMPACT","紧凑模板","紧凑型界面模板"),
    DETAIL("DETAIL","详细模板","详情型界面模板"),
    WIZARD("WIZARD","向导模板","向导型界面模板");

    private final String code;
    private final String label;
    private final String description;

    A2uiTemplate(String code, String label, String description) {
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
    public static A2uiTemplate fromCode(String code) {
        for (A2uiTemplate v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static A2uiTemplate fromConfigValue(String value, A2uiTemplate defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        A2uiTemplate result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}