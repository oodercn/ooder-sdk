package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 定时器类型枚举 — 描述定时触发的模式。
 */
public enum TimerType implements TypedEnum {

    DATE("DATE", "指定时间", "在指定时间点触发"),
    DURATION("DURATION", "持续时间", "持续等待一段时间后触发"),
    CYCLE("CYCLE", "循环", "按周期循环触发");

    private final String code;
    private final String label;
    private final String description;

    TimerType(String code, String label, String description) {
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
    public static TimerType fromCode(String code) {
        if (code == null) return DURATION;
        for (TimerType value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return DURATION;
    }
}
