package net.ooder.scene.workflow;

import net.ooder.bpm.enums.ProcessStatus;

/**
 * 工作流状态枚举
 *
 * <p>委托给 {@link ProcessStatus} 统一枚举，保留此类仅用于向后兼容。</p>
 *
 * @author SE Team
 * @version 3.1.0
 * @since 3.1.0
 */
public enum WorkflowStatus {
    /** 草稿 */
    DRAFT,
    /** 激活 */
    ACTIVE,
    /** 暂停 */
    PAUSED,
    /** 执行中 */
    RUNNING,
    /** 已完成 */
    COMPLETED,
    /** 已取消 */
    CANCELLED,
    /** 错误 */
    ERROR,
    /** 已归档 */
    ARCHIVED;

    /**
     * 转换为统一流程状态枚举
     */
    public ProcessStatus toProcessStatus() {
        switch (this) {
            case DRAFT: return ProcessStatus.CREATED;
            case ACTIVE: return ProcessStatus.PENDING;
            case PAUSED: return ProcessStatus.PAUSED;
            case RUNNING: return ProcessStatus.RUNNING;
            case COMPLETED: return ProcessStatus.COMPLETED;
            case CANCELLED: return ProcessStatus.CANCELLED;
            case ERROR: return ProcessStatus.ERROR;
            case ARCHIVED: return ProcessStatus.ARCHIVED;
            default: return ProcessStatus.CREATED;
        }
    }
}