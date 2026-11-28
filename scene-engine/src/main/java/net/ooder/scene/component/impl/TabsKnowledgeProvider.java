package net.ooder.scene.component.impl;

import net.ooder.scene.component.ComponentConstraints;
import net.ooder.scene.component.ComponentIdentity;
import net.ooder.scene.component.ComponentKnowledgeProvider;
import net.ooder.scene.component.ComponentSchema;
import net.ooder.scene.component.ComponentSchema.ActionDef;
import net.ooder.scene.component.ComponentSchema.ActionParam;
import net.ooder.scene.component.ComponentSchema.BehaviorDef;
import net.ooder.scene.component.ComponentSchema.EventDef;
import net.ooder.scene.component.ComponentSchema.EventParam;
import net.ooder.scene.component.ComponentSchema.PropertyDef;
import net.ooder.scene.component.ComponentSourceInfo;
import net.ooder.sdk.capability.model.ValidationRule;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tabs组件知识提供者 - 标签页容器的完整四层知识实现
 *
 * <p>Tabs是容器场景的核心组件，支持多面板切换，对齐Axure Dynamic Panel / Tab Control。</p>
 *
 * <p>对齐的Axure Widget：</p>
 * <ul>
 *   <li>Dynamic Panel — states → tabItems</li>
 *   <li>Tab Control — tabs → tabItems</li>
 * </ul>
 */
