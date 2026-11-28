package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 事件响应动作枚举 — 描述事件触发后执行的动作。
 */
public enum ResponseAction implements TypedEnum {

    START("START", "启动流程", "启动新的流程实例"),
    CONTINUE("CONTINUE", "继续流程", "继续当前流程执行"),
    ABORT("ABORT", "终止流程", "终止当前流程实例"),
    NOTIFY("NOTIFY", "通知", "发送通知消息"),
    CUSTOM("CUSTOM", "自定义", "执行自定义动作");

    private final String code;
    private final String label;
    private final String description;

    ResponseAction(String code, String label, String description) {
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
    public static ResponseAction fromCode(String code) {
        if (code == null) return NOTIFY;
        for (ResponseAction value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return NOTIFY;
    }
}
