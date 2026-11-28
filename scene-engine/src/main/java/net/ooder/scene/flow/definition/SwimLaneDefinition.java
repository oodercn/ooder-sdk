package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.List;

/**
 * 泳道定义 - SkillFlow流程中的阶段分组（Agent）。
 *
 * <p>★ DEPRECATED — 计划移除（待 activitysSet 建模稳定后执行阶段 2-5）。</p>
 * <p>★ Phase D-3(2026-08-14): 概念统一 — 泳道 = 阶段划分的可视化列，每个泳道对应一个执行阶段。
 * 前端已统一为"阶段/阶段划分"概念，泳道数据由 pipeline definition.json 的 phases[] 驱动。
 * 详见 BPMView._renderPhaseLanes() 和 BPMCanvas._renderSwimlanes()。</p>
 * <p>当前 SkillFlowEngine L786-805/L271/L629 等深度依赖泳道实例，
 * 直接移除会破坏流程初始化/进度跟踪/知识注入。</p>
 * <p>移除方案见 docs/swimlane-removal-analysis-20260723.md 第五章。</p>
 * <p>替代方案：顶层 activities + activity.order + displayAnnotation.classification
 * + activitysSet(SUBPROCESS+embeddedActivities) 承载场景组。</p>
 *
 * <p>每个泳道对应一个场景组（SG），如 SG-UNDERSTAND、SG-DESIGN 等。
 * 泳道内的活动按 order 串行执行，parallel=true 时可并行。</p>
 *
 * <h3>v3 架构变更：</h3>
 * <ul>
 *   <li>laneId 同时作为 agentId（统一概念）</li>
 *   <li>新增 fallbackAgentId（从 ScenarioGroup 迁入）</li>
 *   <li>新增 requiredCapabilities（从 ScenarioGroup 迁入）</li>
 *   <li>ScenarioGroup(scene.scenario) 元数据完全并入本类</li>
 * </ul>
 */
public class SwimLaneDefinition {

    /** 泳道/Agent唯一ID，如 "SG-UNDERSTAND" */
    private String laneId;

    /** 显示名称，如 "理解阶段" */
    private String displayName;

    /** 描述 */
    private String description;

    /** 执行顺序（跨泳道串行排序） */
    private int order;

    /** 泳道内的活动定义列表 */
    private List<ActivityDefinition> activities = new ArrayList<>();

    /** 活动是否可并行执行 */
    private boolean parallel;

    /** 关联的知识组ID */
    private String knowledgeGroupId;

    /** 失败时的回退泳道/Agent ID */
    private String fallbackAgentId;

    /** 所需能力ID列表 */
    private List<String> requiredCapabilities = new ArrayList<>();

    /** 下一个泳道/Agent ID（流水线顺序） */
    private String nextAgentId;

    public SwimLaneDefinition() {}

    // ===== Getters & Setters =====

    public String getLaneId() { return laneId; }
    public void setLaneId(String laneId) { this.laneId = laneId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public int getOrder() { return order; }
    public void setOrder(int order) { this.order = order; }

    public List<ActivityDefinition> getActivities() { return activities; }
    public void setActivities(List<ActivityDefinition> activities) { this.activities = activities != null ? activities : new ArrayList<>(); }

    public boolean isParallel() { return parallel; }
    public void setParallel(boolean parallel) { this.parallel = parallel; }

    public String getKnowledgeGroupId() { return knowledgeGroupId; }
    public void setKnowledgeGroupId(String knowledgeGroupId) { this.knowledgeGroupId = knowledgeGroupId; }

    public String getFallbackAgentId() { return fallbackAgentId; }
    public void setFallbackAgentId(String fallbackAgentId) { this.fallbackAgentId = fallbackAgentId; }

    public List<String> getRequiredCapabilities() { return requiredCapabilities; }
    public void setRequiredCapabilities(List<String> requiredCapabilities) { this.requiredCapabilities = requiredCapabilities != null ? requiredCapabilities : new ArrayList<>(); }

    public String getNextAgentId() { return nextAgentId; }
    public void setNextAgentId(String nextAgentId) { this.nextAgentId = nextAgentId; }

    // ===== 便捷方法 =====

    /**
     * 添加活动定义
     */
    public void addActivity(ActivityDefinition activity) {
        if (activity != null) {
            this.activities.add(activity);
        }
    }

    /**
     * 获取指定ID的活动定义
     */
    public ActivityDefinition findActivity(String activityId) {
        for (ActivityDefinition activity : activities) {
            if (activityId.equals(activity.getActivityId())) {
                return activity;
            }
        }
        return null;
    }

    /**
     * 获取已启用的活动列表（按order排序）
     */
    public List<ActivityDefinition> getEnabledActivities() {
        List<ActivityDefinition> enabled = new ArrayList<>();
        for (ActivityDefinition activity : activities) {
            if (activity.isEnabled()) {
                enabled.add(activity);
            }
        }
        enabled.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        return enabled;
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final SwimLaneDefinition instance = new SwimLaneDefinition();

        public Builder laneId(String laneId) { instance.laneId = laneId; return this; }
        public Builder displayName(String displayName) { instance.displayName = displayName; return this; }
        public Builder description(String description) { instance.description = description; return this; }
        public Builder order(int order) { instance.order = order; return this; }
        public Builder activities(List<ActivityDefinition> activities) { instance.activities = activities != null ? activities : new ArrayList<>(); return this; }
        public Builder addActivity(ActivityDefinition activity) { if (activity != null) instance.activities.add(activity); return this; }
        public Builder parallel(boolean parallel) { instance.parallel = parallel; return this; }
        public Builder knowledgeGroupId(String knowledgeGroupId) { instance.knowledgeGroupId = knowledgeGroupId; return this; }
        public Builder fallbackAgentId(String fallbackAgentId) { instance.fallbackAgentId = fallbackAgentId; return this; }
        public Builder requiredCapabilities(List<String> requiredCapabilities) { instance.requiredCapabilities = requiredCapabilities != null ? requiredCapabilities : new ArrayList<>(); return this; }
        public Builder nextAgentId(String nextAgentId) { instance.nextAgentId = nextAgentId; return this; }

        public SwimLaneDefinition build() { return instance; }
    }

    @Override
    public String toString() {
        return "SwimLaneDefinition{" +
                "laneId='" + laneId + '\'' +
                ", displayName='" + displayName + '\'' +
                ", order=" + order +
                ", activities=" + activities.size() +
                '}';
    }
}
