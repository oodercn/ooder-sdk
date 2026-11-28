package net.ooder.sdk.llm.service;

import net.ooder.sdk.llm.embedding.EmbeddingService;
import net.ooder.sdk.llm.model.ChatMessage;
import net.ooder.sdk.llm.model.LlmFunctionConfig;
import net.ooder.sdk.llm.model.LlmModelInfo;
import net.ooder.sdk.llm.model.LlmProviderInfo;

import java.util.Collections;
import java.util.List;
import java.util.Map;

public interface UnifiedLlmService extends LlmService {

    EmbeddingService.EmbeddingResponse embed(EmbeddingService.EmbeddingRequest request);

    EmbeddingService.BatchEmbeddingResponse embedBatch(EmbeddingService.BatchEmbeddingRequest request);

    String complete(String prompt, int maxTokens);

    List<LlmProviderInfo> getProviders();

    List<LlmModelInfo> getModels(String providerId);

    void setActiveProvider(String providerId);

    void setActiveModel(String providerId, String modelId);

    String getActiveProvider();

    String getActiveModel();

    void registerFunction(String functionId, LlmFunctionConfig config);

    void unregisterFunction(String functionId);

    Map<String, LlmFunctionConfig> getRegisteredFunctions();

    boolean isAvailable();

    void shutdown();

    default LlmResponse chat(String prompt) {
        return chat(ChatRequest.builder()
                .messages(Collections.singletonList(ChatMessage.user(prompt)))
                .build());
    }

    default LlmResponse chat(String systemPrompt, String userPrompt) {
        return chat(ChatRequest.builder()
                .messages(List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userPrompt)))
                .build());
    }

    default LlmResponse chatWithFunctions(String prompt, List<Map<String, Object>> functions) {
        return chatWithFunctions(null, prompt, functions);
    }

    default LlmResponse chatWithFunctions(String systemPrompt, String userPrompt, List<Map<String, Object>> functions) {
        List<ChatMessage> messages = new java.util.ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isEmpty()) {
            messages.add(ChatMessage.system(systemPrompt));
        }
        if (userPrompt != null && !userPrompt.isEmpty()) {
            messages.add(ChatMessage.user(userPrompt));
        }
        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .build();
        if (functions != null && !functions.isEmpty()) {
            return chatWithTools(request);
        }
        return chat(request);
    }
}
