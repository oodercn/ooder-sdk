package net.ooder.sdk.llm.tool.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import net.ooder.sdk.llm.config.LlmSdkConfig;
import net.ooder.sdk.llm.pool.impl.LlmPoolManagerImpl;
import net.ooder.sdk.llm.tool.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;


public class ToolCallingApiImpl implements ToolCallingApi {
    private static final Logger log = LoggerFactory.getLogger(ToolCallingApiImpl.class);

    private final Map<String, ToolDefinition> toolRegistry = new ConcurrentHashMap<>();
    private final Map<String, ToolHandler> toolHandlers = new ConcurrentHashMap<>();
    private final ExecutorService executorService;
    private final long defaultTimeout;

    private volatile String apiEndpoint;
    private volatile String apiKey;
    private volatile String defaultModel;
    private volatile Double defaultTemperature;
    private volatile Integer defaultMaxTokens;
    private volatile Integer connectTimeout;
    private volatile Integer readTimeout;

    public ToolCallingApiImpl() {
        this(Executors.newFixedThreadPool(10), 30000);
    }

    public ToolCallingApiImpl(ExecutorService executorService, long defaultTimeout) {
        this.executorService = executorService;
        this.defaultTimeout = defaultTimeout;
    }

    public void configure(LlmSdkConfig config) {
        if (config == null) return;
        this.apiEndpoint = config.getDefaultEndpoint();
        this.connectTimeout = config.getConnectionTimeout();
        this.readTimeout = config.getReadTimeout();
        if (config.getCustomConfig() != null) {
            Map<String, Object> cc = config.getCustomConfig();
            if (cc.get("apiKey") != null) this.apiKey = cc.get("apiKey").toString();
            if (cc.get("defaultModel") != null) this.defaultModel = cc.get("defaultModel").toString();
            if (cc.get("temperature") != null) this.defaultTemperature = ((Number) cc.get("temperature")).doubleValue();
            if (cc.get("maxTokens") != null) this.defaultMaxTokens = ((Number) cc.get("maxTokens")).intValue();
        }
        log.info("[ToolCallingApiImpl] 配置完成, endpoint={}, model={}", apiEndpoint, defaultModel);
    }

    @Override
    public List<ToolCallResult> chatWithToolCalling(ToolCallingRequest request) {
        ToolCallingResponse response = executeToolCalling(request);
        if (!response.hasToolCalls()) {
            return Collections.emptyList();
        }
        List<ToolCallResult> results = new ArrayList<>();
        for (ToolCallingResponse.ToolCallInfo callInfo : response.getToolCalls()) {
            if (callInfo.getResult() != null) {
                results.add(callInfo.getResult());
            }
        }
        return results;
    }

    @Override
    public ToolCallingResponse executeToolCalling(ToolCallingRequest request) {
        if (request == null) {
            return ToolCallingResponse.builder()
                    .responseId(UUID.randomUUID().toString())
                    .finishReason(ToolCallingResponse.FinishReason.ERROR)
                    .build();
        }
        long startTime = System.currentTimeMillis();
        String responseId = UUID.randomUUID().toString();
        try {
            if (request.getToolChoice() == ToolCallingRequest.ToolChoiceStrategy.NONE) {
                return ToolCallingResponse.stop(responseId, "Tool calling disabled",
                        System.currentTimeMillis() - startTime);
            }
            List<ToolCallingResponse.ToolCallInfo> toolCallInfos = new ArrayList<>();
            if (request.getTools() != null && !request.getTools().isEmpty()) {
                int maxCalls = request.getMaxToolCalls() != null ? request.getMaxToolCalls() : 10;
                int callCount = 0;
                for (ToolDefinition toolDef : request.getTools()) {
                    if (callCount >= maxCalls) break;
                    ToolHandler handler = toolHandlers.get(toolDef.getToolId());
                    if (handler != null) {
                        ToolExecutionRequest execRequest = ToolExecutionRequest.builder()
                                .toolId(toolDef.getToolId())
                                .invocationId(UUID.randomUUID().toString())
                                .build();
                        ToolExecutionResult execResult = executeTool(execRequest);
                        ToolCallResult callResult = execResult.isSuccess()
                                ? ToolCallResult.success(toolDef.getToolId(), toolDef.getName(),
                                        execResult.getResult(), execResult.getExecutionTime())
                                : ToolCallResult.failure(toolDef.getToolId(), toolDef.getName(),
                                        execResult.getError());
                        toolCallInfos.add(ToolCallingResponse.ToolCallInfo.builder()
                                .id(UUID.randomUUID().toString())
                                .type("function")
                                .name(toolDef.getName())
                                .result(callResult)
                                .build());
                        callCount++;
                    }
                }
            }
            long latency = System.currentTimeMillis() - startTime;
            if (toolCallInfos.isEmpty()) {
                return ToolCallingResponse.stop(responseId, "No tools executed", latency);
            }
            return ToolCallingResponse.toolCalls(responseId, toolCallInfos, latency);
        } catch (Exception e) {
            log.error("Tool calling failed", e);
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("error", e.getMessage());
            return ToolCallingResponse.builder()
                    .responseId(responseId)
                    .finishReason(ToolCallingResponse.FinishReason.ERROR)
                    .metadata(metadata)
                    .latencyMs(System.currentTimeMillis() - startTime)
                    .build();
        }
    }

