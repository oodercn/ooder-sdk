package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 节点实现方式枚举。
 *
 * <p>用于标识流程节点的执行实现类型，包括无实现、服务调用、脚本执行、
 * 大语言模型调用、Agent 执行五种模式。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum Implementation implements TypedEnum {

    IMPL_NO("IMPL_NO", "无实现", "纯占位节点，无执行逻辑"),
    IMPL_SERVICE("IMPL_SERVICE", "服务实现", "调用外部服务/REST API"),
    IMPL_SCRIPT("IMPL_SCRIPT", "脚本实现", "执行脚本代码"),
    IMPL_LLM("IMPL_LLM", "LLM实现", "调用大语言模型"),
    IMPL_AGENT("IMPL_AGENT", "Agent实现", "执行Agent任务(含工具调用)");

    private final String code;
    private final String label;
    private final String description;

    Implementation(String code, String label, String description) {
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
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #IMPL_NO}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 IMPL_NO
     */
    @JsonCreator
    public static Implementation fromCode(String code) {
        if (code == null) {
            return IMPL_NO;
        }
        for (Implementation value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return IMPL_NO;
    }
}
