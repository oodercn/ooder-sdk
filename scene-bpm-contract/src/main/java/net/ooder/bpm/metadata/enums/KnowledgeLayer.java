package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 知识层枚举 — 5 层知识模型，对齐 {@code KnowledgeBinding} Javadoc。
 *
 * <p>用于知识绑定面板 {@code KnowledgeBindingProperty} 的 layer 字段弹出选择。</p>
 *
 * <ul>
 *   <li>INTENT - 意图知识：关键词映射、RAG配置、分发规则</li>
 *   <li>ENTITY - 实体知识：组件类型注册、字段推断规则</li>
 *   <li>DESIGN - 设计知识：布局识别、组件管线映射</li>
 *   <li>QUALITY - 质量知识：检查清单、场景映射、审计规则</li>
 *   <li>PROMPT - 提示词知识：SystemPrompt模板、领域知识</li>
 * </ul>
 */
public enum KnowledgeLayer implements TypedEnum {

    INTENT("INTENT", "意图知识", "关键词映射、RAG配置、分发规则"),
    ENTITY("ENTITY", "实体知识", "组件类型注册、字段推断规则"),
    DESIGN("DESIGN", "设计知识", "布局识别、组件管线映射"),
    QUALITY("QUALITY", "质量知识", "检查清单、场景映射、审计规则"),
    PROMPT("PROMPT", "提示词知识", "SystemPrompt模板、领域知识");

    private final String code;
    private final String label;
    private final String description;

    KnowledgeLayer(String code, String label, String description) {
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
    public static KnowledgeLayer fromCode(String code) {
        if (code == null) return null;
        for (KnowledgeLayer value : values()) {
            if (value.code.equalsIgnoreCase(code)) {
                return value;
            }
        }
        return null;
    }
}