    @Override
    public ToolRegistration registerTool(ToolDefinition toolDef) {
        if (toolDef == null || toolDef.getToolId() == null) {
            return ToolRegistration.failure(null, "Tool definition or toolId is null");
        }
        String toolId = toolDef.getToolId();
        try {
            if (toolDef.getHandlerClass() != null && !toolDef.getHandlerClass().isEmpty()) {
                // ★ Phase2B: 优先通过ExtensionPointRegistry SPI查找
               ExtensionPointRegistry registry =
                    ExtensionPointRegistry.getInstance();
                ToolHandler handler = registry.getFirstExtension(ToolHandler.class);
                if (handler == null) {
                    // SPI未注册时fallback到Class.forName反射加载
                    Class<?> handlerClass = Class.forName(toolDef.getHandlerClass());
                    handler = (ToolHandler) handlerClass.getDeclaredConstructor().newInstance();
                }
                toolHandlers.put(toolId, handler);
            }
            toolRegistry.put(toolId, toolDef);
            log.info("Tool registered successfully: {}", toolId);
            return ToolRegistration.success(toolId);
        } catch (Exception e) {
            log.error("Failed to register tool: {}", toolId, e);
            return ToolRegistration.failure(toolId, e.getMessage());
        }
    }

    @Override
    public void unregisterTool(String toolId) {
        if (toolId != null) {
            toolRegistry.remove(toolId);
            toolHandlers.remove(toolId);
            log.info("Tool unregistered: {}", toolId);
        }
    }

    @Override
    public ToolExecutionResult executeTool(ToolExecutionRequest request) {
        if (request == null || request.getToolId() == null) {
            return ToolExecutionResult.failure(null, "Request or toolId is null");
        }
        String toolId = request.getToolId();
        ToolDefinition toolDef = toolRegistry.get(toolId);
        if (toolDef == null) {
            return ToolExecutionResult.failure(toolId, "Tool not found: " + toolId);
        }
        if (!toolDef.isEnabled()) {
            return ToolExecutionResult.failure(toolId, "Tool is disabled: " + toolId);
        }
        long startTime = System.currentTimeMillis();
        try {
            ToolHandler handler = toolHandlers.get(toolId);
            if (handler == null) {
                return ToolExecutionResult.failure(toolId, "Tool handler not found: " + toolId);
            }
            if (!handler.validateParameters(request.getParameters())) {
                return ToolExecutionResult.failure(toolId, "Invalid parameters for tool: " + toolId);
            }
            Future<ToolExecutionResult> future = executorService.submit(() -> handler.execute(request));
            long timeout = toolDef.getTimeout() > 0 ? toolDef.getTimeout() : defaultTimeout;
            ToolExecutionResult result = future.get(timeout, TimeUnit.MILLISECONDS);
            long executionTime = System.currentTimeMillis() - startTime;
            result.setExecutionTime(executionTime);
            result.setInvocationId(request.getInvocationId());
            log.debug("Tool executed successfully: {} in {}ms", toolId, executionTime);
            return result;
        } catch (TimeoutException e) {
            log.error("Tool execution timeout: {}", toolId);
            return ToolExecutionResult.failure(toolId, "Execution timeout");
        } catch (Exception e) {
            log.error("Tool execution failed: {}", toolId, e);
            return ToolExecutionResult.failure(toolId, e.getMessage());
        }
    }

    @Override
    public List<ToolDefinition> listTools() {
        return new ArrayList<>(toolRegistry.values());
    }

    @Override
    public ToolDefinition getTool(String toolId) {
        return toolRegistry.get(toolId);
    }

    @Override
    public boolean hasTool(String toolId) {
        return toolRegistry.containsKey(toolId);
    }

