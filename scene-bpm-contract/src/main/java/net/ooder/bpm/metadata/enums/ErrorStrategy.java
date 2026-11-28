package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 错误处理策略枚举 — 描述活动执行失败时的处理方式。
 */
public enum ErrorStrategy implements TypedEnum {

    RETRY("RETRY", "重试", "自动重试执行"),
    SKIP("SKIP", "跳过", "跳过当前活动继续流程"),
    ABORT("ABORT", "终止流程", "终止整个流程"),
    MANUAL("MANUAL", "人工处理", "转人工介入处理");

    private final String code;
    private final String label;
    private final String description;

    ErrorStrategy(String code, String label, String description) {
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
    public static ErrorStrategy fromCode(String code) {
        if (code == null) return SKIP;
        for (ErrorStrategy value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return SKIP;
    }
}
