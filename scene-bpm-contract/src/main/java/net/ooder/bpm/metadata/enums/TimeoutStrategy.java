package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 超时处理策略枚举 — 描述活动超时后的处理方式。
 */
public enum TimeoutStrategy implements TypedEnum {

    ABORT("ABORT", "终止", "终止当前活动"),
    CONTINUE("CONTINUE", "继续", "忽略超时继续执行"),
    NOTIFY("NOTIFY", "通知", "发送超时通知但不终止");

    private final String code;
    private final String label;
    private final String description;

    TimeoutStrategy(String code, String label, String description) {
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
    public static TimeoutStrategy fromCode(String code) {
        if (code == null) return NOTIFY;
        for (TimeoutStrategy value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return NOTIFY;
    }
}
