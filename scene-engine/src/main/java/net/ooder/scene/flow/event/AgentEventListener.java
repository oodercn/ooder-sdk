package net.ooder.scene.flow.event;

import java.util.Map;

/**
 * Agent事件监听器 — 用于将Agent事件分发到外部系统（如SSE推送）。
 *
 * <p>当AgentEventBridge匹配到A2A消息或定时触发事件时，通过此接口通知外部监听器。
 * 典型实现：BpmEventToSseBridge 将事件转发到 FlowEventPublisher → 前端SSE。</p>
 *
 * <h3>事件类型：</h3>
 * <ul>
 *   <li>SUBSCRIPTION_REGISTERED — 事件订阅注册</li>
 *   <li>SUBSCRIPTION_UNREGISTERED — 事件订阅注销</li>
 *   <li>EVENT_MATCHED — A2A消息匹配成功</li>
 *   <li>EVENT_TIMED_OUT — 事件超时</li>
 *   <li>TIMER_TRIGGERED — 定时触发</li>
 *   <li>EVENT_DISPATCHED — 事件已派发到远程Agent</li>
 *   <li>REMOTE_RESULT_RECEIVED — 远程Agent执行结果返回</li>
 * </ul>
 */
public interface AgentEventListener {

    /**
     * 处理Agent事件
     *
     * @param eventType  事件类型
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @param eventData     事件数据
     */
    void onAgentEvent(String eventType, String processInstId, String activityId, Map<String, Object> eventData);
}