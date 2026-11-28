package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 流程路由类型枚举。
 *
 * <p>用于标识网关的路由策略，包括顺序、排他、并行、包容四种基本类型。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum RouteType implements TypedEnum {

    SEQUENCE("SEQUENCE", "顺序路由", "按顺序执行，无条件判断"),
    XOR("XOR", "排他路由", "排他选择，仅一条出边被执行"),
    AND("AND", "并行路由", "并行执行，所有出边同时触发"),
    OR("OR", "包容路由", "条件并行，满足条件的出边同时执行");

    private final String code;
    private final String label;
    private final String description;

    RouteType(String code, String label, String description) {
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
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #SEQUENCE}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 SEQUENCE
     */
    @JsonCreator
    public static RouteType fromCode(String code) {
        if (code == null) {
            return SEQUENCE;
        }
        for (RouteType value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return SEQUENCE;
    }
}
