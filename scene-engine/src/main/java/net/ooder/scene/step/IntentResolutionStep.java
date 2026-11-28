package net.ooder.scene.step;

import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.spi.IntentIntegrationProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;
import net.ooder.scene.WorkMode;

/**
 * 意图解析步骤 — 处理模糊意图的LLM二次判定 + 前端状态通知
 *
 * <p>当 IntentClassificationStep 产出低置信度意图时，本步骤负责：
 * <ol>
 *   <li>通知前端状态变更（intent_resolving → intent_knowledge_augmenting → intent_llm_compensating → intent_resolved/fallback）</li>
 *   <li>从知识库获取相关上下文增强信息</li>
 *   <li>组合上下文交由LLM完成初步意图判定</li>
 *   <li>将解析结果写回 previousResult</li>
 * </ol>
 *
 * <p>执行条件：previousResult.confidence < ambiguousConfidenceThreshold（默认0.5）
 *              或 extensions.needLlmCompensation = true
 */
public class IntentResolutionStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(IntentResolutionStep.class);

    private final IntentKnowledgeConfig config = IntentKnowledgeConfig.getInstance();

    @Override
    public String getStepName() {
        return "intent_resolution";
    }

    @Override
    public int getOrder() {
        return 15; // 在 intent_classification(10) 之后、entity_extraction(20) 之前
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // 仅在意图不明确时启用
        return context.getQuery() != null && !context.getQuery().trim().isEmpty();
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        double confidence = previousResult.getConfidence();
        double threshold = config.getIntentResolutionDouble("ambiguousConfidenceThreshold", 0.5);
        boolean needLlmCompensation = false;

        Object nlc = previousResult.getExtension("needLlmCompensation");
        needLlmCompensation = Boolean.TRUE.equals(nlc);

        // 跳过条件：置信度足够高且无需LLM补偿
        if (confidence >= threshold && !needLlmCompensation) {
            log.debug("[IntentResolutionStep] 意图明确(confidence={} >= threshold={}), 跳过解析", confidence, threshold);
            return previousResult;
        }

        String query = context.getQuery();
        log.info("[IntentResolutionStep] 意图不明确(confidence={}, needLlmCompensation={}), 启动解析流程", confidence, needLlmCompensation);

        // ★ 通知前端：开始解析
        notifyFrontendStatus(context, "resolving", "正在解析意图...");

        // ★ Step 1: 知识库增强
        notifyFrontendStatus(context, "knowledgeAugmenting", "正在从知识库获取相关信息...");
        Map<String, Object> augmentedContext = augmentFromKnowledgeBase(query, previousResult);

        // ★ Step 2: LLM二次判定
        notifyFrontendStatus(context, "llmCompensating", "正在通过AI进一步分析意图...");
        boolean resolved = resolveWithLlm(query, previousResult, augmentedContext);

        if (resolved) {
            notifyFrontendStatus(context, "resolved", "意图解析完成");
            log.info("[IntentResolutionStep] 意图解析成功: intent={}, confidence={}",
                previousResult.getIntent(), previousResult.getConfidence());
        } else {
            notifyFrontendStatus(context, "fallback", "意图不明确，使用默认策略");
            // 降级：设置默认意图
            if (previousResult.getIntent() == null || "unknown".equals(previousResult.getIntent())) {
                previousResult.setIntent("CREATE_FORM");
                previousResult.setConfidence(0.3);
                previousResult.putExtension("intentResolutionFallback", true);
                previousResult.putExtension("fallbackReason", "llm_resolution_failed");
            }
            log.info("[IntentResolutionStep] 意图解析降级: intent={}, confidence={}",
                previousResult.getIntent(), previousResult.getConfidence());
        }

        return previousResult;
    }

    /**
     * 通知前端状态变更
     */
    private void notifyFrontendStatus(PipelineContext context, String statusKey, String message) {
        Map<String, String> statusEvents = config.getIntentResolutionStatusEvents();
        String eventType = statusEvents.getOrDefault(statusKey, "intent_" + statusKey);

        // 将状态事件写入 context extensions，由 Pipeline stepListener 消费并推送 SSE
        context.putExtension("_intentResolutionStatus", eventType);
        context.putExtension("_intentResolutionMessage", message);

        log.info("[IntentResolutionStep] 前端状态通知: event={}, message={}", eventType, message);
    }

    /**
     * 从知识库获取增强上下文
     */
    private Map<String, Object> augmentFromKnowledgeBase(String query, PipelineResult previousResult) {
        Map<String, Object> augmented = new HashMap<>();

        // 从 intentKeywords 配置中搜索相关意图
        String bestIntent = null;
        int bestScore = 0;
        String lower = query.toLowerCase();

        for (Map.Entry<String, IntentKnowledgeConfig.IntentDef> entry : config.getIntentKeywords().entrySet()) {
            int score = 0;
            for (Map.Entry<String, Integer> kw : entry.getValue().getKeywords().entrySet()) {
                if (lower.contains(kw.getKey().toLowerCase())) {
                    score += kw.getValue();
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestIntent = entry.getKey();
            }
        }

        if (bestIntent != null && bestScore > 0) {
            augmented.put("suggestedIntent", bestIntent);
            augmented.put("suggestedScore", bestScore);

            // 获取对应的组件类型
            String componentType = config.getIntentTypeMap().get(bestIntent);
            if (componentType != null) {
                augmented.put("suggestedComponentType", componentType);
            }

            // 获取场景分发配置
            Map<String, Object> dispatch = config.getSceneDispatch().get(bestIntent);
            if (dispatch != null) {
                augmented.put("suggestedDispatch", dispatch);
            }

            log.info("[IntentResolutionStep] 知识库增强: suggestedIntent={}, score={}, componentType={}",
                bestIntent, bestScore, componentType);
        }

        return augmented;
    }

    /**
     * 通过LLM完成意图二次判定
     */
    private boolean resolveWithLlm(String query, PipelineResult previousResult, Map<String, Object> augmentedContext) {
        try {
            // ★ 通过 SPI 扩展点获取 IntentIntegrationProvider
            IntentIntegrationProvider provider = ExtensionPointRegistry.getInstance()
                .getFirstExtension(IntentIntegrationProvider.class);

            if (provider == null) {
                log.debug("[IntentResolutionStep] 无 IntentIntegrationProvider，跳过LLM解析");
                return tryRuleBasedResolution(query, previousResult, augmentedContext);
            }

            // 构建上下文
            Map<String, Object> contextMetadata = new HashMap<>();
            contextMetadata.putAll(previousResult.getExtensions());
            contextMetadata.put("augmentedContext", augmentedContext);
            contextMetadata.put("resolutionReason", "ambiguous_intent");
            // ★ P2修复：将workMode传入上下文，让LLM感知当前模式
            Object workMode = previousResult.getExtension("workMode");
            if (workMode != null) {
                contextMetadata.put("workMode", workMode);
            }

            // 调用 LLM
            Map<String, Object> result = provider.integrate(query, previousResult.getIntent(), contextMetadata);

            if (result != null && !result.isEmpty()) {
                // 应用 LLM 结果
                if (result.containsKey("primaryIntent")) {
                    String primaryIntent = result.get("primaryIntent").toString();
                    // 将5维意图映射回4级意图
                    String legacyIntent = mapToLegacyIntent(primaryIntent, query, augmentedContext);
                    previousResult.setIntent(legacyIntent);
                }
                if (result.containsKey("confidences")) {
                    // 取主意图置信度
                    Object confObj = result.get("confidences");
                    if (confObj instanceof Map) {
                        Map<?, ?> confMap = (Map<?, ?>) confObj;
                        if (!confMap.isEmpty()) {
                            Object firstVal = confMap.values().iterator().next();
                            if (firstVal instanceof Number) {
                                previousResult.setConfidence(((Number) firstVal).doubleValue());
                            }
                        }
                    }
                }

                previousResult.putExtension("intentResolutionApplied", true);
                previousResult.putExtension("llmResolutionResult", result);

                return true;
            }

            return tryRuleBasedResolution(query, previousResult, augmentedContext);
        } catch (Exception e) {
            log.warn("[IntentResolutionStep] LLM解析失败: {}", e.getMessage());
            return tryRuleBasedResolution(query, previousResult, augmentedContext);
        }
    }

    /**
     * 基于规则的意图解析（LLM不可用时的降级）
     */
    private boolean tryRuleBasedResolution(String query, PipelineResult previousResult, Map<String, Object> augmentedContext) {
        Object suggestedIntent = augmentedContext.get("suggestedIntent");
        if (suggestedIntent != null) {
            previousResult.setIntent(suggestedIntent.toString());
            previousResult.setConfidence(0.5);

            Object suggestedComponentType = augmentedContext.get("suggestedComponentType");
            if (suggestedComponentType != null) {
                previousResult.setComponentType(suggestedComponentType.toString());
            }

            previousResult.putExtension("intentResolutionApplied", true);
            previousResult.putExtension("resolutionMethod", "rule_based");

            log.info("[IntentResolutionStep] 规则解析: intent={}, componentType={}",
                suggestedIntent, suggestedComponentType);
            return true;
        }
        return false;
    }

    /**
     * 将5维意图映射回4级意图标识
     */
    private String mapToLegacyIntent(String primaryIntent, String query, Map<String, Object> augmentedContext) {
        // 如果知识库增强有建议意图，优先使用
        Object suggested = augmentedContext.get("suggestedIntent");
        if (suggested != null) {
            return suggested.toString();
        }

        // 从5维意图映射
        switch (primaryIntent) {
            case "UNIFIED_PLANNING":
                // 检查查询中是否含系统级关键词
                String lower = query.toLowerCase();
                for (String kw : config.getBuildLevelKeywords("SYSTEM_NAV")) {
                    if (lower.contains(kw.toLowerCase())) return "CREATE_NAV_SYSTEM";
                }
                return "FULL_CRUD_SYSTEM";
            case "SCENARIO_WORKFLOW":
                return "BPM_NODE_INSERT";
            case "TEMPLATE":
                // 根据关键词推断具体意图
                return inferTemplateIntent(query);
            case "INTEGRATION_CONFIG":
                return "FULL_CRUD_SYSTEM";
            case "DEPLOYMENT":
                return "FULL_CRUD_SYSTEM";
            default:
                return "CREATE_FORM";
        }
    }

    /**
     * 根据关键词推断模板意图
     */
    private String inferTemplateIntent(String query) {
        String lower = query.toLowerCase();
        int bestScore = 0;
        String bestIntent = "CREATE_FORM";

        for (Map.Entry<String, IntentKnowledgeConfig.IntentDef> entry : config.getIntentKeywords().entrySet()) {
            int score = 0;
            for (Map.Entry<String, Integer> kw : entry.getValue().getKeywords().entrySet()) {
                if (lower.contains(kw.getKey().toLowerCase())) {
                    score += kw.getValue();
                }
            }
            if (score > bestScore) {
                bestScore = score;
                bestIntent = entry.getKey();
            }
        }
        return bestIntent;
    }
}
