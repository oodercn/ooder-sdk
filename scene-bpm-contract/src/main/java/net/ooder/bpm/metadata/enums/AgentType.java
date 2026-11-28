package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Agent 类型枚举 — 替代 ActivityExtensionConfig.agentType 的字符串硬编码。
 *
 * <p>对应 ActivityExtensionConfig 中 agentType 字段的合法值。</p>
 * <p>aiserver/scene-engine 共享的权威定义。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
public enum AgentType implements TypedEnum {

    /** LLM代理 — 由大模型驱动的智能代理 */
    LLM_AGENT("llm", "LLM代理", "大模型驱动的智能代理"),
    /** 人工代理 — 人工交互节点代理 */
    HUMAN_AGENT("human", "人工代理", "人工交互节点代理"),
    /** 路由代理 — 消息路由和条件分发 */
    ROUTE_AGENT("route", "路由代理", "消息路由和条件分发"),
    /** MCP代理 — MCP协议工具调用代理 */
    MCP_AGENT("mcp", "MCP代理", "MCP协议工具调用代理"),
    /** 协调代理 — 多Agent协调和审批 */
    COORDINATOR("coordinator", "协调代理", "多Agent协调和审批"),
    /** 技能代理 — 技能执行代理 */
    SKILL_AGENT("skill", "技能代理", "技能执行代理");

    private final String code;
    private final String label;
    private final String description;

    AgentType(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    /** 获取序列化到 config Map 中的字符串值（兼容旧接口） */
    public String getConfigValue() {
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

    /** 从 config Map 的字符串值解析枚举，无法匹配时返回 null */
    public static AgentType fromConfigValue(String value) {
        if (value == null) return null;
        for (AgentType at : values()) {
            if (at.code.equalsIgnoreCase(value) || at.name().equalsIgnoreCase(value)) {
                return at;
            }
        }
        return null;
    }

    /** 从 config Map 的字符串值解析枚举，无法匹配时返回默认值 */
    public static AgentType fromConfigValue(String value, AgentType defaultValue) {
        AgentType result = fromConfigValue(value);
        return result != null ? result : defaultValue;
    }

    /**
     * 根据 code 反序列化为枚举实例（委托 fromConfigValue）。
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 null
     */
    @JsonCreator
    public static AgentType fromCode(String code) {
        return fromConfigValue(code);
    }

    /**
     * 根据 code 反序列化为枚举实例，带默认值。
     *
     * @param code 枚举编码
     * @param defaultValue 默认值
     * @return 匹配的枚举实例；找不到时返回默认值
     */
    public static AgentType fromCode(String code, AgentType defaultValue) {
        return fromConfigValue(code, defaultValue);
    }
}
