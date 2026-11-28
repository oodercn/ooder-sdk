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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FChart组件知识提供者 - FusionCharts图表组件的完整四层知识实现
 *
 * <p>FChart是基于FusionCharts的图表组件，支持多种图表类型的数据可视化和交互。</p>
 */
@Component
public class FChartKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "FChart";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.FusionChartsXT";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "FChart",
            "ood.UI.FusionChartsXT",
            ComponentCategory.CHART,
            "FusionCharts图表组件，支持多种图表类型的数据可视化和交互，是图表场景的核心组件",
            Arrays.asList("FusionCharts", "FusionChartsXT")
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
                "图表标题", null, null),
            new PropertyDef("chartType", "Enum", true, null,
                "图表类型",
                Arrays.asList("bar", "line", "pie", "doughnut", "area", "scatter", "combo"), null),
            new PropertyDef("JSONData", "Object", false, null,
                "图表JSON数据（静态数据）", null, null),
            new PropertyDef("dataUrl", "String", false, null,
                "图表数据加载URL地址", null, null),
            new PropertyDef("chartWidth", "String", false, "100%",
                "图表宽度", null, null),
            new PropertyDef("chartHeight", "String", false, "400",
                "图表高度", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "CHARTCONFIG",
                "模块视图类型", Arrays.asList("CHARTCONFIG"), null)
        );
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("RELOAD", "图表数据重新加载",
                Collections.singletonList(
                    new EventParam("chartData", "Object", "重新加载后的图表数据"))),
            new EventDef("CLICK", "图表元素点击",
                Arrays.asList(
                    new EventParam("dataIndex", "Number", "点击的数据索引"),
                    new EventParam("dataItem", "Object", "点击的数据项"))),
            new EventDef("DATA_LOAD", "数据加载完成",
                Collections.singletonList(
                    new EventParam("chartData", "Object", "加载的图表数据"))),
            new EventDef("RENDER_COMPLETE", "图表渲染完成",
                Collections.emptyList()),
            new EventDef("EXPORT", "图表导出",
                Collections.singletonList(
                    new EventParam("exportFormat", "String", "导出格式")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("ChartCallBack.reload", "图表重新加载回调",
                Collections.singletonList(
                    new ActionParam("chartData", "Object", "图表数据", true))),
            new ActionDef("ChartCallBack.click", "图表元素点击回调",
                Arrays.asList(
                    new ActionParam("dataIndex", "Number", "数据索引", true),
                    new ActionParam("dataItem", "Object", "数据项", true))),
            new ActionDef("ChartCallBack.dataLoad", "数据加载回调",
                Collections.singletonList(
                    new ActionParam("chartData", "Object", "图表数据", true))),
            new ActionDef("CustomChartAction.RELOAD", "自定义图表重载动作",
                Collections.singletonList(
                    new ActionParam("dataUrl", "String", "数据URL", false))),
            new ActionDef("CustomChartAction.EXPORTIMAGE", "自定义图表导出图片动作",
                Collections.singletonList(
                    new ActionParam("format", "String", "导出格式", false)))
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("CHART_DATA_LOADING", "图表数据加载",
                Arrays.asList(
                    new PropertyDef("dataUrl", "String", true, null,
                        "数据加载URL", null, null),
                    new PropertyDef("autoLoad", "Boolean", false, "true",
                        "是否自动加载", null, null))),
            new BehaviorDef("CHART_CLICK_INTERACTION", "图表点击交互",
                Arrays.asList(
                    new PropertyDef("enableClick", "Boolean", false, "true",
                        "是否启用点击交互", null, null),
                    new PropertyDef("clickHighlight", "Boolean", false, "true",
                        "点击是否高亮", null, null))),
            new BehaviorDef("CHART_EXPORT", "图表导出",
                Arrays.asList(
                    new PropertyDef("enableExport", "Boolean", false, "true",
                        "是否启用导出功能", null, null),
                    new PropertyDef("exportFormats", "Array", false, "['PNG','PDF']",
                        "支持的导出格式", null, null))),
            new BehaviorDef("CHART_DYNAMIC_RELOAD", "图表动态重载",
                Arrays.asList(
                    new PropertyDef("reloadOnParamChange", "Boolean", false, "true",
                        "参数变更时是否自动重载", null, null),
                    new PropertyDef("showLoading", "Boolean", false, "true",
                        "加载时是否显示loading", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("RELOAD"),
            Arrays.asList("ChartCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule chartTypeRule = new ValidationRule();
        chartTypeRule.setPattern("properties.chartType");
        chartTypeRule.setAllowedValues(Arrays.asList("bar", "line", "pie", "doughnut", "area", "scatter", "combo"));

        ValidationRule reloadCallbackRule = new ValidationRule();
        reloadCallbackRule.setPattern("events[RELOAD].callback");
        reloadCallbackRule.setAllowedValues(Arrays.asList("ChartCallBack"));

        ValidationRule dataUrlOrJsonRule = new ValidationRule();
        dataUrlOrJsonRule.setPattern("properties.dataUrl,properties.JSONData");
        dataUrlOrJsonRule.setAllowedValues(Collections.singletonList("at-least-one"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule noDefaultDataRule = new ValidationRule();
        noDefaultDataRule.setPattern("properties.JSONData");
        noDefaultDataRule.setForbiddenValues(new ArrayList<Object>(Arrays.asList("default", "sample", "demo")));

        ValidationRule actionMappingRule = new ValidationRule();
        actionMappingRule.setPattern("actionMapping");
        actionMappingRule.setAllowedValues(Arrays.asList("CustomChartAction.RELOAD", "CustomChartAction.EXPORTIMAGE"));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(chartTypeRule, reloadCallbackRule, dataUrlOrJsonRule,
            pageCtxRule, noDefaultDataRule, actionMappingRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/FusionChartsXT.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "setJSONData()",
                "getJSONData()",
                "setChartData()",
                "exportChart()"
            ),
            "FChartUIComponent",
            "CustomChartDataMeta"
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
        templates.put("RELOAD", Arrays.asList("ChartCallBack.reload"));
        templates.put("CLICK", Arrays.asList("ChartCallBack.click"));
        templates.put("DATA_LOAD", Arrays.asList("ChartCallBack.dataLoad"));
        templates.put("RENDER_COMPLETE", Collections.emptyList());
        templates.put("EXPORT", Arrays.asList("CustomChartAction.EXPORTIMAGE"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("RELOAD", "ChartCallBack");
        mapping.put("CLICK", "ChartCallBack");
        mapping.put("DATA_LOAD", "ChartCallBack");
        mapping.put("RENDER_COMPLETE", "ChartCallBack");
        mapping.put("EXPORT", "ChartCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomChartAction.RELOAD",
            "CustomChartAction.EXPORTIMAGE"
        );
    }
}
