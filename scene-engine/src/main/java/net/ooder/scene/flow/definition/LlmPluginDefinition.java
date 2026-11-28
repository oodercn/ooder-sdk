package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM插件定义 - 独立的面板配置，按需绑定到Activity。
 *
 * <p>将LLM交互的所有配置（模型、提示词、FC-Loop、函数定义）
 * 从Skill元数据和硬编码中提取出来，形成独立的插件定义。</p>
 *
 * <p>插件采用异步按需加载，首次使用时才初始化。</p>
 */
public class LlmPluginDefinition {

    /** 插件唯一ID，如 "llm_intent_classify" */
    private String pluginId;

    /** 显示名称，如 "意图分类LLM" */
    private String displayName;

    /** 插件类型 */
    private String pluginType = "CHAT";

    // ---- 模型配置 ----

    /** 模型提供商，如 "zhipu" / "openai" / "ollama" */
    private String provider;

    /** 模型名称，如 "glm-4" / "gpt-4" */
    private String model;

    /** 温度参数 0.0~1.0 */
    private Double temperature;

    /** 最大Token数 */
    private Integer maxTokens;

    /** Top-P参数 */
    private Double topP;

    // ---- 提示词配置 ----

    /** 提示词知识层引用（PROMPT层的key） */
    private String systemPromptKey;

    /** 用户提示词模板（支持 ${variable} 插值） */
    private String userPromptTemplate;

    /** 模板变量定义 */
    private List<PromptVariable> promptVariables = new ArrayList<>();

    // ---- FC-Loop配置 ----

    /** 是否启用Function Calling */
    private boolean fcLoopEnabled;

    /** FC最大轮次（默认12） */
    private int fcLoopMaxRounds = 12;

    /** FC超时时间（毫秒，默认180000） */
    private long fcLoopTimeoutMs = 180000L;

    /** FC函数定义列表 */
    private List<FcFunctionDef> fcFunctions = new ArrayList<>();

    // ---- 回调配置 ----

    /** human_confirm 回调ID */
    private String confirmCallbackRef;

    // ---- 懒加载 ----

    /** 是否懒加载（默认true，首次使用时才加载） */
    private boolean lazyLoad = true;

    /** 扩展配置 */
    private Map<String, Object> extendedConfig = new HashMap<>();

    public LlmPluginDefinition() {}

    // ===== Getters & Setters =====

    public String getPluginId() { return pluginId; }
    public void setPluginId(String pluginId) { this.pluginId = pluginId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public String getPluginType() { return pluginType; }
    public void setPluginType(String pluginType) { this.pluginType = pluginType; }

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public Double getTemperature() { return temperature; }
    public void setTemperature(Double temperature) { this.temperature = temperature; }

    public Integer getMaxTokens() { return maxTokens; }
    public void setMaxTokens(Integer maxTokens) { this.maxTokens = maxTokens; }

    public Double getTopP() { return topP; }
    public void setTopP(Double topP) { this.topP = topP; }

    public String getSystemPromptKey() { return systemPromptKey; }
    public void setSystemPromptKey(String systemPromptKey) { this.systemPromptKey = systemPromptKey; }

    public String getUserPromptTemplate() { return userPromptTemplate; }
    public void setUserPromptTemplate(String userPromptTemplate) { this.userPromptTemplate = userPromptTemplate; }

    public List<PromptVariable> getPromptVariables() { return promptVariables; }
    public void setPromptVariables(List<PromptVariable> promptVariables) { this.promptVariables = promptVariables != null ? promptVariables : new ArrayList<>(); }

    public boolean isFcLoopEnabled() { return fcLoopEnabled; }
    public void setFcLoopEnabled(boolean fcLoopEnabled) { this.fcLoopEnabled = fcLoopEnabled; }

    public int getFcLoopMaxRounds() { return fcLoopMaxRounds; }
    public void setFcLoopMaxRounds(int fcLoopMaxRounds) { this.fcLoopMaxRounds = fcLoopMaxRounds; }

    public long getFcLoopTimeoutMs() { return fcLoopTimeoutMs; }
    public void setFcLoopTimeoutMs(long fcLoopTimeoutMs) { this.fcLoopTimeoutMs = fcLoopTimeoutMs; }

    public List<FcFunctionDef> getFcFunctions() { return fcFunctions; }
    public void setFcFunctions(List<FcFunctionDef> fcFunctions) { this.fcFunctions = fcFunctions != null ? fcFunctions : new ArrayList<>(); }

    public String getConfirmCallbackRef() { return confirmCallbackRef; }
    public void setConfirmCallbackRef(String confirmCallbackRef) { this.confirmCallbackRef = confirmCallbackRef; }

    public boolean isLazyLoad() { return lazyLoad; }
    public void setLazyLoad(boolean lazyLoad) { this.lazyLoad = lazyLoad; }

    public Map<String, Object> getExtendedConfig() { return extendedConfig; }
    public void setExtendedConfig(Map<String, Object> extendedConfig) { this.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); }

