package net.ooder.scene.component;

import java.util.List;
import java.util.Map;

/**
 * L2 Schema信息 - 组件的结构化定义
 *
 * <p>用于配置生成阶段，包含组件的属性、事件、动作和行为定义，
 * 使LLM能够生成正确的组件配置。</p>
 */
public class ComponentSchema {

    /** 属性定义列表 */
    private List<PropertyDef> properties;

    /** 事件定义列表 */
    private List<EventDef> events;

    /** 动作定义列表 */
    private List<ActionDef> actions;

    /** 行为定义列表 */
    private List<BehaviorDef> behaviors;

    public ComponentSchema() {
    }

    public ComponentSchema(List<PropertyDef> properties, List<EventDef> events,
                           List<ActionDef> actions, List<BehaviorDef> behaviors) {
        this.properties = properties;
        this.events = events;
        this.actions = actions;
        this.behaviors = behaviors;
    }

    public List<PropertyDef> getProperties() {
        return properties;
    }

    public void setProperties(List<PropertyDef> properties) {
        this.properties = properties;
    }

    public List<EventDef> getEvents() {
        return events;
    }

    public void setEvents(List<EventDef> events) {
        this.events = events;
    }

    public List<ActionDef> getActions() {
        return actions;
    }

    public void setActions(List<ActionDef> actions) {
        this.actions = actions;
    }

    public List<BehaviorDef> getBehaviors() {
        return behaviors;
    }

    public void setBehaviors(List<BehaviorDef> behaviors) {
        this.behaviors = behaviors;
    }

    // ===== 内嵌定义类 =====

    /**
     * 属性定义
     */
    public static class PropertyDef {
        /** 属性名 */
        private String name;
        /** 属性类型（String, Number, Boolean, Object, Array, Enum 等） */
        private String type;
        /** 是否必填 */
        private boolean required;
        /** 默认值 */
        private String defaultValue;
        /** 属性描述 */
        private String description;
        /** 枚举值列表（当type为Enum时） */
        private List<String> enumValues;
        /** 子属性（当type为Object时） */
        private Map<String, PropertyDef> children;

        public PropertyDef() {
        }

        public PropertyDef(String name, String type, boolean required, String defaultValue,
                           String description, List<String> enumValues, Map<String, PropertyDef> children) {
            this.name = name;
            this.type = type;
            this.required = required;
            this.defaultValue = defaultValue;
            this.description = description;
            this.enumValues = enumValues;
            this.children = children;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public String getDefaultValue() { return defaultValue; }
        public void setDefaultValue(String defaultValue) { this.defaultValue = defaultValue; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<String> getEnumValues() { return enumValues; }
        public void setEnumValues(List<String> enumValues) { this.enumValues = enumValues; }
        public Map<String, PropertyDef> getChildren() { return children; }
        public void setChildren(Map<String, PropertyDef> children) { this.children = children; }
    }

    /**
     * 事件定义
     */
    public static class EventDef {
        /** 事件名 */
        private String name;
        /** 事件描述 */
        private String description;
        /** 事件参数定义 */
        private List<EventParam> params;

        public EventDef() {
        }

        public EventDef(String name, String description, List<EventParam> params) {
            this.name = name;
            this.description = description;
            this.params = params;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<EventParam> getParams() { return params; }
        public void setParams(List<EventParam> params) { this.params = params; }
    }

    /**
     * 事件参数定义
     */
    public static class EventParam {
        /** 参数名 */
        private String name;
        /** 参数类型 */
        private String type;
        /** 参数描述 */
        private String description;

        public EventParam() {
        }

        public EventParam(String name, String type, String description) {
            this.name = name;
            this.type = type;
            this.description = description;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
    }

    /**
     * 动作定义
     */
    public static class ActionDef {
        /** 动作名 */
        private String name;
        /** 动作描述 */
        private String description;
        /** 动作参数定义 */
        private List<ActionParam> params;

        public ActionDef() {
        }

        public ActionDef(String name, String description, List<ActionParam> params) {
            this.name = name;
            this.description = description;
            this.params = params;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<ActionParam> getParams() { return params; }
        public void setParams(List<ActionParam> params) { this.params = params; }
    }

    /**
     * 动作参数定义
     */
    public static class ActionParam {
        /** 参数名 */
        private String name;
        /** 参数类型 */
        private String type;
        /** 参数描述 */
        private String description;
        /** 是否必填 */
        private boolean required;

        public ActionParam() {
        }

        public ActionParam(String name, String type, String description, boolean required) {
            this.name = name;
            this.type = type;
            this.description = description;
            this.required = required;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
    }

    /**
     * 行为定义
     */
    public static class BehaviorDef {
        /** 行为名 */
        private String name;
        /** 行为描述 */
        private String description;
        /** 行为配置属性 */
        private List<PropertyDef> configProperties;

        public BehaviorDef() {
        }

        public BehaviorDef(String name, String description, List<PropertyDef> configProperties) {
            this.name = name;
            this.description = description;
            this.configProperties = configProperties;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public List<PropertyDef> getConfigProperties() { return configProperties; }
        public void setConfigProperties(List<PropertyDef> configProperties) { this.configProperties = configProperties; }
    }
}
