package net.ooder.sdk.llm.service;

import net.ooder.sdk.llm.model.*;

import java.util.List;
import java.util.Map;

public interface LlmService {

    LlmResponse chat(ChatRequest request);

    void chatStream(ChatRequest request, StreamResponseHandler handler);

    LlmResponse chatWithTools(ChatRequest request);

    class ChatRequest {
        private String requestId;
        private String model;
        private List<ChatMessage> messages;
        private List<ToolDefinition> tools;
        private Float temperature;
        private Integer maxTokens;
        private Map<String, Object> extraParams;

        public ChatRequest() {}

        public ChatRequest(String requestId, String model, List<ChatMessage> messages,
                           List<ToolDefinition> tools, Float temperature, Integer maxTokens,
                           Map<String, Object> extraParams) {
            this.requestId = requestId;
            this.model = model;
            this.messages = messages;
            this.tools = tools;
            this.temperature = temperature;
            this.maxTokens = maxTokens;
            this.extraParams = extraParams;
        }

        public static ChatRequestBuilder builder() { return new ChatRequestBuilder(); }

        public String getRequestId() { return requestId; }
        public void setRequestId(String requestId) { this.requestId = requestId; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public List<ChatMessage> getMessages() { return messages; }
        public void setMessages(List<ChatMessage> messages) { this.messages = messages; }
        public List<ToolDefinition> getTools() { return tools; }
        public void setTools(List<ToolDefinition> tools) { this.tools = tools; }
        public Float getTemperature() { return temperature; }
        public void setTemperature(Float temperature) { this.temperature = temperature; }
        public Integer getMaxTokens() { return maxTokens; }
        public void setMaxTokens(Integer maxTokens) { this.maxTokens = maxTokens; }
        public Map<String, Object> getExtraParams() { return extraParams; }
        public void setExtraParams(Map<String, Object> extraParams) { this.extraParams = extraParams; }

        public static class ChatRequestBuilder {
            private String requestId;
            private String model;
            private List<ChatMessage> messages;
            private List<ToolDefinition> tools;
            private Float temperature;
            private Integer maxTokens;
            private Map<String, Object> extraParams;

            public ChatRequestBuilder requestId(String requestId) { this.requestId = requestId; return this; }
            public ChatRequestBuilder model(String model) { this.model = model; return this; }
            public ChatRequestBuilder messages(List<ChatMessage> messages) { this.messages = messages; return this; }
            public ChatRequestBuilder tools(List<ToolDefinition> tools) { this.tools = tools; return this; }
            public ChatRequestBuilder temperature(Float temperature) { this.temperature = temperature; return this; }
            public ChatRequestBuilder maxTokens(Integer maxTokens) { this.maxTokens = maxTokens; return this; }
            public ChatRequestBuilder extraParams(Map<String, Object> extraParams) { this.extraParams = extraParams; return this; }
            public ChatRequest build() { return new ChatRequest(requestId, model, messages, tools, temperature, maxTokens, extraParams); }
        }
    }

    class LlmResponse {
        private String responseId;
        private String model;
        private String content;
        private String reasoningContent;
        private List<ToolCall> toolCalls;
        private FinishReason finishReason;
        private TokenUsage tokenUsage;
        private long latency;

        public LlmResponse() {}

        public LlmResponse(String responseId, String model, String content, String reasoningContent, List<ToolCall> toolCalls,
                           FinishReason finishReason, TokenUsage tokenUsage, long latency) {
            this.responseId = responseId;
            this.model = model;
            this.content = content;
            this.reasoningContent = reasoningContent;
            this.toolCalls = toolCalls;
            this.finishReason = finishReason;
            this.tokenUsage = tokenUsage;
            this.latency = latency;
        }

        public static LlmResponseBuilder builder() { return new LlmResponseBuilder(); }

        public String getResponseId() { return responseId; }
        public void setResponseId(String responseId) { this.responseId = responseId; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
        public String getReasoningContent() { return reasoningContent; }
        public void setReasoningContent(String reasoningContent) { this.reasoningContent = reasoningContent; }
        public List<ToolCall> getToolCalls() { return toolCalls; }
        public void setToolCalls(List<ToolCall> toolCalls) { this.toolCalls = toolCalls; }
        public FinishReason getFinishReason() { return finishReason; }
        public void setFinishReason(FinishReason finishReason) { this.finishReason = finishReason; }
        public TokenUsage getTokenUsage() { return tokenUsage; }
        public void setTokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; }
        public long getLatency() { return latency; }
        public void setLatency(long latency) { this.latency = latency; }

        public static class LlmResponseBuilder {
            private String responseId;
            private String model;
            private String content;
            private String reasoningContent;
            private List<ToolCall> toolCalls;
            private FinishReason finishReason;
            private TokenUsage tokenUsage;
            private long latency;

            public LlmResponseBuilder responseId(String responseId) { this.responseId = responseId; return this; }
            public LlmResponseBuilder model(String model) { this.model = model; return this; }
            public LlmResponseBuilder content(String content) { this.content = content; return this; }
            public LlmResponseBuilder reasoningContent(String reasoningContent) { this.reasoningContent = reasoningContent; return this; }
            public LlmResponseBuilder toolCalls(List<ToolCall> toolCalls) { this.toolCalls = toolCalls; return this; }
            public LlmResponseBuilder finishReason(FinishReason finishReason) { this.finishReason = finishReason; return this; }
            public LlmResponseBuilder tokenUsage(TokenUsage tokenUsage) { this.tokenUsage = tokenUsage; return this; }
            public LlmResponseBuilder latency(long latency) { this.latency = latency; return this; }
            public LlmResponse build() { return new LlmResponse(responseId, model, content, reasoningContent, toolCalls, finishReason, tokenUsage, latency); }
        }
    }

    enum FinishReason {
        STOP,
        LENGTH,
        TOOL_CALLS,
        CONTENT_FILTER,
        ERROR
    }

    interface StreamResponseHandler {
        void onContent(String content);
        void onReasoning(String reasoning);
        void onToolCall(ToolCall toolCall);
        void onComplete(LlmResponse response);
        void onError(Throwable error);
    }
}
