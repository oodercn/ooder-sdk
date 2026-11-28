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
 * TreeGrid组件知识提供者 - 树形表格组件的完整四层知识实现
 *
 * <p>TreeGrid是CRUD列表场景的核心组件，支持树形结构和表格展示。</p>
 */
@Component
public class TreeGridKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "TreeGrid";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.TreeGrid";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "TreeGrid",
            "ood.UI.TreeGrid",
            ComponentCategory.VIEW,
            "树形表格组件，支持树形结构和表格展示，是CRUD列表场景的核心组件",
            Arrays.asList("Grid", "TableGrid")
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
                "数据加载URL地址", null, null),
            new PropertyDef("saveUrl", "String", false, null,
                "数据保存URL地址", null, null),
            new PropertyDef("searchUrl", "String", false, null,
                "搜索查询URL地址", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "GRIDCONFIG",
                "模块视图类型", Arrays.asList("GRIDCONFIG"), null),
            new PropertyDef("columns", "Array", true, null,
                "列定义列表，每个列包含field/caption/width",
                null, null),
            new PropertyDef("children", "Array", false, null,
                "树形子节点嵌套结构",
                null, buildColumnChildProperties())
        );
    }

    private Map<String, PropertyDef> buildColumnChildProperties() {
        Map<String, PropertyDef> children = new LinkedHashMap<>();
        children.put("field", new PropertyDef("field", "String", true, null,
            "列字段名（对应数据属性）", null, null));
        children.put("caption", new PropertyDef("caption", "String", true, null,
            "列标题（显示名称）", null, null));
        children.put("width", new PropertyDef("width", "Number", false, "150",
            "列宽度（像素值）", null, null));
        return children;
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("RELOAD", "数据重新加载",
                Collections.singletonList(
                    new EventParam("data", "Object", "重新加载后的数据"))),
            new EventDef("DBLCLICK", "双击行",
                Collections.singletonList(
                    new EventParam("row", "Object", "双击的行数据对象"))),
            new EventDef("CMD_EDIT", "编辑命令",
                Collections.singletonList(
                    new EventParam("rowData", "Object", "待编辑的行数据对象"))),
            new EventDef("CMD_DELETE", "删除命令",
                Collections.singletonList(
                    new EventParam("rowData", "Object", "待删除的行数据对象"))),
            new EventDef("CMD_ADD", "新增命令",
                Collections.emptyList()),
            new EventDef("ROW_CLICK", "行点击",
                Collections.singletonList(
                    new EventParam("row", "Object", "点击的行数据对象")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("GridCallBack.reload", "数据重新加载回调",
                Collections.singletonList(
                    new ActionParam("gridData", "Object", "表格数据", true))),
            new ActionDef("GridCallBack.dblclick", "双击行回调",
                Collections.singletonList(
                    new ActionParam("rowData", "Object", "行数据", true))),
            new ActionDef("GridCallBack.cmdEdit", "编辑命令回调",
                Collections.singletonList(
                    new ActionParam("rowData", "Object", "行数据", true))),
            new ActionDef("GridCallBack.cmdDelete", "删除命令回调",
                Collections.singletonList(
                    new ActionParam("rowData", "Object", "行数据", true))),
            new ActionDef("GridCallBack.cmdAdd", "新增命令回调",
                Collections.emptyList())
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("CRUD_OPERATIONS", "CRUD增删改查操作（新增/编辑/删除）",
                Arrays.asList(
                    new PropertyDef("enableAdd", "Boolean", false, "true",
                        "是否启用新增操作", null, null),
                    new PropertyDef("enableEdit", "Boolean", false, "true",
                        "是否启用编辑操作", null, null),
                    new PropertyDef("enableDelete", "Boolean", false, "true",
                        "是否启用删除操作", null, null))),
            new BehaviorDef("DATA_LOADING", "通过URL加载数据",
                Arrays.asList(
                    new PropertyDef("dataUrl", "String", true, null,
                        "数据加载URL", null, null),
                    new PropertyDef("autoLoad", "Boolean", false, "true",
                        "是否自动加载", null, null))),
            new BehaviorDef("SELECTION_TRACKING", "行选择追踪",
                Arrays.asList(
                    new PropertyDef("selectionMode", "Enum", false, "single",
                        "选择模式", Arrays.asList("single", "multiple"), null),
                    new PropertyDef("persistSelection", "Boolean", false, "false",
                        "是否持久化选择状态", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("RELOAD"),
            Arrays.asList("GridCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule columnMinRule = new ValidationRule();
        columnMinRule.setPattern("columns");
        columnMinRule.setMin(3);

        ValidationRule reloadCallbackRule = new ValidationRule();
        reloadCallbackRule.setPattern("events[RELOAD].callback");
        reloadCallbackRule.setAllowedValues(Arrays.asList("GridCallBack"));

        ValidationRule dataUrlRule = new ValidationRule();
        dataUrlRule.setPattern("properties.dataUrl");
        dataUrlRule.setAllowedValues(Collections.singletonList("non-empty"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule crudMinRule = new ValidationRule();
        crudMinRule.setPattern("behaviors.CRUD_OPERATIONS");
        crudMinRule.setMin(2);

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(columnMinRule, reloadCallbackRule, dataUrlRule,
            pageCtxRule, crudMinRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/TreeGrid.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "getSelectedRow()",
                "reload()",
                "setData()",
                "getColumnById()"
            ),
            "TreeGridUIComponent",
            "CustomTreeGridDataMeta"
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

        // WITH_SCHEMA 及以上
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

        // FULL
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
        templates.put("RELOAD", Arrays.asList("GridCallBack.reload"));
        templates.put("DBLCLICK", Arrays.asList("GridCallBack.dblclick"));
        templates.put("CMD_EDIT", Arrays.asList("GridCallBack.cmdEdit"));
        templates.put("CMD_DELETE", Arrays.asList("GridCallBack.cmdDelete"));
        templates.put("CMD_ADD", Arrays.asList("GridCallBack.cmdAdd"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("RELOAD", "GridCallBack");
        mapping.put("DBLCLICK", "GridCallBack");
        mapping.put("CMD_EDIT", "GridCallBack");
        mapping.put("CMD_DELETE", "GridCallBack");
        mapping.put("CMD_ADD", "GridCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomTreeGridAction.RELOAD",
            "CustomTreeGridAction.EXPORT"
        );
    }
}
