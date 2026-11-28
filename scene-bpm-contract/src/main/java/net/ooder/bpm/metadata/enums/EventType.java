package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 事件类型枚举 — 描述事件触发源的类型。
 */
public enum EventType implements TypedEnum {

    TIMER("TIMER", "定时器", "基于时间触发"),
    MESSAGE("MESSAGE", "消息", "基于消息触发"),
    SIGNAL("SIGNAL", "信号", "基于信号广播触发"),
    ERROR("ERROR", "错误", "基于错误异常触发"),
    ESCALATION("ESCALATION", "升级", "基于升级机制触发"),
    CONDITION("CONDITION", "条件", "基于条件满足触发");

    private final String code;
    private final String label;
    private final String description;

    EventType(String code, String label, String description) {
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
    public static EventType fromCode(String code) {
        if (code == null) return MESSAGE;
        for (EventType value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return MESSAGE;
    }
}
