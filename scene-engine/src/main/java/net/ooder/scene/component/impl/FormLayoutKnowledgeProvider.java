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
 * FormLayout组件知识提供者 - 表单布局组件的完整四层知识实现
 *
 * <p>FormLayout是表单场景的核心组件，支持字段录入、保存、校验等操作。</p>
 */
@Component
public class FormLayoutKnowledgeProvider implements ComponentKnowledgeProvider {

    // ==================== 基础标识 ====================

    @Override
    public String getComponentType() {
        return "FormLayout";
    }

    @Override
    public String getUiKey() {
        return "ood.UI.FormLayout";
    }

    // ==================== L1: Identity ====================

    @Override
    public ComponentIdentity getIdentity() {
        return new ComponentIdentity(
            "FormLayout",
            "ood.UI.FormLayout",
            ComponentCategory.VIEW,
            "表单布局组件，支持字段录入、保存、校验等操作，是表单场景的核心组件",
            Arrays.asList("Form", "MForm")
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
            new PropertyDef("fields", "Array", true, null,
                "字段定义列表，每个字段包含caption/name/type",
                null, null),
            new PropertyDef("saveUrl", "String", true, null,
                "表单保存URL地址", null, null),
            new PropertyDef("dataUrl", "String", false, null,
                "表单数据加载URL地址", null, null),
            new PropertyDef("searchUrl", "String", false, null,
                "搜索查询URL地址", null, null),
            new PropertyDef("moduleViewType", "Enum", true, "FORMCONFIG",
                "模块视图类型", Arrays.asList("FORMCONFIG"), null),
            new PropertyDef("ButtonLayout", "Component", false, null,
                "按钮布局容器，包含操作按钮", null, null),
            new PropertyDef("Button", "Component", false, null,
                "操作按钮组件", null, null)
        );
    }

    private List<EventDef> buildEvents() {
        return Arrays.asList(
            new EventDef("SAVE", "表单保存",
                Collections.singletonList(
                    new EventParam("formData", "Object", "表单提交的数据"))),
            new EventDef("CANCEL", "表单取消",
                Collections.emptyList()),
            new EventDef("RESET", "表单重置",
                Collections.emptyList()),
            new EventDef("FIELD_CHANGE", "字段值变更",
                Arrays.asList(
                    new EventParam("fieldName", "String", "变更的字段名"),
                    new EventParam("newValue", "Object", "字段新值"),
                    new EventParam("oldValue", "Object", "字段旧值"))),
            new EventDef("BEFORE_SAVE", "保存前校验",
                Collections.singletonList(
                    new EventParam("formData", "Object", "待保存的表单数据"))),
            new EventDef("AFTER_SAVE", "保存后回调",
                Collections.singletonList(
                    new EventParam("result", "Object", "保存结果")))
        );
    }

    private List<ActionDef> buildActions() {
        return Arrays.asList(
            new ActionDef("FormCallBack.save", "表单保存回调",
                Collections.singletonList(
                    new ActionParam("formData", "Object", "表单数据", true))),
            new ActionDef("FormCallBack.cancel", "表单取消回调",
                Collections.emptyList()),
            new ActionDef("FormCallBack.reset", "表单重置回调",
                Collections.emptyList()),
            new ActionDef("FormCallBack.beforeSave", "保存前校验回调",
                Collections.singletonList(
                    new ActionParam("formData", "Object", "表单数据", true))),
            new ActionDef("FormCallBack.afterSave", "保存后回调",
                Collections.singletonList(
                    new ActionParam("result", "Object", "保存结果", true))),
            new ActionDef("CustomFormAction.SAVE", "自定义保存动作",
                Collections.singletonList(
                    new ActionParam("formData", "Object", "表单数据", true))),
            new ActionDef("CustomFormAction.RESET", "自定义重置动作",
                Collections.emptyList())
        );
    }

    private List<BehaviorDef> buildBehaviors() {
        return Arrays.asList(
            new BehaviorDef("FORM_SAVE", "表单保存操作",
                Arrays.asList(
                    new PropertyDef("saveUrl", "String", true, null,
                        "保存URL地址", null, null),
                    new PropertyDef("validateBeforeSave", "Boolean", false, "true",
                        "保存前是否校验", null, null))),
            new BehaviorDef("FORM_LOAD", "表单数据加载",
                Arrays.asList(
                    new PropertyDef("dataUrl", "String", true, null,
                        "数据加载URL", null, null),
                    new PropertyDef("autoLoad", "Boolean", false, "true",
                        "是否自动加载", null, null))),
            new BehaviorDef("FORM_RESET", "表单重置操作",
                Arrays.asList(
                    new PropertyDef("confirmBeforeReset", "Boolean", false, "true",
                        "重置前是否确认", null, null))),
            new BehaviorDef("FIELD_VALIDATION", "字段校验",
                Arrays.asList(
                    new PropertyDef("validateOnChange", "Boolean", false, "true",
                        "字段变更时是否校验", null, null),
                    new PropertyDef("showValidationMessage", "Boolean", false, "true",
                        "是否显示校验提示信息", null, null)))
        );
    }

