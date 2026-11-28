package net.ooder.a2a;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * A2A 协议服务接口
 *
 * <p>提供 Agent 到 Agent 的通信能力。</p>
 *
 * <h3>核心功能：</h3>
 * <ul>
 *   <li>消息发送 - 支持 A2A 消息发送</li>
 *   <li>请求响应 - 支持请求-响应模式</li>
 *   <li>对话管理 - 支持多 Agent 对话</li>
 *   <li>消息路由 - 支持基于规则的消息路由</li>
 *   <li>协议转换 - 支持南向协议转换</li>
 * </ul>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public interface A2AProtocolService {

    String sendMessage(A2AMessage message);

    CompletableFuture<A2AResponse> sendRequest(A2ARequest request);

    void registerHandler(String agentId, A2AMessageHandler handler);

    void unregisterHandler(String agentId);

    A2AConversation createConversation(String sceneGroupId, List<String> agentIds);

    A2AConversation getConversation(String conversationId);

    void addToConversation(String conversationId, String agentId);

    void removeFromConversation(String conversationId, String agentId);

    void sendToConversation(String conversationId, A2AMessage message);

    List<A2AMessage> getConversationHistory(String conversationId);

    void addRoutingRule(A2ARoutingRule rule);

    void removeRoutingRule(String ruleId);

    List<A2ARoutingRule> getRoutingRules();

    String route(A2AMessage message);

    void broadcast(String sceneGroupId, A2AMessage message);

    /**
     * ★ C′(2026-09-11) 组播并返回**发布结果**（是否成功写入 L1 发送队列）。
     *
     * <p>存在意义：L4 接入层（如 studio 的并行协同编排、A2A 记录发布）此前**各自 new 一个
     * MqttEventTransport 客户端**（clientId 后缀 {@code -par}/{@code -pub}），造成同一进程内
     * 3~4 套 MQTT 连接与不一致的信封。收敛后统一走本方法复用 L2 传输；相比
     * {@link #broadcast(String, A2AMessage)} 的唯一差别是返回发布结果，供调用方做失败反馈。</p>
     */
    boolean broadcastAndReport(String sceneGroupId, A2AMessage message);

    /**
     * ★ 2026-09-12（loop 第 3 轮）：**重新按执行体目录刷新本地 handler**，返回新增数量。
     *
     * <p><b>为什么需要</b>：目录驱动的批量注册若发生在 Bean 创建期（早于宿主启动 Runner 恢复名册），
     * 目录必然为空；故需在 {@code ApplicationReadyEvent}（所有 Runner 之后）再刷新一次。</p>
     */
    default int refreshHandlersFromDirectory() {
        return 0;
    }

    /**
     * ★ 2026-09-27（P2A 跨节点闭环）：本节点 ID（MQTT 定向投递 topic 的身份）。
     *
     * <p><b>为什么需要暴露</b>：跨节点请求必须在 {@code headers.replyNodeId} 声明发起节点，
     * 执行端才能把 {@code TASK_RESPONSE} 定向回投（否则响应无法解析目标节点 → UNDELIVERABLE，
     * 发起端 pending future 必超时）。发起方（如 P2A 路由工具）需要能读到本节点 ID。</p>
     *
     * <p>默认返回 {@code null}（未接入集群的实现/单机场景），调用方按"无跨节点回投"降级。</p>
     */
    default String getLocalNodeId() {
        return null;
    }

    /**
     * ★ 2026-09-12（A2A 落地 Step 3）：**触发流程埋点** —— 预定义 {@code a2aRules} 的运行期消费入口。
     *
     * <p>实现方按 flow/activity/condition 匹配埋线规则，逐条构造 A2A 消息并派发；
     * 单条失败不影响其余，返回**成功派发条数**。默认实现返回 0（无消费能力，静默降级）。</p>
     *
     * @param flowId     流程 ID
     * @param activityId 活动 ID
     * @param event      触发事件
     * @param context    触发上下文（条件求值来源）
     * @return 成功派发的消息条数
     */
    default int fireBuryPoint(String flowId, String activityId, String event, Map<String, Object> context) {
        return 0;
    }

    List<String> getActiveConversations(String sceneGroupId);

    void endConversation(String conversationId);

    A2AStats getStats();

    class A2AStats {
        private int totalMessages;
        private int activeConversations;
        private int registeredAgents;
        private int routingRules;
        
        public int getTotalMessages() { return totalMessages; }
        public void setTotalMessages(int totalMessages) { this.totalMessages = totalMessages; }
        
        public int getActiveConversations() { return activeConversations; }
        public void setActiveConversations(int activeConversations) { this.activeConversations = activeConversations; }
        
        public int getRegisteredAgents() { return registeredAgents; }
        public void setRegisteredAgents(int registeredAgents) { this.registeredAgents = registeredAgents; }
        
        public int getRoutingRules() { return routingRules; }
        public void setRoutingRules(int routingRules) { this.routingRules = routingRules; }
    }
}
