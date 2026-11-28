package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 执行器类型枚举 — 替代 ActivityExtensionConfig.executorType 的字符串硬编码。
 *
 * <p>对应 ActivityExtensionConfig 中 executorType 字段的合法值。</p>
 * <p>aiserver/scene-engine 共享的权威定义。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
public enum ExecutorType implements TypedEnum {

    /** 同步执行 — 本地同步执行 */
    SYNC("local", "同步执行", "本地同步执行"),
    /** 异步执行 — 远程异步执行 */
    ASYNC("remote", "异步执行", "远程异步执行"),
    /** 流式执行 — 委托流式执行 */
    STREAM("delegate", "流式执行", "委托流式执行");

    private final String code;
    private final String label;
    private final String description;

    ExecutorType(String code, String label, String description) {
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
    public static ExecutorType fromConfigValue(String value) {
        if (value == null) return null;
        for (ExecutorType et : values()) {
            if (et.code.equalsIgnoreCase(value) || et.name().equalsIgnoreCase(value)) {
                return et;
            }
        }
        return null;
    }

    /** 从 config Map 的字符串值解析枚举，无法匹配时返回默认值 */
    public static ExecutorType fromConfigValue(String value, ExecutorType defaultValue) {
        ExecutorType result = fromConfigValue(value);
        return result != null ? result : defaultValue;
    }

    /**
     * 根据 code 反序列化为枚举实例（委托 fromConfigValue）。
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 null
     */
    @JsonCreator
    public static ExecutorType fromCode(String code) {
        return fromConfigValue(code);
    }

    /**
     * 根据 code 反序列化为枚举实例，带默认值。
     *
     * @param code 枚举编码
     * @param defaultValue 默认值
     * @return 匹配的枚举实例；找不到时返回默认值
     */
    public static ExecutorType fromCode(String code, ExecutorType defaultValue) {
        return fromConfigValue(code, defaultValue);
    }
}
