package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 知识源类型枚举 — 对齐 {@code KnowledgeBinding.SourceType}。
 *
 * <p>用于知识绑定面板 {@code KnowledgeBindingProperty} 的 sourceType 字段。</p>
 */
public enum KnowledgeSourceType implements TypedEnum {

    STATIC_JSON("STATIC_JSON", "静态JSON", "静态JSON配置文件"),
    DYNAMIC_QUERY("DYNAMIC_QUERY", "动态查询", "运行时动态查询(如RAG检索)"),
    LLM_GENERATED("LLM_GENERATED", "LLM生成", "LLM生成(如意图分类结果)"),
    FILE("FILE", "文件", "文件(如system-prompt.md)"),
    API("API", "外部API", "外部API");

    private final String code;
    private final String label;
    private final String description;

    KnowledgeSourceType(String code, String label, String description) {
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
    public static KnowledgeSourceType fromCode(String code) {
        if (code == null) return STATIC_JSON;
        for (KnowledgeSourceType value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return STATIC_JSON;
    }
}
