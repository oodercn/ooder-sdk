package net.ooder.scene.flow.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Agent事件回调钩子接口
 *
 * <p>AGENT_EVENT活动在关键生命周期节点触发钩子回调，允许自定义事件处理逻辑。</p>
 * <p>所有方法都有默认实现，99%的AGENT_EVENT节点只需配置eventType+matchCondition即可。</p>
 *
 * <h3>生命周期：</h3>
 * <pre>
 *   onRegistered → onMatched → onEvent → onComplete
 *                           ↘ onTimeout
 *                           ↘ onError
 * </pre>
 */
public interface AgentEventHook {

    /**
     * 事件注册完成回调 — 可用于向前端推送等待状态
     *
     * @param ctx 事件上下文（包含processInstId, activityId, config）
     */
    default void onRegistered(AgentEventContext ctx) {}

    /**
     * 事件匹配回调 — 可用于日志/SSE推送
     *
     * @param ctx 事件上下文
     * @param subscriberCount 匹配到的订阅者数量
     */
    default void onMatched(AgentEventContext ctx, int subscriberCount) {}

    /**
     * 事件接收回调 — 核心钩子，决定流程走向
     *
     * <p>默认实现根据AgentEventConfig的hooks.onEvent配置决策：</p>
     * <ul>
     *   <li>RESUME → 匹配条件通过时resumeActivity</li>
     *   <li>SKIP → 跳过</li>
     *   <li>RETRY_WAIT → 条件不满足但可重试</li>
     * </ul>
     *
     * @param ctx 事件上下文
     * @param eventData 事件数据
     * @return 决策结果
     */
    default AgentEventDecision onEvent(AgentEventContext ctx, Map<String, Object> eventData) {
        AgentEventConfig config = ctx.getConfig();

        // 条件匹配
        if (!config.matchesCondition(eventData)) {
            if (ctx.canRetry()) {
                return AgentEventDecision.retryWait("Condition not met: " + config.getMatchCondition());
            }
            return AgentEventDecision.fromHookAction(config.getOnError(), null,
                "Condition not met and no retry: " + config.getMatchCondition());
        }

        // 条件匹配，映射数据到上下文
        Map<String, Object> contextUpdates = config.mapToContext(eventData);
        contextUpdates.put("eventReceived", true);
        contextUpdates.put("eventTimestamp", System.currentTimeMillis());

        return AgentEventDecision.fromHookAction(config.getOnEvent(), contextUpdates,
            "Event matched: " + config.getEventType());
    }

    /**
     * 超时回调 — 决定超时后的策略
     *
     * <p>默认实现根据AgentEventConfig的hooks.onTimeout配置决策。</p>
     */
    default AgentEventDecision onTimeout(AgentEventContext ctx) {
        AgentEventConfig config = ctx.getConfig();
        if (config.getTimeoutPolicy() == AgentEventConfig.TimeoutPolicy.RETRY && ctx.canRetry()) {
            return AgentEventDecision.retryWait("Timeout, retrying (" + ctx.getRetryCount() + "/" + config.getMaxRetry() + ")");
        }
        return AgentEventDecision.fromHookAction(config.getOnTimeout(), null, "Event timeout: " + config.getEventType());
    }

    /**
     * 错误回调
     *
     * <p>默认实现根据AgentEventConfig的hooks.onError配置决策。</p>
     */
    default AgentEventDecision onError(AgentEventContext ctx, Exception error) {
        return AgentEventDecision.fromHookAction(ctx.getConfig().getOnError(), null,
            "Event error: " + error.getMessage());
    }

    /**
     * 事件上下文 — 提供给钩子的运行时信息
     */
    class AgentEventContext {
        private final String processInstId;
        private final String activityId;
        private final AgentEventConfig config;
        private int retryCount;

        /** ★ 生命周期时间戳记录 — 记录每个阶段触发的时刻，供SSE推送到前端渲染hookTimeline */
        private final Map<String, Long> lifecycleTimestamps = new LinkedHashMap<>();

        public AgentEventContext(String processInstId, String activityId, AgentEventConfig config) {
            this.processInstId = processInstId;
            this.activityId = activityId;
            this.config = config;
        }

        public String getProcessInstId() { return processInstId; }
        public String getActivityId() { return activityId; }
        public AgentEventConfig getConfig() { return config; }
        public int getRetryCount() { return retryCount; }
        public boolean canRetry() { return retryCount < config.getMaxRetry(); }
        public void incrementRetry() { retryCount++; }

        /** ★ 标记生命周期阶段（onRegistered/onMatched/onEvent/onComplete/onTimeout/onError） */
        public void markLifecycleStage(String stage) {
            lifecycleTimestamps.put(stage, System.currentTimeMillis());
        }

        /** ★ 获取所有生命周期时间戳 */
        public Map<String, Long> getLifecycleTimestamps() {
            return lifecycleTimestamps;
        }

        /** ★ 获取当前所在的生命周期阶段 */
        public String getCurrentStage() {
            if (lifecycleTimestamps.isEmpty()) return null;
            String last = null;
            for (String k : lifecycleTimestamps.keySet()) last = k;
            return last;
        }
    }
}
