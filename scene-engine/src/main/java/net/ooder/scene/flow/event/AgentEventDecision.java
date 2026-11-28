package net.ooder.scene.flow.event;

import java.util.HashMap;
import java.util.Map;

/**
 * 事件决策 — AGENT_EVENT收到事件/超时/错误后的决策结果
 *
 * <p>三种决策：</p>
 * <ul>
 *   <li>RESUME — 事件满足条件，resumeActivity推进流程</li>
 *   <li>SKIP — 事件不满足条件或超时，跳过当前活动继续</li>
 *   <li>RETRY_WAIT — 事件不满足但可重试，继续等待</li>
 * </ul>
 */
public class AgentEventDecision {

    public enum Type {
        RESUME, SKIP, RETRY_WAIT, FAIL
    }

    private final Type type;
    private final Map<String, Object> contextUpdates;
    private final String reason;

    private AgentEventDecision(Type type, Map<String, Object> contextUpdates, String reason) {
        this.type = type;
        this.contextUpdates = contextUpdates != null ? contextUpdates : new HashMap<>();
        this.reason = reason;
    }

    /** RESUME: 事件满足条件，resumeActivity推进流程 */
    public static AgentEventDecision resume(Map<String, Object> contextUpdates) {
        return new AgentEventDecision(Type.RESUME, contextUpdates, "Event matched, resuming activity");
    }

    /** SKIP: 跳过当前活动继续 */
    public static AgentEventDecision skip() {
        return new AgentEventDecision(Type.SKIP, null, "Event skipped");
    }

    /** SKIP: 带原因的跳过 */
    public static AgentEventDecision skip(String reason) {
        return new AgentEventDecision(Type.SKIP, null, reason);
    }

    /** RETRY_WAIT: 继续等待（事件不满足但可重试） */
    public static AgentEventDecision retryWait(String reason) {
        return new AgentEventDecision(Type.RETRY_WAIT, null, reason);
    }

    /** FAIL: 事件处理失败，终止流程 */
    public static AgentEventDecision fail(String reason) {
        return new AgentEventDecision(Type.FAIL, null, reason);
    }

    /** 从HookAction转换 */
    public static AgentEventDecision fromHookAction(AgentEventConfig.HookAction action, 
                                                     Map<String, Object> contextUpdates, 
                                                     String reason) {
        switch (action) {
            case RESUME: return resume(contextUpdates);
            case SKIP: return skip(reason);
            case RETRY_WAIT: return retryWait(reason);
            case FAIL: return fail(reason);
            default: return resume(contextUpdates);
        }
    }

    public Type getType() { return type; }
    public Map<String, Object> getContextUpdates() { return contextUpdates; }
    public String getReason() { return reason; }

    public boolean isResume() { return type == Type.RESUME; }
    public boolean isSkip() { return type == Type.SKIP; }
    public boolean isRetryWait() { return type == Type.RETRY_WAIT; }
    public boolean isFail() { return type == Type.FAIL; }

    @Override
    public String toString() {
        return "AgentEventDecision{type=" + type + ", reason='" + reason + "', updates=" + contextUpdates.keySet() + "}";
    }
}
