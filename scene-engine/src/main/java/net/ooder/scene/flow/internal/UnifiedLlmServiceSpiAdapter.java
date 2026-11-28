package net.ooder.scene.flow.internal;

import net.ooder.scene.llm.config.SceneLlmConfigInfo;
import net.ooder.scene.llm.config.SceneLlmConfigManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * ★ UnifiedLlmService → net.ooder.scene.spi.LlmProvider 适配器
 *
 * <p>将agent-sdk的UnifiedLlmService接口适配为scene-engine SPI的LlmProvider接口，
 * 让LlmAgentDelegateImpl可以通过统一通道调用LLM。</p>
 *
 * <p><b>阶段8重构(2026-07-25)：</b>从 {@code SkillFlowEngine} 内部静态类
 * {@code UnifiedLlmServiceSpiAdapter} 抽取为顶层 public 类，迁入
 * {@code net.ooder.scene.flow.internal} 包。原内部类使用外部类的 SLF4J Logger，
 * 独立后改为自建 {@code private static final Logger log}。方法实现保持原样，
 * 仅做"内部类 → 顶层类"的迁移，行为不变。</p>
 */
public class UnifiedLlmServiceSpiAdapter implements net.ooder.scene.spi.LlmProvider {

    private static final Logger log = LoggerFactory.getLogger(UnifiedLlmServiceSpiAdapter.class);

    private final net.ooder.sdk.llm.service.UnifiedLlmService delegate;
    private final SceneLlmConfigManager llmConfigManager;

    UnifiedLlmServiceSpiAdapter(net.ooder.sdk.llm.service.UnifiedLlmService delegate) {
        this(delegate, null);
    }

    UnifiedLlmServiceSpiAdapter(net.ooder.sdk.llm.service.UnifiedLlmService delegate,
                                SceneLlmConfigManager llmConfigManager) {
        this.delegate = delegate;
        this.llmConfigManager = llmConfigManager;
    }

    @Override
    public String chat(String prompt, Map<String, Object> params) {
        try {
            net.ooder.sdk.llm.service.LlmService.LlmResponse resp = delegate.chat(prompt);
            return resp != null ? resp.getContent() : null;
        } catch (Exception e) {
            log.error("[UnifiedLlmServiceSpiAdapter] chat failed: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public java.util.concurrent.CompletableFuture<String> chatAsync(String prompt, Map<String, Object> params) {
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> chat(prompt, params));
    }

    @Override
    public void chatStream(String prompt, Map<String, Object> params, StreamCallback callback) {
        try {
            net.ooder.sdk.llm.model.ChatMessage msg = net.ooder.sdk.llm.model.ChatMessage.user(prompt);
            net.ooder.sdk.llm.service.LlmService.ChatRequest req = net.ooder.sdk.llm.service.LlmService.ChatRequest.builder()
                .model(delegate.getActiveModel())
                .messages(java.util.Collections.singletonList(msg))
                .build();
            delegate.chatStream(req, new net.ooder.sdk.llm.service.LlmService.StreamResponseHandler() {
                @Override
                public void onContent(String content) {
                    callback.onNext(content);
                }
                @Override
                public void onReasoning(String reasoning) {}
                @Override
                public void onToolCall(net.ooder.sdk.llm.model.ToolCall toolCall) {}
                @Override
                public void onComplete(net.ooder.sdk.llm.service.LlmService.LlmResponse response) {
                    callback.onComplete(response != null ? response.getContent() : "");
                }
                @Override
                public void onError(Throwable error) {
                    callback.onError(error);
                }
            });
        } catch (Exception e) {
            callback.onError(e);
        }
    }

    @Override
    public String chatWithContext(String prompt, List<Map<String, String>> context, Map<String, Object> params) {
        try {
            List<net.ooder.sdk.llm.model.ChatMessage> msgs = new java.util.ArrayList<>();
            if (context != null) {
                for (Map<String, String> ctxMsg : context) {
                    String role = ctxMsg.getOrDefault("role", "user");
                    String content = ctxMsg.getOrDefault("content", "");
                    switch (role) {
                        case "system":
                            msgs.add(net.ooder.sdk.llm.model.ChatMessage.system(content));
                            break;
                        case "assistant":
                            msgs.add(net.ooder.sdk.llm.model.ChatMessage.assistant(content));
                            break;
                        default:
                            msgs.add(net.ooder.sdk.llm.model.ChatMessage.user(content));
                    }
                }
            }
            msgs.add(net.ooder.sdk.llm.model.ChatMessage.user(prompt));
            // ★ W3-1 接线（2026-09-07，spec 第十一节 方案A）：从 params 读取活动级 LLM 覆盖，透传进 ChatRequest。
            //   model 缺省回退全局 activeModel（存量零影响）；temperature/maxTokens 仅当显式提供时为非 null。
            Map<String, Object> p = params != null ? params : java.util.Collections.emptyMap();
            String model = paramString(p, "model");
            if (model == null || model.isEmpty()) {
                model = delegate.getActiveModel();
            }
            Float temperature = paramNumber(p, "temperature") != null
                ? paramNumber(p, "temperature").floatValue() : null;
            Integer maxTokens = paramNumber(p, "maxTokens") != null
                ? paramNumber(p, "maxTokens").intValue() : null;
            // ★ W3-3 接线（2026-09-07，spec）：中间层递进回退，仅在活动级未显式提供 temperature/maxTokens 时套用。
            //   优先级：领域 → 分类 → 维持当前值（全局 activeModel 由上方 model 解析兜底）。
            if (temperature == null || maxTokens == null) {
                Map<String, Object> mid = resolveIntermediateConfig(p);
                if (mid != null) {
                    if (temperature == null) temperature = (Float) mid.get("temperature");
                    if (maxTokens == null) maxTokens = (Integer) mid.get("maxTokens");
                }
            }
            // 显式 systemPrompt 注入：params.systemPrompt（来自 builder.systemPrompt 或活动级 systemPromptRef）置顶，
            // 仅当存在时添加。ChatRequestBuilder.messages() 为覆盖语义，故先合并为一个列表再一次性 setter。
            List<net.ooder.sdk.llm.model.ChatMessage> allMsgs = msgs;
            String systemPrompt = paramString(p, "systemPrompt");
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                allMsgs = new java.util.ArrayList<>(msgs);
                allMsgs.add(0, net.ooder.sdk.llm.model.ChatMessage.system(systemPrompt));
            }
            net.ooder.sdk.llm.service.LlmService.ChatRequest.ChatRequestBuilder rb = net.ooder.sdk.llm.service.LlmService.ChatRequest.builder()
                .model(model)
                .messages(allMsgs);
            if (temperature != null) rb.temperature(temperature);
            if (maxTokens != null) rb.maxTokens(maxTokens);
            net.ooder.sdk.llm.service.LlmService.ChatRequest req = rb.build();
            net.ooder.sdk.llm.service.LlmService.LlmResponse resp = delegate.chat(req);
            return resp != null ? resp.getContent() : null;
        } catch (Exception e) {
            log.error("[UnifiedLlmServiceSpiAdapter] chatWithContext failed: {}", e.getMessage());
            return null;
        }
    }

