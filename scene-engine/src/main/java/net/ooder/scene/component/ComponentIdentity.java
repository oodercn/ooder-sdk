package net.ooder.scene.component;

import net.ooder.scene.component.ComponentKnowledgeProvider.ComponentCategory;
import java.util.List;

/**
 * L1 身份信息 - 组件最轻量的知识
 *
 * <p>用于意图识别阶段，仅包含组件的类型标识、UI Key、分类和描述，
 * 使LLM能够快速判断用户意图对应的组件类型。</p>
 */
public class ComponentIdentity {

    /** 组件类型标识（如 "TreeGrid", "FormLayout", "FChart" 等） */
    private String componentType;

    /** UI Key（如 "ood.UI.TreeGrid"） */
    private String uiKey;

    /** 组件分类 */
    private ComponentCategory category;

    /** 组件描述（供LLM理解的简要说明） */
    private String description;

    /** 组件别名列表（用户可能使用的其他称呼，如 ["表格", "数据表", "Grid"]） */
    private List<String> aliases;

    public ComponentIdentity() {
    }

    public ComponentIdentity(String componentType, String uiKey, ComponentCategory category,
                             String description, List<String> aliases) {
        this.componentType = componentType;
        this.uiKey = uiKey;
        this.category = category;
        this.description = description;
        this.aliases = aliases;
    }

    public String getComponentType() {
        return componentType;
    }

    public void setComponentType(String componentType) {
        this.componentType = componentType;
    }

    public String getUiKey() {
        return uiKey;
    }

    public void setUiKey(String uiKey) {
        this.uiKey = uiKey;
    }

    public ComponentCategory getCategory() {
        return category;
    }

    public void setCategory(ComponentCategory category) {
        this.category = category;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public List<String> getAliases() {
        return aliases;
    }

    public void setAliases(List<String> aliases) {
        this.aliases = aliases;
    }
}