    // ==================== L3: Constraints ====================

    @Override
    public ComponentConstraints getConstraints() {
        return new ComponentConstraints(
            buildSdkValidationRules(),
            Arrays.asList("PAGECTX"),
            Arrays.asList("SAVE"),
            Arrays.asList("FormCallBack"),
            Arrays.asList("???")
        );
    }

    @Override
    public List<ValidationRule> getValidationRules() {
        return buildSdkValidationRules();
    }

    private List<ValidationRule> buildSdkValidationRules() {
        ValidationRule fieldsMinRule = new ValidationRule();
        fieldsMinRule.setPattern("fields");
        fieldsMinRule.setMin(3);

        ValidationRule saveCallbackRule = new ValidationRule();
        saveCallbackRule.setPattern("events[SAVE].callback");
        saveCallbackRule.setAllowedValues(Arrays.asList("FormCallBack"));

        ValidationRule saveUrlRule = new ValidationRule();
        saveUrlRule.setPattern("properties.saveUrl");
        saveUrlRule.setAllowedValues(Collections.singletonList("non-empty"));

        ValidationRule pageCtxRule = new ValidationRule();
        pageCtxRule.setPattern("companionComponents.PAGECTX");
        pageCtxRule.setAllowedValues(Collections.singletonList("present"));

        ValidationRule buttonContainerRule = new ValidationRule();
        buttonContainerRule.setPattern("properties.ButtonLayout,properties.Button");
        buttonContainerRule.setAllowedValues(Collections.singletonList("at-least-one"));

        ValidationRule fieldTypeMappingRule = new ValidationRule();
        fieldTypeMappingRule.setPattern("fields[].type");
        fieldTypeMappingRule.setAllowedValues(Arrays.asList(
            "date->DatePicker", "status->ComboInput", "reason->TextArea",
            "number->NumberInput", "text->TextInput", "string->TextInput"));

        ValidationRule noDefaultFieldsRule = new ValidationRule();
        noDefaultFieldsRule.setPattern("fields[].name");
        noDefaultFieldsRule.setForbiddenValues(new ArrayList<Object>(Arrays.asList("ID", "名称", "编码", "状态")));

        ValidationRule noGarbledRule = new ValidationRule();
        noGarbledRule.setPattern("*");
        noGarbledRule.setAllowedValues(Collections.singletonList("no-???"));

        return Arrays.asList(fieldsMinRule, saveCallbackRule, saveUrlRule,
            pageCtxRule, buttonContainerRule, fieldTypeMappingRule,
            noDefaultFieldsRule, noGarbledRule);
    }

    // ==================== L4: SourceInfo ====================

    @Override
    public ComponentSourceInfo getSourceInfo() {
        return new ComponentSourceInfo(
            "ood/js/UI/FormLayout.js",
            Arrays.asList(
                "appearances.js",
                "behaviors.js",
                "datamodel.js",
                "templates.js",
                "events.js",
                "_parts.js"
            ),
            Arrays.asList(
                "getValues()",
                "setValues()",
                "validate()",
                "reset()",
                "getFieldByName()"
            ),
            "FormLayoutUIComponent",
            "CustomFormDataMeta"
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
        templates.put("SAVE", Arrays.asList("FormCallBack.save"));
        templates.put("CANCEL", Arrays.asList("FormCallBack.cancel"));
        templates.put("RESET", Arrays.asList("FormCallBack.reset"));
        templates.put("FIELD_CHANGE", Collections.emptyList());
        templates.put("BEFORE_SAVE", Arrays.asList("FormCallBack.beforeSave"));
        templates.put("AFTER_SAVE", Arrays.asList("FormCallBack.afterSave"));
        return templates;
    }

    // ==================== Callback Mapping ====================

    @Override
    public Map<String, String> getCallbackMapping() {
        Map<String, String> mapping = new LinkedHashMap<>();
        mapping.put("SAVE", "FormCallBack");
        mapping.put("CANCEL", "FormCallBack");
        mapping.put("RESET", "FormCallBack");
        mapping.put("FIELD_CHANGE", "FormCallBack");
        mapping.put("BEFORE_SAVE", "FormCallBack");
        mapping.put("AFTER_SAVE", "FormCallBack");
        return mapping;
    }

    // ==================== Action Mapping ====================

    @Override
    public List<String> getActionMapping() {
        return Arrays.asList(
            "CustomFormAction.SAVE",
            "CustomFormAction.RESET"
        );
    }
}
