package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 会话/协作状态枚举 — 统一权威定义（引擎+设计器共用）。
 *
 * <p>替代散落的"active"/"approved"/"running"/"completed"/"failed"/"paused"等小写字符串比较</p>
 *
 * @author Ooder Team
 * @version 2.5
 * @since Phase2B
 */
public enum SessionStatus implements TypedEnum {

    ACTIVE("active", "活跃", "会话活跃/运行中"),
    APPROVED("approved", "已审批", "会话已通过审批"),
    RUNNING("running", "运行中", "会话正在运行"),
    COMPLETED("completed", "已完成", "会话已完成"),
    FAILED("failed", "已失败", "会话执行失败"),
    PAUSED("paused", "已暂停", "会话暂停等待"),
    INACTIVE("inactive", "未激活", "会话未激活/已过期");

    private final String code;
    private final String label;
    private final String description;

    SessionStatus(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() { return code; }

    @Override
    public String getLabel() { return label; }

    @Override
    public String getDescription() { return description; }

    /**
     * 从code获取枚举（大小写不敏感）
     */
    @JsonCreator
    public static SessionStatus fromCode(String code) {
        if (code == null) return null;
        for (SessionStatus s : values()) {
            if (s.code.equalsIgnoreCase(code)) return s;
        }
        return null;
    }

    /**
     * 从value获取枚举（同fromCode，保持命名一致性）
     */
    public static SessionStatus fromValue(String value) {
        return fromCode(value);
    }

    /**
     * 判断给定字符串是否匹配此枚举值
     */
    public boolean matches(String value) {
        return this.code.equalsIgnoreCase(value);
    }

    /** 是否为活跃状态 */
    public boolean isActive() {
        return this == ACTIVE || this == RUNNING || this == APPROVED;
    }
}
