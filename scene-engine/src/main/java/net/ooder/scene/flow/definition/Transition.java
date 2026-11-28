package net.ooder.scene.flow.definition;

import java.util.HashMap;
import java.util.Map;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

/**
 * 转换定义 - 连接活动的有向路由。
 *
 * <p>v3 架构：路由驱动一切。所有控制逻辑（分支、并行、回退）统一由Transition承载。</p>
 *
 * <h3>核心变更：</h3>
 * <ul>
 *   <li>TransitionType → Direction（简化，控制语义由节点joinMode/splitMode承担）</li>
 *   <li>新增 priority → 条件优先级（数字越小越优先）</li>
 *   <li>新增 maxRetry/retryDelayMs → 替代LOOP回退</li>
 *   <li>新增 label → Designer连线标签</li>
 *   <li>BACKWARD方向 → 替代LOOP_BACK，实现回退路由</li>
 *   <li>★ 阶段6对齐：补全 conditionType/isDefault 字段（缺口#15）</li>
 * </ul>
 */
@BpmPanel(id = "route-basic", name = "路由基础", icon = "🔗", targetEntity = "route", order = 1)
public class Transition {

    /** 转换唯一ID */
    @BpmField(label = "路由ID", type = "text", readonly = true, section = "基本信息", order = 1)
    private String transitionId;

    /** 源活动ID（或泳道ID） */
    @BpmField(label = "源活动ID", type = "text", readonly = true, section = "基本信息", order = 2)
    private String sourceId;

    /** 目标活动ID（或泳道ID） */
    @BpmField(label = "目标活动ID", type = "text", readonly = true, section = "基本信息", order = 3)
    private String targetId;

    /** 路由条件（SpEL表达式或分支名称） */
    @BpmField(label = "条件表达式", type = "textarea", section = "条件配置", order = 10,
              placeholder = "请输入条件表达式，如: ${amount} > 1000")
    private String condition;

    /** ★ 条件类型 — EXPRESSION/ALWAYS/DEFAULT（阶段6新增，缺口#15） */
    @BpmField(label = "条件类型", type = "select", defaultValue = "EXPRESSION", section = "条件配置", order = 11,
              enumClass = "net.ooder.bpm.metadata.enums.ConditionType",
              description = "EXPRESSION=表达式条件, ALWAYS=无条件总是通过, DEFAULT=默认兜底分支")
    private String conditionType = "EXPRESSION";

    /** ★ 是否默认兜底分支（阶段6新增，缺口#15） */
    @BpmField(label = "默认路由", type = "checkbox", defaultValue = "false", section = "条件配置", order = 12,
              description = "勾选后此路由为默认兜底分支，当所有条件分支都不匹配时走此路由")
    private boolean isDefault;

    /** 条件优先级（数字越小越优先，默认999） */
    @BpmField(label = "优先级", type = "number", defaultValue = "999", section = "条件配置", order = 13,
              min = "0", max = "999", description = "数字越小越优先")
    private int priority = 999;

    /** 路由方向 */
    @BpmField(label = "路由方向", type = "select", defaultValue = "FORWARD", section = "条件配置", order = 14,
              enumClass = "net.ooder.scene.flow.definition.Transition$Direction")
    private Direction direction = Direction.FORWARD;

    /** 最大重试次数（仅BACKWARD方向，0=不重试，默认0） */
    @BpmField(label = "最大重试", type = "number", defaultValue = "0", section = "条件配置", order = 15,
              min = "0", description = "仅BACKWARD方向有效，0=不重试",
              visibleWhen = "direction == 'BACKWARD'")
    private int maxRetry;

    /** 重试间隔（毫秒，仅BACKWARD方向） */
    @BpmField(label = "重试间隔", type = "number", defaultValue = "0", section = "条件配置", order = 16,
              unit = "毫秒", min = "0", description = "仅BACKWARD方向有效",
              visibleWhen = "direction == 'BACKWARD'")
    private long retryDelayMs;

    /** 路由显示标签（Designer连线标签） */
    @BpmField(label = "显示标签", type = "text", section = "基本信息", order = 4,
              description = "Designer画布连线上的显示文字")
    private String label;

    /** 扩展配置（非规范动态字段） */
    private Map<String, Object> extendedConfig = new HashMap<>();

