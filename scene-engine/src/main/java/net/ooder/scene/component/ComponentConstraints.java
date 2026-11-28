package net.ooder.scene.component;

import net.ooder.sdk.capability.model.ValidationRule;

import java.util.List;

/**
 * L3 约束信息 - 组件的校验和质量规则
 *
 * <p>用于质量校验阶段，定义组件配置必须满足的约束条件，
 * 使LLM生成的配置能够通过完整性检测。</p>
 */
public class ComponentConstraints {

    /** 验证规则列表 */
    private List<ValidationRule> rules;

    /** 必需的配套组件列表（如 ["PAGECTX"]） */
    private List<String> requiredCompanionComponents;

    /** 必需的事件列表（如 ["RELOAD"]） */
    private List<String> requiredEvents;

    /** 必需的回调列表（如 ["GridCallBack"]） */
    private List<String> requiredCallbacks;

    /** 禁止出现的模式（如 ["???" 乱码]） */
    private List<String> forbiddenPatterns;

    public ComponentConstraints() {
    }

    public ComponentConstraints(List<ValidationRule> rules, List<String> requiredCompanionComponents,
                                List<String> requiredEvents, List<String> requiredCallbacks,
                                List<String> forbiddenPatterns) {
        this.rules = rules;
        this.requiredCompanionComponents = requiredCompanionComponents;
        this.requiredEvents = requiredEvents;
        this.requiredCallbacks = requiredCallbacks;
        this.forbiddenPatterns = forbiddenPatterns;
    }

    public List<ValidationRule> getRules() { return rules; }
    public void setRules(List<ValidationRule> rules) { this.rules = rules; }
    public List<String> getRequiredCompanionComponents() { return requiredCompanionComponents; }
    public void setRequiredCompanionComponents(List<String> requiredCompanionComponents) { this.requiredCompanionComponents = requiredCompanionComponents; }
    public List<String> getRequiredEvents() { return requiredEvents; }
    public void setRequiredEvents(List<String> requiredEvents) { this.requiredEvents = requiredEvents; }
    public List<String> getRequiredCallbacks() { return requiredCallbacks; }
    public void setRequiredCallbacks(List<String> requiredCallbacks) { this.requiredCallbacks = requiredCallbacks; }
    public List<String> getForbiddenPatterns() { return forbiddenPatterns; }
    public void setForbiddenPatterns(List<String> forbiddenPatterns) { this.forbiddenPatterns = forbiddenPatterns; }
}
