package net.ooder.scene.workflow;

import net.ooder.bpm.enums.ActivityStatus;

/**
 * 工作流步骤状态枚举
 *
 * <p>委托给 {@link ActivityStatus} 统一枚举，保留此类仅用于向后兼容。</p>
 *
 * @author SE Team
 * @version 3.1.0
 * @since 3.1.0
 */
public enum WorkflowStepStatus {
    /** 等待中 */
    PENDING,
    /** 执行中 */
    RUNNING,
    /** 已暂停（等待人工确认） */
    PAUSED,
    /** 已完成 */
    COMPLETED,
    /** 失败 */
    FAILED,
    /** 已跳过 */
    SKIPPED,
    /** 已取消 */
    CANCELLED;

    /**
     * 转换为统一活动状态枚举
     */
    public ActivityStatus toActivityStatus() {
        switch (this) {
            case PENDING: return ActivityStatus.PENDING;
            case RUNNING: return ActivityStatus.RUNNING;
            case PAUSED: return ActivityStatus.PAUSED;
            case COMPLETED: return ActivityStatus.COMPLETED;
            case FAILED: return ActivityStatus.FAILED;
            case SKIPPED: return ActivityStatus.SKIPPED;
            case CANCELLED: return ActivityStatus.CANCELLED;
            default: return ActivityStatus.PENDING;
        }
    }
}