    @Override
    public ChatResponse chatWithTools(ToolChatRequest request) {
        if (apiEndpoint == null || apiKey == null) {
            log.error("[ToolCallingApiImpl] LLM 驱动未配置 (endpoint/apiKey), 无法调用");
            return ChatResponse.error(request != null ? request.getSessionId() : null,
                    "LLM driver not configured: endpoint or apiKey is null");
        }
        long startTime = System.currentTimeMillis();
        String sessionId = request != null ? request.getSessionId() : UUID.randomUUID().toString();
        try {
            String model = resolveModel(request);
            List<Map<String, Object>> messages = buildMessages(request);
            List<Map<String, Object>> tools = buildTools(request);

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("model", model);
            requestBody.put("messages", messages);
            if (tools != null && !tools.isEmpty()) {
                requestBody.put("tools", tools);
                requestBody.put("tool_choice", "auto");
            }
            if (request != null && request.getModelConfig() != null) {
                if (request.getModelConfig().getTemperature() != null) {
                    requestBody.put("temperature", request.getModelConfig().getTemperature());
                } else if (defaultTemperature != null) {
                    requestBody.put("temperature", defaultTemperature);
                }
                if (request.getModelConfig().getMaxTokens() != null) {
                    requestBody.put("max_tokens", request.getModelConfig().getMaxTokens());
                } else if (defaultMaxTokens != null) {
                    requestBody.put("max_tokens", defaultMaxTokens);
                }
            } else {
                if (defaultTemperature != null) requestBody.put("temperature", defaultTemperature);
                if (defaultMaxTokens != null) requestBody.put("max_tokens", defaultMaxTokens);
            }

            String jsonBody = toJson(requestBody);
            log.debug("[ToolCallingApiImpl] 发送 LLM 请求, model={}, messages={}, tools={}",
                    model, messages.size(), tools != null ? tools.size() : 0);

            String responseStr = sendHttpPost(apiEndpoint, jsonBody);
            long latency = System.currentTimeMillis() - startTime;

            return parseLlmResponse(sessionId, responseStr, latency);
        } catch (Exception e) {
            log.error("[ToolCallingApiImpl] chatWithTools 失败: {}", e.getMessage(), e);
            return ChatResponse.error(sessionId, "LLM call failed: " + e.getMessage());
        }
    }

    @Override
    public ChatResponse continueWithToolResults(String sessionId, List<ToolExecutionResult> toolResults) {
        log.warn("[ToolCallingApiImpl] continueWithToolResults not yet implemented. Session: {}", sessionId);
        return ChatResponse.error(sessionId, "continueWithToolResults not implemented");
    }

    public void registerToolHandler(String toolId, ToolHandler handler) {
        toolHandlers.put(toolId, handler);
    }

    public void shutdown() {
        executorService.shutdown();
    }

    private String resolveModel(ToolChatRequest request) {
        if (request != null && request.getModelConfig() != null && request.getModelConfig().getModelId() != null) {
            return request.getModelConfig().getModelId();
        }
        return defaultModel != null ? defaultModel : "gpt-4";
    }

    private List<Map<String, Object>> buildMessages(ToolChatRequest request) {
        List<Map<String, Object>> messages = new ArrayList<>();
        if (request == null) return messages;

        if (request.getMessages() != null) {
            for (ToolChatRequest.Message msg : request.getMessages()) {
                Map<String, Object> m = new HashMap<>();
                m.put("role", msg.getRole() != null ? msg.getRole() : "user");
                m.put("content", msg.getContent() != null ? msg.getContent() : "");
                messages.add(m);
            }
        }

        if (request.getUserInput() != null && !request.getUserInput().isEmpty()) {
            boolean hasUserMsg = messages.stream()
                    .anyMatch(m -> "user".equals(m.get("role")));
            if (!hasUserMsg) {
                Map<String, Object> userMsg = new HashMap<>();
                userMsg.put("role", "user");
                userMsg.put("content", request.getUserInput());
                messages.add(userMsg);
            }
        }

        if (messages.isEmpty()) {
            Map<String, Object> defaultMsg = new HashMap<>();
            defaultMsg.put("role", "user");
            defaultMsg.put("content", "hello");
            messages.add(defaultMsg);
        }

        return messages;
    }

