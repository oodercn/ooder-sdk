package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * CRUD模式枚举 — 定义增删改查界面的生成模式。
 */
public enum CrudPattern implements TypedEnum {

    FORM_LIST("FORM+LIST","表单+列表","同时生成表单和列表"),
    FORM_ONLY("FORM","纯表单","仅生成表单"),
    LIST_ONLY("LIST","纯列表","仅生成列表"),
    MASTER_DETAIL("MASTER-DETAIL","主从表","主子关系数据"),
    WIZARD("WIZARD","向导","多步分步引导"),
    TABBED("TAB","标签页","多Tab并行设计");

    private final String code;
    private final String label;
    private final String description;

    CrudPattern(String code, String label, String description) {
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
    public static CrudPattern fromCode(String code) {
        for (CrudPattern v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static CrudPattern fromConfigValue(String value, CrudPattern defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        CrudPattern result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}