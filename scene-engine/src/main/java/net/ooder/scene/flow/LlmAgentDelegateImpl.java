package net.ooder.scene.flow;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ActivityExtensionConfig;
import net.ooder.scene.flow.definition.ContextLoadPolicyResolver;
import net.ooder.scene.flow.definition.GuardConfig;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.internal.SkillFlowEngineInternalApi;
import net.ooder.scene.flow.persistence.ContextAccessor;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.spi.LlmProvider;
import net.ooder.scene.spi.SceneServices;
import com.alibaba.fastjson2.annotation.JSONField;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * AGENT-LLM 委托实现 — Step通过ActivityInst获取LLM的统一通道实现。
 *
 * <p>核心职责：</p>
 * <ul>
 *   <li>从ProcessDef获取LlmProvider，构建LLM执行环境</li>
 *   <li>管理上下文：注入流程上下文（HISTORY+WORKING层）到LLM调用</li>
 *   <li>驱动工具调用（Level 2小pip）：FC-Loop内循环</li>
 *   <li>守卫检查：maxLlmLoopCount/maxTokensPerCall/fcLoopMaxRounds</li>
 * </ul>
 *
 * @author Ooder Team
 * @since 3.0.0
 */
public class LlmAgentDelegateImpl implements LlmAgentDelegate {

    private static final Logger log = LoggerFactory.getLogger(LlmAgentDelegateImpl.class);

    private final LlmProvider llmProvider;
    private final ActivityInstance activityInstance;
    private final ActivityDefinition activityDefinition;
    private final Map<String, Object> processContext;
    private final ContextAccessor contextAccessor;
    private final GuardConfig.ActivityGuard activityGuard;
    private final SkillFlowEngineInternalApi engine;

    // ★ 守卫计数器
    private final AtomicInteger llmCallCount = new AtomicInteger(0);
    private final AtomicInteger totalTokenUsage = new AtomicInteger(0);

    public LlmAgentDelegateImpl(LlmProvider llmProvider,
                                  ActivityInstance activityInstance,
                                  ActivityDefinition activityDefinition,
                                  Map<String, Object> processContext,
                                  ContextAccessor contextAccessor,
                                  GuardConfig.ActivityGuard activityGuard,
                                  SkillFlowEngineInternalApi engine) {
        this.llmProvider = llmProvider;
        this.activityInstance = activityInstance;
        this.activityDefinition = activityDefinition;
        this.processContext = processContext;
        this.contextAccessor = contextAccessor;
        this.activityGuard = activityGuard;
        this.engine = engine;
    }

    // ===== Level 1: 直接委托 =====

    @Override
    public LlmResponse chat(String prompt, Map<String, Object> params) {
        if (!checkGuard("chat")) {
            return LlmResponse.fail("LLM调用被守卫拦截：超过最大调用次数或Token限制");
        }
        try {
            String response = llmProvider.chat(prompt, params != null ? params : Collections.emptyMap());
            llmCallCount.incrementAndGet();
            return LlmResponse.ok(response);
        } catch (Exception e) {
            log.error("[LlmAgentDelegate] chat调用失败: {}", e.getMessage());
            return LlmResponse.fail(e.getMessage());
        }
    }

