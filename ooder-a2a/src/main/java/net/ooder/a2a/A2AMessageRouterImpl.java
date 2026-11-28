package net.ooder.a2a;

import net.ooder.a2a.router.MessageRouter;
import net.ooder.a2a.spi.AgentDescriptor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * A2A消息路由器实现
 *
 * <p>提供Agent间消息的智能路由能力</p>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
@Component
@ConditionalOnMissingBean(A2AMessageRouter.class)
public class A2AMessageRouterImpl implements A2AMessageRouter {

    private final MessageRouter messageRouter;

    public A2AMessageRouterImpl() {
        this.messageRouter = new MessageRouter();
    }

    public A2AMessageRouterImpl(MessageRouter messageRouter) {
        this.messageRouter = messageRouter != null ? messageRouter : new MessageRouter();
    }

    @Override
    public RouteResult route(A2AMessage message) {
        return messageRouter.routeWithResult(message);
    }

    @Override
    public List<RouteResult> routeBatch(List<A2AMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        return messages.stream()
                .map(this::route)
                .collect(Collectors.toList());
    }

    @Override
    public List<AgentDescriptor> findByCapability(String sceneGroupId, String capability) {
        return messageRouter.findByCapability(sceneGroupId, capability);
    }

    @Override
    public List<AgentDescriptor> findByRole(String sceneGroupId, String role) {
        return messageRouter.findByRole(sceneGroupId, role);
    }

    @Override
    public void registerRule(A2ARoutingRule rule) {
        messageRouter.addRule(rule);
    }

    @Override
    public void removeRule(String ruleId) {
        messageRouter.removeRule(ruleId);
    }

    @Override
    public List<A2ARoutingRule> getRules() {
        return messageRouter.getRules();
    }

    @Override
    public void registerAgent(AgentDescriptor descriptor) {
        messageRouter.registerAgent(descriptor);
    }

    @Override
    public void unregisterAgent(String agentId) {
        messageRouter.unregisterAgent(agentId);
    }

    @Override
    public List<String> getAgentsInScene(String sceneGroupId) {
        return messageRouter.getAgentsInScene(sceneGroupId);
    }

    @Override
    public void setDefaultTarget(String sceneGroupId, String agentId) {
        messageRouter.setDefaultTarget(sceneGroupId, agentId);
    }

    @Override
    public void incrementAgentLoad(String agentId) {
        messageRouter.incrementAgentLoad(agentId);
    }

    @Override
    public void decrementAgentLoad(String agentId) {
        messageRouter.decrementAgentLoad(agentId);
    }

    /**
     * ★ 2026-10-10（归一 A4）：注入**中心负载提供者**（可选）。
     *
     * <p>使 {@code selectByLoad} 用中心归一后的真实负载（{@code SC_NODE.LOAD_*}）择优；
     * 未注入（或取值失败）时自动回落 {@code descriptor.load} → 本地在办计数。</p>
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setNodeLoadProvider(net.ooder.a2a.spi.NodeLoadProvider provider) {
        this.messageRouter.setNodeLoadProvider(provider);
    }

    @Override
    public RoutingStats getStats() {
        MessageRouter.RoutingStats innerStats = messageRouter.getStats();
        RoutingStats stats = new RoutingStats();
        stats.setRuleCount(innerStats.getRuleCount());
        stats.setAgentCount(innerStats.getAgentCount());
        stats.setSceneCount(innerStats.getSceneCount());
        stats.setOnlineAgentCount(innerStats.getOnlineAgentCount());
        stats.setCapabilityCount(innerStats.getCapabilityCount());
        stats.setRoleCount(innerStats.getRoleCount());
        return stats;
    }
}
