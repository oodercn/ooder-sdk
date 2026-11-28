package net.ooder.sdk.llm.service.impl;

import net.ooder.sdk.drivers.llm.LlmDriver;
import net.ooder.sdk.drivers.llm.LlmDriverFactory;
import net.ooder.sdk.llm.model.*;
import net.ooder.sdk.llm.service.LlmService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class LlmServiceImpl implements LlmService {
    private static final Logger log = LoggerFactory.getLogger(LlmServiceImpl.class);

    private final LlmDriverFactory driverFactory;
    private final String defaultModel;
    private final Map<String, Object> defaultConfig;
    private final Map<String, LlmDriver> driverCache = new ConcurrentHashMap<>();

    public LlmServiceImpl(LlmDriverFactory driverFactory, String defaultModel, Map<String, Object> defaultConfig) {
        this.driverFactory = driverFactory;
        this.defaultModel = defaultModel;
        this.defaultConfig = defaultConfig != null ? defaultConfig : new HashMap<>();
    }

    @Override
    public LlmResponse chat(ChatRequest request) {
        long startTime = System.currentTimeMillis();
        String requestId = resolveRequestId(request);
        String model = resolveModel(request);

        log.info("[{}] Chat request started, model: {}", requestId, model);

        try {
            LlmDriver driver = getDriver(model);
            DriverChatRequest driverRequest = convertRequest(request, model);
            // ★ 2026-10-15（平台弱点①修复）: join() 原本无时间上限 —— LLM 过载时同步调用挂至驱动层
            //   readTimeout(=配置 timeout×2, 实测 900s)，调用线程全程无反馈。改为有界等待：
            //   request.extraParams["timeoutMs"] > 配置 timeout(秒) > 缺省 120s，钳制 [10s,900s]。
            CompletableFuture<DriverChatResponse> future = driver.chat(driverRequest);
            DriverChatResponse driverResponse = future.get(joinTimeoutMs(request), TimeUnit.MILLISECONDS);
            LlmResponse response = convertResponse(driverResponse, startTime);
            log.info("[{}] Chat request completed in {}ms", requestId, response.getLatency());
            return response;
        } catch (TimeoutException te) {
            // ★ 2026-10-15（平台弱点②修复）: 超时不静默 —— 显式 ERROR 审计（原来随通用异常落
            //   buildErrorResponse 后仅留 "Chat request failed"，路由/场景侧归 null 无降级痕迹）。
            long elapsed = System.currentTimeMillis() - startTime;
            log.error("[LLM-TIMEOUT] [{}] Chat request timed out after {}ms (bound={}ms), model: {}",
                    requestId, elapsed, joinTimeoutMs(request), model);
            return buildErrorResponse(requestId, model, te, startTime);
        } catch (Exception e) {
            log.error("[{}] Chat request failed: {}", requestId, e.getMessage(), e);
            return buildErrorResponse(requestId, model, e, startTime);
        }
    }

    @Override
    public void chatStream(ChatRequest request, StreamResponseHandler handler) {
        String requestId = resolveRequestId(request);
        String model = resolveModel(request);

        log.info("[{}] Stream chat request started, model: {}", requestId, model);

        try {
            LlmDriver driver = getDriver(model);
            DriverChatRequest driverRequest = convertRequest(request, model);

            driver.chatStream(driverRequest, new LlmDriver.ChatStreamHandler() {
                final StringBuilder fullContent = new StringBuilder();
                final StringBuilder fullReasoning = new StringBuilder();
                final List<ToolCall> collectedToolCalls = new ArrayList<>();
                final long startTime = System.currentTimeMillis();

                @Override
                public void onToken(String token) {
                    fullContent.append(token);
                    handler.onContent(token);
                }

                @Override
                public void onReasoning(String reasoning) {
                    fullReasoning.append(reasoning);
                    handler.onReasoning(reasoning);
                }

                @Override
                public void onMessage(ChatMessage message) {
                }

                @Override
                public void onComplete(DriverChatResponse response) {
                    if (response.getMessage() != null && response.getMessage().getToolCalls() != null) {
                        for (ToolCall tc : response.getMessage().getToolCalls()) {
                            collectedToolCalls.add(tc);
                            handler.onToolCall(tc);
                        }
                    }
                    LlmResponse llmResponse = convertResponse(response, startTime);
                    handler.onComplete(llmResponse);
                }

                @Override
                public void onError(Throwable error) {
                    handler.onError(error);
                }
            });
        } catch (Exception e) {
            log.error("[{}] Stream chat request failed: {}", requestId, e.getMessage(), e);
            handler.onError(e);
        }
    }

    @Override
    public LlmResponse chatWithTools(ChatRequest request) {
        long startTime = System.currentTimeMillis();
        String requestId = resolveRequestId(request);
        String model = resolveModel(request);

        log.info("[{}] Chat with tools request started, model: {}, tools count: {}",
                requestId, model, request.getTools() != null ? request.getTools().size() : 0);

        try {
            LlmDriver driver = getDriver(model);
            DriverChatRequest driverRequest = convertRequest(request, model);
            if (request.getTools() != null && !request.getTools().isEmpty()) {
                driverRequest.setToolChoice("auto");
            }
            DriverChatResponse driverResponse = driver.chat(driverRequest)
                    .get(joinTimeoutMs(request), TimeUnit.MILLISECONDS);
            LlmResponse response = convertResponse(driverResponse, startTime);
            log.info("[{}] Chat with tools request completed in {}ms", requestId, response.getLatency());
            return response;
        } catch (TimeoutException te) {
            long elapsed = System.currentTimeMillis() - startTime;
            log.error("[LLM-TIMEOUT] [{}] Chat with tools request timed out after {}ms (bound={}ms), model: {}",
                    requestId, elapsed, joinTimeoutMs(request), model);
            return buildErrorResponse(requestId, model, te, startTime);
        } catch (Exception e) {
            log.error("[{}] Chat with tools request failed: {}", requestId, e.getMessage(), e);
            return buildErrorResponse(requestId, model, e, startTime);
        }
    }

    /**
     * ★ 2026-10-15（平台弱点①修复）: 同步 chat 的等待上限解析。
     *
     * <p>优先级：{@code request.extraParams["timeoutMs"]}（调用点按场景收紧，如路由守卫 30s）
     * → {@code defaultConfig["timeout"]}（秒，与驱动 readTimeout 同源）→ 缺省 120s。
     * 钳制 [10s, 900s]：下限防误配 0/负值，上限与驱动 readTimeout（timeout×2）对齐。</p>
     */
    private long joinTimeoutMs(ChatRequest request) {
        long ms = -1L;
        if (request != null && request.getExtraParams() != null) {
            Object perCall = request.getExtraParams().get("timeoutMs");
            if (perCall instanceof Number) {
                ms = ((Number) perCall).longValue();
            }
        }
        if (ms <= 0 && defaultConfig.get("timeout") instanceof Number) {
            ms = ((Number) defaultConfig.get("timeout")).longValue() * 1000L;
        }
        if (ms <= 0) {
            ms = 120_000L;
        }
        return Math.min(Math.max(ms, 10_000L), 900_000L);
    }

    private LlmDriver getDriver(String model) {
        return driverCache.computeIfAbsent(model, m -> {
            ModelInfo modelInfo = buildModelInfo(m);
            return driverFactory.createDriver(modelInfo);
        });
    }

    private ModelInfo buildModelInfo(String model) {
        ModelInfo modelInfo = new ModelInfo();
        modelInfo.setModelId(model);
        modelInfo.setModelName(model);
        modelInfo.setSupportsStreaming(true);
        modelInfo.setSupportsFunctionCalling(true);
        modelInfo.setSupportsEmbeddings(false);

        if (defaultConfig.get("apiKey") != null) {
            modelInfo.setApiKey(defaultConfig.get("apiKey").toString());
        }
        if (defaultConfig.get("endpoint") != null) {
            modelInfo.setEndpoint(defaultConfig.get("endpoint").toString());
        }
        if (defaultConfig.get("temperature") != null) {
            modelInfo.setTemperature(((Number) defaultConfig.get("temperature")).doubleValue());
        }
        if (defaultConfig.get("maxTokens") != null) {
            modelInfo.setMaxTokens(((Number) defaultConfig.get("maxTokens")).intValue());
        }
        if (defaultConfig.get("timeout") != null) {
            modelInfo.setTimeout(((Number) defaultConfig.get("timeout")).intValue());
        }
        if (defaultConfig.get("thinkingEnabled") != null) {
            modelInfo.setThinkingEnabled(Boolean.parseBoolean(defaultConfig.get("thinkingEnabled").toString()));
        }

        return modelInfo;
    }

    private DriverChatRequest convertRequest(ChatRequest request, String model) {
        DriverChatRequest.DriverChatRequestBuilder builder = DriverChatRequest.builder()
                .model(model)
                .messages(request.getMessages())
                .tools(request.getTools());

        if (request.getTemperature() != null) {
            builder.temperature(request.getTemperature().doubleValue());
        }
        if (request.getMaxTokens() != null) {
            builder.maxTokens(request.getMaxTokens());
        }
        if (request.getExtraParams() != null) {
            Object thinkingEnabled = request.getExtraParams().get("thinkingEnabled");
            if (thinkingEnabled != null) {
                builder.thinkingEnabled(Boolean.parseBoolean(thinkingEnabled.toString()));
            }
            Object reasoningEffort = request.getExtraParams().get("reasoningEffort");
            if (reasoningEffort != null) {
                builder.reasoningEffort(reasoningEffort.toString());
            }
            Object maxCompletionTokens = request.getExtraParams().get("maxCompletionTokens");
            if (maxCompletionTokens != null) {
                builder.maxCompletionTokens(Integer.parseInt(maxCompletionTokens.toString()));
            }
        }

        return builder.build();
    }

    private LlmResponse convertResponse(DriverChatResponse driverResponse, long startTime) {
        LlmResponse.LlmResponseBuilder builder = LlmResponse.builder()
                .responseId(driverResponse.getId())
                .model(driverResponse.getModel())
                .latency(System.currentTimeMillis() - startTime);

        if (driverResponse.getMessage() != null) {
            builder.content(driverResponse.getMessage().getContent());
            if (driverResponse.getMessage().getReasoningContent() != null) {
                builder.reasoningContent(driverResponse.getMessage().getReasoningContent());
            }
            if (driverResponse.getMessage().getToolCalls() != null && !driverResponse.getMessage().getToolCalls().isEmpty()) {
                builder.toolCalls(driverResponse.getMessage().getToolCalls());
            }
        }
        if (driverResponse.getReasoningContent() != null) {
            builder.reasoningContent(driverResponse.getReasoningContent());
        }

        builder.finishReason(mapFinishReason(driverResponse.getFinishReason()));
        builder.tokenUsage(driverResponse.getUsage());

        return builder.build();
    }

    private FinishReason mapFinishReason(String finishReason) {
        if (finishReason == null) return FinishReason.STOP;
        switch (finishReason.toLowerCase()) {
            case "stop": return FinishReason.STOP;
            case "length": return FinishReason.LENGTH;
            case "tool_calls": return FinishReason.TOOL_CALLS;
            case "content_filter": return FinishReason.CONTENT_FILTER;
            default: return FinishReason.STOP;
        }
    }

    private LlmResponse buildErrorResponse(String requestId, String model, Exception e, long startTime) {
        return LlmResponse.builder()
                .responseId(requestId)
                .model(model)
                .content("Error: " + e.getMessage())
                .finishReason(FinishReason.ERROR)
                .latency(System.currentTimeMillis() - startTime)
                .build();
    }

    private String resolveRequestId(ChatRequest request) {
        return request.getRequestId() != null ? request.getRequestId() :
                "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private String resolveModel(ChatRequest request) {
        return request.getModel() != null ? request.getModel() : defaultModel;
    }
}
