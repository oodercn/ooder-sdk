package net.ooder.bpm.enums;

/**
 * 活动状态 - 统一枚举。
 *
 * <p>合并 agent-sdk/llm-sdk/ActivityStatus、ooder-common-client/ActivityStatus、
 * ooder-common-client/ActivityInstStatus 以及 scene-engine 中多处重复定义。</p>
 *
 * <p>此枚举为所有模块共享的权威定义，任何模块不得再自行定义活动状态枚举。</p>
 */
public enum ActivityStatus {

    // === 基础状态 ===
    PENDING("PENDING", "待处理", "等待执行"),
    RUNNING("RUNNING", "运行中", "正在执行"),
    COMPLETED("COMPLETED", "已完成", "执行完成"),
    FAILED("FAILED", "失败", "执行失败"),
    CANCELLED("CANCELLED", "已取消", "被取消"),
    SKIPPED("SKIPPED", "已跳过", "跳过执行"),

    // === 暂停/挂起 ===
    SUSPENDED("SUSPENDED", "已挂起", "挂起中（HUMAN收回/退回等待）"),
    PAUSED("PAUSED", "已暂停", "暂停中（HUMAN确认/事件等待）"),

    // === 特殊 ===
    WITHDRAWN("WITHDRAWN", "已收回", "HUMAN收回操作"),
    RETURNED("RETURNED", "已退回", "HUMAN退回操作"),
    EVENT_WAITING("EVENT_WAITING", "事件等待中", "AGENT_EVENT专用"),
    WAITING_MERGE("WAITING_MERGE", "等待汇聚", "等待分裂分支汇聚"),
    ARCHIVED("ARCHIVED", "已归档", "已归档"),

    // === 兼容值（来自旧枚举） ===
    START("START", "启动", "流程/活动启动"),
    ACTIVE("ACTIVE", "激活", "激活状态"),
    INACTIVE("INACTIVE", "未激活", "未激活状态");

    private final String code;
    private final String label;
    private final String description;

    ActivityStatus(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }
    public String getDescription() { return description; }

    /**
     * 是否为终态（已完成/失败/取消/归档/跳过）
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED
            || this == ARCHIVED || this == SKIPPED;
    }

    /**
     * 是否为活跃态（运行中/待处理/激活/启动）
     */
    public boolean isActive() {
        return this == RUNNING || this == PENDING || this == ACTIVE || this == START;
    }

    /**
     * 从字符串值获取枚举（大小写不敏感）
     */
    public static ActivityStatus fromValue(String value) {
        if (value == null) return null;
        try {
            return valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // === 兼容旧枚举API（agent-sdk/llm-sdk 与 ooder-common-client 的 ActivityStatus） ===

    /** 兼容旧API：fromCode == fromValue */
    public static ActivityStatus fromCode(String code) { return fromValue(code); }

    /** 兼容旧API：fromConfigValue == fromValue */
    public static ActivityStatus fromConfigValue(String value) { return fromValue(value); }

    /** 兼容旧API：getValue == getCode */
    public String getValue() { return code; }

    /**
     * 判断给定字符串是否匹配此枚举值
     */
    public boolean matches(String value) {
        return this.code.equalsIgnoreCase(value);
    }

    @Override
    public String toString() {
        return code;
    }
}