package net.ooder.scene.todo;

/**
 * Todo子状态枚举
 * 
 * <p>扩展BPM/Agent任务的状态语义，与主状态(TodoStatus)配合使用。</p>
 * <p>主状态对齐前端8态，子状态扩展BPM ActivityInst和AgentTask的语义。</p>
 */
public enum TodoSubStatus {
    PENDING,      // 排队前
    QUEUED,       // 排队中
    PAUSED,       // 暂停(映射到IN_PROGRESS+PAUSED)
    RETRYING,     // 重试中
    TIMEOUT,      // 超时(映射到EXPIRED+TIMEOUT)
    FAILED,       // 失败(映射到CANCELLED+FAILED)
    NOT_STARTED,  // BPM活动未启动
    RUNNING;      // BPM运行中
    
    public static TodoSubStatus fromBpmState(String bpmState) {
        if (bpmState == null) return null;
        switch (bpmState.toUpperCase()) {
            case "NOT_STARTED": return NOT_STARTED;
            case "RUNNING": return RUNNING;
            case "SUSPENDED": return PAUSED;
            case "TERMINATED": return FAILED;
            default: return null;
        }
    }
}
