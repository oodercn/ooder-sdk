package net.ooder.scene.flow.event;

import java.util.Map;
import java.util.concurrent.ScheduledFuture;

/**
 * 事件订阅模型 — 记录一个AGENT_EVENT活动的订阅信息
 */
public class EventSubscription {

    private final String processInstId;
    private final String activityId;
    private final AgentEventConfig config;
    private final long createdAt;
    private int retryCount = 0;
    private long lastEventTime;

    /** ★ P2-a: 定时触发任务的句柄（仅 timerType != NONE 时非空），用于取消订阅时取消调度 */
    private transient ScheduledFuture<?> timerFuture;

    public EventSubscription(String processInstId, String activityId, AgentEventConfig config) {
        this.processInstId = processInstId;
        this.activityId = activityId;
        this.config = config;
        this.createdAt = System.currentTimeMillis();
    }

    /** 唯一标识 */
    public String getKey() {
        return processInstId + ":" + activityId;
    }

    /** 是否超时 */
    public boolean isTimedOut() {
        return System.currentTimeMillis() - createdAt > config.getTimeout();
    }

    /** 是否可重试 */
    public boolean canRetry() {
        return retryCount < config.getMaxRetry();
    }

    /** 增加重试计数 */
    public void incrementRetry() {
        this.retryCount++;
        this.lastEventTime = System.currentTimeMillis();
    }

    /** 检查A2A消息是否匹配此订阅 */
    @SuppressWarnings("unchecked")
    public boolean matchesMessage(Map<String, Object> messageHeaders, Object payload) {
        // 检查事件类型
        String msgEventType = messageHeaders != null ? (String) messageHeaders.get("eventType") : null;
        if (config.getEventType() != null && !config.getEventType().equals(msgEventType)) {
            return false;
        }

        // 检查受众匹配
        switch (config.getAudienceType()) {
            case SAME_PROCESS:
                String msgProcessInstId = messageHeaders != null ? (String) messageHeaders.get("processInstId") : null;
                if (!processInstId.equals(msgProcessInstId)) return false;
                break;
            case SCENE_GROUP:
                String msgSceneGroupId = messageHeaders != null ? (String) messageHeaders.get("sceneGroupId") : null;
                if (!config.getSceneGroupId().equals(msgSceneGroupId)) return false;
                break;
            case CAPABILITY:
                // Capability匹配由A2ARoutingRule处理，此处放行
                break;
            case AGENT:
                // Agent匹配由A2A路由处理
                break;
            case BROADCAST:
                // 广播模式，始终匹配
                break;
        }

        // 检查匹配条件
        if (payload instanceof Map) {
            return config.matchesCondition((Map<String, Object>) payload);
        }
        return config.getMatchCondition() == null || config.getMatchCondition().isEmpty();
    }

    public String getProcessInstId() { return processInstId; }
    public String getActivityId() { return activityId; }
    public AgentEventConfig getConfig() { return config; }
    public long getCreatedAt() { return createdAt; }
    public int getRetryCount() { return retryCount; }
    public long getLastEventTime() { return lastEventTime; }

    /** ★ P2-a: 获取定时触发任务句柄 */
    public ScheduledFuture<?> getTimerFuture() { return timerFuture; }
    /** ★ P2-a: 设置定时触发任务句柄 */
    public void setTimerFuture(ScheduledFuture<?> timerFuture) { this.timerFuture = timerFuture; }
}
