package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 测试框架类型枚举 — 定义测试验证的级别和范围。
 */
public enum HarnessType implements TypedEnum {

    UNIT("UNIT","单元测试","单活动测试"),
    INTEGRATION("INTEGRATION","集成测试","多活动串联测试"),
    E2E("E2E","端到端测试","全流程测试"),
    SSE_LOOP("SSE_LOOP","SSE循环","SSE流式循环测试");

    private final String code;
    private final String label;
    private final String description;

    HarnessType(String code, String label, String description) {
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
    public static HarnessType fromCode(String code) {
        for (HarnessType v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static HarnessType fromConfigValue(String value, HarnessType defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        HarnessType result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}