package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 知识访问模式枚举 — 对齐 {@code KnowledgeBinding.AccessMode}。
 *
 * <p>用于知识绑定面板 {@code KnowledgeBindingProperty} 的 accessMode 字段。</p>
 */
public enum KnowledgeAccessMode implements TypedEnum {

    READ("READ", "只读", "仅读取知识内容"),
    WRITE("WRITE", "只写", "仅写入知识内容"),
    READ_WRITE("READ_WRITE", "读写", "可读可写");

    private final String code;
    private final String label;
    private final String description;

    KnowledgeAccessMode(String code, String label, String description) {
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
    public static KnowledgeAccessMode fromCode(String code) {
        if (code == null) return READ;
        for (KnowledgeAccessMode value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return READ;
    }
}
