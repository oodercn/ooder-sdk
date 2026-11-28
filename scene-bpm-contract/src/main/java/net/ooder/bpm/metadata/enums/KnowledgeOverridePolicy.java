package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 知识覆盖策略枚举 — 对齐 {@code KnowledgeBinding.OverridePolicy}。
 *
 * <p>用于知识绑定面板 {@code KnowledgeBindingProperty} 的 overridePolicy 字段。
 * 描述子级绑定与父级绑定的合并行为（5 级绑定粒度的层级覆盖语义）。</p>
 */
public enum KnowledgeOverridePolicy implements TypedEnum {

    OVERRIDE("OVERRIDE", "覆盖", "子级覆盖父级"),
    MERGE("MERGE", "合并", "子级合并到父级"),
    APPEND("APPEND", "追加", "子级追加到父级列表");

    private final String code;
    private final String label;
    private final String description;

    KnowledgeOverridePolicy(String code, String label, String description) {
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
    public static KnowledgeOverridePolicy fromCode(String code) {
        if (code == null) return OVERRIDE;
        for (KnowledgeOverridePolicy value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return OVERRIDE;
    }
}
