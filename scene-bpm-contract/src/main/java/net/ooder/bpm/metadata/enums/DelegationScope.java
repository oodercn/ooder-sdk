package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 委派范围枚举 — 描述任务委派的层级范围。
 */
public enum DelegationScope implements TypedEnum {

    DEPT("DEPT", "本部门", "仅限本部门人员"),
    DEPT_AND_SUB("DEPT_AND_SUB", "本部门及下属", "本部门及下属部门人员"),
    PARENT("PARENT", "上级部门", "上级部门人员");

    private final String code;
    private final String label;
    private final String description;

    DelegationScope(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getLabel() {
        return label;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @JsonCreator
    public static DelegationScope fromCode(String code) {
        if (code == null) return DEPT;
        for (DelegationScope value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return DEPT;
    }
}
