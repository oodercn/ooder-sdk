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
 * TreeView组件知识提供者 - 树形导航的完整四层知识实现
 *
 * <p>TreeView是导航场景的核心组件，支持层级展开折叠，对齐Axure Tree Widget。</p>
 *
 * <p>对齐的Axure Widget：</p>
 * <ul>
 *   <li>Tree — treeItems → nodes</li>
 * </ul>
 */
@Component
public class TreeViewKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "TreeView";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.TreeView";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "TreeView",
            "ood.UI.TreeView",
            ComponentCategory.NAVIGATION,
            "树形导航组件，支持层级展开折叠，对齐Axure Tree Widget",
            Arrays.asList("Tree", "NavTree", "树", "导航树")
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
            new PropertyDef("dataUrl", "String", true, null,
                "树数据加载URL地址", null, null),
            new PropertyDef("nodes", "Array", true, null,
                "树节点列表，每个节点包含id/text/children/leaf（对齐Axure Tree的treeItems）",
                null, buildNodeChildProperties()),
            new PropertyDef("initFold", "Boolean", false, "true",
                "初始是否折叠", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "TREECONFIG",
                "模块视图类型", Arrays.asList("TREECONFIG"), null)
        );
    }

    private Map<String, PropertyDef> buildNodeChildProperties() {
        Map<String, PropertyDef> children = new LinkedHashMap<>();
        children.put("id", new PropertyDef("id", "String", true, null,
            "节点唯一标识", null, null));
        children.put("text", new PropertyDef("text", "String", true, null,
            "节点显示文本（对齐Axure treeItem的label）", null, null));
        children.put("leaf", new PropertyDef("leaf", "Boolean", false, "false",
            "是否叶子节点", null, null));
        children.put("children", new PropertyDef("children", "Array", false, null,
            "子节点列表（递归结构）", null, null));
        children.put("icon", new PropertyDef("icon", "String", false, null,
            "节点图标", null, null));
        return children;
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("TOGGLE", "节点展开/折叠（对齐Axure OnItemToggle）",
                Collections.singletonList(
                    new EventParam("node", "Object", "操作的节点数据"))),
            new EventDef("SELECT", "节点选中（对齐Axure OnSelectionChange）",
                Collections.singletonList(
                    new EventParam("node", "Object", "选中的节点数据"))),
            new EventDef("NODE_CLICK", "节点点击（对齐Axure OnClick）",
                Collections.singletonList(
                    new EventParam("node", "Object", "点击的节点数据"))),
            new EventDef("LOAD_CHILDREN", "懒加载子节点",
                Collections.singletonList(
                    new EventParam("parentNode", "Object", "父节点数据")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("TreeCallBack.toggle", "展开折叠回调",
                Collections.singletonList(
                    new ActionParam("nodeId", "String", "节点ID", true))),
            new ActionDef("TreeCallBack.select", "选中回调",
                Collections.singletonList(
                    new ActionParam("nodeId", "String", "节点ID", true))),
            new ActionDef("TreeCallBack.loadChildren", "懒加载子节点回调",
                Collections.singletonList(
                    new ActionParam("nodeId", "String", "父节点ID", true))),
            new ActionDef("CustomTreeAction.TOGGLE", "自定义展开折叠动作",
                Collections.singletonList(
                    new ActionParam("nodeId", "String", "节点ID", true))),
            new ActionDef("CustomTreeAction.SELECT", "自定义选中动作",
                Collections.singletonList(
                    new ActionParam("nodeId", "String", "节点ID", true)))
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("TREE_NAVIGATION", "树形导航操作",
                Arrays.asList(
                    new PropertyDef("selectionMode", "Enum", false, "single",
                        "选择模式", Arrays.asList("single", "multiple"), null),
                    new PropertyDef("expandAll", "Boolean", false, "false",
                        "是否默认展开全部", null, null))),
            new BehaviorDef("LAZY_LOADING", "懒加载子节点",
                Arrays.asList(
                    new PropertyDef("lazyLoad", "Boolean", false, "false",
                        "是否懒加载子节点", null, null),
                    new PropertyDef("dataUrl", "String", true, null,
                        "子节点加载URL", null, null))),
            new BehaviorDef("NODE_OPERATIONS", "节点操作",
                Arrays.asList(
                    new PropertyDef("enableAdd", "Boolean", false, "false",
                        "是否启用新增节点", null, null),
                    new PropertyDef("enableDelete", "Boolean", false, "false",
                        "是否启用删除节点", null, null),
                    new PropertyDef("enableRename", "Boolean", false, "false",
                        "是否启用重命名节点", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("SELECT"),
            Arrays.asList("TreeCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule nodesMinRule = new ValidationRule();
        nodesMinRule.setPattern("nodes");
        nodesMinRule.setMin(1);

        ValidationRule selectCallbackRule = new ValidationRule();
        selectCallbackRule.setPattern("events[SELECT].callback");
        selectCallbackRule.setAllowedValues(Arrays.asList("TreeCallBack"));

        ValidationRule dataUrlRule = new ValidationRule();
        dataUrlRule.setPattern("properties.dataUrl");
        dataUrlRule.setAllowedValues(Collections.singletonList("non-empty"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(nodesMinRule, selectCallbackRule, dataUrlRule,
            pageCtxRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/TreeView.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "getSelectedNode()",
                "expand()",
                "collapse()",
                "toggle()",
                "getNodeById()"
            ),
            "TreeViewUIComponent",
            "CustomTreeViewMeta"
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
        templates.put("TOGGLE", Arrays.asList("TreeCallBack.toggle"));
        templates.put("SELECT", Arrays.asList("TreeCallBack.select"));
        templates.put("NODE_CLICK", Arrays.asList("TreeCallBack.select"));
        templates.put("LOAD_CHILDREN", Arrays.asList("TreeCallBack.loadChildren"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("TOGGLE", "TreeCallBack");
        mapping.put("SELECT", "TreeCallBack");
        mapping.put("NODE_CLICK", "TreeCallBack");
        mapping.put("LOAD_CHILDREN", "TreeCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomTreeAction.TOGGLE",
            "CustomTreeAction.SELECT",
            "CustomTreeAction.LOAD_CHILDREN"
        );
    }
}
