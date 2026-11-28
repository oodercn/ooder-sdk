package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 能力插件定义 - 独立面板，与CapabilityRegistry对齐。
 *
 * <p>将能力的参数定义、执行配置、降级策略等提取为独立插件，
 * 支持异步按需加载，按条件激活。</p>
 */
public class CapabilityPluginDefinition {

    /** 插件唯一ID，如 "cap_resume_scan" */
    private String pluginId;

    /** 显示名称，如 "简历扫描" */
    private String displayName;

    /** 关联的CapabilityRegistry ID */
    private String capabilityId;

    /** 分类：DATA / UI / SYSTEM / AI */
    private String category;

    /** 参数定义列表 */
    private List<ParamDef> paramDefs = new ArrayList<>();

    /** 执行类型：SYNC / ASYNC / STREAM */
    private String executorType = "SYNC";

    /** 超时时间（毫秒） */
    private long timeoutMs = 30000L;

    /** 降级能力ID */
    private String fallbackCapabilityId;

    /** 是否懒加载（默认true） */
    private boolean lazyLoad = true;

    /** 懒加载条件（SpEL表达式） */
    private String lazyLoadCondition;

    /** 扩展配置 */
    private Map<String, Object> extendedConfig = new HashMap<>();

    public CapabilityPluginDefinition() {}

    // ===== Getters & Setters =====

    public String getPluginId() { return pluginId; }
    public void setPluginId(String pluginId) { this.pluginId = pluginId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getCapabilityId() { return capabilityId; }
    public void setCapabilityId(String capabilityId) { this.capabilityId = capabilityId; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public List<ParamDef> getParamDefs() { return paramDefs; }
    public void setParamDefs(List<ParamDef> paramDefs) { this.paramDefs = paramDefs != null ? paramDefs : new ArrayList<>(); }

    public String getExecutorType() { return executorType; }
    public void setExecutorType(String executorType) { this.executorType = executorType; }

    public long getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(long timeoutMs) { this.timeoutMs = timeoutMs; }

    public String getFallbackCapabilityId() { return fallbackCapabilityId; }
    public void setFallbackCapabilityId(String fallbackCapabilityId) { this.fallbackCapabilityId = fallbackCapabilityId; }

    public boolean isLazyLoad() { return lazyLoad; }
    public void setLazyLoad(boolean lazyLoad) { this.lazyLoad = lazyLoad; }

    public String getLazyLoadCondition() { return lazyLoadCondition; }
    public void setLazyLoadCondition(String lazyLoadCondition) { this.lazyLoadCondition = lazyLoadCondition; }

    public Map<String, Object> getExtendedConfig() { return extendedConfig; }
    public void setExtendedConfig(Map<String, Object> extendedConfig) { this.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); }

    // ===== 内部类 =====

    /** 参数定义 */
    public static class ParamDef {
        private String name;
        private String type;           // STRING / NUMBER / BOOLEAN / OBJECT / ARRAY
        private String description;
        private boolean required;
        private Object defaultValue;
        private Map<String, Object> jsonSchema;

        public ParamDef() {}
        public ParamDef(String name, String type, boolean required) {
            this.name = name; this.type = type; this.required = required;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public boolean isRequired() { return required; }
        public void setRequired(boolean required) { this.required = required; }
        public Object getDefaultValue() { return defaultValue; }
        public void setDefaultValue(Object defaultValue) { this.defaultValue = defaultValue; }
        public Map<String, Object> getJsonSchema() { return jsonSchema; }
        public void setJsonSchema(Map<String, Object> jsonSchema) { this.jsonSchema = jsonSchema; }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final CapabilityPluginDefinition instance = new CapabilityPluginDefinition();

        public Builder pluginId(String pluginId) { instance.pluginId = pluginId; return this; }
        public Builder displayName(String displayName) { instance.displayName = displayName; return this; }
        public Builder capabilityId(String capabilityId) { instance.capabilityId = capabilityId; return this; }
        public Builder category(String category) { instance.category = category; return this; }
        public Builder paramDefs(List<ParamDef> paramDefs) { instance.paramDefs = paramDefs != null ? paramDefs : new ArrayList<>(); return this; }
        public Builder executorType(String executorType) { instance.executorType = executorType; return this; }
        public Builder timeoutMs(long timeoutMs) { instance.timeoutMs = timeoutMs; return this; }
        public Builder fallbackCapabilityId(String fallbackCapabilityId) { instance.fallbackCapabilityId = fallbackCapabilityId; return this; }
        public Builder lazyLoad(boolean lazyLoad) { instance.lazyLoad = lazyLoad; return this; }
        public Builder lazyLoadCondition(String lazyLoadCondition) { instance.lazyLoadCondition = lazyLoadCondition; return this; }
        public Builder extendedConfig(Map<String, Object> extendedConfig) { instance.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); return this; }

        public CapabilityPluginDefinition build() { return instance; }
    }

    @Override
    public String toString() {
        return "CapabilityPluginDefinition{" +
                "pluginId='" + pluginId + '\'' +
                ", capabilityId='" + capabilityId + '\'' +
                ", category='" + category + '\'' +
                '}';
    }
}
