package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 代理类别枚举 — 替代散落的"HUMAN"/"LLM_AGENT"/"AI_AGENT"/"IMPL_NO"等字符串比较。
 *
 * <p>aiserver/scene-engine 共享的权威定义。</p>
 *
 * @author ooder Team
 * @version 2.5
 * @since Phase2B
 */
public enum AgentCategory implements TypedEnum {

    /** 人工 — 人工节点/代理 */
    HUMAN("HUMAN", "人工", "人工节点/代理"),
    /** LLM代理 — 大模型驱动的代理 */
    LLM_AGENT("LLM_AGENT", "LLM代理", "大模型驱动的代理"),
    /** AI代理 — AI驱动的代理 */
    AI_AGENT("AI_AGENT", "AI代理", "AI驱动的代理"),
    /** 实现无 — 无实现代理 */
    IMPL_NO("IMPL_NO", "实现无", "无实现代理"),
    /** 协调器 — 多代理协调器 */
    COORDINATOR("COORDINATOR", "协调器", "多代理协调器");

    private final String code;
    private final String label;
    private final String description;

    AgentCategory(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    /** 获取字符串值（兼容旧接口，与 name() 一致） */
    public String getValue() {
        return code;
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
     * 从字符串值获取枚举（大小写不敏感）
     */
    public static AgentCategory fromValue(String value) {
        if (value == null) return null;
        try {
            return valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * 从 config Map 的字符串值解析枚举，无法匹配时返回 null
     */
    public static AgentCategory fromConfigValue(String value) {
        return fromValue(value);
    }

    /**
     * 根据 code 反序列化为枚举实例（委托 fromValue）。
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 null
     */
    @JsonCreator
    public static AgentCategory fromCode(String code) {
        return fromValue(code);
    }

    /**
     * 判断给定字符串是否匹配此枚举值
     */
    public boolean matches(String value) {
        return this.code.equalsIgnoreCase(value);
    }

    /** 是否为人工节点 */
    public boolean isHuman() {
        return this == HUMAN;
    }

    /** 是否为AI节点 */
    public boolean isAi() {
        return this == LLM_AGENT || this == AI_AGENT;
    }
}
