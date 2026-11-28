package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 出边分裂模式枚举 — 描述节点出边的分支行为。
 */
public enum SplitMode implements TypedEnum {

    XOR_SPLIT("XOR_SPLIT", "排他分裂", "仅一条出边被执行(互斥选择)"),
    AND_SPLIT("AND_SPLIT", "并行分裂", "所有出边同时被执行"),
    COMPLEX_SPLIT("COMPLEX_SPLIT", "复杂分裂", "基于条件的混合分支"),
    NONE("NONE", "无分裂", "单出边顺序执行");

    private final String code;
    private final String label;
    private final String description;

    SplitMode(String code, String label, String description) {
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

    /**
     * 判断给定字符串是否匹配此枚举值
     */
    public boolean matches(String value) {
        return this.code.equalsIgnoreCase(value);
    }

    @JsonCreator
    public static SplitMode fromCode(String code) {
        if (code == null) return NONE;
        for (SplitMode value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        // ★ 简写别名归一（2026-09-06 P1）：存量 definition.json 大量使用 XOR/AND 简写，
        // 归一为权威枚举，消除"绑定 NONE 后靠路由 default 兜底"的隐性依赖
        if ("XOR".equalsIgnoreCase(code)) return XOR_SPLIT;
        if ("AND".equalsIgnoreCase(code)) return AND_SPLIT;
        if ("COMPLEX".equalsIgnoreCase(code)) return COMPLEX_SPLIT;
        return NONE;
    }
}