    private List<Map<String, Object>> buildTools(ToolChatRequest request) {
        if (request == null || request.getAvailableTools() == null || request.getAvailableTools().isEmpty()) {
            return null;
        }
        List<Map<String, Object>> toolsList = new ArrayList<>();
        for (String toolName : request.getAvailableTools()) {
            ToolDefinition toolDef = toolRegistry.get(toolName);
            if (toolDef != null) {
                Map<String, Object> toolMap = new HashMap<>();
                toolMap.put("type", "function");
                Map<String, Object> funcMap = new HashMap<>();
                funcMap.put("name", toolDef.getName());
                funcMap.put("description", toolDef.getDescription() != null ? toolDef.getDescription() : "");
                if (toolDef.getParametersSchema() != null) {
                    funcMap.put("parameters", toolDef.getParametersSchema());
                } else {
                    Map<String, Object> emptySchema = new HashMap<>();
                    emptySchema.put("type", "object");
                    emptySchema.put("properties", new HashMap<>());
                    funcMap.put("parameters", emptySchema);
                }
                toolMap.put("function", funcMap);
                toolsList.add(toolMap);
            }
        }
        return toolsList.isEmpty() ? null : toolsList;
    }

    private ChatResponse parseLlmResponse(String sessionId, String responseBody, long latency) {
        try {
            Map<String, Object> root = parseJson(responseBody);
            List<Map<String, Object>> choices = (List<Map<String, Object>>) root.get("choices");
            if (choices == null || choices.isEmpty()) {
                return ChatResponse.error(sessionId, "No choices in LLM response");
            }
            Map<String, Object> firstChoice = choices.get(0);
            Map<String, Object> message = (Map<String, Object>) firstChoice.get("message");
            if (message == null) {
                return ChatResponse.error(sessionId, "No message in LLM response");
            }

            String content = message.get("content") != null ? message.get("content").toString() : "";
            List<Map<String, Object>> toolCalls = (List<Map<String, Object>>) message.get("tool_calls");

            if (toolCalls != null && !toolCalls.isEmpty()) {
                List<ChatResponse.ToolCallRequest> toolCallRequests = new ArrayList<>();
                for (Map<String, Object> tc : toolCalls) {
                    String callId = tc.get("id") != null ? tc.get("id").toString() : UUID.randomUUID().toString();
                    Map<String, Object> func = (Map<String, Object>) tc.get("function");
                    String funcName = func != null && func.get("name") != null ? func.get("name").toString() : "";
                    String argsStr = func != null && func.get("arguments") != null ? func.get("arguments").toString() : "{}";
                    Map<String, Object> args;
                    try {
                        args = parseJson(argsStr);
                    } catch (Exception e) {
                        args = new HashMap<>();
                    }
                    toolCallRequests.add(ChatResponse.ToolCallRequest.builder()
                            .toolId(funcName)
                            .invocationId(callId)
                            .parameters(args)
                            .build());
                }
                ChatResponse response = ChatResponse.toolCall(sessionId, toolCallRequests);
                if (content != null && !content.isEmpty()) {
                    response.setContent(content);
                }
                response.setTokenUsage(extractTokenUsage(root));
                return response;
            }

            ChatResponse response = ChatResponse.success(sessionId, content);
            response.setTokenUsage(extractTokenUsage(root));
            return response;
        } catch (Exception e) {
            log.error("[ToolCallingApiImpl] 解析 LLM 响应失败: {}", e.getMessage(), e);
            return ChatResponse.error(sessionId, "Failed to parse LLM response: " + e.getMessage());
        }
    }

    private ChatResponse.TokenUsage extractTokenUsage(Map<String, Object> root) {
        Map<String, Object> usage = (Map<String, Object>) root.get("usage");
        if (usage != null) {
            return ChatResponse.TokenUsage.builder()
                    .promptTokens(usage.get("prompt_tokens") != null ? ((Number) usage.get("prompt_tokens")).intValue() : 0)
                    .completionTokens(usage.get("completion_tokens") != null ? ((Number) usage.get("completion_tokens")).intValue() : 0)
                    .totalTokens(usage.get("total_tokens") != null ? ((Number) usage.get("total_tokens")).intValue() : 0)
                    .build();
        }
        return null;
    }

    private String sendHttpPost(String urlStr, String jsonBody) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Accept", "application/json");
        if (connectTimeout != null) conn.setConnectTimeout(connectTimeout);
        if (readTimeout != null) conn.setReadTimeout(readTimeout);
        else conn.setReadTimeout(120000);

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

    private String toJson(Object obj) throws Exception {
        return JSON.toJSONString(obj);
    }

    private Map<String, Object> parseJson(String json) {
        return JSON.parseObject(json, new TypeReference<Map<String, Object>>() {});
    }
}
