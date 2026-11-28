package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 入边汇聚模式枚举 — 描述节点入边的等待行为。
 */
public enum JoinMode implements TypedEnum {

    XOR_JOIN("XOR_JOIN", "排他汇聚", "任一入边到达即继续"),
    AND_JOIN("AND_JOIN", "并行汇聚", "所有入边到达后才继续"),
    COMPLEX_JOIN("COMPLEX_JOIN", "复杂汇聚", "基于条件的混合汇聚"),
    NONE("NONE", "无汇聚", "单入边无需等待");

    private final String code;
    private final String label;
    private final String description;

    JoinMode(String code, String label, String description) {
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
    public static JoinMode fromCode(String code) {
        if (code == null) return NONE;
        for (JoinMode value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        // ★ 简写别名归一（2026-09-06 P1）：存量 definition.json 大量使用 XOR/AND 简写，
        // 归一为权威枚举（消费点仅判 == AND_JOIN，XOR_JOIN 与 NONE 行为一致，此处补齐语义正确性）
        if ("XOR".equalsIgnoreCase(code)) return XOR_JOIN;
        if ("AND".equalsIgnoreCase(code)) return AND_JOIN;
        if ("COMPLEX".equalsIgnoreCase(code)) return COMPLEX_JOIN;
        return NONE;
    }
}