    @Override
    public void chatStream(String prompt, Map<String, Object> params, LlmStreamCallback callback) {
        if (!checkGuard("chatStream")) {
            callback.onError(new RuntimeException("LLM调用被守卫拦截"));
            return;
        }
        try {
            llmProvider.chatStream(prompt, params != null ? params : Collections.emptyMap(),
                new LlmProvider.StreamCallback() {
                    @Override
                    public void onNext(String token) {
                        callback.onNext(token);
                    }

                    @Override
                    public void onComplete(String fullResponse) {
                        llmCallCount.incrementAndGet();
                        callback.onComplete(LlmResponse.ok(fullResponse));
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
    public LlmResponse chatWithContext(String prompt, Map<String, Object> params) {
        if (!checkGuard("chatWithContext")) {
            return LlmResponse.fail("LLM调用被守卫拦截");
        }
        try {
            // ★ 从VFS读取HISTORY+WORKING层上下文，构建LLM上下文
            List<Map<String, String>> contextMessages = buildContextMessages();
            String response = llmProvider.chatWithContext(prompt, contextMessages,
                params != null ? params : Collections.emptyMap());
            llmCallCount.incrementAndGet();
            return LlmResponse.ok(response);
        } catch (Exception e) {
            log.error("[LlmAgentDelegate] chatWithContext调用失败: {}", e.getMessage());
            return LlmResponse.fail(e.getMessage());
        }
    }

    // ===== Level 2: 构建小pip =====

    @Override
    public LlmCallBuilder withTools() {
        return new LlmCallBuilderImpl(this);
    }

    // ===== Level 3: 触发子流程 =====

    @Override
    public SubProcessResult executeSubProcess(String subProcessDefId, Map<String, Object> inputContext) {
        if (engine == null) {
            return SubProcessResult.fail("SkillFlowEngine不可用，无法执行子流程");
        }
        try {
            // ★ 通过SkillFlowEngine启动子流程
            String parentInstanceId = activityInstance != null ? activityInstance.getProcessInstanceId() : null;
            return engine.startSubProcess(subProcessDefId, inputContext, parentInstanceId);
        } catch (Exception e) {
            log.error("[LlmAgentDelegate] 子流程执行失败: subProcessDefId={}, error={}", subProcessDefId, e.getMessage());
            return SubProcessResult.fail(e.getMessage());
        }
    }

    // ===== 通用能力 =====

    @Override
    public boolean isAvailable() {
        return llmProvider != null && llmProvider.isAvailable();
    }

    @Override
    @JSONField(serialize = false)
    public ActivityInstance getActivityInstance() {
        return activityInstance;
    }

    @Override
    @JSONField(serialize = false)
    public ActivityDefinition getActivityDefinition() {
        return activityDefinition;
    }

    @Override
    @JSONField(serialize = false)
    public Map<String, Object> getProcessContext() {
        return processContext;
    }

    @Override
    public void writeToProcessContext(String key, Object value) {
        if (processContext != null) {
            processContext.put(key, value);
        }
    }

    // ===== 内部方法 =====

    /**
     * 守卫检查：LLM调用次数和Token限制
     */
    private boolean checkGuard(String method) {
        if (activityGuard != null) {
            int maxCalls = activityGuard.getMaxLlmLoopCount();
            int maxTokens = activityGuard.getMaxTokensPerCall();
            if (maxCalls > 0 && llmCallCount.get() >= maxCalls) {
                log.warn("[LlmAgentDelegate] 守卫拦截: 超过最大LLM调用次数 {}/{} method={}",
                    llmCallCount.get(), maxCalls, method);
                return false;
            }
            if (maxTokens > 0 && totalTokenUsage.get() >= maxTokens) {
                log.warn("[LlmAgentDelegate] 守卫拦截: 超过Token限制 {}/{} method={}",
                    totalTokenUsage.get(), maxTokens, method);
                return false;
            }
        }
        return true;
    }

    /**
     * 从VFS构建LLM上下文消息
     *
     * <p>★ W1-1 接线（2026-09-07，spec 第十节）：当活动定义显式配置 config.contextReadLayers 时，
     * 按配置的层组合组装LLM上下文（SYSTEM/PROCESS/KNOWLEDGE 流程级层 + HISTORY/WORKING 活动级层）；
     * 未配置时保持存量行为（仅 HISTORY+WORKING），存量定义零影响。</p>
     */
    private List<Map<String, String>> buildContextMessages() {
        List<Map<String, String>> messages = new ArrayList<>();
        if (contextAccessor == null || activityInstance == null) {
            return messages;
        }
        List<ContextLayer> allowed = resolveConfiguredReadLayers();
        try {
            if (allowed == null) {
                // ★ 存量行为：仅 HISTORY+WORKING
                appendLayerMessage(messages, "HISTORY", "历史上下文");
                appendLayerMessage(messages, "WORKING", "当前上下文");
                return messages;
            }
            // ★ 配置驱动：按配置优先级组装各层
            for (ContextLayer layer : allowed) {
                switch (layer) {
                    case SYSTEM:
                        appendLayerMessage(messages, ContextLayer.SYSTEM.getKey(), "系统指令");
                        break;
                    case PROCESS:
                        appendLayerMessage(messages, ContextLayer.PROCESS.getKey(), "流程上下文");
                        break;
                    case KNOWLEDGE:
                        appendLayerMessage(messages, ContextLayer.KNOWLEDGE.getKey(), "知识上下文");
                        break;
                    case HISTORY:
                        appendLayerMessage(messages, "HISTORY", "历史上下文");
                        break;
                    case WORKING:
                        appendLayerMessage(messages, "WORKING", "当前上下文");
                        break;
                    default:
                        break;
                }
            }
        } catch (Exception e) {
            log.debug("[LlmAgentDelegate] 读取VFS上下文失败: {}", e.getMessage());
        }
        return messages;
    }

    /** 读取指定上下文层并追加为 system 消息（层不存在或为空时跳过） */
    private void appendLayerMessage(List<Map<String, String>> messages, String layerKey, String label) {
        Map<String, Object> data = contextAccessor.readContext(
            activityInstance.getProcessInstanceId(), layerKey);
        if (data != null && !data.isEmpty()) {
            // ★ W4 接线(2026-09-11)：按流程装载策略的 instanceDataMode 决定实例数据注入粒度
            //   （detail=全量存量行为 / summary=截断 / on-demand=仅键名）。
            //   仅当流程<b>显式声明</b>过 instanceDataMode 才生效（工厂默认值 summary 不改变存量行为），
            //   总开关关闭时同样保持全量。
            String content = String.valueOf(data);
            if (ContextLoadPolicyResolver.enabled()) {
                String mode = resolveInstanceDataMode();
                if (mode != null) {
                    content = ContextLoadPolicyResolver.renderInstanceData(data, mode);
                }
            }
            messages.add(Map.of("role", "system", "content", label + ":\n" + content));
        }
    }

    /**
     * 解析实例数据粒度（来自流程装载策略）。
     *
     * @return 显式配置的粒度；<b>未显式配置返回 null</b> → 调用方保持存量全量渲染（零配置零影响）
     */
    private String resolveInstanceDataMode() {
        try {
            net.ooder.scene.flow.definition.ProcessDefinition def = resolveProcessDefinition();
            if (def == null) return null;
            return ContextLoadPolicyResolver.explicitInstanceDataMode(def.getContextLoadPolicy(), null);
        } catch (Exception e) {
            return null;
        }
    }

    /** 取当前活动实例所属的流程定义（可能为 null，调用方需容错） */
    private net.ooder.scene.flow.definition.ProcessDefinition resolveProcessDefinition() {
        if (activityInstance == null) return null;
        return activityInstance.getProcessDefinition();
    }

    /** 流程级"强制深度设计"开关（GuardConfig.ProcessGuard.deepDesignRequired） */
    private static boolean isDeepDesignRequired(net.ooder.scene.flow.definition.ProcessDefinition def) {
        try {
            if (def == null || def.getGuardConfig() == null || def.getGuardConfig().getProcessLevel() == null) {
                return false;
            }
            return def.getGuardConfig().getProcessLevel().isDeepDesignRequired();
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 解析活动定义显式配置的 contextReadLayers。
     * 仅当原始 config Map 存在该键时生效（区分"未配置"与默认值），未配置返回 null 走存量行为。
     *
     * <p><b>★ W3 接线(2026-09-11)</b>：活动<b>未显式配置</b>时，改为采用<b>流程装载策略</b>声明的层范围
     * （{@code staticLayers ∪ loadLevel(layers)}）；策略未声明层时仍返回 null 走存量（HISTORY+WORKING），
     * 且总开关关闭时完全退回存量行为。</p>
     */
    private List<ContextLayer> resolveConfiguredReadLayers() {
        if (activityDefinition == null) return null;
        Map<String, Object> cfg = activityDefinition.getConfig();
        if (cfg != null && cfg.containsKey("contextReadLayers")) {
            try {
                ActivityExtensionConfig ext = activityDefinition.getExtensionConfig();
                if (ext != null && ext.getContextReadLayers() != null && !ext.getContextReadLayers().isEmpty()) {
                    return ext.getContextReadLayers();
                }
            } catch (Exception e) {
                log.debug("[LlmAgentDelegate] 解析contextReadLayers失败: {}", e.getMessage());
            }
            return null;
        }
        // 未显式配置 → 采用流程装载策略（可开关；策略未声明层则回落存量）
        if (!ContextLoadPolicyResolver.enabled()) return null;
        try {
            net.ooder.scene.flow.definition.ProcessDefinition def = resolveProcessDefinition();
            if (def == null) return null;
            List<ContextLayer> scope = ContextLoadPolicyResolver.layerScope(def.getContextLoadPolicy(), null,
                isDeepDesignRequired(def));
            if (scope == null || scope.isEmpty()) return null;
            log.debug("[LlmAgentDelegate] 采用流程装载策略层范围(活动未显式配置): {}",
                ContextLoadPolicyResolver.layersToKeys(scope));
            return scope;
        } catch (Exception e) {
            log.debug("[LlmAgentDelegate] 解析装载策略层范围失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * ★ P1 断链修复(2026-09-08): 读取活动 config 的整型键（仅显式配置才生效，未配置返回 null）。
     * 用于面板字段优先于 guard 默认值的场景（如 fcLoopMaxRounds）。
     */
    private Integer readActivityConfigInt(String key) {
        if (activityDefinition == null) {
            return null;
        }
        Map<String, Object> cfg = activityDefinition.getConfig();
        if (cfg == null || !cfg.containsKey(key)) {
            return null;
        }
        Object v = cfg.get(key);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }

    // ===== 内部类: Level 2 FC-Loop构建器 =====

    private class LlmCallBuilderImpl implements LlmCallBuilder {
        private final LlmAgentDelegate delegate;
        private final List<ToolDef> tools = new ArrayList<>();
        private int maxRounds = 3;
        private String systemPrompt;

        LlmCallBuilderImpl(LlmAgentDelegate delegate) {
            this.delegate = delegate;
        }

        @Override
        public LlmCallBuilder addTool(String toolId, String description, Map<String, Object> schema) {
            tools.add(new ToolDef(toolId, description, schema));
            return this;
        }

        @Override
        public LlmCallBuilder addTools(List<ToolDef> toolDefs) {
            if (toolDefs != null) tools.addAll(toolDefs);
            return this;
        }

        @Override
        public LlmCallBuilder maxRounds(int max) {
            this.maxRounds = max;
            return this;
        }

        @Override
        public LlmCallBuilder systemPrompt(String sp) {
            this.systemPrompt = sp;
            return this;
        }

        @Override
        public LlmResponse execute(String userPrompt) {
            // ★ 守卫检查
            // ★ P1 断链修复(2026-09-08): 活动面板 config.fcLoopMaxRounds 优先（此前仅读 guard，
            //   面板配置的轮次形同虚设、永不生效）；未显式配置时才回退 guard 的 fcLoopMaxRounds。
            Integer cfgFc = readActivityConfigInt("fcLoopMaxRounds");
            if (cfgFc != null && cfgFc > 0) {
                maxRounds = Math.min(maxRounds, cfgFc);
            } else if (activityGuard != null) {
                int fcMax = activityGuard.getFcLoopMaxRounds();
                if (fcMax > 0) maxRounds = Math.min(maxRounds, fcMax);
            }

            AtomicInteger round = new AtomicInteger(0);
            String currentPrompt = userPrompt;

            while (round.incrementAndGet() <= maxRounds) {
                if (!checkGuard("fcLoop-round-" + round.get())) {
                    return LlmResponse.fail("FC-Loop守卫拦截: round=" + round.get());
                }

                LlmResponse resp = chatWithContext(currentPrompt, buildToolParams());
                if (!resp.isSuccess()) {
                    return resp;
                }

                if (!resp.hasToolCalls()) {
                    // ★ LLM没有请求工具调用 → FC-Loop结束
                    return resp;
                }

                // ★ 执行工具调用 → 结果追加到下一轮prompt
                StringBuilder toolResults = new StringBuilder();
                if (resp.getToolCalls() != null) {
                    for (Map.Entry<String, Object> entry : resp.getToolCalls().entrySet()) {
                        toolResults.append("工具 ").append(entry.getKey())
                            .append(" 返回: ").append(entry.getValue()).append("\n");
                    }
                }
                currentPrompt = "上轮工具调用结果:\n" + toolResults + "\n请继续处理。";
            }

            return LlmResponse.fail("FC-Loop超过最大轮次: " + maxRounds);
        }

        @Override
        public void executeStream(String userPrompt, LlmStreamCallback callback) {
            // 流式FC-Loop — 逐轮回调
            try {
                LlmResponse finalResp = execute(userPrompt);
                callback.onComplete(finalResp);
            } catch (Exception e) {
                callback.onError(e);
            }
        }

        private Map<String, Object> buildToolParams() {
            Map<String, Object> params = new HashMap<>();
            if (systemPrompt != null) {
                params.put("systemPrompt", systemPrompt);
            }
            List<Map<String, Object>> toolSchemas = new ArrayList<>();
            if (!tools.isEmpty()) {
                for (ToolDef td : tools) {
                    Map<String, Object> schema = new HashMap<>();
                    schema.put("name", td.getToolId());
                    schema.put("description", td.getDescription());
                    if (td.getSchema() != null) schema.put("parameters", td.getSchema());
                    toolSchemas.add(schema);
                }
            }
            // ★ W1-4 接线（2026-09-07）：合并活动级 config.fcTools / config.mcpTools 引用的工具定义
            mergeConfiguredTools(toolSchemas);
            if (!toolSchemas.isEmpty()) {
                params.put("tools", toolSchemas);
            }
            // ★ W3-1 接线（2026-09-07，spec 第十一节）：注入活动级 LLM 覆盖
            //   （config.llmModel/llmTemperature/llmMaxTokens，仅显式配置的非空字段生效）
            applyActivityLlmOverrides(params);
            return params;
        }
    }

    /**
     * ★ W3-1 接线（2026-09-07，spec 第十一节 方案A）：将活动定义显式配置的
     * config.llmModel/llmTemperature/llmMaxTokens 注入调用 params，供
     * {@link UnifiedLlmServiceSpiAdapter} 透传进 ChatRequest。
     * 仅当 config Map 显式包含对应键且值非空时覆盖，未配置走存量行为零影响。
     */
    private void applyActivityLlmOverrides(Map<String, Object> params) {
        try {
            if (activityDefinition == null || activityDefinition.getConfig() == null) {
                return;
            }
            Map<String, Object> cfg = activityDefinition.getConfig();
            if (cfg.containsKey("llmModel") && cfg.get("llmModel") != null
                    && !String.valueOf(cfg.get("llmModel")).isEmpty()) {
                params.put("model", String.valueOf(cfg.get("llmModel")));
            }
            if (cfg.containsKey("llmTemperature") && cfg.get("llmTemperature") instanceof Number) {
                params.put("temperature", ((Number) cfg.get("llmTemperature")).doubleValue());
            }
            if (cfg.containsKey("llmMaxTokens") && cfg.get("llmMaxTokens") instanceof Number) {
                params.put("maxTokens", ((Number) cfg.get("llmMaxTokens")).intValue());
            }
            // systemPromptRef 兜底：当构建器未显式指定 systemPrompt 时，用活动级 System Prompt 引用/内联文本
            if (!params.containsKey("systemPrompt")
                    && cfg.containsKey("systemPromptRef") && cfg.get("systemPromptRef") != null
                    && !String.valueOf(cfg.get("systemPromptRef")).isEmpty()) {
                params.put("systemPrompt", String.valueOf(cfg.get("systemPromptRef")));
            }
            // ★ W3-3 接线（2026-09-07，spec）：注入流程上下文键（domain/classification），
            //   供 UnifiedLlmServiceSpiAdapter 按"领域→分类"解析中间层 LLM 配置（递进回退 temperature/maxTokens）。
            injectProcessContextKeys(params);
        } catch (Exception e) {
            log.debug("[LlmAgentDelegate] 解析活动级LLM覆盖失败: {}", e.getMessage());
        }
    }

    /**
     * ★ W3-3 接线（2026-09-07，spec）：将流程级 domain/classification 写入 params。
     * 仅当参数中尚未显式携带且能解析到流程定义时注入；无则静默跳过。
     * 供 {@link net.ooder.scene.flow.internal.UnifiedLlmServiceSpiAdapter#resolveIntermediateConfig} 回退消费。
     */
    private void injectProcessContextKeys(Map<String, Object> params) {
        try {
            if (params.containsKey("domain") && params.containsKey("classification")) {
                return;
            }
            if (activityInstance == null || engine == null) return;
            net.ooder.scene.flow.instance.ProcessInstance instance =
                engine.getProcessInstance(activityInstance.getProcessInstanceId());
            if (instance == null || instance.getDefinitionId() == null) return;
            net.ooder.scene.flow.definition.ProcessDefinition def = engine.getDefinition(instance.getDefinitionId());
            if (def == null) return;
            if (!params.containsKey("domain") && def.getDomain() != null && !def.getDomain().isEmpty()) {
                params.put("domain", def.getDomain());
            }
            if (!params.containsKey("classification") && def.getClassification() != null
                    && !def.getClassification().isEmpty()) {
                params.put("classification", def.getClassification());
            }
        } catch (Exception e) {
            log.debug("[LlmAgentDelegate] 注入流程上下文键失败: {}", e.getMessage());
        }
    }

    /**
     * ★ W1-4 接线（2026-09-07，spec 第十节）：将活动定义 config.fcTools / config.mcpTools 引用的
     * 工具经 ToolRegistry 解析为 Function Calling schema 并合并进 tools 参数（按 name 去重，
     * 技能显式注册的工具优先）。注册表中不存在的工具ID忽略（debug日志），未配置时不产生副作用。
     */
    private void mergeConfiguredTools(List<Map<String, Object>> toolSchemas) {
        try {
            if (activityDefinition == null) return;
            ActivityExtensionConfig ext = activityDefinition.getExtensionConfig();
            if (ext == null) return;
            List<String> configured = new ArrayList<>();
            if (ext.getFcTools() != null) configured.addAll(ext.getFcTools());
            if (ext.getMcpTools() != null) {
                for (String id : ext.getMcpTools()) {
                    if (id != null && !configured.contains(id)) configured.add(id);
                }
            }
            // ★ 2026-09-11 接线(泛活动属性消费闭环): 合并 GRID 集合属性声明的技能/能力。
            //   config.skillList[{skillId,enabled}] / config.capabilityList[{capabilityId,enabled}]
            //   此前仅被注入 _skillList/_capabilityList 上下文，无任何消费方（死信）。
            //   与 fcTools/mcpTools 同管道按 name 去重合并；未注册的 ID 自然被 ToolRegistry 忽略。
            appendEnabledIds(configured, ext.getSkillList(), "skillId");
            appendEnabledIds(configured, ext.getCapabilityList(), "capabilityId");
            if (configured.isEmpty() || !SceneServices.isInitialized()) return;
            List<Map<String, Object>> defs = SceneServices.getToolRegistry().getToolDefinitions(configured);
            if (defs == null || defs.isEmpty()) {
                log.debug("[LlmAgentDelegate] fcTools/mcpTools/skillList/capabilityList 在ToolRegistry中无匹配定义: {}", configured);
                return;
            }
            Set<String> existing = new HashSet<>();
            for (Map<String, Object> s : toolSchemas) {
                Object n = s.get("name");
                if (n != null) existing.add(n.toString());
            }
            for (Map<String, Object> def : defs) {
                Object n = def.get("name");
                if (n == null || existing.contains(n.toString())) continue;
                toolSchemas.add(def);
                existing.add(n.toString());
            }
        } catch (Exception e) {
            log.debug("[LlmAgentDelegate] 合并fcTools/mcpTools工具定义失败: {}", e.getMessage());
        }
    }

    /**
     * ★ 2026-09-11 接线: 从 GRID 集合属性项中收集「启用」的 ID 并入目标列表。
     *
     * <p>集合项结构见 {@link ActivityExtensionConfig}（如 skillList 的 {@code skillId}、
     * capabilityList 的 {@code capabilityId}）。{@code enabled} 缺省视为启用；
     * 显式 false / 0 / "false" 的项跳过。空项与重复项自动忽略。</p>
     */
    private void appendEnabledIds(List<String> target, List<Map<String, Object>> items, String idKey) {
        if (target == null || items == null || items.isEmpty()) {
            return;
        }
        for (Map<String, Object> item : items) {
            if (item == null) continue;
            Object enabled = item.get("enabled");
            if (enabled != null) {
                String s = String.valueOf(enabled).trim();
                if ("false".equalsIgnoreCase(s) || "0".equals(s)) continue;
            }
            Object id = item.get(idKey);
            if (id == null) continue;
            String v = String.valueOf(id).trim();
            if (v.isEmpty() || "null".equalsIgnoreCase(v) || target.contains(v)) continue;
            target.add(v);
        }
    }
}
