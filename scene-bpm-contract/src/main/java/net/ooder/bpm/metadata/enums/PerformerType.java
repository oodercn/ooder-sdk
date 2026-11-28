package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 执行人类型枚举 — 描述人工任务的执行人维度。
 */
public enum PerformerType implements TypedEnum {

    PERSON("PERSON", "人员", "指定具体人员"),
    DEPARTMENT("DEPARTMENT", "部门", "指定部门, 部门内所有人可执行"),
    ROLE("ROLE", "角色", "指定角色, 拥有该角色的所有人可执行"),
    POSITION("POSITION", "岗位", "指定岗位, 在岗人员可执行"),
    GROUP("GROUP", "用户组", "指定用户组, 组内成员可执行"),
    SCRIPT("SCRIPT", "脚本计算", "通过脚本动态计算执行人");

    private final String code;
    private final String label;
    private final String description;

    PerformerType(String code, String label, String description) {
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
    public static PerformerType fromCode(String code) {
        if (code == null) return PERSON;
        for (PerformerType value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return PERSON;
    }
}
