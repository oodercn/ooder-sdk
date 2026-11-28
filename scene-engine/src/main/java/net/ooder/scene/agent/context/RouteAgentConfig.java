package net.ooder.scene.agent.context;

import java.util.ArrayList;
import java.util.List;

/**
 * 路由Agent配置 — 消息路由+条件分发
 * <p>
 * 对应前端activityType: LLM_AGENT
 * <p>
 * 核心职责：消息路由分发，条件判断，流程控制
 */
public class RouteAgentConfig extends AgentConfig {

    private String routingStrategy; // SEQUENTIAL/PRIORITY/ROUND_ROBIN/CONTENT_BASED
    private boolean broadcastEnabled = false;
    private boolean conditionBasedRouting = true;
    private String conflictResolution; // FIRST_MATCH/PRIORITY/CONSENSUS
    private List<RoutingRule> routingRules = new ArrayList<>();

    @Override
    public AgentType getType() {
        return AgentType.ROUTE;
    }

    public String getRoutingStrategy() { return routingStrategy; }
    public void setRoutingStrategy(String routingStrategy) { this.routingStrategy = routingStrategy; }

    public boolean isBroadcastEnabled() { return broadcastEnabled; }
    public void setBroadcastEnabled(boolean broadcastEnabled) { this.broadcastEnabled = broadcastEnabled; }

    public boolean isConditionBasedRouting() { return conditionBasedRouting; }
    public void setConditionBasedRouting(boolean conditionBasedRouting) { this.conditionBasedRouting = conditionBasedRouting; }

    public String getConflictResolution() { return conflictResolution; }
    public void setConflictResolution(String conflictResolution) { this.conflictResolution = conflictResolution; }

    public List<RoutingRule> getRoutingRules() { return routingRules; }
    public void setRoutingRules(List<RoutingRule> routingRules) { this.routingRules = routingRules; }

    /**
     * 路由规则
     */
    public static class RoutingRule {
        private String name;
        private String condition;
        private String targetActivityId;
        private int priority;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }

        public String getCondition() { return condition; }
        public void setCondition(String condition) { this.condition = condition; }

        public String getTargetActivityId() { return targetActivityId; }
        public void setTargetActivityId(String targetActivityId) { this.targetActivityId = targetActivityId; }

        public int getPriority() { return priority; }
        public void setPriority(int priority) { this.priority = priority; }
    }
}
