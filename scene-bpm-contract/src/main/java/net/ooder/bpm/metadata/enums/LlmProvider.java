package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 大语言模型(LLM)服务提供方枚举。
 *
 * <p>用于标识调用的大语言模型服务商，支持 OpenAI、通义千问、Ollama、DeepSeek、Claude、Gemini 等。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum LlmProvider implements TypedEnum {

    OPENAI("OPENAI", "OpenAI", "OpenAI GPT系列模型"),
    QIANWEN("QIANWEN", "通义千问", "阿里云通义千问模型"),
    OLLAMA("OLLAMA", "Ollama", "本地Ollama模型服务"),
    DEEPSEEK("DEEPSEEK", "DeepSeek", "DeepSeek深度求索模型"),
    CLAUDE("CLAUDE", "Claude", "Anthropic Claude模型"),
    GEMINI("GEMINI", "Gemini", "Google Gemini模型");

    private final String code;
    private final String label;
    private final String description;

    LlmProvider(String code, String label, String description) {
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
     * 根据 code 反序列化为枚举实例。
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #OPENAI}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 OPENAI
     */
    @JsonCreator
    public static LlmProvider fromCode(String code) {
        if (code == null) {
            return OPENAI;
        }
        for (LlmProvider value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return OPENAI;
    }
}
