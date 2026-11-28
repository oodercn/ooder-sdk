package net.ooder.sdk.drivers.llm;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.sdk.llm.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public class OpenAiCompatibleDriver extends AbstractLlmDriver {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleDriver.class);

    private String apiKey;
    private String chatEndpoint;
    private String embeddingsEndpoint;
    private String defaultModel;
    private int connectTimeout = 30000;
    private int readTimeout = 120000;

    public OpenAiCompatibleDriver() {
    }

    public OpenAiCompatibleDriver(String driverName, String driverVersion) {
        this.driverName = driverName;
        this.driverVersion = driverVersion;
    }

    private String driverName = "openai-compatible";
    private String driverVersion = "1.0.0";

    @Override
    protected void doInit() {
        if (config == null) {
            throw new IllegalArgumentException("Config cannot be null");
        }
        this.apiKey = config.getApiKey();
        if (this.apiKey == null || this.apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("API Key is required for " + driverName);
        }
        if (config.getEndpoint() != null) {
            this.chatEndpoint = config.getEndpoint();
        } else if (config.getBaseUrl() != null) {
            String base = config.getBaseUrl();
            if (base.endsWith("/chat/completions")) {
                this.chatEndpoint = base;
            } else if (base.endsWith("/v1")) {
                this.chatEndpoint = base + "/chat/completions";
            } else if (base.endsWith("/v1/")) {
                this.chatEndpoint = base + "chat/completions";
            } else {
                this.chatEndpoint = base + "/v1/chat/completions";
            }
        }
        if (config.getModel() != null) {
            this.defaultModel = config.getModel();
        } else if (config.getDefaultModel() != null) {
            this.defaultModel = config.getDefaultModel();
        }
        if (config.getTimeout() > 0) {
            this.connectTimeout = (int) Math.min(config.getTimeout(), Integer.MAX_VALUE);
            this.readTimeout = (int) Math.min(config.getTimeout() * 2L, Integer.MAX_VALUE);
        }
        if (config.getProperties() != null) {
            if (config.getProperties().get("embeddingsEndpoint") != null) {
                this.embeddingsEndpoint = config.getProperties().get("embeddingsEndpoint").toString();
            }
        }
        log.info("[{}] 驱动初始化完成, endpoint={}, model={}", driverName, chatEndpoint, defaultModel);
    }

    @Override
    protected CompletableFuture<DriverChatResponse> doChat(DriverChatRequest request) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String model = request.getModel() != null ? request.getModel() : this.defaultModel;
                JSONObject requestBody = buildRequestBody(request, model);
                log.info("[{}] chat start 调用: endpoint={}, model={}", driverName, chatEndpoint, defaultModel);
                String responseJson = sendHttpPost(chatEndpoint, requestBody.toJSONString());

                return parseChatResponse(responseJson, model);
            } catch (Exception e) {
                log.error("[{}] chat 调用失败: {}", driverName, e.getMessage(), e);
                throw new RuntimeException(driverName + " chat failed: " + e.getMessage(), e);
            }
        });
    }

    @Override
    protected CompletableFuture<DriverChatResponse> doChatStream(DriverChatRequest request, ChatStreamHandler handler) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                String model = request.getModel() != null ? request.getModel() : this.defaultModel;
                JSONObject requestBody = buildRequestBody(request, model);
                requestBody.put("stream", true);
                // ★★★ P2-03 修复(2026-07-25): 显式请求 usage, 否则 DeepSeek/OpenAI 兼容 API 流式响应不返回 token 用量
                // DeepSeek/OpenAI 在 stream=true 时默认不在 chunk 中包含 usage, 必须设置 stream_options.include_usage=true
                // 启用后, 最后一个 chunk (finish_reason 非 null 之后的空 choices chunk) 会携带 usage 字段
                JSONObject streamOptions = new JSONObject();
                streamOptions.put("include_usage", true);
                requestBody.put("stream_options", streamOptions);

                String jsonBody = requestBody.toJSONString();
                HttpURLConnection conn = createConnection(chatEndpoint);
                conn.setRequestProperty("Accept", "text/event-stream");

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }

                StringBuilder fullContent = new StringBuilder();
                StringBuilder fullReasoning = new StringBuilder();
                List<ToolCall> toolCalls = new ArrayList<>();
                Map<Integer, ToolCall.ToolCallBuilder> tcBuilders = new LinkedHashMap<>();
                // ★ 2026-08-11: 流式 tool_calls 跨多个 delta 增量到达 — 首delta携带name, 后续delta只携带arguments增量。
                //   原实现每次 delta 都 builder.function(fc) 整体覆盖, 导致后续delta把name覆盖成空串 → "Unknown tool: "。
                //   修复: name 取首个非空, arguments 逐段拼接。
                Map<Integer, String> tcNames = new LinkedHashMap<>();
                Map<Integer, StringBuilder> tcArgs = new LinkedHashMap<>();
                // ★ P2-03: 保存最后一个 chunk 中的 usage (include_usage=true 时由 API 在流末尾返回)
                TokenUsage streamTokenUsage = null;

                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.startsWith("data: ")) {
                            String data = line.substring(6).trim();
                            if ("[DONE]".equals(data)) break;
                            try {
                                JSONObject chunk = JSON.parseObject(data);
                                // ★ P2-03: 解析 usage 字段 (include_usage=true 时, 流末尾 chunk 携带 usage, choices 可能为空)
                                JSONObject usageObj = chunk.getJSONObject("usage");
                                if (usageObj != null) {
                                    streamTokenUsage = TokenUsage.builder()
                                            .promptTokens(usageObj.getIntValue("prompt_tokens"))
                                            .completionTokens(usageObj.getIntValue("completion_tokens"))
                                            .totalTokens(usageObj.getIntValue("total_tokens"))
                                            .build();
                                    log.info("[{}] stream usage received: prompt={} completion={} total={}",
                                            driverName,
                                            streamTokenUsage.getPromptTokens(),
                                            streamTokenUsage.getCompletionTokens(),
                                            streamTokenUsage.getTotalTokens());
                                }
                                JSONArray choices = chunk.getJSONArray("choices");
                                if (choices != null && !choices.isEmpty()) {
                                    JSONObject firstChoice = choices.getJSONObject(0);
                                    JSONObject delta = firstChoice.getJSONObject("delta");
                                    String finishReason = firstChoice.getString("finish_reason");

                                    if (delta != null) {
                                        String reasoningContent = delta.getString("reasoning_content");
                                        if (reasoningContent != null && !reasoningContent.isEmpty()) {
                                            fullReasoning.append(reasoningContent);
                                            handler.onReasoning(reasoningContent);
                                            log.debug("[{}] reasoning_content chunk: {}chars", driverName, reasoningContent.length());
                                        }
                                        String content = delta.getString("content");
                                        if (content != null && !content.isEmpty()) {
                                            fullContent.append(content);
                                            handler.onToken(content);
                                        }
                                        JSONArray tcArray = delta.getJSONArray("tool_calls");
                                        if (tcArray != null) {
                                            for (int i = 0; i < tcArray.size(); i++) {
                                                JSONObject tcDelta = tcArray.getJSONObject(i);
                                                int index = tcDelta.getIntValue("index", 0);
                                                ToolCall.ToolCallBuilder builder = tcBuilders.computeIfAbsent(
                                                        index, k -> ToolCall.builder());
                                                String tcId = tcDelta.getString("id");
                                                if (tcId != null) builder.id(tcId);
                                                String tcType = tcDelta.getString("type");
                                                if (tcType != null) builder.type(tcType);
                                                JSONObject funcDelta = tcDelta.getJSONObject("function");
                                                if (funcDelta != null) {
                                                    // ★ 2026-08-11 修复: name/arguments 跨delta累加, 不再整体覆盖
                                                    String fName = funcDelta.getString("name");
                                                    if (fName != null && !fName.isEmpty()) {
                                                        tcNames.put(index, fName);
                                                    }
                                                    String fArgs = funcDelta.getString("arguments");
                                                    if (fArgs != null && !fArgs.isEmpty()) {
                                                        tcArgs.computeIfAbsent(index, k -> new StringBuilder()).append(fArgs);
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    if ("stop".equals(finishReason) || "tool_calls".equals(finishReason)) {
                                        // ★ P2-03: 不立即 break — include_usage=true 时 usage 在 finish_reason 之后的空 choices chunk 中
                                        // 继续读取直到 [DONE] 或 usage 已接收
                                        if (streamTokenUsage != null) break;
                                    }
                                }
                            } catch (Exception ignored) {}
                        }
                    }
                }

                DriverChatResponse response = new DriverChatResponse();
                response.setId("chat-" + System.currentTimeMillis());
                response.setModel(model);
                response.setCreatedTime(System.currentTimeMillis());
                if (fullReasoning.length() > 0) {
                    response.setReasoningContent(fullReasoning.toString());
                }

                if (!tcBuilders.isEmpty()) {
                    for (Map.Entry<Integer, ToolCall.ToolCallBuilder> e : tcBuilders.entrySet()) {
                        int idx = e.getKey();
                        ToolCall.ToolCallBuilder b = e.getValue();
                        // ★ 2026-08-11: 用跨delta累加后的完整 name/arguments 构造 FunctionCall
                        FunctionCall fc = FunctionCall.builder()
                                .name(tcNames.getOrDefault(idx, ""))
                                .arguments(tcArgs.containsKey(idx) ? tcArgs.get(idx).toString() : "")
                                .build();
                        b.function(fc);
                        toolCalls.add(b.build());
                    }
                    ChatMessage msg = ChatMessage.assistant(fullContent.toString());
                    msg.setToolCalls(toolCalls);
                    response.setMessage(msg);
                    response.setFinishReason("tool_calls");
                } else {
                    response.setMessage(ChatMessage.assistant(fullContent.toString()));
                    response.setFinishReason("stop");
                }

                // ★ P2-03: 将流式接收到的 usage 写入响应, 供下游 recordTokenUsage 统计
                if (streamTokenUsage != null) {
                    response.setUsage(streamTokenUsage);
                } else if (log.isDebugEnabled()) {
                    log.debug("[{}] stream completed without usage (include_usage may not be honored by endpoint)", driverName);
                }

                handler.onComplete(response);
                return response;
            } catch (Exception e) {
                log.error("[{}] chatStream 调用失败: {}", driverName, e.getMessage(), e);
                handler.onError(e);
                throw new RuntimeException(driverName + " chatStream failed: " + e.getMessage(), e);
            }
        });
    }

    @Override
    protected CompletableFuture<EmbeddingResponse> doEmbed(EmbeddingRequest request) {
        if (embeddingsEndpoint == null) {
            CompletableFuture<EmbeddingResponse> future = new CompletableFuture<>();
            future.completeExceptionally(new UnsupportedOperationException(
                    driverName + " does not support embeddings (no endpoint configured)"));
            return future;
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                JSONObject requestBody = new JSONObject();
                requestBody.put("model", request.getModel() != null ? request.getModel() : "text-embedding-v1");
                requestBody.put("input", request.getInput());
                if (request.getEncodingFormat() != null) {
                    requestBody.put("encoding_format", request.getEncodingFormat());
                }
                String responseJson = sendHttpPost(embeddingsEndpoint, requestBody.toJSONString());
                JSONObject respObj = JSON.parseObject(responseJson);
                EmbeddingResponse response = new EmbeddingResponse();
                response.setModel(respObj.getString("model"));
                JSONArray dataArray = respObj.getJSONArray("data");
                List<EmbeddingData> embeddingDataList = new ArrayList<>();
                if (dataArray != null) {
                    for (int i = 0; i < dataArray.size(); i++) {
                        JSONObject dataObj = dataArray.getJSONObject(i);
                        EmbeddingData ed = new EmbeddingData();
                        ed.setIndex(dataObj.getIntValue("index"));
                        JSONArray embArray = dataObj.getJSONArray("embedding");
                        if (embArray != null) {
                            float[] emb = new float[embArray.size()];
                            for (int j = 0; j < embArray.size(); j++) {
                                emb[j] = embArray.getFloatValue(j);
                            }
                            ed.setEmbedding(emb);
                        }
                        embeddingDataList.add(ed);
                    }
                }
                response.setData(embeddingDataList);
                return response;
            } catch (Exception e) {
                throw new RuntimeException(driverName + " embed failed: " + e.getMessage(), e);
            }
        });
    }

    @Override
    protected CompletableFuture<CompletionResponse> doComplete(CompletionRequest request) {
        DriverChatRequest chatRequest = DriverChatRequest.builder()
                .model(request.getModel())
                .messages(Collections.singletonList(ChatMessage.user(request.getPrompt())))
                .temperature(request.getTemperature())
                .maxTokens(request.getMaxTokens())
                .build();
        return doChat(chatRequest).thenApply(chatResponse -> {
            CompletionResponse response = new CompletionResponse();
            response.setId(chatResponse.getId());
            response.setModel(chatResponse.getModel());
            CompletionChoice choice = new CompletionChoice();
            choice.setText(chatResponse.getMessage() != null ? chatResponse.getMessage().getContent() : "");
            choice.setIndex(0);
            choice.setFinishReason(chatResponse.getFinishReason());
            response.setChoices(Collections.singletonList(choice));
            response.setUsage(chatResponse.getUsage());
            return response;
        });
    }

    @Override
    protected CompletableFuture<List<String>> doListModels() {
        return CompletableFuture.completedFuture(Collections.singletonList(
                defaultModel != null ? defaultModel : "unknown"));
    }

    @Override
    protected CompletableFuture<ModelInfo> doGetModelInfo(String modelId) {
        ModelInfo info = new ModelInfo();
        info.setModelId(modelId);
        info.setModelName(modelId);
        info.setProvider(driverName);
        info.setSupportsStreaming(true);
        info.setSupportsFunctionCalling(true);
        info.setSupportsEmbeddings(embeddingsEndpoint != null);
        return CompletableFuture.completedFuture(info);
    }

    @Override
    protected void doClose() {
        log.info("[{}] 驱动已关闭", driverName);
    }

    @Override
    public String getDriverName() { return driverName; }

    @Override
    public String getDriverVersion() { return driverVersion; }

    @Override
    public boolean supportsFunctionCalling() { return true; }

    @Override
    public boolean supportsStreaming() { return true; }

    @Override
    public boolean supportsEmbeddings() { return embeddingsEndpoint != null; }

    private JSONObject buildRequestBody(DriverChatRequest request, String model) {
        JSONObject body = new JSONObject();
        body.put("model", model);

        JSONArray messages = new JSONArray();
        if (request.getMessages() != null) {
            for (ChatMessage msg : request.getMessages()) {
                JSONObject m = new JSONObject();
                m.put("role", msg.getRole() != null ? msg.getRole() : "user");
                m.put("content", msg.getContent() != null ? msg.getContent() : "");
                if (msg.getName() != null) {
                    m.put("name", msg.getName());
                }
                if ("assistant".equals(msg.getRole()) && msg.getToolCalls() != null && !msg.getToolCalls().isEmpty()) {
                    JSONArray tcArray = new JSONArray();
                    for (ToolCall tc : msg.getToolCalls()) {
                        JSONObject tcObj = new JSONObject();
                        tcObj.put("id", tc.getId());
                        tcObj.put("type", tc.getType() != null ? tc.getType() : "function");
                        if (tc.getFunction() != null) {
                            JSONObject funcObj = new JSONObject();
                            funcObj.put("name", tc.getFunction().getName());
                            funcObj.put("arguments", tc.getFunction().getArguments());
                            tcObj.put("function", funcObj);
                        }
                        tcArray.add(tcObj);
                    }
                    m.put("tool_calls", tcArray);
                }
                if ("assistant".equals(msg.getRole()) && msg.getReasoningContent() != null && !msg.getReasoningContent().isEmpty()) {
                    m.put("reasoning_content", msg.getReasoningContent());
                }
                if ("tool".equals(msg.getRole())) {
                    if (msg.getToolCallId() != null) {
                        m.put("tool_call_id", msg.getToolCallId());
                    } else if (msg.getToolCall() != null && msg.getToolCall().getId() != null) {
                        m.put("tool_call_id", msg.getToolCall().getId());
                    }
                    if (msg.getName() != null) {
                        m.put("name", msg.getName());
                    }
                }
                messages.add(m);
            }
        }
        body.put("messages", messages);

        if (request.getTemperature() != null) {
            body.put("temperature", request.getTemperature());
        } else if (config != null) {
            body.put("temperature", config.getTemperature());
        }
        if (request.getTopP() != null) {
            body.put("top_p", request.getTopP());
        } else if (config != null) {
            body.put("top_p", config.getTopP());
        }
        if (request.getMaxTokens() != null && request.getMaxTokens() > 0) {
            body.put("max_tokens", request.getMaxTokens());
        } else if (config != null && config.getMaxTokens() > 0) {
            body.put("max_tokens", config.getMaxTokens());
        }
        if (request.getMaxCompletionTokens() != null && request.getMaxCompletionTokens() > 0) {
            body.put("max_completion_tokens", request.getMaxCompletionTokens());
        } else if (config != null && config.getProperties() != null
                && config.getProperties().get("maxCompletionTokens") != null) {
            body.put("max_completion_tokens", Integer.parseInt(config.getProperties().get("maxCompletionTokens").toString()));
        }

        boolean thinkingEnabled = request.getThinkingEnabled() != null ? request.getThinkingEnabled() :
                (config != null && config.getProperties() != null
                        && "true".equals(String.valueOf(config.getProperties().get("thinkingEnabled"))));
        if (thinkingEnabled) {
            JSONObject thinking = new JSONObject();
            thinking.put("type", "enabled");
            body.put("thinking", thinking);

            // reasoning_effort: high (default) or max
            String reasoningEffort = request.getReasoningEffort();
            if (reasoningEffort != null && !reasoningEffort.isEmpty()) {
                body.put("reasoning_effort", reasoningEffort);
            }

            log.info("[{}] thinking mode enabled in request, reasoning_effort={}", driverName, reasoningEffort);
        } else {
            // ★★★ 2026-08-11 修复: DeepSeek v4 思考模式默认开启(enabled)
            // 原实现只发送 thinking=disabled 时省略该字段, 导致所有未显式开启思考的请求仍以默认思考模式运行:
            //   - 每个请求先产出大段 CoT 推理(reasoning_content), 输出预算被思考token占满 → 正式内容被截断/JSON解析失败
            //   - 单次调用耗时数倍于非思考模式(实测路径预测 71s/8192 completion)
            // 修复: 未启用思考时必须显式发送 {"thinking":{"type":"disabled"}}, 确保非思考模式真正生效。
            JSONObject thinking = new JSONObject();
            thinking.put("type", "disabled");
            body.put("thinking", thinking);
        }

        if (request.getTools() != null && !request.getTools().isEmpty()) {
            JSONArray toolsArray = new JSONArray();
            for (ToolDefinition td : request.getTools()) {
                if (td.getFunction() != null) {
                    JSONObject toolObj = new JSONObject();
                    toolObj.put("type", td.getType() != null ? td.getType() : "function");
                    JSONObject funcObj = new JSONObject();
                    funcObj.put("name", td.getFunction().getName());
                    funcObj.put("description", td.getFunction().getDescription() != null
                            ? td.getFunction().getDescription() : "");
                    if (td.getFunction().getParameters() != null) {
                        JSONObject paramsObj = new JSONObject();
                        JsonSchema schema = td.getFunction().getParameters();
                        paramsObj.put("type", schema.getType() != null ? schema.getType() : "object");
                        if (schema.getProperties() != null) {
                            paramsObj.put("properties", schema.getProperties());
                        }
                        if (schema.getRequired() != null) {
                            paramsObj.put("required", schema.getRequired());
                        }
                        funcObj.put("parameters", paramsObj);
                    }
                    toolObj.put("function", funcObj);
                    toolsArray.add(toolObj);
                }
            }
            if (!toolsArray.isEmpty()) {
                body.put("tools", toolsArray);
                body.put("tool_choice", request.getToolChoice() != null ? request.getToolChoice() : "auto");
            }
        }

        return body;
    }

    private DriverChatResponse parseChatResponse(String responseBody, String model) {
        try {
            log.info("[{}] parseChatResponse 调用: endpoint={}, model={}", driverName, chatEndpoint, defaultModel);
            JSONObject root = JSON.parseObject(responseBody);
            JSONArray choices = root.getJSONArray("choices");
            if (choices == null || choices.isEmpty()) {
                DriverChatResponse response = new DriverChatResponse();
                response.setId(root.getString("id"));
                response.setModel(model);
                response.setMessage(ChatMessage.assistant(""));
                response.setFinishReason("error");
                return response;
            }

            JSONObject firstChoice = choices.getJSONObject(0);
            JSONObject message = firstChoice.getJSONObject("message");
            String finishReason = firstChoice.getString("finish_reason");

            DriverChatResponse response = new DriverChatResponse();
            response.setId(root.getString("id"));
            response.setModel(root.getString("model") != null ? root.getString("model") : model);
            response.setCreatedTime(root.getLong("created"));

            String content = message != null ? message.getString("content") : "";
            ChatMessage chatMsg = ChatMessage.assistant(content != null ? content : "");

            if (message != null) {
                String reasoningContent = message.getString("reasoning_content");
                if (reasoningContent != null && !reasoningContent.isEmpty()) {
                    chatMsg.setReasoningContent(reasoningContent);
                    response.setReasoningContent(reasoningContent);
                }
                JSONArray toolCallsArray = message.getJSONArray("tool_calls");
                if (toolCallsArray != null && !toolCallsArray.isEmpty()) {
                    List<ToolCall> toolCalls = new ArrayList<>();
                    for (int i = 0; i < toolCallsArray.size(); i++) {
                        JSONObject tcObj = toolCallsArray.getJSONObject(i);
                        String tcId = tcObj.getString("id");
                        String tcType = tcObj.getString("type");
                        JSONObject funcObj = tcObj.getJSONObject("function");
                        FunctionCall fc = FunctionCall.builder()
                                .name(funcObj != null ? funcObj.getString("name") : "")
                                .arguments(funcObj != null ? funcObj.getString("arguments") : "{}")
                                .build();
                        toolCalls.add(ToolCall.builder()
                                .id(tcId)
                                .type(tcType != null ? tcType : "function")
                                .function(fc)
                                .build());
                    }
                    chatMsg.setToolCalls(toolCalls);
                    finishReason = "tool_calls";
                }
            }

            response.setMessage(chatMsg);
            response.setFinishReason(finishReason);

            JSONObject usage = root.getJSONObject("usage");
            if (usage != null) {
                TokenUsage tokenUsage = TokenUsage.builder()
                        .promptTokens(usage.getIntValue("prompt_tokens"))
                        .completionTokens(usage.getIntValue("completion_tokens"))
                        .totalTokens(usage.getIntValue("total_tokens"))
                        .build();
                response.setUsage(tokenUsage);
            }

            return response;
        } catch (Exception e) {
            log.error("[{}] 解析响应失败: {}", driverName, e.getMessage());
            DriverChatResponse response = new DriverChatResponse();
            response.setModel(model);
            response.setMessage(ChatMessage.assistant("Parse error: " + e.getMessage()));
            response.setFinishReason("error");
            return response;
        }
    }

    private HttpURLConnection createConnection(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        return conn;
    }

    private String sendHttpPost(String urlStr, String jsonBody) throws Exception {
        HttpURLConnection conn = createConnection(urlStr);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            os.flush();
        }
        int responseCode = conn.getResponseCode();
        BufferedReader reader;
        if (responseCode >= 200 && responseCode < 300) {
            reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        } else {
            reader = new BufferedReader(new InputStreamReader(conn.getErrorStream(), StandardCharsets.UTF_8));
        }
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = reader.readLine()) != null) {
            sb.append(line);
        }
        reader.close();
        if (responseCode >= 200 && responseCode < 300) {
            return sb.toString();
        } else {
            throw new RuntimeException("HTTP " + responseCode + ": " + sb.toString());
        }
    }
}
