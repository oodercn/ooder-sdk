package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 时长单位枚举。
 *
 * <p>用于标识时间跨度的单位，code 采用 ISO 8601 duration 单字母表示法
 * （D=天，H=小时，m=分钟，s=秒）。</p>
 *
 * @author AI Assistant
 * @version 1.0
 * @since 2026-07-14
 */
public enum DurationUnit implements TypedEnum {

    DAYS("D", "天", "天"),
    HOURS("H", "小时", "小时"),
    MINUTES("m", "分钟", "分钟"),
    SECONDS("s", "秒", "秒");

    private final String code;
    private final String label;
    private final String description;

    DurationUnit(String code, String label, String description) {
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
     * <p>当 code 无法匹配任何枚举值时，返回默认值 {@link #MINUTES}。</p>
     *
     * @param code 枚举编码
     * @return 匹配的枚举实例；找不到时返回 MINUTES
     */
    @JsonCreator
    public static DurationUnit fromCode(String code) {
        if (code == null) {
            return MINUTES;
        }
        for (DurationUnit value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return MINUTES;
    }
}
