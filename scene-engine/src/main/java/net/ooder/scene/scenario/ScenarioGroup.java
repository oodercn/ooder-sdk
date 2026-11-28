package net.ooder.scene.scenario;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 编排场景组模型 - 编排逻辑分组的定义。
 *
 * <p>与 {@link net.ooder.sdk.scenario.ScenarioGroup}(编排执行接口) 不同，
 * 本类是编排组的静态定义模型，描述了场景组的元数据、步骤配置、知识关联等。</p>
 *
 * <p>通过 {@link ScenarioRuntimeBridge} 映射为运行时 {@link net.ooder.scene.group.SceneGroup}，
 * 实现编排定义到运行实例的桥接。</p>
 *
 * <h3>6大编排场景组：</h3>
 * <ul>
 *   <li>SG-UNDERSTAND (理解阶段): 意图识别+实体建模</li>
 *   <li>SG-DESIGN (设计阶段): 架构设计+四分离</li>
 *   <li>SG-GENERATE (生成阶段): 配置+元数据+桥接</li>
 *   <li>SG-QUALITY (质量阶段): 审计+校验+兜底</li>
 *   <li>SG-INTEGRATE (集成阶段): 项目+模块+构建</li>
 *   <li>SG-WORK (工作阶段): 跨模块集成和发布</li>
 * </ul>
 *
 * @since 2.5.0
 */
public class ScenarioGroup {

    /** 编排场景组ID，如 "SG-UNDERSTAND", "SG-DESIGN" */
    private String groupId;

    /** 显示名称，如 "理解阶段", "设计阶段" */
    private String displayName;

    /** 描述 */
    private String description;

    /** 有序步骤ID列表 */
    private List<String> stepIds = new ArrayList<>();

    /** 组级配置 */
    private Map<String, Object> config = new HashMap<>();

    /** 关联的知识组ID */
    private String knowledgeGroupId;

    /** 所需能力ID列表 */
    private List<String> requiredCapabilities = new ArrayList<>();

    /** 步骤是否可并行执行 */
    private boolean parallel;

    /** 流水线中下一个组的ID */
    private String nextGroupId;

    /** 失败时的回退泳道/Agent ID（v3: 从 fallbackGroupId 更名，对应 SwimLaneDefinition.fallbackAgentId） */
    private String fallbackAgentId;

    public ScenarioGroup() {}

    public ScenarioGroup(String groupId, String displayName, String description) {
        this.groupId = groupId;
        this.displayName = displayName;
        this.description = description;
    }

    // ===== Getters & Setters =====

    public String getGroupId() {
        return groupId;
    }

    public void setGroupId(String groupId) {
        this.groupId = groupId;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public List<String> getStepIds() {
        return stepIds;
    }

    public void setStepIds(List<String> stepIds) {
        this.stepIds = stepIds != null ? stepIds : new ArrayList<>();
    }

    public Map<String, Object> getConfig() {
        return config;
    }

    public void setConfig(Map<String, Object> config) {
        this.config = config != null ? config : new HashMap<>();
    }

    public String getKnowledgeGroupId() {
        return knowledgeGroupId;
    }

    public void setKnowledgeGroupId(String knowledgeGroupId) {
        this.knowledgeGroupId = knowledgeGroupId;
    }

    public List<String> getRequiredCapabilities() {
        return requiredCapabilities;
    }

    public void setRequiredCapabilities(List<String> requiredCapabilities) {
        this.requiredCapabilities = requiredCapabilities != null ? requiredCapabilities : new ArrayList<>();
    }

    public boolean isParallel() {
        return parallel;
    }

    public void setParallel(boolean parallel) {
        this.parallel = parallel;
    }

    public String getNextGroupId() {
        return nextGroupId;
    }

    public void setNextGroupId(String nextGroupId) {
        this.nextGroupId = nextGroupId;
    }

    public String getFallbackAgentId() {
        return fallbackAgentId;
    }

    public void setFallbackAgentId(String fallbackAgentId) {
        this.fallbackAgentId = fallbackAgentId;
    }

    // ===== Builder =====

    public static Builder builder() {
        return new Builder();
    }

    public static class Builder {
        private final ScenarioGroup instance = new ScenarioGroup();

        public Builder groupId(String groupId) {
            instance.groupId = groupId;
            return this;
        }

        public Builder displayName(String displayName) {
            instance.displayName = displayName;
            return this;
        }

        public Builder description(String description) {
            instance.description = description;
            return this;
        }

        public Builder stepIds(List<String> stepIds) {
            instance.stepIds = stepIds != null ? stepIds : new ArrayList<>();
            return this;
        }

        public Builder config(Map<String, Object> config) {
            instance.config = config != null ? config : new HashMap<>();
            return this;
        }

        public Builder knowledgeGroupId(String knowledgeGroupId) {
            instance.knowledgeGroupId = knowledgeGroupId;
            return this;
        }

        public Builder requiredCapabilities(List<String> requiredCapabilities) {
            instance.requiredCapabilities = requiredCapabilities != null ? requiredCapabilities : new ArrayList<>();
            return this;
        }

        public Builder parallel(boolean parallel) {
            instance.parallel = parallel;
            return this;
        }

        public Builder nextGroupId(String nextGroupId) {
            instance.nextGroupId = nextGroupId;
            return this;
        }

        public Builder fallbackAgentId(String fallbackAgentId) {
            instance.fallbackAgentId = fallbackAgentId;
            return this;
        }

        public ScenarioGroup build() {
            return instance;
        }
    }

    @Override
    public String toString() {
        return "ScenarioGroup{" +
                "groupId='" + groupId + '\'' +
                ", displayName='" + displayName + '\'' +
                ", stepIds=" + stepIds +
                ", knowledgeGroupId='" + knowledgeGroupId + '\'' +
                ", parallel=" + parallel +
                ", nextGroupId='" + nextGroupId + '\'' +
                ", fallbackAgentId='" + fallbackAgentId + '\'' +
                '}';
    }
}
