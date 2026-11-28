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
 * EChart组件知识提供者 - ECharts图表组件的完整四层知识实现
 *
 * <p>EChart是基于Apache ECharts的图表组件，支持丰富的图表类型、3D图表、
 * 大数据集可视化、富交互和动画效果，是图表场景的默认推荐引擎。</p>
 *
 * <p>与FChartKnowledgeProvider对称，补全Chart场景的知识层。</p>
 */
@Component
public class EChartKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "ECharts";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.ECharts";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "ECharts",
            "ood.UI.ECharts",
            ComponentCategory.CHART,
            "ECharts图表组件，支持柱状/折线/饼图/散点/雷达/热力图等多种图表类型，"
                + "支持3D图表、大数据集可视化、富交互和动画，是图表场景的默认推荐引擎",
            Arrays.asList("ECharts", "echarts", "Chart")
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
                Arrays.asList("bar", "line", "pie", "scatter", "radar", "area",
                    "heatmap", "funnel", "gauge", "graph", "candlestick"), null),
            new PropertyDef("chartOption", "Object", false, null,
                "ECharts配置对象(series/xAxis/yAxis/legend/tooltip等完整option)", null, null),
            new PropertyDef("dataUrl", "String", false, null,
                "图表数据加载URL地址(与chartOption至少配置一项)", null, null),
            new PropertyDef("chartCDN", "String", false, "/plugins/echarts/echarts.min.js",
                "ECharts库CDN路径", null, null),
            new PropertyDef("chartCDNGL", "String", false, "/plugins/echarts/echarts-gl.min.js",
                "ECharts-GL库CDN路径(3D图表需要)", null, null),
            new PropertyDef("chartTheme", "String", false, "",
                "ECharts主题(空为默认主题,可选dark/infographic/shine等)", null, null),
            new PropertyDef("chartRenderer", "Enum", false, "canvas",
                "渲染器(canvas性能优,svg可缩放)",
                Arrays.asList("canvas", "svg"), null),
            new PropertyDef("chartWidth", "String", false, "100%",
                "图表宽度", null, null),
            new PropertyDef("chartHeight", "String", false, "400",
                "图表高度", null, null),
            new PropertyDef("realTimePoints", "Number", false, "5",
                "实时数据点数量(实时刷新场景)", null, null),
            new PropertyDef("xAxisDateFormatter", "String", false, "hh:mm:ss",
                "X轴日期格式(时间序列场景)", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "ECHARTSCONFIG",
                "模块视图类型", Arrays.asList("ECHARTSCONFIG"), null)
        );
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("RELOAD", "图表数据重新加载",
                Collections.singletonList(
                    new EventParam("chartOption", "Object", "重新加载后的ECharts配置"))),
            new EventDef("CLICK", "图表数据点点击",
                Arrays.asList(
                    new EventParam("dataIndex", "Number", "点击的数据索引"),
                    new EventParam("dataItem", "Object", "点击的数据项"),
                    new EventParam("seriesIndex", "Number", "系列索引"))),
            new EventDef("DATA_LOAD", "数据加载完成",
                Collections.singletonList(
                    new EventParam("chartOption", "Object", "加载后的ECharts配置"))),
            new EventDef("RENDER_COMPLETE", "图表渲染完成(rendered事件)",
                Collections.emptyList()),
            new EventDef("LEGEND_TOGGLE", "图例切换显隐(legendselectchanged事件)",
                Collections.singletonList(
                    new EventParam("legendName", "String", "切换的图例名称"))),
            new EventDef("DATA_ZOOM", "数据区域缩放(datazoom事件)",
                Arrays.asList(
                    new EventParam("start", "Number", "缩放起始百分比"),
                    new EventParam("end", "Number", "缩放结束百分比"))),
            new EventDef("EXPORT", "图表导出图片",
                Collections.singletonList(
                    new EventParam("exportFormat", "String", "导出格式(png/jpeg/svg)")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("ChartCallBack.reload", "图表重新加载回调",
                Collections.singletonList(
                    new ActionParam("chartOption", "Object", "ECharts配置", true))),
            new ActionDef("ChartCallBack.click", "图表数据点点击回调",
                Arrays.asList(
                    new ActionParam("dataIndex", "Number", "数据索引", true),
                    new ActionParam("dataItem", "Object", "数据项", true))),
            new ActionDef("ChartCallBack.dataLoad", "数据加载回调",
                Collections.singletonList(
                    new ActionParam("chartOption", "Object", "ECharts配置", true))),
            new ActionDef("ChartCallBack.setOption", "动态设置配置回调",
                Collections.singletonList(
                    new ActionParam("chartOption", "Object", "新的ECharts配置", true))),
            new ActionDef("ChartCallBack.refresh", "刷新图表回调",
                Collections.emptyList()),
            new ActionDef("ChartCallBack.resize", "调整尺寸回调",
                Arrays.asList(
                    new ActionParam("width", "String", "宽度", false),
                    new ActionParam("height", "String", "高度", false))),
            new ActionDef("CustomChartAction.RELOAD", "自定义图表重载动作",
                Collections.singletonList(
                    new ActionParam("dataUrl", "String", "数据URL", false))),
            new ActionDef("CustomChartAction.EXPORTIMAGE", "自定义图表导出图片动作",
                Collections.singletonList(
                    new ActionParam("format", "String", "导出格式(png/jpeg/svg)", false)))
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
                    new PropertyDef("drillDown", "Boolean", false, "false",
                        "是否启用钻取", null, null))),
            new BehaviorDef("CHART_LEGEND_INTERACTION", "图例交互",
                Arrays.asList(
                    new PropertyDef("enableLegendToggle", "Boolean", false, "true",
                        "是否启用图例显隐切换", null, null),
                    new PropertyDef("legendPosition", "String", false, "top",
                        "图例位置(top/bottom/left/right)", null, null))),
            new BehaviorDef("CHART_DATA_ZOOM", "数据区域缩放",
                Arrays.asList(
                    new PropertyDef("enableZoom", "Boolean", false, "false",
                        "是否启用数据缩放", null, null),
                    new PropertyDef("zoomType", "String", false, "inside",
                        "缩放类型(inside/slider)", null, null))),
            new BehaviorDef("CHART_EXPORT", "图表导出",
                Arrays.asList(
                    new PropertyDef("enableExport", "Boolean", false, "true",
                        "是否启用导出功能", null, null),
                    new PropertyDef("exportFormats", "Array", false, "['PNG','JPEG','SVG']",
                        "支持的导出格式", null, null))),
            new BehaviorDef("CHART_REAL_TIME_UPDATE", "实时数据更新",
                Arrays.asList(
                    new PropertyDef("realTimeUpdate", "Boolean", false, "false",
                        "是否启用实时更新", null, null),
                    new PropertyDef("realTimePoints", "Number", false, "5",
                        "实时数据点数量", null, null))),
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
        chartTypeRule.setAllowedValues(Arrays.asList(
            "bar", "line", "pie", "scatter", "radar", "area",
            "heatmap", "funnel", "gauge", "graph", "candlestick"));

        ValidationRule reloadCallbackRule = new ValidationRule();
        reloadCallbackRule.setPattern("events[RELOAD].callback");
        reloadCallbackRule.setAllowedValues(Arrays.asList("ChartCallBack"));

        ValidationRule chartOptionOrDataUrlRule = new ValidationRule();
        chartOptionOrDataUrlRule.setPattern("properties.chartOption,properties.dataUrl");
        chartOptionOrDataUrlRule.setAllowedValues(Collections.singletonList("at-least-one"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule noDefaultDataRule = new ValidationRule();
        noDefaultDataRule.setPattern("properties.chartOption");
        noDefaultDataRule.setForbiddenValues(new ArrayList<Object>(Arrays.asList("default", "sample", "demo")));

        ValidationRule actionMappingRule = new ValidationRule();
        actionMappingRule.setPattern("actionMapping");
        actionMappingRule.setAllowedValues(Arrays.asList(
            "CustomChartAction.RELOAD", "CustomChartAction.EXPORTIMAGE",
            "ChartCallBack.setOption", "ChartCallBack.refresh", "ChartCallBack.resize"));

        ValidationRule rendererRule = new ValidationRule();
        rendererRule.setPattern("properties.chartRenderer");
        rendererRule.setAllowedValues(Arrays.asList("canvas", "svg"));

        ValidationRule moduleViewTypeRule = new ValidationRule();
        moduleViewTypeRule.setPattern("properties.moduleViewType");
        moduleViewTypeRule.setAllowedValues(Collections.singletonList("ECHARTSCONFIG"));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(chartTypeRule, reloadCallbackRule, chartOptionOrDataUrlRule,
            pageCtxRule, noDefaultDataRule, actionMappingRule, rendererRule,
            moduleViewTypeRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/ECharts.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "getECharts()",
                "setChartOption(option, force)",
                "setOptionUpdater(updater, force)",
                "refresh()",
                "resize()",
                "getWidget()"
            ),
            "EChartUIComponent",
            "CustomEChartDataMeta"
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
        templates.put("LEGEND_TOGGLE", Arrays.asList("ChartCallBack.setOption"));
        templates.put("DATA_ZOOM", Arrays.asList("ChartCallBack.setOption"));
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
        mapping.put("LEGEND_TOGGLE", "ChartCallBack");
        mapping.put("DATA_ZOOM", "ChartCallBack");
        mapping.put("EXPORT", "ChartCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomChartAction.RELOAD",
            "CustomChartAction.EXPORTIMAGE",
            "ChartCallBack.setOption",
            "ChartCallBack.refresh",
            "ChartCallBack.resize"
        );
    }
}