    public Transition() {}

    // ===== Getters & Setters =====

    public String getTransitionId() { return transitionId; }
    public void setTransitionId(String transitionId) { this.transitionId = transitionId; }

    public String getSourceId() { return sourceId; }
    public void setSourceId(String sourceId) { this.sourceId = sourceId; }

    public String getTargetId() { return targetId; }
    public void setTargetId(String targetId) { this.targetId = targetId; }

    public String getCondition() { return condition; }
    public void setCondition(String condition) { this.condition = condition; }

    /** ★ 获取条件类型（阶段6新增） */
    public String getConditionType() { return conditionType; }
    public void setConditionType(String conditionType) {
        this.conditionType = conditionType != null ? conditionType : "EXPRESSION";
    }

    /** ★ 是否默认兜底分支（阶段6新增） */
    public boolean isDefault() { return isDefault; }
    public void setDefault(boolean isDefault) { this.isDefault = isDefault; }
    /** 兼容 isDefault 属性名（Jackson序列化用） */
    public boolean getIsDefault() { return isDefault; }
    public void setIsDefault(boolean isDefault) { this.isDefault = isDefault; }

    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }

    public Direction getDirection() { return direction; }
    public void setDirection(Direction direction) { this.direction = direction != null ? direction : Direction.FORWARD; }

    public int getMaxRetry() { return maxRetry; }
    public void setMaxRetry(int maxRetry) { this.maxRetry = maxRetry; }

    public long getRetryDelayMs() { return retryDelayMs; }
    public void setRetryDelayMs(long retryDelayMs) { this.retryDelayMs = retryDelayMs; }

    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }

    public Map<String, Object> getExtendedConfig() { return extendedConfig; }
    public void setExtendedConfig(Map<String, Object> extendedConfig) { this.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); }

    // ===== 枚举 =====

    /** 路由方向 - 替代原TransitionType */
    public enum Direction {
        /** 正向推进 */
        FORWARD,
        /** 回退路由 - 允许连线指向已执行的节点 */
        BACKWARD
    }

    /** 转换类型 - 向后兼容枚举，映射到Direction */
    public enum TransitionType {
        /** 顺序流转 - 映射到Direction.FORWARD */
        SEQUENCE,
        /** 排他分支 - 映射到Direction.FORWARD */
        EXCLUSIVE,
        /** 回退路由 - 映射到Direction.BACKWARD */
        LOOP_BACK
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final Transition instance = new Transition();

        public Builder transitionId(String transitionId) { instance.transitionId = transitionId; return this; }
        public Builder sourceId(String sourceId) { instance.sourceId = sourceId; return this; }
        public Builder targetId(String targetId) { instance.targetId = targetId; return this; }
        public Builder condition(String condition) { instance.condition = condition; return this; }
        public Builder conditionType(String conditionType) { instance.conditionType = conditionType; return this; }
        public Builder isDefault(boolean isDefault) { instance.isDefault = isDefault; return this; }
        public Builder priority(int priority) { instance.priority = priority; return this; }
        public Builder direction(Direction direction) { instance.direction = direction; return this; }
        /** 向后兼容：TransitionType → Direction映射 */
        public Builder type(TransitionType type) {
            if (type != null) {
                instance.direction = (type == TransitionType.LOOP_BACK) ? Direction.BACKWARD : Direction.FORWARD;
            }
            return this;
        }
        public Builder maxRetry(int maxRetry) { instance.maxRetry = maxRetry; return this; }
        public Builder retryDelayMs(long retryDelayMs) { instance.retryDelayMs = retryDelayMs; return this; }
        public Builder label(String label) { instance.label = label; return this; }
        public Builder extendedConfig(Map<String, Object> extendedConfig) { instance.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); return this; }

        public Transition build() { return instance; }
    }

    @Override
    public String toString() {
        return "Transition{" +
                "transitionId='" + transitionId + '\'' +
                ", sourceId='" + sourceId + '\'' +
                ", targetId='" + targetId + '\'' +
                ", direction=" + direction +
                ", condition='" + condition + '\'' +
                ", conditionType='" + conditionType + '\'' +
                ", isDefault=" + isDefault +
                ", priority=" + priority +
                (maxRetry > 0 ? ", maxRetry=" + maxRetry : "") +
                '}';
    }
}
