package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 管道模式枚举 — 定义步骤管道的执行方式。
 */
public enum PipelineMode implements TypedEnum {

    SEQUENTIAL("SEQUENTIAL","顺序执行","步骤按顺序依次执行"),
    PARALLEL("PARALLEL","并行执行","所有步骤同时执行"),
    CONDITIONAL("CONDITIONAL","条件执行","按条件选择执行步骤");

    private final String code;
    private final String label;
    private final String description;

    PipelineMode(String code, String label, String description) {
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
    public static PipelineMode fromCode(String code) {
        for (PipelineMode v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static PipelineMode fromConfigValue(String value, PipelineMode defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        PipelineMode result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}