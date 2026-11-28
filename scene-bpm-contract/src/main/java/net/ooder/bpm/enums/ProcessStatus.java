package net.ooder.bpm.enums;

/**
 * 流程状态 - 统一枚举。
 *
 * <p>合并 scene-engine 中多处重复的 ProcessStatus 定义：
 * ProcessInstance.ProcessStatus、ActivationProcess.ProcessStatus、WorkflowStatus。</p>
 *
 * <p>此枚举为所有模块共享的权威定义，任何模块不得再自行定义流程状态枚举。</p>
 */
public enum ProcessStatus {

    CREATED("CREATED", "已创建", "已创建/草稿"),
    PENDING("PENDING", "待执行", "等待执行"),
    RUNNING("RUNNING", "执行中", "正在执行"),
    PAUSED("PAUSED", "已暂停", "暂停中"),
    SUSPENDED("SUSPENDED", "已挂起", "挂起中"),
    COMPLETED("COMPLETED", "已完成", "正常完成"),
    FAILED("FAILED", "失败", "执行失败"),
    CANCELLED("CANCELLED", "已取消", "人工取消"),
    ARCHIVED("ARCHIVED", "已归档", "已归档"),
    ERROR("ERROR", "错误", "错误状态");

    private final String code;
    private final String label;
    private final String description;

    ProcessStatus(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    public String getCode() { return code; }
    public String getLabel() { return label; }
    public String getDescription() { return description; }

    /**
     * 是否为终态（已完成/失败/取消/归档）
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED || this == ARCHIVED;
    }

    /**
     * 是否为活跃态（运行中/待执行/已创建）
     */
    public boolean isActive() {
        return this == RUNNING || this == PENDING || this == CREATED;
    }

    /**
     * 从字符串值获取枚举（大小写不敏感）
     */
    public static ProcessStatus fromValue(String value) {
        if (value == null) return null;
        try {
            return valueOf(value.toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return code;
    }
}