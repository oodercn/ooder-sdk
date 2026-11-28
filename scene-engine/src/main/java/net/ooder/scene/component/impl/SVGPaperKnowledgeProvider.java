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
 * SVGPaper组件知识提供者 - SVGPaper图形画布组件的完整四层知识实现
 *
 * <p>SVGPaper是基于Raphael.js的SVG矢量图形画布组件，支持流程图、架构图、组织架构图、
 * 思维导图等多种图形类型，提供丰富的SVG元素(矩形/圆/椭圆/路径/连线等)和交互能力，
 * 是svgPaper场景的核心渲染引擎。</p>
 *
 * <p>与EChartKnowledgeProvider/FChartKnowledgeProvider对称，补全SVG场景的知识层。
 * 参照*Chart闭环设计对齐，支持svg-paper-build十阶段场景流程。</p>
 */
@Component
public class SVGPaperKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "SVGPaper";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.SVGPaper";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "SVGPaper",
            "ood.UI.SVGPaper",
            ComponentCategory.CONTAINER,
            "SVG矢量图形画布组件，支持流程图/架构图/组织架构图/思维导图等多种图形类型，"
                + "基于Raphael.js提供丰富的SVG元素和交互能力，是svgPaper场景的核心渲染引擎",
            Arrays.asList("SVGPaper", "svgpaper", "svg_paper", "SVG", "svg", "流程图", "架构图")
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
                "画布标题", null, null),
            new PropertyDef("diagramType", "Enum", true, null,
                "图形类型",
                Arrays.asList("flowchart", "architecture", "orgchart", "mindmap",
                    "topology", "sequence", "class", "erd", "network", "custom"), null),
            new PropertyDef("html", "String", false, null,
                "SVG内容(HTML字符串形式,与childrens至少配置一项)", null, null),
            new PropertyDef("childrens", "Array", false, null,
                "SVG子元素列表(每个元素含key/properties/alias)", null, null),
            new PropertyDef("iframeAutoLoad", "String", false, null,
                "iframe自动加载URL(外部SVG文件)", null, null),
            new PropertyDef("scaleChildren", "Boolean", false, "false",
                "是否缩放子元素", null, null),
            new PropertyDef("overflow", "String", false, null,
                "溢出处理(auto/hidden/scroll)", null, null),
            new PropertyDef("graphicZIndex", "Number", false, "0",
                "图形层z-index", null, null),
            new PropertyDef("width", "String", false, "32em",
                "画布宽度", null, null),
            new PropertyDef("height", "String", false, "25em",
                "画布高度", null, null),
            new PropertyDef("theme", "String", false, "light",
                "主题(light/dark)", null, null),
            new PropertyDef("layout", "Enum", false, "vertical",
                "布局类型",
                Arrays.asList("vertical", "horizontal", "layered", "tree", "mindmap", "radial"), null),
            new PropertyDef("moduleViewType", "Enum", true, "SVGPAPERCONFIG",
                "模块视图类型", Arrays.asList("SVGPAPERCONFIG"), null)
        );
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("RENDER", "SVG画布渲染完成",
                Collections.singletonList(
                    new EventParam("paper", "Object", "Raphael画布对象"))),
            new EventDef("CLICK", "SVG元素点击",
                Arrays.asList(
                    new EventParam("element", "Object", "点击的SVG元素"),
                    new EventParam("svgTag", "String", "元素标签(Shapes:Rect等)"),
                    new EventParam("index", "Number", "元素索引"))),
            new EventDef("DRAG_START", "SVG元素拖拽开始",
                Arrays.asList(
                    new EventParam("element", "Object", "拖拽的SVG元素"),
                    new EventParam("startX", "Number", "起始X坐标"),
                    new EventParam("startY", "Number", "起始Y坐标"))),
            new EventDef("DRAG_END", "SVG元素拖拽结束",
                Arrays.asList(
                    new EventParam("element", "Object", "拖拽的SVG元素"),
                    new EventParam("endX", "Number", "结束X坐标"),
                    new EventParam("endY", "Number", "结束Y坐标"))),
            new EventDef("ELEMENT_ADD", "SVG元素添加",
                Collections.singletonList(
                    new EventParam("element", "Object", "添加的SVG元素"))),
            new EventDef("ELEMENT_REMOVE", "SVG元素移除",
                Collections.singletonList(
                    new EventParam("element", "Object", "移除的SVG元素"))),
            new EventDef("EXPORT", "导出SVG",
                Collections.singletonList(
                    new EventParam("svgString", "String", "SVG字符串")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("SvgPaperCallBack.render", "SVG画布渲染回调",
                Collections.singletonList(
                    new ActionParam("childrens", "Array", "SVG子元素列表", true))),
            new ActionDef("SvgPaperCallBack.click", "SVG元素点击回调",
                Arrays.asList(
                    new ActionParam("element", "Object", "点击的SVG元素", true),
                    new ActionParam("svgTag", "String", "元素标签", false))),
            new ActionDef("SvgPaperCallBack.append", "追加SVG元素回调",
                Collections.singletonList(
                    new ActionParam("element", "Object", "追加的SVG元素", true))),
            new ActionDef("SvgPaperCallBack.removeChildren", "移除子元素回调",
                Collections.emptyList()),
            new ActionDef("SvgPaperCallBack.setChildren", "设置子元素回调",
                Collections.singletonList(
                    new ActionParam("childrens", "Array", "SVG子元素列表", true))),
            new ActionDef("CustomSvgAction.RELOAD", "自定义SVG重载动作",
                Collections.singletonList(
                    new ActionParam("html", "String", "SVG内容", false))),
            new ActionDef("CustomSvgAction.EXPORT", "自定义SVG导出动作",
                Collections.singletonList(
                    new ActionParam("format", "String", "导出格式(svg/png)", false)))
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("SVG_RENDER", "SVG画布渲染",
                Arrays.asList(
                    new PropertyDef("autoRender", "Boolean", false, "true",
                        "是否自动渲染", null, null),
                    new PropertyDef("diagramType", "String", true, null,
                        "图形类型", null, null))),
            new BehaviorDef("SVG_CLICK_INTERACTION", "SVG元素点击交互",
                Arrays.asList(
                    new PropertyDef("enableClick", "Boolean", false, "true",
                        "是否启用点击交互", null, null),
                    new PropertyDef("showTooltip", "Boolean", false, "true",
                        "是否显示提示", null, null))),
            new BehaviorDef("SVG_DRAG_INTERACTION", "SVG元素拖拽交互",
                Arrays.asList(
                    new PropertyDef("enableDrag", "Boolean", false, "false",
                        "是否启用拖拽", null, null),
                    new PropertyDef("snapToGrid", "Boolean", false, "false",
                        "是否网格对齐", null, null))),
            new BehaviorDef("SVG_LAYOUT", "SVG布局管理",
                Arrays.asList(
                    new PropertyDef("layout", "String", false, "vertical",
                        "布局类型", null, null),
                    new PropertyDef("autoLayout", "Boolean", false, "true",
                        "是否自动布局", null, null))),
            new BehaviorDef("SVG_EXPORT", "SVG导出",
                Arrays.asList(
                    new PropertyDef("enableExport", "Boolean", false, "true",
                        "是否启用导出", null, null),
                    new PropertyDef("exportFormats", "Array", false, "['SVG','PNG']",
                        "支持的导出格式", null, null))),
            new BehaviorDef("SVG_DYNAMIC_UPDATE", "SVG动态更新",
                Arrays.asList(
                    new PropertyDef("dynamicUpdate", "Boolean", false, "false",
                        "是否启用动态更新", null, null),
                    new PropertyDef("updateInterval", "Number", false, "5000",
                        "更新间隔(ms)", null, null))),
            new BehaviorDef("SVG_SCALE", "SVG缩放",
                Arrays.asList(
                    new PropertyDef("enableZoom", "Boolean", false, "true",
                        "是否启用缩放", null, null),
                    new PropertyDef("scaleChildren", "Boolean", false, "false",
                        "是否缩放子元素", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("RENDER"),
            Arrays.asList("SvgPaperCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule diagramTypeRule = new ValidationRule();
        diagramTypeRule.setPattern("properties.diagramType");
        diagramTypeRule.setAllowedValues(Arrays.asList(
            "flowchart", "architecture", "orgchart", "mindmap",
            "topology", "sequence", "class", "erd", "network", "custom"));

        ValidationRule renderCallbackRule = new ValidationRule();
        renderCallbackRule.setPattern("events[RENDER].callback");
        renderCallbackRule.setAllowedValues(Arrays.asList("SvgPaperCallBack"));

        ValidationRule htmlOrChildrensRule = new ValidationRule();
        htmlOrChildrensRule.setPattern("properties.html,properties.childrens");
        htmlOrChildrensRule.setAllowedValues(Collections.singletonList("at-least-one"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule noDefaultDataRule = new ValidationRule();
        noDefaultDataRule.setPattern("properties.html");
        noDefaultDataRule.setForbiddenValues(new ArrayList<Object>(Arrays.asList("default", "sample", "demo")));

        ValidationRule actionMappingRule = new ValidationRule();
        actionMappingRule.setPattern("actionMapping");
        actionMappingRule.setAllowedValues(Arrays.asList(
            "CustomSvgAction.RELOAD", "CustomSvgAction.EXPORT",
            "SvgPaperCallBack.setChildren", "SvgPaperCallBack.append", "SvgPaperCallBack.removeChildren"));

        ValidationRule layoutRule = new ValidationRule();
        layoutRule.setPattern("properties.layout");
        layoutRule.setAllowedValues(Arrays.asList("vertical", "horizontal", "layered", "tree", "mindmap", "radial"));

        ValidationRule moduleViewTypeRule = new ValidationRule();
        moduleViewTypeRule.setPattern("properties.moduleViewType");
        moduleViewTypeRule.setAllowedValues(Collections.singletonList("SVGPAPERCONFIG"));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(diagramTypeRule, renderCallbackRule, htmlOrChildrensRule,
            pageCtxRule, noDefaultDataRule, actionMappingRule, layoutRule,
            moduleViewTypeRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/SVGPaper.js",
            Arrays.asList(
                "ThirdParty/raphael.js"
            ),
            Arrays.asList(
                "getPaper()",
                "getSVGString()",
                "setChildren(childrens, inster)",
                "append(target, pre, base)",
                "getWidget()"
            ),
            "SVGPaperUIComponent",
            "CustomSVGPaperDataMeta"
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
        templates.put("RENDER", Arrays.asList("SvgPaperCallBack.render"));
        templates.put("CLICK", Arrays.asList("SvgPaperCallBack.click"));
        templates.put("DRAG_START", Collections.emptyList());
        templates.put("DRAG_END", Collections.emptyList());
        templates.put("ELEMENT_ADD", Arrays.asList("SvgPaperCallBack.append"));
        templates.put("ELEMENT_REMOVE", Arrays.asList("SvgPaperCallBack.removeChildren"));
        templates.put("EXPORT", Arrays.asList("CustomSvgAction.EXPORT"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("RENDER", "SvgPaperCallBack");
        mapping.put("CLICK", "SvgPaperCallBack");
        mapping.put("DRAG_START", "SvgPaperCallBack");
        mapping.put("DRAG_END", "SvgPaperCallBack");
        mapping.put("ELEMENT_ADD", "SvgPaperCallBack");
        mapping.put("ELEMENT_REMOVE", "SvgPaperCallBack");
        mapping.put("EXPORT", "SvgPaperCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomSvgAction.RELOAD",
            "CustomSvgAction.EXPORT",
            "SvgPaperCallBack.setChildren",
            "SvgPaperCallBack.append",
            "SvgPaperCallBack.removeChildren"
        );
    }
}
