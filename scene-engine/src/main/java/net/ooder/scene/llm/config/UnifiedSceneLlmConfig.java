package net.ooder.scene.llm.config;

import java.util.*;

/**
 * 统一 LLM 配置模型 — 合并三套独立配置的唯一真相源
 *
 * <p>解决以下三套配置不互通的问题：</p>
 * <ul>
 *   <li>{@link SceneLlmConfig} (scene-engine) — SceneGroup 基础配置</li>
 *   <li>{@link SceneLlmConfigInfo} (scene-engine) — 扩展配置含元数据</li>
 *   <li>{@link net.ooder.sdk.api.scene.SceneLlmConfig} (agent-sdk) — SDK 侧配置</li>
 * </ul>
 *
 * <p>本类为不可变对象，通过 Builder 模式构造，提供三个方向的工厂方法和转换方法。</p>
 *
 * @author Ooder Team
 * @since 2.5.0
 */
public final class UnifiedSceneLlmConfig {

    // ========== 基础字段 ==========
    private final String provider;
    private final String model;
    private final String apiKey;
    private final String baseUrl;

    // ========== 采样参数 ==========
    private final Double temperature;
    private final Integer maxTokens;
    private final Double topP;
    private final Double frequencyPenalty;
    private final Double presencePenalty;

    // ========== 高级参数 ==========
    private final List<String> stopSequences;
    private final String systemPrompt;
    private final String responseFormat;
    private final List<Map<String, Object>> tools;

    // ========== 元数据与运行时 ==========
    private final Map<String, Object> metadata;
    private final Long timeout;
    private final Integer retryCount;
    private final String fallbackConfig;

    // ========== SDK 特有字段 ==========
    private final String configId;
    private final String configName;
    private final String sceneGroupId;
    private final String sceneId;
    private final Integer topK;
    private final Map<String, Object> providerParams;
    private final Map<String, Object> customParams;
    private final Boolean enabled;

