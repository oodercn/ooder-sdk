package net.ooder.sdk.llm.nlp.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.sdk.llm.model.ChatMessage;
import net.ooder.sdk.llm.service.LlmService;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import net.ooder.sdk.llm.nlp.NlpService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

public class NlpServiceImpl implements NlpService {

    private static final Logger log = LoggerFactory.getLogger(NlpServiceImpl.class);

    private final UnifiedLlmService llmService;

    public NlpServiceImpl(UnifiedLlmService llmService) {
        this.llmService = llmService;
    }

    @Override
    public String recognizeIntent(String query, List<String> intentOptions) {
        if (!llmService.isAvailable()) {
            return intentOptions.isEmpty() ? "" : intentOptions.get(0);
        }
        try {
            StringBuilder userPrompt = new StringBuilder();
            userPrompt.append("User query: ").append(query).append("\n\n");
            userPrompt.append("Available intents:\n");
            for (int i = 0; i < intentOptions.size(); i++) {
                userPrompt.append(i + 1).append(". ").append(intentOptions.get(i)).append("\n");
            }
            userPrompt.append("\nPlease respond with only the intent name that best matches the user's query.");

            LlmService.LlmResponse response = llmService.chat(
                    "You are an intent recognition assistant. Analyze the user's query and identify their intent from the provided options.",
                    userPrompt.toString()
            );

            if (response != null && response.getContent() != null) {
                String cleaned = response.getContent().trim();
                for (String intent : intentOptions) {
                    if (cleaned.toLowerCase().contains(intent.toLowerCase())) {
                        return intent;
                    }
                }
            }
            return intentOptions.isEmpty() ? "" : intentOptions.get(0);
        } catch (Exception e) {
            log.error("[NlpService] recognizeIntent failed: {}", e.getMessage(), e);
            return intentOptions.isEmpty() ? "" : intentOptions.get(0);
        }
    }

    @Override
    public Map<String, String> extractEntities(String query) {
        if (!llmService.isAvailable()) {
            return new HashMap<>();
        }
        try {
            String userPrompt = "Extract entities from this query: \"" + query + "\"\n\n" +
                    "Return the result as a JSON object with entity names as keys and entity values as values. " +
                    "For example: {\"user\": \"John\", \"action\": \"create\"}";

            LlmService.LlmResponse response = llmService.chat(
                    "You are an entity extraction assistant. Extract key entities from the user's query and return them as JSON.",
                    userPrompt
            );

            if (response != null && response.getContent() != null) {
                try {
                    return JSON.parseObject(response.getContent(), Map.class);
                } catch (Exception e) {
                    log.warn("[NlpService] failed to parse entity extraction response as JSON");
                    return new HashMap<>();
                }
            }
            return new HashMap<>();
        } catch (Exception e) {
            log.error("[NlpService] extractEntities failed: {}", e.getMessage(), e);
            return new HashMap<>();
        }
    }

    @Override
    public String generateCode(String prompt) {
        if (!llmService.isAvailable()) {
            return "";
        }
        try {
            LlmService.LlmResponse response = llmService.chat(
                    "You are a code generation assistant. Generate clean, well-documented code based on the user's request.",
                    prompt
            );
            return response != null ? response.getContent() : "";
        } catch (Exception e) {
            log.error("[NlpService] generateCode failed: {}", e.getMessage(), e);
            return "";
        }
    }
}
