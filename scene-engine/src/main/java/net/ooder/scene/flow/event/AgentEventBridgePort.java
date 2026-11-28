package net.ooder.scene.flow.event;

import java.util.Map;

/**
 * A2A 事件桥端口。
 *
 * <p>场景内核只依赖本接口；具体 A2A 实现由 {@code scene-adapter-a2a} 提供。
 * 这样 {@code SkillFlowEngine} 不再直接依赖 {@code AgentEventBridge} 及其 A2A 类型。</p>
 */
public interface AgentEventBridgePort {

    /**
     * 注册事件订阅。
     */
    String registerSubscription(String processInstId, String activityId, AgentEventConfig config);

    /**
     * 注册带区分符的事件订阅（同一活动多订阅）。
     */
    String registerSubscription(String processInstId, String activityId, String discriminator, AgentEventConfig config);

    /**
     * 注销单个活动的事件订阅。
     *
     * @param processInstId 流程实例 ID
     * @param activityId    活动 ID
     */
    void unregisterSubscription(String processInstId, String activityId);

    /**
     * 清理某个流程实例上注册的事件订阅。
     *
     * @param processInstId 流程实例 ID
     */
    void cleanupProcessSubscriptions(String processInstId);

    /**
     * 发布事件，触发订阅了该事件类型的 AGENT_EVENT 活动。
     *
     * @param processInstId 发布者流程实例 ID
     * @param eventType     事件类型
     * @param eventData     事件数据
     */
    void publishEvent(String processInstId, String eventType, Map<String, Object> eventData);
}