    private UnifiedSceneLlmConfig(Builder builder) {
        this.provider = builder.provider;
        this.model = builder.model;
        this.apiKey = builder.apiKey;
        this.baseUrl = builder.baseUrl;
        this.temperature = builder.temperature;
        this.maxTokens = builder.maxTokens;
        this.topP = builder.topP;
        this.frequencyPenalty = builder.frequencyPenalty;
        this.presencePenalty = builder.presencePenalty;
        this.stopSequences = builder.stopSequences != null
                ? Collections.unmodifiableList(new ArrayList<>(builder.stopSequences))
                : null;
        this.systemPrompt = builder.systemPrompt;
        this.responseFormat = builder.responseFormat;
        this.tools = builder.tools != null
                ? Collections.unmodifiableList(new ArrayList<>(builder.tools))
                : null;
        this.metadata = builder.metadata != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(builder.metadata))
                : null;
        this.timeout = builder.timeout;
        this.retryCount = builder.retryCount;
        this.fallbackConfig = builder.fallbackConfig;
        this.configId = builder.configId;
        this.configName = builder.configName;
        this.sceneGroupId = builder.sceneGroupId;
        this.sceneId = builder.sceneId;
        this.topK = builder.topK;
        this.providerParams = builder.providerParams != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(builder.providerParams))
                : null;
        this.customParams = builder.customParams != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(builder.customParams))
                : null;
        this.enabled = builder.enabled;
    }

    // ========== 工厂方法：从三种现有模型创建 ==========

    /**
     * 从 scene-engine SceneLlmConfig 创建
     */
    public static UnifiedSceneLlmConfig fromSceneLlmConfig(SceneLlmConfig config) {
        if (config == null) return null;
        return builder()
                .provider(config.getProvider())
                .model(config.getModel())
                .apiKey(config.getApiKey())
                .baseUrl(config.getEndpoint())
                .temperature(config.getTemperature())
                .maxTokens(config.getMaxTokens())
                .timeout(config.getTimeout())
                .defaultModel(config.getDefaultModel())
                .build();
    }

    /**
     * 从 scene-engine SceneLlmConfigInfo 创建
     */
    public static UnifiedSceneLlmConfig fromSceneLlmConfigInfo(SceneLlmConfigInfo info) {
        if (info == null) return null;
        Builder b = builder()
                .configId(info.getConfigId())
                .sceneGroupId(info.getSceneGroupId())
                .provider(info.getProvider())
                .model(info.getModel())
                .temperature(info.getTemperature())
                .maxTokens(info.getMaxTokens())
                .timeout(info.getTimeout());
        if (info.getExtensions() != null && !info.getExtensions().isEmpty()) {
            b.metadata(info.getExtensions());
        }
        return b.build();
    }

    /**
     * 从 agent-sdk SceneLlmConfig 创建
     */
    public static UnifiedSceneLlmConfig fromSdkConfig(net.ooder.sdk.api.scene.SceneLlmConfig config) {
        if (config == null) return null;
        return builder()
                .configId(config.getConfigId())
                .configName(config.getConfigName())
                .provider(config.getProvider())
                .model(config.getModel())
                .sceneGroupId(config.getSceneGroupId())
                .sceneId(config.getSceneId())
                .temperature(config.getTemperature())
                .maxTokens(config.getMaxTokens())
                .topP(config.getTopP())
                .topK(config.getTopK())
                .frequencyPenalty(config.getFrequencyPenalty())
                .presencePenalty(config.getPresencePenalty())
                .providerParams(config.getProviderParams())
                .customParams(config.getCustomParams())
                .enabled(config.isEnabled())
                .build();
    }

    /**
     * 从 SceneGroup 的 llmConfig Map 创建
     */
    public static UnifiedSceneLlmConfig fromMap(Map<String, Object> configMap) {
        if (configMap == null) return null;
        Builder b = builder();
        if (configMap.containsKey("provider")) b.provider(Objects.toString(configMap.get("provider"), null));
        if (configMap.containsKey("model")) b.model(Objects.toString(configMap.get("model"), null));
        if (configMap.containsKey("apiKey")) b.apiKey(Objects.toString(configMap.get("apiKey"), null));
        if (configMap.containsKey("baseUrl")) b.baseUrl(Objects.toString(configMap.get("baseUrl"), null));
        if (configMap.containsKey("temperature") && configMap.get("temperature") instanceof Number)
            b.temperature(((Number) configMap.get("temperature")).doubleValue());
        if (configMap.containsKey("maxTokens") && configMap.get("maxTokens") instanceof Number)
            b.maxTokens(((Number) configMap.get("maxTokens")).intValue());
        if (configMap.containsKey("topP") && configMap.get("topP") instanceof Number)
            b.topP(((Number) configMap.get("topP")).doubleValue());
        if (configMap.containsKey("frequencyPenalty") && configMap.get("frequencyPenalty") instanceof Number)
            b.frequencyPenalty(((Number) configMap.get("frequencyPenalty")).doubleValue());
        if (configMap.containsKey("presencePenalty") && configMap.get("presencePenalty") instanceof Number)
            b.presencePenalty(((Number) configMap.get("presencePenalty")).doubleValue());
        if (configMap.containsKey("timeout") && configMap.get("timeout") instanceof Number)
            b.timeout(((Number) configMap.get("timeout")).longValue());
        if (configMap.containsKey("retryCount") && configMap.get("retryCount") instanceof Number)
            b.retryCount(((Number) configMap.get("retryCount")).intValue());
        if (configMap.containsKey("systemPrompt")) b.systemPrompt(Objects.toString(configMap.get("systemPrompt"), null));
        if (configMap.containsKey("fallbackModel")) b.fallbackConfig(Objects.toString(configMap.get("fallbackModel"), null));
        if (configMap.containsKey("stream") && configMap.get("stream") instanceof Boolean)
            b.metadata("stream", configMap.get("stream"));
        if (configMap.containsKey("sceneGroupId")) b.sceneGroupId(Objects.toString(configMap.get("sceneGroupId"), null));
        if (configMap.containsKey("configId")) b.configId(Objects.toString(configMap.get("configId"), null));
        return b.build();
    }

    // ========== 转换方法：转换为三种现有模型 ==========

    /**
     * 转换为 scene-engine SceneLlmConfig
     */
    public SceneLlmConfig toSceneLlmConfig() {
        SceneLlmConfig config = new SceneLlmConfig();
        if (provider != null) config.setProvider(provider);
        if (model != null) config.setModel(model);
        if (apiKey != null) config.setApiKey(apiKey);
        if (baseUrl != null) config.setEndpoint(baseUrl);
        if (temperature != null) config.setTemperature(temperature);
        if (maxTokens != null) config.setMaxTokens(maxTokens);
        if (timeout != null) config.setTimeout(timeout);
        if (model != null) config.setDefaultModel(model);
        return config;
    }

    /**
     * 转换为 scene-engine SceneLlmConfigInfo
     */
    public SceneLlmConfigInfo toSceneLlmConfigInfo() {
        SceneLlmConfigInfo info = new SceneLlmConfigInfo(sceneGroupId);
        if (configId != null) info.setConfigId(configId);
        if (provider != null) info.setProvider(provider);
        if (model != null) info.setModel(model);
        if (temperature != null) info.setTemperature(temperature);
        if (maxTokens != null) info.setMaxTokens(maxTokens);
        if (timeout != null) info.setTimeout(timeout);
        if (metadata != null && !metadata.isEmpty()) {
            info.setExtensions(new HashMap<>(metadata));
        }
        return info;
    }

    /**
     * 转换为 agent-sdk SceneLlmConfig
     */
    public net.ooder.sdk.api.scene.SceneLlmConfig toSdkConfig() {
        net.ooder.sdk.api.scene.SceneLlmConfig config = new net.ooder.sdk.api.scene.SceneLlmConfig();
        if (configId != null) config.setConfigId(configId);
        if (configName != null) config.setConfigName(configName);
        if (provider != null) config.setProvider(provider);
        if (model != null) config.setModel(model);
        if (sceneGroupId != null) config.setSceneGroupId(sceneGroupId);
        if (sceneId != null) config.setSceneId(sceneId);
        if (temperature != null) config.setTemperature(temperature);
        if (maxTokens != null) config.setMaxTokens(maxTokens);
        if (topP != null) config.setTopP(topP);
        if (topK != null) config.setTopK(topK);
        if (frequencyPenalty != null) config.setFrequencyPenalty(frequencyPenalty);
        if (presencePenalty != null) config.setPresencePenalty(presencePenalty);
        if (providerParams != null) config.setProviderParams(new HashMap<>(providerParams));
        if (customParams != null) config.setCustomParams(new HashMap<>(customParams));
        if (enabled != null) config.setEnabled(enabled);
        return config;
    }

    /**
     * 转换为 Map（用于 SceneGroup.llmConfig 存储）
     */
    public Map<String, Object> toMap() {
        Map<String, Object> map = new LinkedHashMap<>();
        if (provider != null) map.put("provider", provider);
        if (model != null) map.put("model", model);
        if (apiKey != null) map.put("apiKey", apiKey);
        if (baseUrl != null) map.put("baseUrl", baseUrl);
        if (temperature != null) map.put("temperature", temperature);
        if (maxTokens != null) map.put("maxTokens", maxTokens);
        if (topP != null) map.put("topP", topP);
        if (frequencyPenalty != null) map.put("frequencyPenalty", frequencyPenalty);
        if (presencePenalty != null) map.put("presencePenalty", presencePenalty);
        if (stopSequences != null) map.put("stopSequences", stopSequences);
        if (systemPrompt != null) map.put("systemPrompt", systemPrompt);
        if (responseFormat != null) map.put("responseFormat", responseFormat);
        if (timeout != null) map.put("timeoutMs", timeout);
        if (retryCount != null) map.put("retryCount", retryCount);
        if (fallbackConfig != null) map.put("fallbackModel", fallbackConfig);
        if (metadata != null) map.putAll(metadata);
        return map;
    }

    /**
     * 获取用于 LLM API 调用的完整参数 Map
     */
    public Map<String, Object> toLlmParams() {
        Map<String, Object> params = new LinkedHashMap<>();
        if (model != null) params.put("model", model);
        if (provider != null) params.put("provider", provider);
        if (apiKey != null) params.put("api_key", apiKey);
        if (baseUrl != null) params.put("base_url", baseUrl);
        if (temperature != null) params.put("temperature", temperature);
        if (maxTokens != null) params.put("max_tokens", maxTokens);
        if (topP != null) params.put("top_p", topP);
        if (frequencyPenalty != null) params.put("frequency_penalty", frequencyPenalty);
        if (presencePenalty != null) params.put("presence_penalty", presencePenalty);
        if (stopSequences != null) params.put("stop", stopSequences);
        if (systemPrompt != null && !systemPrompt.isEmpty()) params.put("system_prompt", systemPrompt);
        if (responseFormat != null) params.put("response_format", responseFormat);
        if (tools != null && !tools.isEmpty()) params.put("tools", tools);
        if (timeout != null) params.put("timeout_ms", timeout);
        if (retryCount != null) params.put("retry_count", retryCount);
        return params;
    }

    // ========== Getter 方法 ==========

    public String getProvider() { return provider; }
    public String getModel() { return model; }
    public String getApiKey() { return apiKey; }
    public String getBaseUrl() { return baseUrl; }
    public Double getTemperature() { return temperature; }
    public Integer getMaxTokens() { return maxTokens; }
    public Double getTopP() { return topP; }
    public Double getFrequencyPenalty() { return frequencyPenalty; }
    public Double getPresencePenalty() { return presencePenalty; }
    public List<String> getStopSequences() { return stopSequences; }
    public String getSystemPrompt() { return systemPrompt; }
    public String getResponseFormat() { return responseFormat; }
    public List<Map<String, Object>> getTools() { return tools; }
    public Map<String, Object> getMetadata() { return metadata; }
    public Long getTimeout() { return timeout; }
    public Integer getRetryCount() { return retryCount; }
    public String getFallbackConfig() { return fallbackConfig; }
    public String getConfigId() { return configId; }
    public String getConfigName() { return configName; }
    public String getSceneGroupId() { return sceneGroupId; }
    public String getSceneId() { return sceneId; }
    public Integer getTopK() { return topK; }
    public Map<String, Object> getProviderParams() { return providerParams; }
    public Map<String, Object> getCustomParams() { return customParams; }
    public Boolean getEnabled() { return enabled; }

    // ========== 场景化配置派生 ==========

    /**
     * 创建用于质量检查的配置（使用 fallback 模型，低 temperature）
     */
    public UnifiedSceneLlmConfig forQualityCheck() {
        return builderFromThis()
                .model(fallbackConfig != null ? fallbackConfig : model)
                .temperature(0.3)
                .build();
    }

    /**
     * 创建用于降级场景的配置
     */
    public UnifiedSceneLlmConfig forFallback() {
        return builderFromThis()
                .model(fallbackConfig != null ? fallbackConfig : model)
                .temperature(0.5)
                .retryCount(1)
                .build();
    }

    /**
     * ★★★ Phase D-3(2026-08-14): 各阶段温度配置 — 以静态Map替代switch-case硬编码。
     * key=阶段分类(pipelinePhase), value=温度值
     */
    private static final java.util.Map<String, Double> PHASE_TEMPERATURE_MAP = new java.util.LinkedHashMap<>();
    static {
        PHASE_TEMPERATURE_MAP.put("UNDERSTAND", 0.5);
        PHASE_TEMPERATURE_MAP.put("DESIGN", 0.3);
        PHASE_TEMPERATURE_MAP.put("GENERATE", 0.7);
        PHASE_TEMPERATURE_MAP.put("QUALITY", 0.3);
        PHASE_TEMPERATURE_MAP.put("INTEGRATE", 0.5);
    }

    /**
     * ★★★ Phase D-3(2026-08-14): 各阶段模型配置 — QUALITY 阶段使用 fallbackConfig
     */
    private static final java.util.Set<String> PHASE_FALLBACK_MODEL = new java.util.HashSet<>();
    static {
        PHASE_FALLBACK_MODEL.add("QUALITY");
    }

    /**
     * 创建用于指定管线阶段的配置
     */
    public UnifiedSceneLlmConfig forPipelinePhase(String pipelinePhase) {
        Builder b = builderFromThis();
        if (pipelinePhase != null) {
            Double temp = PHASE_TEMPERATURE_MAP.get(pipelinePhase);
            if (temp != null) {
                b.temperature(temp);
            }
            if (PHASE_FALLBACK_MODEL.contains(pipelinePhase)) {
                b.model(fallbackConfig != null ? fallbackConfig : model);
            }
        }
        return b.build();
    }

    // ========== Builder ==========

    private Builder builderFromThis() {
        Builder b = builder()
                .configId(configId).configName(configName).sceneGroupId(sceneGroupId).sceneId(sceneId)
                .provider(provider).model(model).apiKey(apiKey).baseUrl(baseUrl)
                .temperature(temperature).maxTokens(maxTokens).topP(topP).topK(topK)
                .frequencyPenalty(frequencyPenalty).presencePenalty(presencePenalty)
                .systemPrompt(systemPrompt).responseFormat(responseFormat)
                .timeout(timeout).retryCount(retryCount).fallbackConfig(fallbackConfig)
                .enabled(enabled);
        if (stopSequences != null) b.stopSequences(new ArrayList<>(stopSequences));
        if (tools != null) b.tools(new ArrayList<>(tools));
        if (metadata != null) b.metadata(new LinkedHashMap<>(metadata));
        if (providerParams != null) b.providerParams(new LinkedHashMap<>(providerParams));
        if (customParams != null) b.customParams(new LinkedHashMap<>(customParams));
        return b;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String provider;
        private String model;
        private String apiKey;
        private String baseUrl;
        private Double temperature;
        private Integer maxTokens;
        private Double topP;
        private Double frequencyPenalty;
        private Double presencePenalty;
        private List<String> stopSequences;
        private String systemPrompt;
        private String responseFormat;
        private List<Map<String, Object>> tools;
        private Map<String, Object> metadata;
        private Long timeout;
        private Integer retryCount;
        private String fallbackConfig;
        private String configId;
        private String configName;
        private String sceneGroupId;
        private String sceneId;
        private Integer topK;
        private Map<String, Object> providerParams;
        private Map<String, Object> customParams;
        private Boolean enabled;

        private Builder() {}

        public Builder provider(String provider) { this.provider = provider; return this; }
        public Builder model(String model) { this.model = model; return this; }
        public Builder apiKey(String apiKey) { this.apiKey = apiKey; return this; }
        public Builder baseUrl(String baseUrl) { this.baseUrl = baseUrl; return this; }
        public Builder temperature(Double temperature) { this.temperature = temperature; return this; }
        public Builder maxTokens(Integer maxTokens) { this.maxTokens = maxTokens; return this; }
        public Builder topP(Double topP) { this.topP = topP; return this; }
        public Builder frequencyPenalty(Double frequencyPenalty) { this.frequencyPenalty = frequencyPenalty; return this; }
        public Builder presencePenalty(Double presencePenalty) { this.presencePenalty = presencePenalty; return this; }
        public Builder stopSequences(List<String> stopSequences) { this.stopSequences = stopSequences; return this; }
        public Builder systemPrompt(String systemPrompt) { this.systemPrompt = systemPrompt; return this; }
        public Builder responseFormat(String responseFormat) { this.responseFormat = responseFormat; return this; }
        public Builder tools(List<Map<String, Object>> tools) { this.tools = tools; return this; }
        public Builder metadata(Map<String, Object> metadata) { this.metadata = metadata; return this; }
        public Builder metadata(String key, Object value) {
            if (this.metadata == null) this.metadata = new LinkedHashMap<>();
            this.metadata.put(key, value);
            return this;
        }
        public Builder timeout(Long timeout) { this.timeout = timeout; return this; }
        public Builder retryCount(Integer retryCount) { this.retryCount = retryCount; return this; }
        public Builder fallbackConfig(String fallbackConfig) { this.fallbackConfig = fallbackConfig; return this; }
        public Builder configId(String configId) { this.configId = configId; return this; }
        public Builder configName(String configName) { this.configName = configName; return this; }
        public Builder sceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; return this; }
        public Builder sceneId(String sceneId) { this.sceneId = sceneId; return this; }
        public Builder topK(Integer topK) { this.topK = topK; return this; }
        public Builder providerParams(Map<String, Object> providerParams) { this.providerParams = providerParams; return this; }
        public Builder customParams(Map<String, Object> customParams) { this.customParams = customParams; return this; }
        public Builder enabled(Boolean enabled) { this.enabled = enabled; return this; }

        /** 兼容旧字段名 */
        public Builder defaultModel(String defaultModel) { this.fallbackConfig = defaultModel; return this; }

        public UnifiedSceneLlmConfig build() {
            return new UnifiedSceneLlmConfig(this);
        }
    }

    @Override
    public String toString() {
        return "UnifiedSceneLlmConfig{" +
                "sceneGroupId='" + sceneGroupId + '\'' +
                ", provider='" + provider + '\'' +
                ", model='" + model + '\'' +
                ", temperature=" + temperature +
                ", maxTokens=" + maxTokens +
                '}';
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        UnifiedSceneLlmConfig that = (UnifiedSceneLlmConfig) o;
        return Objects.equals(provider, that.provider) &&
                Objects.equals(model, that.model) &&
                Objects.equals(apiKey, that.apiKey) &&
                Objects.equals(baseUrl, that.baseUrl) &&
                Objects.equals(temperature, that.temperature) &&
                Objects.equals(maxTokens, that.maxTokens) &&
                Objects.equals(topP, that.topP) &&
                Objects.equals(frequencyPenalty, that.frequencyPenalty) &&
                Objects.equals(presencePenalty, that.presencePenalty) &&
                Objects.equals(systemPrompt, that.systemPrompt) &&
                Objects.equals(timeout, that.timeout) &&
                Objects.equals(retryCount, that.retryCount) &&
                Objects.equals(sceneGroupId, that.sceneGroupId) &&
                Objects.equals(configId, that.configId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(provider, model, apiKey, baseUrl, temperature, maxTokens, topP,
                frequencyPenalty, presencePenalty, systemPrompt, timeout, retryCount, sceneGroupId, configId);
    }
}
