package net.ooder.a2a.router;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2ARoutingRule;
import net.ooder.a2a.RouteResult;
import net.ooder.a2a.RouteStrategy;
import net.ooder.a2a.spi.AgentDescriptor;
import net.ooder.a2a.spi.NodeLoadProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 消息路由器
 *
 * <p>负责 A2A 消息的路由决策，支持多种路由策略：</p>
 * <ul>
 *   <li>直接路由 - 指定目标Agent</li>
 *   <li>能力路由 - 按能力查找Agent</li>
 *   <li>角色路由 - 按角色查找Agent</li>
 *   <li>规则路由 - 按自定义规则路由</li>
 *   <li>广播 - 广播到场景组内所有Agent</li>
 * </ul>
 *
 * <p>★ 2026-09-11 A2A 跨层重构：本类原先以 scene 侧 {@code AgentProfile}/{@code AgentStatus}
 * 建 capability/role 索引，现将执行体档案**倒置**为 {@link AgentDescriptor}（L2 SPI），
 * 协议层不再依赖任何具体目录实现。capabilities 为 {@code List<String>}，
 * role/sceneGroupId/online 直接取自描述对象。</p>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class MessageRouter {

    private static final Logger log = LoggerFactory.getLogger(MessageRouter.class);

    private final Map<String, A2ARoutingRule> rules = new ConcurrentHashMap<>();
    private final RoutingTable routingTable;
    private final Map<String, AgentDescriptor> agentDescriptors = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> capabilityIndex = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> roleIndex = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> agentLoad = new ConcurrentHashMap<>();

    public MessageRouter() {
        this.routingTable = new RoutingTable();
    }

    public void addRule(A2ARoutingRule rule) {
        if (rule == null || rule.getRuleId() == null) {
            return;
        }
        rules.put(rule.getRuleId(), rule);
        log.info("Routing rule added: ruleId={}, pattern={}, target={}", 
                rule.getRuleId(), rule.getMessageTypePattern(), rule.getTargetAgentId());
    }

    public void removeRule(String ruleId) {
        if (ruleId == null) {
            return;
        }
        A2ARoutingRule removed = rules.remove(ruleId);
        if (removed != null) {
            log.info("Routing rule removed: ruleId={}", ruleId);
        }
    }

    public List<A2ARoutingRule> getRules() {
        return new ArrayList<>(rules.values());
    }

    public String route(A2AMessage message) {
        RouteResult result = routeWithResult(message);
        return result != null ? result.getTargetAgentId() : null;
    }

    public RouteResult routeWithResult(A2AMessage message) {
        if (message == null) {
            return null;
        }

        if (message.getToAgentId() != null && !message.getToAgentId().isEmpty()) {
            return RouteResult.success(message.getMessageId(), message.getToAgentId(), RouteStrategy.DIRECT);
        }

        List<A2ARoutingRule> sortedRules = rules.values().stream()
                .filter(A2ARoutingRule::isEnabled)
                .sorted(Comparator.comparingInt(A2ARoutingRule::getPriority).reversed())
                .collect(Collectors.toList());

        for (A2ARoutingRule rule : sortedRules) {
            if (rule.matches(message)) {
                RouteResult result = routeByRule(message, rule);
                if (result != null && result.isSuccess()) {
                    return result;
                }
            }
        }

        String defaultTarget = routingTable.getDefaultTarget(message.getSceneGroupId());
        if (defaultTarget != null) {
            log.debug("Message routed to default: messageId={}, target={}", 
                    message.getMessageId(), defaultTarget);
            return RouteResult.success(message.getMessageId(), defaultTarget, RouteStrategy.DEFAULT);
        }

        log.warn("No route found for message: messageId={}, type={}", 
                message.getMessageId(), message.getMessageType());
        return RouteResult.noRoute(message.getMessageId());
    }

    private RouteResult routeByRule(A2AMessage message, A2ARoutingRule rule) {
        if (rule.hasTargetAgentId()) {
            log.debug("Message routed by rule to agent: messageId={}, ruleId={}, target={}", 
                    message.getMessageId(), rule.getRuleId(), rule.getTargetAgentId());
            return RouteResult.success(message.getMessageId(), rule.getTargetAgentId(), RouteStrategy.RULE);
        }

        if (rule.hasTargetCapability()) {
            List<AgentDescriptor> agents = findByCapability(message.getSceneGroupId(), rule.getTargetCapability());
            if (!agents.isEmpty()) {
                AgentDescriptor selected = selectByLoad(agents);
                log.debug("Message routed by rule to capability: messageId={}, capability={}, target={}", 
                        message.getMessageId(), rule.getTargetCapability(), selected.getAgentId());
                return RouteResult.success(message.getMessageId(), selected.getAgentId(), RouteStrategy.CAPABILITY);
            }
            return RouteResult.noAgentFound(message.getMessageId(), rule.getTargetCapability());
        }

        if (rule.hasTargetRole()) {
            List<AgentDescriptor> agents = findByRole(message.getSceneGroupId(), rule.getTargetRole());
            if (!agents.isEmpty()) {
                AgentDescriptor selected = selectByLoad(agents);
                log.debug("Message routed by rule to role: messageId={}, role={}, target={}", 
                        message.getMessageId(), rule.getTargetRole(), selected.getAgentId());
                return RouteResult.success(message.getMessageId(), selected.getAgentId(), RouteStrategy.ROLE);
            }
            return RouteResult.noAgentFoundForRole(message.getMessageId(), rule.getTargetRole());
        }

        return null;
    }

    public List<AgentDescriptor> findByCapability(String sceneGroupId, String capability) {
        if (capability == null || capability.isEmpty()) {
            return new ArrayList<>();
        }

        Set<String> agentIds = capabilityIndex.get(capability);
        if (agentIds == null || agentIds.isEmpty()) {
            return new ArrayList<>();
        }

        return agentIds.stream()
                .map(agentDescriptors::get)
                .filter(Objects::nonNull)
                .filter(descriptor -> isAgentInScene(descriptor, sceneGroupId))
                .filter(this::isAgentOnline)
                .collect(Collectors.toList());
    }

    public List<AgentDescriptor> findByRole(String sceneGroupId, String role) {
        if (role == null || role.isEmpty()) {
            return new ArrayList<>();
        }

        Set<String> agentIds = roleIndex.get(role);
        if (agentIds == null || agentIds.isEmpty()) {
            return new ArrayList<>();
        }

        return agentIds.stream()
                .map(agentDescriptors::get)
                .filter(Objects::nonNull)
                .filter(descriptor -> isAgentInScene(descriptor, sceneGroupId))
                .filter(this::isAgentOnline)
                .collect(Collectors.toList());
    }

    private boolean isAgentInScene(AgentDescriptor descriptor, String sceneGroupId) {
        if (sceneGroupId == null || sceneGroupId.isEmpty()) {
            return true;
        }
        return sceneGroupId.equals(descriptor.getSceneGroupId());
    }

    private boolean isAgentOnline(AgentDescriptor descriptor) {
        return descriptor.isOnline();
    }

    private AgentDescriptor selectByLoad(List<AgentDescriptor> agents) {
        if (agents.isEmpty()) {
            return null;
        }

        if (agents.size() == 1) {
            return agents.get(0);
        }

        AgentDescriptor selected = agents.get(0);
        double minLoad = effectiveLoad(selected);

        for (int i = 1; i < agents.size(); i++) {
            AgentDescriptor candidate = agents.get(i);
            double candidateLoad = effectiveLoad(candidate);
            if (candidateLoad < minLoad) {
                minLoad = candidateLoad;
                selected = candidate;
            }
        }

        return selected;
    }

    /**
     * ★ 2026-10-10（归一 A4）：**有效负载** —— 择优依据，来源优先级（高 → 低）：
     * <ol>
     *   <li>{@link #nodeLoadProvider}：中心 {@code SC_NODE.LOAD_*}（经南北向协议读取，**归一后权威**）；</li>
     *   <li>{@code descriptor.load}：调用方已注入到描述符的负载；</li>
     *   <li>{@link #getAgentLoad}：发送侧本地在办计数（兼容回落）。</li>
     * </ol>
     * 三者皆不可用 → 0（退化为顺序取首，与旧行为一致）。
     */
    private double effectiveLoad(AgentDescriptor d) {
        if (nodeLoadProvider != null && d.getNodeId() != null && !d.getNodeId().isEmpty()) {
            try {
                Double v = nodeLoadProvider.loadOfNode(d.getNodeId());
                if (v != null) {
                    return v;
                }
            } catch (Exception e) {
                log.debug("节点负载查询失败(回落本地计数): nodeId={}, err={}", d.getNodeId(), e.toString());
            }
        }
        if (d.getLoad() != null) {
            return d.getLoad();
        }
        return getAgentLoad(d.getAgentId());
    }

    public void registerAgent(String agentId, String sceneGroupId) {
        routingTable.register(agentId, sceneGroupId);
        log.info("Agent registered in routing table: agentId={}, sceneGroupId={}", agentId, sceneGroupId);
    }

    public void registerAgent(AgentDescriptor descriptor) {
        if (descriptor == null || descriptor.getAgentId() == null) {
            return;
        }

        String agentId = descriptor.getAgentId();
        agentDescriptors.put(agentId, descriptor);
        routingTable.register(agentId, descriptor.getSceneGroupId());

        List<String> capabilities = descriptor.getCapabilities();
        if (capabilities != null) {
            for (String capability : capabilities) {
                if (capability != null && !capability.isEmpty()) {
                    capabilityIndex.computeIfAbsent(capability, k -> ConcurrentHashMap.newKeySet()).add(agentId);
                }
            }
        }

        if (descriptor.getRole() != null) {
            roleIndex.computeIfAbsent(descriptor.getRole(), k -> ConcurrentHashMap.newKeySet()).add(agentId);
        }

        agentLoad.computeIfAbsent(agentId, k -> new AtomicInteger(0));

        log.info("Agent descriptor registered: agentId={}, sceneGroupId={}, role={}", 
                agentId, descriptor.getSceneGroupId(), descriptor.getRole());
    }

    public void unregisterAgent(String agentId) {
        if (agentId == null) {
            return;
        }

        AgentDescriptor descriptor = agentDescriptors.remove(agentId);
        if (descriptor != null) {
            List<String> capabilities = descriptor.getCapabilities();
            if (capabilities != null) {
                for (String capability : capabilities) {
                    Set<String> agents = capabilityIndex.get(capability);
                    if (agents != null) {
                        agents.remove(agentId);
                        if (agents.isEmpty()) {
                            capabilityIndex.remove(capability);
                        }
                    }
                }
            }

            if (descriptor.getRole() != null) {
                Set<String> agents = roleIndex.get(descriptor.getRole());
                if (agents != null) {
                    agents.remove(agentId);
                    if (agents.isEmpty()) {
                        roleIndex.remove(descriptor.getRole());
                    }
                }
            }
        }

        routingTable.unregister(agentId);
        agentLoad.remove(agentId);

        log.info("Agent unregistered from routing table: agentId={}", agentId);
    }

    public void updateAgentProfile(AgentDescriptor descriptor) {
        if (descriptor == null || descriptor.getAgentId() == null) {
            return;
        }

        unregisterAgent(descriptor.getAgentId());
        registerAgent(descriptor);
    }

    public AgentDescriptor getAgentDescriptor(String agentId) {
        return agentDescriptors.get(agentId);
    }

    public List<String> getAgentsInScene(String sceneGroupId) {
        return routingTable.getAgentsInScene(sceneGroupId);
    }

    public List<AgentDescriptor> getOnlineAgentsInScene(String sceneGroupId) {
        return routingTable.getAgentsInScene(sceneGroupId).stream()
                .map(agentDescriptors::get)
                .filter(Objects::nonNull)
                .filter(this::isAgentOnline)
                .collect(Collectors.toList());
    }

    public void setDefaultTarget(String sceneGroupId, String agentId) {
        routingTable.setDefaultTarget(sceneGroupId, agentId);
        log.info("Default target set: sceneGroupId={}, agentId={}", sceneGroupId, agentId);
    }

    /**
     * ★ 2026-10-10（归一 A4）：**中心负载提供者**（可选）。
     *
     * <p>由宿主经南北向协议实现并注入；缺失 ⇒ 回落 {@code descriptor.load} → 本地在办计数。</p>
     */
    private volatile NodeLoadProvider nodeLoadProvider;

    /** 注入中心负载提供者（归一 A4；可选，缺失不报错）。 */
    public void setNodeLoadProvider(NodeLoadProvider provider) {
        this.nodeLoadProvider = provider;
    }

    public void incrementAgentLoad(String agentId) {
        AtomicInteger load = agentLoad.get(agentId);
        if (load != null) {
            load.incrementAndGet();
        }
    }

    public void decrementAgentLoad(String agentId) {
        AtomicInteger load = agentLoad.get(agentId);
        if (load != null) {
            load.decrementAndGet();
        }
    }

    public int getAgentLoad(String agentId) {
        AtomicInteger load = agentLoad.get(agentId);
        return load != null ? load.get() : 0;
    }

    public RoutingStats getStats() {
        RoutingStats stats = new RoutingStats();
        stats.setRuleCount(rules.size());
        stats.setAgentCount(routingTable.getAgentCount());
        stats.setSceneCount(routingTable.getSceneCount());
        stats.setOnlineAgentCount((int) agentDescriptors.values().stream().filter(this::isAgentOnline).count());
        stats.setCapabilityCount(capabilityIndex.size());
        stats.setRoleCount(roleIndex.size());
        return stats;
    }

    public static class RoutingStats {
        private int ruleCount;
        private int agentCount;
        private int sceneCount;
        private int onlineAgentCount;
        private int capabilityCount;
        private int roleCount;
        
        public int getRuleCount() { return ruleCount; }
        public void setRuleCount(int ruleCount) { this.ruleCount = ruleCount; }
        
        public int getAgentCount() { return agentCount; }
        public void setAgentCount(int agentCount) { this.agentCount = agentCount; }
        
        public int getSceneCount() { return sceneCount; }
        public void setSceneCount(int sceneCount) { this.sceneCount = sceneCount; }
        
        public int getOnlineAgentCount() { return onlineAgentCount; }
        public void setOnlineAgentCount(int onlineAgentCount) { this.onlineAgentCount = onlineAgentCount; }
        
        public int getCapabilityCount() { return capabilityCount; }
        public void setCapabilityCount(int capabilityCount) { this.capabilityCount = capabilityCount; }
        
        public int getRoleCount() { return roleCount; }
        public void setRoleCount(int roleCount) { this.roleCount = roleCount; }
    }
}
