package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 权限组组合策略枚举。
 *
 * <p>用于 process-rightGroups 面板，定义多个权限组之间的逻辑组合方式，
 * 支持任一满足、全部满足、多数满足三种策略。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum RightGroupStrategy implements TypedEnum {

    ANY("ANY", "任一满足", "任一权限组满足即可执行"),
    ALL("ALL", "全部满足", "所有权限组都需满足"),
    MAJORITY("MAJORITY", "多数满足", "多数权限组满足即可执行");

    private final String code;
    private final String label;
    private final String description;

    RightGroupStrategy(String code, String label, String description) {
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
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #ANY}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 ANY
     */
    @JsonCreator
    public static RightGroupStrategy fromCode(String code) {
        if (code == null) {
            return ANY;
        }
        for (RightGroupStrategy value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return ANY;
    }
}
