package net.ooder.scene.knowledge;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.KnowledgeBinding;
import net.ooder.scene.flow.definition.SwimLaneDefinition;
import net.ooder.sdk.scenario.ScenarioContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.knowledge.KnowledgeLayerAccessor;
import net.ooder.scene.knowledge.LlmPromptKnowledgeConfig;
import net.ooder.scene.knowledge.QualityKnowledgeConfig;
import net.ooder.scene.registry.ComponentTypeRegistry;
// T24: illegal upward import removed

/**
 * 知识层读写器 - 在SG编排上下文中读写5层知识库。
 *
 * <p>5层知识库映射：</p>
 * <ul>
 *   <li>INTENT → IntentKnowledgeConfig (意图关键词/映射/分发)</li>
 *   <li>ENTITY → ComponentTypeRegistry (组件类型/字段推断)</li>
 *   <li>DESIGN → LayoutSceneRecognizer + ComponentPipelineDispatcher (布局/组件)</li>
 *   <li>QUALITY → QualityKnowledgeConfig (检查清单/场景映射)</li>
 *   <li>PROMPT → LlmPromptKnowledgeConfig (提示词/领域知识)</li>
 * </ul>
 *
 * <p>v3架构适配：5级知识绑定粒度 × 5层知识 × 多源声明 × OverridePolicy。</p>
 *
 * <p>SG读写协议：</p>
 * <ul>
 *   <li>read(context, layer, key) → 从知识库读取配置项</li>
 *   <li>write(context, layer, key, value) → 写入context.accumulated供下游节点消费</li>
 *   <li>resolve(context, layer, query) → 基于查询解析知识</li>
 *   <li>readFromBinding(binding, key) → 根据KnowledgeBinding的sourceType决定读取策略</li>
 *   <li>resolveBindings(bindings, context) → 按5级粒度解析知识绑定，处理OverridePolicy</li>
 * </ul>
 */
