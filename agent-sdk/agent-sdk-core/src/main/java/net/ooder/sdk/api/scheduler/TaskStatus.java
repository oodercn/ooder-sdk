package net.ooder.sdk.api.scheduler;

/**
 * Task Status Enum
 *
 * @author ooder Team
 * @since 2.3
 */
public enum TaskStatus {
    PENDING,
    SCHEDULED,
    RUNNING,
    PAUSED,
    COMPLETED,
    CANCELLED,
    FAILED,
    TIMED_OUT,
    HUNG;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == FAILED || this == TIMED_OUT || this == HUNG;
    }

    public boolean isActive() {
        return this == PENDING || this == SCHEDULED || this == RUNNING || this == PAUSED;
    }
}
