package net.ooder.scene.todo;

/**
 * 待办任务状态枚举
 *
 * <p>定义待办任务的完整生命周期状态。</p>
 *
 * <h3>状态流转：</h3>
 * <pre>
 * CREATED → ASSIGNED → ACCEPTED → IN_PROGRESS → COMPLETED
 *                  ↘ REJECTED                ↘ EXPIRED
 *                                            ↘ CANCELLED
 * </pre>
 *
 * @author SE Team
 * @since 2.5.0
 */
public enum TodoStatus {

    CREATED("created", "已创建"),
    ASSIGNED("assigned", "已分配"),
    ACCEPTED("accepted", "已接受"),
    REJECTED("rejected", "已拒绝"),
    IN_PROGRESS("in_progress", "进行中"),
    COMPLETED("completed", "已完成"),
    EXPIRED("expired", "已过期"),
    CANCELLED("cancelled", "已取消");

    private final String code;
    private final String displayName;

    TodoStatus(String code, String displayName) {
        this.code = code;
        this.displayName = displayName;
    }

    public String getCode() {
        return code;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static TodoStatus fromCode(String code) {
        if (code == null) {
            return null;
        }
        for (TodoStatus status : values()) {
            if (status.code.equals(code)) {
                return status;
            }
        }
        return null;
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == REJECTED || this == EXPIRED || this == CANCELLED;
    }

    /**
     * 是否可以接受（从 ASSIGNED 状态）
     */
    public boolean canAccept() {
        return this == ASSIGNED;
    }

    /**
     * 是否可以拒绝（从 CREATED 或 ASSIGNED 状态）
     */
    public boolean canReject() {
        return this == CREATED || this == ASSIGNED;
    }

    /**
     * 是否可以完成（从 ACCEPTED 或 IN_PROGRESS 状态）
     */
    public boolean canComplete() {
        return this == ACCEPTED || this == IN_PROGRESS;
    }

    /**
     * 是否可以审批（从 ASSIGNED 状态，审批通过 → ACCEPTED，审批拒绝 → REJECTED）
     */
    public boolean canApprove() {
        return this == ASSIGNED;
    }
}
