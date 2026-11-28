package net.ooder.sdk.llm.service.impl;

import net.ooder.sdk.llm.LlmSdk;
import net.ooder.sdk.llm.config.LlmSdkConfig;
import net.ooder.sdk.llm.embedding.EmbeddingService;
import net.ooder.sdk.llm.embedding.impl.EmbeddingServiceImpl;
import net.ooder.sdk.llm.model.ChatMessage;
import net.ooder.sdk.llm.model.LlmFunctionConfig;
import net.ooder.sdk.llm.model.LlmModelInfo;
import net.ooder.sdk.llm.model.LlmProviderInfo;
import net.ooder.sdk.llm.service.LlmService;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class UnifiedLlmServiceImpl implements UnifiedLlmService {
    private static final Logger log = LoggerFactory.getLogger(UnifiedLlmServiceImpl.class);

    private final LlmSdk llmSdk;
    private final LlmService coreLlmService;
    private final EmbeddingService embeddingService;
    private final String defaultModel;
    private volatile boolean available = false;

    private volatile String activeProvider;
    private volatile String activeModel;
    private final Map<String, LlmProviderInfo> providerRegistry = new ConcurrentHashMap<>();
    private final Map<String, LlmFunctionConfig> registeredFunctions = new ConcurrentHashMap<>();

    public UnifiedLlmServiceImpl(LlmSdkConfig config) {
        this.defaultModel = config.getDefaultModel() != null ? config.getDefaultModel() : "qwen-plus";
        LlmSdk sdk = null;
        LlmService service = null;
        if (config.getApiKey() != null && !config.getApiKey().isEmpty()) {
            try {
                sdk = net.ooder.sdk.llm.LlmSdkFactory.create(config);
                if (sdk != null) {
                    service = sdk.getLlmService();
                }
                this.available = service != null;
                log.info("[UnifiedLlmService] initialized, model={}, available={}", this.defaultModel, this.available);
            } catch (Exception e) {
                log.error("[UnifiedLlmService] init failed: {}", e.getMessage(), e);
                this.available = false;
            }
        } else {
            log.info("[UnifiedLlmService] no apiKey configured, skipping init");
            this.available = false;
        }
        this.llmSdk = sdk;
        this.coreLlmService = service;
        this.embeddingService = new EmbeddingServiceImpl();
        this.activeModel = this.defaultModel;
        registerDefaultProviders(config);
    }

    public UnifiedLlmServiceImpl(LlmSdk llmSdk) {
        this.llmSdk = llmSdk;
        this.coreLlmService = llmSdk != null ? llmSdk.getLlmService() : null;
        this.embeddingService = new EmbeddingServiceImpl();
        this.defaultModel = "qwen-plus";
        this.available = this.coreLlmService != null;
        this.activeModel = this.defaultModel;
    }

    private void registerDefaultProviders(LlmSdkConfig config) {
        String endpoint = config.getDefaultEndpoint() != null ? config.getDefaultEndpoint() : "";
        String providerType = detectProviderType(endpoint);
        LlmProviderInfo defaultProvider = LlmProviderInfo.builder()
                .id(providerType)
                .name(providerType)
                .type(providerType)
                .models(List.of(
                        LlmModelInfo.builder()
                                .id(defaultModel)
                                .name(defaultModel)
                                .supportsFunctionCall(true)
                                .supportsStreaming(true)
                                .supportsEmbeddings(false)
                                .build()
                ))
                .build();
        providerRegistry.put(providerType, defaultProvider);
        this.activeProvider = providerType;
    }

    private String detectProviderType(String endpoint) {
        if (endpoint.contains("dashscope") || endpoint.contains("aliyun")) return "dashscope";
        if (endpoint.contains("deepseek")) return "deepseek";
        if (endpoint.contains("openai")) return "openai";
        if (endpoint.contains("moonshot") || endpoint.contains("kimi")) return "moonshot";
        if (endpoint.contains("xiaomi")) return "xiaomi";
        return "default";
    }

    @Override
    public LlmResponse chat(ChatRequest request) {
        if (!isAvailable()) {
            return LlmResponse.builder()
                    .finishReason(FinishReason.ERROR)
                    .content("LLM service is not available")
                    .build();
        }
        return coreLlmService.chat(request);
    }

    @Override
    public void chatStream(ChatRequest request, StreamResponseHandler handler) {
        if (!isAvailable()) {
            handler.onError(new RuntimeException("LLM service is not available"));
            return;
        }
        coreLlmService.chatStream(request, handler);
    }

    @Override
    public LlmResponse chatWithTools(ChatRequest request) {
        if (!isAvailable()) {
            return LlmResponse.builder()
                    .finishReason(FinishReason.ERROR)
                    .content("LLM service is not available")
                    .build();
        }
        return coreLlmService.chatWithTools(request);
    }

    @Override
    public EmbeddingService.EmbeddingResponse embed(EmbeddingService.EmbeddingRequest request) {
        return embeddingService.embed(request);
    }

    @Override
    public EmbeddingService.BatchEmbeddingResponse embedBatch(EmbeddingService.BatchEmbeddingRequest request) {
        return embeddingService.embedBatch(request);
    }

    @Override
    public String complete(String prompt, int maxTokens) {
        LlmResponse response = chat(ChatRequest.builder()
                .messages(Collections.singletonList(ChatMessage.user(prompt)))
                .maxTokens(maxTokens)
                .build());
        return response != null ? response.getContent() : null;
    }

    @Override
    public List<LlmProviderInfo> getProviders() {
        return new ArrayList<>(providerRegistry.values());
    }

    @Override
    public List<LlmModelInfo> getModels(String providerId) {
        LlmProviderInfo provider = providerRegistry.get(providerId);
        return provider != null && provider.getModels() != null ? provider.getModels() : Collections.emptyList();
    }

    @Override
    public void setActiveProvider(String providerId) {
        if (providerRegistry.containsKey(providerId)) {
            this.activeProvider = providerId;
        } else {
            log.warn("[UnifiedLlmService] provider not found: {}", providerId);
        }
    }

    @Override
    public void setActiveModel(String providerId, String modelId) {
        this.activeProvider = providerId;
        this.activeModel = modelId;
    }

    @Override
    public String getActiveProvider() {
        return activeProvider;
    }

    @Override
    public String getActiveModel() {
        return activeModel;
    }

    @Override
    public void registerFunction(String functionId, LlmFunctionConfig config) {
        registeredFunctions.put(functionId, config);
    }

    @Override
    public void unregisterFunction(String functionId) {
        registeredFunctions.remove(functionId);
    }

    @Override
    public Map<String, LlmFunctionConfig> getRegisteredFunctions() {
        return Collections.unmodifiableMap(registeredFunctions);
    }

    @Override
    public boolean isAvailable() {
        return available && coreLlmService != null;
    }

    @Override
    public void shutdown() {
        available = false;
        if (llmSdk != null) {
            llmSdk.shutdown();
        }
        providerRegistry.clear();
        registeredFunctions.clear();
        log.info("[UnifiedLlmService] shutdown complete");
    }

    public LlmSdk getLlmSdk() {
        return llmSdk;
    }
}
