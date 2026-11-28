package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 知识作用域枚举 — 替代 ActivityExtensionConfig.knowledgeScope 的字符串硬编码。
 *
 * <p>对应 ActivityExtensionConfig 中 knowledgeScope 字段的合法值。</p>
 * <p>aiserver/scene-engine 共享的权威定义。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
public enum KnowledgeScope implements TypedEnum {

    /** 项目级 — 项目范围内共享知识 */
    PROJECT("project", "项目级", "项目范围内共享知识"),
    /** 全局级 — 全局范围内共享知识 */
    GLOBAL("global", "全局级", "全局范围内共享知识"),
    /** 会话级 — 会话范围内专属知识 */
    SESSION("session", "会话级", "会话范围内专属知识"),
    /** 活动级 — 活动范围内专属知识 */
    ACTIVITY("activity", "活动级", "活动范围内专属知识");

    private final String code;
    private final String label;
    private final String description;

    KnowledgeScope(String code, String label, String description) {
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
    public static KnowledgeScope fromConfigValue(String value) {
        if (value == null) return null;
        for (KnowledgeScope ks : values()) {
            if (ks.code.equalsIgnoreCase(value) || ks.name().equalsIgnoreCase(value)) {
                return ks;
            }
        }
        return null;
    }

    /** 从 config Map 的字符串值解析枚举，无法匹配时返回默认值 */
    public static KnowledgeScope fromConfigValue(String value, KnowledgeScope defaultValue) {
        KnowledgeScope result = fromConfigValue(value);
        return result != null ? result : defaultValue;
    }

    /**
     * 根据 code 反序列化为枚举实例（委托 fromConfigValue）。
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 null
     */
    @JsonCreator
    public static KnowledgeScope fromCode(String code) {
        return fromConfigValue(code);
    }

    /**
     * 根据 code 反序列化为枚举实例，带默认值。
     *
     * @param code 枚举编码
     * @param defaultValue 默认值
     * @return 匹配的枚举实例；找不到时返回默认值
     */
    public static KnowledgeScope fromCode(String code, KnowledgeScope defaultValue) {
        return fromConfigValue(code, defaultValue);
    }
}