    // ===== 内部类 =====

    /** 提示词变量 */
    public static class PromptVariable {
        private String name;
        private String source;       // CONTEXT / KNOWLEDGE / INPUT
        private String sourceRef;
        private String defaultValue;

        public PromptVariable() {}
        public PromptVariable(String name, String source, String sourceRef) {
            this.name = name; this.source = source; this.sourceRef = sourceRef;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getSourceRef() { return sourceRef; }
        public void setSourceRef(String sourceRef) { this.sourceRef = sourceRef; }
        public String getDefaultValue() { return defaultValue; }
        public void setDefaultValue(String defaultValue) { this.defaultValue = defaultValue; }
    }

    /** FC函数定义 */
    public static class FcFunctionDef {
        private String name;
        private String description;
        private Map<String, Object> parameters;
        private List<String> required;
        private String capabilityRef;

        public FcFunctionDef() {}
        public FcFunctionDef(String name, String description) {
            this.name = name; this.description = description;
        }

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public Map<String, Object> getParameters() { return parameters; }
        public void setParameters(Map<String, Object> parameters) { this.parameters = parameters; }
        public List<String> getRequired() { return required; }
        public void setRequired(List<String> required) { this.required = required; }
        public String getCapabilityRef() { return capabilityRef; }
        public void setCapabilityRef(String capabilityRef) { this.capabilityRef = capabilityRef; }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final LlmPluginDefinition instance = new LlmPluginDefinition();

        public Builder pluginId(String pluginId) { instance.pluginId = pluginId; return this; }
        public Builder displayName(String displayName) { instance.displayName = displayName; return this; }
        public Builder pluginType(String pluginType) { instance.pluginType = pluginType; return this; }
        public Builder provider(String provider) { instance.provider = provider; return this; }
        public Builder model(String model) { instance.model = model; return this; }
        public Builder temperature(Double temperature) { instance.temperature = temperature; return this; }
        public Builder maxTokens(Integer maxTokens) { instance.maxTokens = maxTokens; return this; }
        public Builder topP(Double topP) { instance.topP = topP; return this; }
        public Builder systemPromptKey(String systemPromptKey) { instance.systemPromptKey = systemPromptKey; return this; }
        public Builder userPromptTemplate(String userPromptTemplate) { instance.userPromptTemplate = userPromptTemplate; return this; }
        public Builder promptVariables(List<PromptVariable> promptVariables) { instance.promptVariables = promptVariables != null ? promptVariables : new ArrayList<>(); return this; }
        public Builder fcLoopEnabled(boolean fcLoopEnabled) { instance.fcLoopEnabled = fcLoopEnabled; return this; }
        public Builder fcLoopMaxRounds(int fcLoopMaxRounds) { instance.fcLoopMaxRounds = fcLoopMaxRounds; return this; }
        public Builder fcLoopTimeoutMs(long fcLoopTimeoutMs) { instance.fcLoopTimeoutMs = fcLoopTimeoutMs; return this; }
        public Builder fcFunctions(List<FcFunctionDef> fcFunctions) { instance.fcFunctions = fcFunctions != null ? fcFunctions : new ArrayList<>(); return this; }
        public Builder confirmCallbackRef(String confirmCallbackRef) { instance.confirmCallbackRef = confirmCallbackRef; return this; }
        public Builder lazyLoad(boolean lazyLoad) { instance.lazyLoad = lazyLoad; return this; }
        public Builder extendedConfig(Map<String, Object> extendedConfig) { instance.extendedConfig = extendedConfig != null ? extendedConfig : new HashMap<>(); return this; }

        public LlmPluginDefinition build() { return instance; }
    }

    @Override
    public String toString() {
        return "LlmPluginDefinition{" +
                "pluginId='" + pluginId + '\'' +
                ", provider='" + provider + '\'' +
                ", model='" + model + '\'' +
                ", fcLoopEnabled=" + fcLoopEnabled +
                '}';
    }
}