@Component
public class TabsKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "Tabs";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.Tabs";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "Tabs",
            "ood.UI.Tabs",
            ComponentCategory.CONTAINER,
            "标签页容器组件，支持多面板切换，对齐Axure Dynamic Panel/Tab Control",
            Arrays.asList("Tab", "DynamicPanel", "Stacks", "标签页", "动态面板")
        );
    }

    // ==================== L2: Schema ====================

    @Override
    public ComponentSchema getSchema() {
        return new ComponentSchema(
            buildProperties(),
            buildEvents(),
            buildActions(),
            buildBehaviors()
        );
    }

    private List<PropertyDef> buildProperties() {
        return Arrays.asList(
            new PropertyDef("id", "String", true, null,
                "组件唯一标识", null, null),
            new PropertyDef("caption", "String", false, null,
                "组件标题", null, null),
            new PropertyDef("width", "String", false, "100%",
                "组件宽度", null, null),
            new PropertyDef("panels", "Array", true, null,
                "面板定义列表，每个面板包含id/title/content（对齐Axure Dynamic Panel的states）",
                null, buildPanelChildProperties()),
            new PropertyDef("activeIndex", "Number", false, "0",
                "默认激活面板索引", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "TABSCONFIG",
                "模块视图类型", Arrays.asList("TABSCONFIG"), null)
        );
    }

    private Map<String, PropertyDef> buildPanelChildProperties() {
        Map<String, PropertyDef> children = new LinkedHashMap<>();
        children.put("id", new PropertyDef("id", "String", true, null,
            "面板唯一标识", null, null));
        children.put("title", new PropertyDef("title", "String", true, null,
            "面板标题（对齐Axure State名称）", null, null));
        children.put("content", new PropertyDef("content", "Object", false, null,
            "面板内容（子组件配置）", null, null));
        children.put("lazyLoad", new PropertyDef("lazyLoad", "Boolean", false, "false",
            "是否懒加载面板内容", null, null));
        return children;
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("TAB_CHANGE", "标签页切换（对齐Axure OnSelectionChange）",
                Arrays.asList(
                    new EventParam("oldIndex", "Number", "原面板索引"),
                    new EventParam("newIndex", "Number", "新面板索引"))),
            new EventDef("BEFORE_CHANGE", "切换前校验",
                Collections.singletonList(
                    new EventParam("newIndex", "Number", "目标面板索引"))),
            new EventDef("AFTER_CHANGE", "切换后回调",
                Collections.singletonList(
                    new EventParam("currentIndex", "Number", "当前面板索引")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("TabsCallBack.change", "切换面板回调",
                Collections.singletonList(
                    new ActionParam("index", "Number", "目标索引", true))),
            new ActionDef("TabsCallBack.next", "切换到下一个面板",
                Collections.emptyList()),
            new ActionDef("TabsCallBack.prev", "切换到上一个面板",
                Collections.emptyList()),
            new ActionDef("CustomTabsAction.CHANGE", "自定义切换动作",
                Collections.singletonList(
                    new ActionParam("index", "Number", "目标索引", true)))
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("TAB_SWITCHING", "标签页切换操作",
                Arrays.asList(
                    new PropertyDef("animate", "Boolean", false, "true",
                        "是否动画切换", null, null),
                    new PropertyDef("lazyLoad", "Boolean", false, "false",
                        "是否懒加载面板内容", null, null))),
            new BehaviorDef("TAB_NAVIGATION", "标签页导航",
                Arrays.asList(
                    new PropertyDef("showNavigation", "Boolean", false, "true",
                        "是否显示前后导航按钮", null, null),
                    new PropertyDef("closable", "Boolean", false, "false",
                        "标签页是否可关闭", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("TAB_CHANGE"),
            Arrays.asList("TabsCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule panelsMinRule = new ValidationRule();
        panelsMinRule.setPattern("panels");
        panelsMinRule.setMin(2);

        ValidationRule changeCallbackRule = new ValidationRule();
        changeCallbackRule.setPattern("events[TAB_CHANGE].callback");
        changeCallbackRule.setAllowedValues(Arrays.asList("TabsCallBack"));

        ValidationRule activeIndexRule = new ValidationRule();
        activeIndexRule.setPattern("properties.activeIndex");
        activeIndexRule.setAllowedValues(Collections.singletonList("non-negative"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(panelsMinRule, changeCallbackRule, activeIndexRule,
            pageCtxRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/Tabs.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "getActiveIndex()",
                "setActiveIndex()",
                "addPanel()",
                "removePanel()",
                "getPanel()"
            ),
            "TabsUIComponent",
            "CustomTabsViewMeta"
        );
    }

    // ==================== Knowledge Document ====================

    @Override
    public String getKnowledgeDocument(DisclosureLevel level) {
        StringBuilder sb = new StringBuilder();
        ComponentIdentity identity = getIdentity();

        sb.append("# ").append(identity.getComponentType()).append(" - ").append(identity.getDescription()).append("\n\n");

        if (level == DisclosureLevel.IDENTITY_ONLY) {
            sb.append("- UI Key: ").append(identity.getUiKey()).append("\n");
            sb.append("- Category: ").append(identity.getCategory().getLabel()).append("\n");
            sb.append("- Aliases: ").append(String.join(", ", identity.getAliases())).append("\n");
            return sb.toString();
        }

        ComponentSchema schema = getSchema();
        sb.append("## Properties\n\n");
        for (PropertyDef prop : schema.getProperties()) {
            sb.append("- **").append(prop.getName()).append("** (").append(prop.getType());
            if (prop.isRequired()) sb.append(", required");
            sb.append("): ").append(prop.getDescription()).append("\n");
        }

        sb.append("\n## Events\n\n");
        for (EventDef event : schema.getEvents()) {
            sb.append("- **").append(event.getName()).append("**: ").append(event.getDescription()).append("\n");
        }

        sb.append("\n## Actions\n\n");
        for (ActionDef action : schema.getActions()) {
            sb.append("- **").append(action.getName()).append("**: ").append(action.getDescription()).append("\n");
        }

        sb.append("\n## Behaviors\n\n");
        for (BehaviorDef behavior : schema.getBehaviors()) {
            sb.append("- **").append(behavior.getName()).append("**: ").append(behavior.getDescription()).append("\n");
        }

        sb.append("\n## Event-Action Templates\n\n");
        for (Map.Entry<String, List<String>> entry : getEventActionTemplates().entrySet()) {
            sb.append("- ").append(entry.getKey()).append(" -> ").append(String.join(", ", entry.getValue())).append("\n");
        }

        if (level == DisclosureLevel.WITH_SCHEMA) {
            return sb.toString();
        }

        ComponentConstraints constraints = getConstraints();
        sb.append("\n## Constraints\n\n");
        sb.append("- Required companion components: ").append(String.join(", ", constraints.getRequiredCompanionComponents())).append("\n");
        sb.append("- Required events: ").append(String.join(", ", constraints.getRequiredEvents())).append("\n");
        sb.append("- Required callbacks: ").append(String.join(", ", constraints.getRequiredCallbacks())).append("\n");
        sb.append("- Forbidden patterns: ").append(String.join(", ", constraints.getForbiddenPatterns())).append("\n");

        ComponentSourceInfo sourceInfo = getSourceInfo();
        sb.append("\n## Source Info\n\n");
        sb.append("- JS Module: ").append(sourceInfo.getJsModulePath()).append("\n");
        sb.append("- Sub Modules: ").append(String.join(", ", sourceInfo.getJsSubModules())).append("\n");
        sb.append("- Key APIs: ").append(String.join(", ", sourceInfo.getKeyApis())).append("\n");
        sb.append("- UI Component: ").append(sourceInfo.getUiComponentClass()).append("\n");
        sb.append("- Data Meta: ").append(sourceInfo.getDataMetaClass()).append("\n");

        return sb.toString();
    }

    // ==================== Event-Action Templates ====================

    @Override
    public Map<String, List<String>> getEventActionTemplates() {
        Map<String, List<String>> templates = new LinkedHashMap<>();
        templates.put("TAB_CHANGE", Arrays.asList("TabsCallBack.change"));
        templates.put("BEFORE_CHANGE", Collections.emptyList());
        templates.put("AFTER_CHANGE", Arrays.asList("TabsCallBack.change"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("TAB_CHANGE", "TabsCallBack");
        mapping.put("BEFORE_CHANGE", "TabsCallBack");
        mapping.put("AFTER_CHANGE", "TabsCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomTabsAction.CHANGE",
            "CustomTabsAction.NEXT",
            "CustomTabsAction.PREV"
        );
    }
}
