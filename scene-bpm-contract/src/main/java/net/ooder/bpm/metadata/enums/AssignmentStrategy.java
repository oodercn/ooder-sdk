package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 任务分配策略枚举 — 多人均可处理时的分配方式。
 */
public enum AssignmentStrategy implements TypedEnum {

    ALL("ALL", "全部分配", "分配给所有候选人"),
    ANY("ANY", "任一领取", "先到先得, 任一候选人领取"),
    ROUND("ROUND", "轮流分配", "按顺序轮流分配"),
    LEAST("LEAST", "最闲优先", "优先分配给工作量最少的人");

    private final String code;
    private final String label;
    private final String description;

    AssignmentStrategy(String code, String label, String description) {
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
    public static AssignmentStrategy fromCode(String code) {
        if (code == null) return ANY;
        for (AssignmentStrategy value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return ANY;
    }
}