public class KnowledgeLayerAccessor {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeLayerAccessor.class);

    /** 当前访问器绑定的知识层（实例方法使用），类型为String与KnowledgeBinding.layer对齐 */
    private final String layer;

    public KnowledgeLayerAccessor(String layer) {
        this.layer = layer;
    }

    public KnowledgeLayerAccessor() {
        this.layer = KnowledgeLayer.INTENT.name();
    }

    public enum KnowledgeLayer {
        INTENT, ENTITY, DESIGN, QUALITY, PROMPT
    }

    /**
     * 从指定知识层读取配置项
     */
    @SuppressWarnings("unchecked")
    public static <T> T read(ScenarioContext context, String layer, String key) {
        // 优先从ScenarioContext.accumulatedData读取（支持运行时覆盖）
        String contextKey = "_kl_" + layer.toLowerCase() + "_" + key;
        Object cached = context.getAccumulated(contextKey);
        if (cached != null) return (T) cached;

        // 降级到静态知识库读取
        KnowledgeLayer kl = toKnowledgeLayer(layer);
        T value = readFromStaticKnowledge(kl, key);
        if (value != null) {
            // 写入context缓存
            context.putAccumulated(contextKey, value);
        }
        return value;
    }

    /**
     * 向SG上下文写入知识层数据（供下游节点消费）
     */
    public static void write(ScenarioContext context, String layer, String key, Object value) {
        String contextKey = "_kl_" + layer.toLowerCase() + "_" + key;
        context.putAccumulated(contextKey, value);
        log.debug("[KnowledgeLayerAccessor] write: layer={}, key={}, valueClass={}",
            layer, key, value != null ? value.getClass().getSimpleName() : "null");
    }

    /**
     * 从指定知识层读取（无ScenarioContext，直接读静态知识库）
     */
    public static <T> T read(String layer, String key) {
        return readFromStaticKnowledge(toKnowledgeLayer(layer), key);
    }

    /**
     * 从ActivityDefinition动态读取知识库。
     * 优先从Activity.config中获取knowledgeBinding（v3: List&lt;KnowledgeBinding&gt;），降级到静态JSON。
     */
    @SuppressWarnings("unchecked")
    public Object readFromActivity(ActivityDefinition activityDef, String key) {
        // 1. 从activityDef.getConfig().get("knowledgeBinding")获取绑定配置
        Map<String, Object> config = activityDef.getConfig();
        if (config != null && config.containsKey("knowledgeBinding")) {
            Object bindingObj = config.get("knowledgeBinding");
            // v3: knowledgeBinding 可能是 List<KnowledgeBinding>
            if (bindingObj instanceof List) {
                List<?> bindingList = (List<?>) bindingObj;
                for (Object item : bindingList) {
                    if (item instanceof KnowledgeBinding) {
                        KnowledgeBinding kb = (KnowledgeBinding) item;
                        if (layer.equals(kb.getLayer())) {
                            return readFromBinding(kb, key);
                        }
                    }
                }
            }
            // v2兼容: knowledgeBinding 可能是 Map<String, String>
            if (bindingObj instanceof Map) {
                Map<String, String> binding = (Map<String, String>) bindingObj;
                String layerKey = binding.get(layer);
                if (layerKey != null) {
                    return read(layer, layerKey);
                }
            }
        }
        // 2. 降级到默认静态知识库
        return read(layer, key);
    }

    /**
     * 从SwimLaneDefinition读取知识组配置。
     */
    public Object readFromSwimLane(SwimLaneDefinition laneDef, String key) {
        String knowledgeGroupId = laneDef.getKnowledgeGroupId();
        if (knowledgeGroupId != null) {
            return read(layer, knowledgeGroupId + ":" + key);
        }
        return read(layer, key);
    }

    /**
     * 根据KnowledgeBinding的sourceType决定读取策略。
     *
     * <ul>
     *   <li>STATIC_JSON → readFromStaticKnowledge()</li>
     *   <li>DYNAMIC_QUERY → RAG查询（预留）</li>
     *   <li>LLM_GENERATED → 从context读取</li>
     *   <li>FILE → 文件读取（预留）</li>
     *   <li>API → 外部API调用（预留）</li>
     * </ul>
     *
     * @param binding 知识绑定定义
     * @param key     读取的配置键
     * @return 读取到的知识数据，或null
     */
    public Object readFromBinding(KnowledgeBinding binding, String key) {
        if (binding == null) return null;

        KnowledgeBinding.SourceType sourceType = binding.getSourceType();
        String bindingLayer = binding.getLayer();
        KnowledgeLayer kl = toKnowledgeLayer(bindingLayer);

        switch (sourceType) {
            case STATIC_JSON:
                return readFromStaticKnowledge(kl, key);

            case DYNAMIC_QUERY:
                // RAG查询 — 通过sourceRef指向的RAG地址查询
                log.debug("[KnowledgeLayerAccessor] DYNAMIC_QUERY via sourceRef={}", binding.getSourceRef());
                // TODO: 集成RAG查询引擎，基于sourceRef执行向量检索
                return null;

            case LLM_GENERATED:
                // 从context读取LLM生成的结果
                String contextKey = "_kl_" + (bindingLayer != null ? bindingLayer.toLowerCase() : "unknown") + "_" + key;
                // 尝试从默认值中获取
                if (binding.getDefaults() != null && binding.getDefaults().containsKey(key)) {
                    return binding.getDefaults().get(key);
                }
                log.debug("[KnowledgeLayerAccessor] LLM_GENERATED: contextKey={}, not yet available in static context", contextKey);
                return null;

            case FILE:
                // ★ 2026-09-15 实现（审计 F-6）：sourceRef 为文件路径（相对项目根或绝对路径）。
                //   原实现为 TODO 恒返回 null → 声明了 sourceRef 的绑定（如 html2cls-pipeline 的
                //   component-mapping-rules.json / knowledge-config.json）全部静默不注入。
                return readFromFile(binding, key);

            case API:
                // 外部API调用 — sourceRef为API地址
                log.debug("[KnowledgeLayerAccessor] API call via sourceRef={}", binding.getSourceRef());
                // TODO: 集成外部API调用器，根据sourceRef发起HTTP请求
                return null;

            default:
                log.warn("[KnowledgeLayerAccessor] Unknown sourceType={}, fallback to STATIC_JSON", sourceType);
                return readFromStaticKnowledge(kl, key);
        }
    }

    /**
     * ★ 2026-09-15（审计 F-6）：FILE 源读取 — 读取 sourceRef 指向的文件。
     *
     * <p>JSON 文件支持按 {@code key}（scopeKey）取子节点；key 未命中或非 JSON 时返回整体内容。
     * 文件未命中返回 null（上层静默跳过注入，不阻断流程），但会打 warn 便于归因。</p>
     *
     * @param binding 知识绑定（sourceRef 为相对项目根或绝对路径）
     * @param key     scopeKey
     * @return 解析后的知识数据 或 null
     */
    private Object readFromFile(KnowledgeBinding binding, String key) {
        String ref = binding.getSourceRef();
        if (ref == null || ref.trim().isEmpty()) return null;
        ref = ref.trim();
        File file = resolveKnowledgeFile(ref);
        if (file == null) {
            log.warn("[KnowledgeLayerAccessor] FILE 绑定未命中文件: sourceRef={}（知识注入跳过）", ref);
            return null;
        }
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            if (ref.toLowerCase().endsWith(".json")) {
                try {
                    Object parsed = com.alibaba.fastjson2.JSON.parse(text);
                    if (parsed instanceof Map) {
                        Map<?, ?> m = (Map<?, ?>) parsed;
                        if (key != null && !key.isEmpty() && m.containsKey(key)) {
                            log.debug("[KnowledgeLayerAccessor] FILE 绑定命中: sourceRef={}, key={}", ref, key);
                            return m.get(key);
                        }
                        log.debug("[KnowledgeLayerAccessor] FILE 绑定整体注入: sourceRef={}, key={} 未命中", ref, key);
                        return m;
                    }
                    return parsed;
                } catch (Exception parseEx) {
                    log.debug("[KnowledgeLayerAccessor] FILE 内容非合法 JSON, 按文本注入: sourceRef={}", ref);
                    return text;
                }
            }
            return text;
        } catch (Exception e) {
            log.warn("[KnowledgeLayerAccessor] FILE 读取失败: sourceRef={}, err={}", ref, e.getMessage());
            return null;
        }
    }

    /**
     * 解析知识文件路径 — 支持绝对路径与相对项目根路径。
     * <p>基准路径顺序：{@code ooder.home} 系统属性 → {@code user.dir} → {@code user.dir} 的父目录
     * （兼容 user.dir 指向 ooder-pro 模块的场景），与产物加载器口径一致。</p>
     */
    private File resolveKnowledgeFile(String ref) {
        File direct = new File(ref);
        if (direct.isAbsolute()) return direct.isFile() ? direct : null;

        List<String> bases = new ArrayList<>();
        String home = System.getProperty("ooder.home");
        if (home != null && !home.isEmpty()) bases.add(home);
        String cwd = System.getProperty("user.dir");
        if (cwd != null) {
            bases.add(cwd);
            if (cwd.endsWith("ooder-pro")) {
                String parent = new File(cwd).getParent();
                if (parent != null) bases.add(parent);
            }
        }
        for (String base : bases) {
            File f = new File(base, ref);
            if (f.isFile()) return f;
        }
        return null;
    }

    /**
     * 按5级粒度解析知识绑定，处理OverridePolicy。
     *
     * <p>5级绑定粒度：</p>
     * <ul>
     *   <li>Level 1: processDefinitionId非空, swimLaneId=null, activityId=null → 流程级</li>
     *   <li>Level 2: swimLaneId非空, activityId=null → 泳道级</li>
     *   <li>Level 3: activityId非空 → 活动级</li>
     *   <li>Level 4: config中含 inputBinding → 输入参数级</li>
     *   <li>Level 5: config中含 outputTransform → 输出转换级</li>
     * </ul>
     *
     * <p>OverridePolicy：</p>
     * <ul>
     *   <li>OVERRIDE — 子级覆盖父级（默认）</li>
     *   <li>MERGE — 子级合并到父级</li>
     *   <li>APPEND — 子级追加到父级列表</li>
     * </ul>
     *
     * @param bindings 知识绑定列表
     * @param context  场景上下文
     * @return 按知识层分组的解析结果
     */
    @SuppressWarnings("unchecked")
    public Map<String, Map<String, Object>> resolveBindings(List<KnowledgeBinding> bindings, ScenarioContext context) {
        // 按层级分组: level1(流程) < level2(泳道) < level3(活动) < level4(输入) < level5(输出)
        Map<String, List<KnowledgeBinding>> layeredBindings = new LinkedHashMap<>();

        if (bindings != null) {
            for (KnowledgeBinding binding : bindings) {
                int level = computeBindingLevel(binding);
                String groupKey = level + "_" + binding.getLayer();
                layeredBindings.computeIfAbsent(groupKey, k -> new ArrayList<>()).add(binding);
            }
        }

        // 按层级排序（Level1 → Level5）
        List<String> sortedKeys = new ArrayList<>(layeredBindings.keySet());
        sortedKeys.sort(Comparator.comparingInt(k -> Integer.parseInt(k.substring(0, k.indexOf('_')))));

        // 按知识层累积结果
        Map<String, Map<String, Object>> resultByLayer = new LinkedHashMap<>();

        for (String groupKey : sortedKeys) {
            List<KnowledgeBinding> groupBindings = layeredBindings.get(groupKey);
            for (KnowledgeBinding binding : groupBindings) {
                String bLayer = binding.getLayer();
                Map<String, Object> layerResult = resultByLayer.computeIfAbsent(
                    bLayer, k -> new LinkedHashMap<>());

                // 根据scopeKeys读取知识
                List<String> scopeKeys = binding.getScopeKeys();
                Map<String, Object> resolvedData = new LinkedHashMap<>();
                if (scopeKeys != null && !scopeKeys.isEmpty()) {
                    for (String scopeKey : scopeKeys) {
                        Object value = readFromBinding(binding, scopeKey);
                        if (value != null) {
                            resolvedData.put(scopeKey, value);
                        }
                    }
                }

                // 如果scopeKeys为空但sourceRef存在，尝试整体读取
                if (resolvedData.isEmpty() && binding.getSourceRef() != null) {
                    Object value = readFromBinding(binding, binding.getSourceRef());
                    if (value != null) {
                        resolvedData.put(binding.getSourceRef(), value);
                    }
                }

                // 应用OverridePolicy合并到layerResult
                applyOverridePolicy(layerResult, resolvedData, binding.getOverridePolicy());

                // 写入context缓存
                if (context != null) {
                    for (Map.Entry<String, Object> entry : resolvedData.entrySet()) {
                        write(context, bLayer, entry.getKey(), entry.getValue());
                    }
                }
            }
        }

        return resultByLayer;
    }

    /**
     * 基于查询解析知识
     */
    public static Map<String, Object> resolve(ScenarioContext context, String layer, String query) {
        KnowledgeLayer kl = toKnowledgeLayer(layer);
        Map<String, Object> result = new LinkedHashMap<>();
        switch (kl) {
            case INTENT:
                resolveIntentKnowledge(query, result);
                break;
            case ENTITY:
                resolveEntityKnowledge(query, result);
                break;
            case DESIGN:
                resolveDesignKnowledge(query, result);
                break;
            case QUALITY:
                resolveQualityKnowledge(query, result);
                break;
            case PROMPT:
                resolvePromptKnowledge(query, result);
                break;
        }
        // 缓存到context
        String contextKey = "_kl_" + layer.toLowerCase() + "_resolved_" + Math.abs(query.hashCode());
        context.putAccumulated(contextKey, result);
        return result;
    }

    // ===== 兼容方法：支持 KnowledgeLayer 枚举入参 =====

    /**
     * @deprecated 使用 {@link #read(ScenarioContext, String, String)} 替代
     */
    @Deprecated
    public static <T> T read(ScenarioContext context, KnowledgeLayer layer, String key) {
        return read(context, layer.name(), key);
    }

    /**
     * @deprecated 使用 {@link #write(ScenarioContext, String, String, Object)} 替代
     */
    @Deprecated
    public static void write(ScenarioContext context, KnowledgeLayer layer, String key, Object value) {
        write(context, layer.name(), key, value);
    }

    /**
     * @deprecated 使用 {@link #read(String, String)} 替代
     */
    @Deprecated
    public static <T> T read(KnowledgeLayer layer, String key) {
        return readFromStaticKnowledge(layer, key);
    }

    /**
     * @deprecated 使用 {@link #resolve(ScenarioContext, String, String)} 替代
     */
    @Deprecated
    public static Map<String, Object> resolve(ScenarioContext context, KnowledgeLayer layer, String query) {
        return resolve(context, layer.name(), query);
    }

    // ===== 内部辅助方法 =====

    /**
     * 将String layer转换为KnowledgeLayer枚举，无法匹配时降级为INTENT
     */
    private static KnowledgeLayer toKnowledgeLayer(String layer) {
        if (layer == null) return KnowledgeLayer.INTENT;
        try {
            return KnowledgeLayer.valueOf(layer);
        } catch (IllegalArgumentException e) {
            log.warn("[KnowledgeLayerAccessor] Unknown layer '{}', fallback to INTENT", layer);
            return KnowledgeLayer.INTENT;
        }
    }

    /**
     * 计算KnowledgeBinding的绑定层级
     */
    private int computeBindingLevel(KnowledgeBinding binding) {
        if (binding.getActivityId() != null) {
            // Level 4/5: 检查config中是否含inputBinding/outputTransform
            Map<String, Object> cfg = binding.getConfig();
            if (cfg != null) {
                if (cfg.containsKey("outputTransform")) return 5;
                if (cfg.containsKey("inputBinding")) return 4;
            }
            // Level 3: activityId非空
            return 3;
        }
        if (binding.getSwimLaneId() != null) {
            // Level 2: swimLaneId非空, activityId=null
            return 2;
        }
        // Level 1: processDefinitionId非空, swimLaneId=null, activityId=null
        return 1;
    }

    /**
     * 根据OverridePolicy将resolvedData合并到layerResult
     */
    @SuppressWarnings("unchecked")
    private void applyOverridePolicy(Map<String, Object> base, Map<String, Object> incoming,
                                     KnowledgeBinding.OverridePolicy policy) {
        if (policy == null) policy = KnowledgeBinding.OverridePolicy.OVERRIDE;

        switch (policy) {
            case OVERRIDE:
                base.putAll(incoming);
                break;
            case MERGE:
                for (Map.Entry<String, Object> entry : incoming.entrySet()) {
                    String key = entry.getKey();
                    Object existing = base.get(key);
                    Object value = entry.getValue();
                    if (existing instanceof Map && value instanceof Map) {
                        Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) existing);
                        merged.putAll((Map<String, Object>) value);
                        base.put(key, merged);
                    } else {
                        base.put(key, value);
                    }
                }
                break;
            case APPEND:
                for (Map.Entry<String, Object> entry : incoming.entrySet()) {
                    String key = entry.getKey();
                    Object existing = base.get(key);
                    Object value = entry.getValue();
                    if (existing instanceof List && value instanceof List) {
                        List<Object> appended = new ArrayList<>((List<Object>) existing);
                        appended.addAll((List<Object>) value);
                        base.put(key, appended);
                    } else if (existing instanceof List) {
                        List<Object> appended = new ArrayList<>((List<Object>) existing);
                        appended.add(value);
                        base.put(key, appended);
                    } else {
                        base.put(key, value);
                    }
                }
                break;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T readFromStaticKnowledge(KnowledgeLayer layer, String key) {
        try {
            switch (layer) {
                case INTENT:
                    IntentKnowledgeConfig ic = IntentKnowledgeConfig.getInstance();
                    switch (key) {
                        case "buildLevelKeywords": return (T) ic.getBuildLevelKeywords("FULL"); // 单层读取，完整映射请用resolve()
                        case "currentPageKeywords": return (T) ic.getCurrentPageKeywords();
                        case "bpmKeywords": return (T) ic.getBpmKeywords();
                        case "intentKeywords": return (T) ic.getIntentKeywords();
                        case "intentTypeMap": return (T) ic.getIntentTypeMap();
                        case "sceneDispatch": return (T) ic.getSceneDispatch();
                        case "componentInjectionMapping": return (T) ic.getComponentInjectionMapping();
                        case "viewTypeInference": return (T) ic.getViewTypeInference();
                        case "ambiguousLevelDetection": return (T) ic.getAmbiguousLevelDetection();
                        case "ragConfig": return (T) ic.getRagConfig();
                    }
                    break;
                case QUALITY:
                    QualityKnowledgeConfig qc = QualityKnowledgeConfig.getInstance();
                    switch (key) {
                        case "universalChecklist": return (T) qc.getUniversalChecklist();
                        case "scenarioChecklists": return (T) qc.getAllScenarioDefs();
                        case "scenarioMapping": return (T) qc.getAllScenarioTypes();
                    }
                    if (qc.getScenarioDef(key) != null) return (T) qc.getScenarioDef(key);
                    break;
                case PROMPT:
                    LlmPromptKnowledgeConfig pc = LlmPromptKnowledgeConfig.getInstance();
                    if (pc.getPrompt(key) != null) return (T) pc.getPrompt(key);
                    switch (key) {
                        case "domainKnowledge": return (T) pc.getDomainKnowledge();
                        case "moduleMeta": return (T) pc.getModuleMeta();
                    }
                    break;
                case ENTITY:
                case DESIGN:
                    // These use ComponentTypeRegistry/LayoutSceneRecognizer accessed directly
                    break;
            }
        } catch (Exception e) {
            log.debug("[KnowledgeLayerAccessor] readFromStaticKnowledge failed: layer={}, key={}: {}",
                layer, key, e.getMessage());
        }
        return null;
    }

    private static void resolveIntentKnowledge(String query, Map<String, Object> result) {
        IntentKnowledgeConfig ic = IntentKnowledgeConfig.getInstance();
        if (query != null) {
            String lower = query.toLowerCase();
            // Resolve buildLevel
            String buildLevel = "STANDARD";
            String[] levelOrder = {"SYSTEM_NAV", "DDD", "FULL", "SIMPLE"};
            String[] levelResult = {"FULL", "DDD", "FULL", "SIMPLE"};
            for (int i = 0; i < levelOrder.length; i++) {
                for (String keyword : ic.getBuildLevelKeywords(levelOrder[i])) {
                    if (lower.contains(keyword.toLowerCase())) {
                        buildLevel = levelResult[i];
                        break;
                    }
                }
            }
            result.put("buildLevel", buildLevel);

            // Resolve intent from keywords
            Map<String, IntentKnowledgeConfig.IntentDef> intentKw = ic.getIntentKeywords();
            String bestIntent = null;
            int bestScore = 0;
            for (Map.Entry<String, IntentKnowledgeConfig.IntentDef> entry : intentKw.entrySet()) {
                for (Map.Entry<String, Integer> kw : entry.getValue().getKeywords().entrySet()) {
                    if (lower.contains(kw.getKey().toLowerCase()) && kw.getValue() > bestScore) {
                        bestScore = kw.getValue();
                        bestIntent = entry.getKey();
                    }
                }
            }
            if (bestIntent != null) result.put("intent", bestIntent);
        }
    }

    private static void resolveEntityKnowledge(String query, Map<String, Object> result) {
        // Component type resolution delegated to ComponentTypeRegistry
        net.ooder.scene.registry.ComponentTypeRegistry registry =
            net.ooder.scene.registry.ComponentTypeRegistry.getInstance();
        if (query != null) {
            String type = registry.resolveComponentTypeByIntent(null);
            result.put("componentType", type);
        }
    }

    private static void resolveDesignKnowledge(String query, Map<String, Object> result) {
        // Layout scene recognition
        result.put("layoutRecognitionAvailable", true);
    }

    private static void resolveQualityKnowledge(String query, Map<String, Object> result) {
        QualityKnowledgeConfig qc = QualityKnowledgeConfig.getInstance();
        result.put("universalChecklistCount", qc.getUniversalChecklist().size());
        result.put("scenarioTypes", new ArrayList<>(qc.getAllScenarioTypes()));
    }

    private static void resolvePromptKnowledge(String query, Map<String, Object> result) {
        LlmPromptKnowledgeConfig pc = LlmPromptKnowledgeConfig.getInstance();
        result.put("promptKeys", pc.getPromptSystem("llmFallback_default") != null
            ? Collections.singletonList("llmFallback_default") : Collections.emptyList());
    }
}