    /** 从 params 读取字符串值（空串视为 null） */
    private static String paramString(Map<String, Object> p, String key) {
        Object v = p.get(key);
        return v != null ? String.valueOf(v) : null;
    }

    /** 从 params 读取数值（Number 或可解析字符串），无效返回 null */
    private static Number paramNumber(Map<String, Object> p, String key) {
        Object v = p.get(key);
        if (v instanceof Number) return (Number) v;
        if (v != null) {
            try { return Double.parseDouble(String.valueOf(v)); } catch (NumberFormatException ignored) { }
        }
        return null;
    }

    /**
     * ★ W3-3 接线（2026-09-07，spec）：按流程领域/分类解析中间层 LLM 配置，用于回退 temperature/maxTokens。
     *
     * <p>调用方 {@code LlmAgentDelegateImpl} 已将流程上下文键写入 params：
     * {@code domain}（ProcessDefinition.domain）、{@code classification}（ProcessDefinition.classification）。
     * 解析优先级：领域 → 分类 → null（维持当前值）。无 configManager 或键缺失时返回 null，零副作用。</p>
     *
     * @return 含 temperature/maxTokens 的 Map；无可用中间层配置返回 null
     */
    private Map<String, Object> resolveIntermediateConfig(Map<String, Object> p) {
        if (llmConfigManager == null) return null;
        try {
            String domain = paramString(p, "domain");
            String classification = paramString(p, "classification");
            SceneLlmConfigInfo cfg = null;
            if (domain != null && !domain.isEmpty()) {
                cfg = llmConfigManager.getLlmConfigByDomain(domain);
            }
            if (cfg == null && classification != null && !classification.isEmpty()) {
                cfg = llmConfigManager.getLlmConfigByClassification(classification);
            }
            if (cfg == null) return null;
            Map<String, Object> resolved = new java.util.HashMap<>();
            if (cfg.getTemperature() > 0) resolved.put("temperature", (float) cfg.getTemperature());
            if (cfg.getMaxTokens() > 0) resolved.put("maxTokens", cfg.getMaxTokens());
            return resolved.isEmpty() ? null : resolved;
        } catch (Exception e) {
            log.debug("[UnifiedLlmServiceSpiAdapter] 解析中间层LLM配置失败: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public String getModelName() {
        return delegate.getActiveModel();
    }

    @Override
    public String getProviderType() {
        return "unified-llm-spi-adapter";
    }

    @Override
    public boolean isAvailable() {
        return delegate.isAvailable();
    }
}
