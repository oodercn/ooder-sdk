package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 知识飞轮引擎 — 生产→入库→消费→反馈 闭环
 *
 * <p>飞轮闭环：</p>
 * <ol>
 *   <li>[生产] 活动完成 → extractKnowledgeFromOutput() — 从产出物中提取结构化知识</li>
 *   <li>[入库] 流程归档 → archiveKnowledgeToBase() — 聚合到流程级知识+全局知识库</li>
 *   <li>[消费] 活动执行前 → injectKnowledgeToContext() — RAG检索注入KNOWLEDGE层</li>
 *   <li>[反馈] 质量评估 → evaluateKnowledgeQuality() — 比较预测与结果，更新置信度</li>
 * </ol>
 */
@Component
public class KnowledgeFlywheel {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeFlywheel.class);

    /** 知识层级 */
    public static final String LAYER_CONTEXT = "context";
    public static final String LAYER_CONFIG = "config";
    public static final String LAYER_OUTPUT = "output";
    public static final String LAYER_RULE = "rule";
    public static final String LAYER_FEEDBACK = "feedback";

    /** 知识作用域 */
    public static final String SCOPE_FLOW = "flow";
    public static final String SCOPE_LANE = "lane";
    public static final String SCOPE_ACTIVITY = "activity";
    public static final String SCOPE_PAGE = "page";
    public static final String SCOPE_CONVERSATION = "conversation";

    @Autowired
    private UnifiedVFSManager vfsManager;

    @Autowired
    private ContextLayerManager layerManager;

    @Autowired
    private ContextCompressor compressor;

    /** ★ T5：归档出口分流 —— 提炼候选（未装配时为 null，归档主链路不受影响） */
    @Autowired(required = false)
    private net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner flowKnowledgeRefiner;

    /** 知识质量评分缓存: knowledgeKey → confidence score */
    private final Map<String, Double> confidenceCache = new ConcurrentHashMap<>();

    // ===== [生产] 知识提取 =====

    /**
     * 从活动产出中提取结构化知识
     *
     * <p>提取规则：</p>
     * <ul>
     *   <li>genJson → 提取组件类型、字段结构、布局规则</li>
     *   <li>sceneGroupId → 记录SceneGroup快照引用</li>
     *   <li>projectId → 记录项目关联</li>
     *   <li>LLM决策理由 → 提取决策模式</li>
     * </ul>
     */
    public Map<String, Object> extractKnowledgeFromOutput(String processInstId, String activityId,
                                                           Map<String, Object> workingData) {
        if (workingData == null || workingData.isEmpty()) return new HashMap<>();

        Map<String, Object> knowledge = new LinkedHashMap<>();

        // 1. 提取关键变量引用
        extractIfPresent(workingData, "projectId", knowledge, "projectId");
        extractIfPresent(workingData, "sceneGroupId", knowledge, "sceneGroupId");
        extractIfPresent(workingData, "query", knowledge, "originalQuery");
        extractIfPresent(workingData, "mode", knowledge, "mode");

        // 2. 从genJson提取组件结构知识
        Object genJson = workingData.get("genJson");
        if (genJson instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> genJsonMap = (Map<String, Object>) genJson;
            Map<String, Object> structure = new LinkedHashMap<>();
            structure.put("componentType", genJsonMap.get("componentType"));
            structure.put("fieldCount", countFields(genJsonMap));
            structure.put("layoutType", genJsonMap.get("layoutType"));
            knowledge.put("outputStructure", structure);
        } else if (genJson instanceof String) {
            Map<String, Object> structure = new LinkedHashMap<>();
            structure.put("rawLength", ((String) genJson).length());
            structure.put("hasContent", true);
            knowledge.put("outputStructure", structure);
        }

        // 3. 提取路由决策知识
        Object branch = workingData.get("_branch");
        Object route = workingData.get("_route");
        if (branch != null || route != null) {
            Map<String, Object> decision = new LinkedHashMap<>();
            if (branch != null) decision.put("branch", branch);
            if (route != null) decision.put("route", route);
            decision.put("activityId", activityId);
            knowledge.put("routingDecision", decision);
        }

        // 4. 元数据
        knowledge.put("_extractedAt", System.currentTimeMillis());
        knowledge.put("_sourceActivity", activityId);
        knowledge.put("_processInstId", processInstId);

        // 5. 写入活动级知识
        if (!knowledge.isEmpty()) {
            vfsManager.writeKnowledge(processInstId, SCOPE_ACTIVITY, activityId, LAYER_OUTPUT, knowledge);
            log.debug("[KnowledgeFlywheel] Extracted knowledge from activity {}: {} keys",
                activityId, knowledge.size());
        }

        return knowledge;
    }

    // ===== [入库] 知识归档 =====

    /**
     * 流程归档时聚合知识 — 从活动级聚合到流程级，并分流到候选池
     *
     * <p>聚合规则：</p>
     * <ul>
     *   <li>从各活动级知识提取共同模式</li>
     *   <li>去重+版本化(保留历史版本)</li>
     *   <li>写入流程级知识(flow scope)</li>
     * </ul>
     *
     * <p>★ T5(2026-09-15) 出口分流（设计稿 §2.7）：聚合结果除写流程级 VFS 外，
     * 另交 {@link net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner}
     * 提炼为 {@code flow_archive} 候选 —— **只产候选不直接入库**，入库走审核闸门。</p>
     *
     * @param processInstId 流程实例 ID（候选幂等锚点）
     * @param flowDefId     流程定义 ID（候选按 {@code flowDefId + originalQuery} 聚合去重）
     * @param activityIds   本次归档涉及的活动 ID
     */
    public void archiveKnowledgeToBase(String processInstId, String flowDefId, List<String> activityIds) {
        Map<String, Object> flowKnowledge = new LinkedHashMap<>();
        List<Map<String, Object>> allActivityKnowledge = new ArrayList<>();

        // 1. 收集所有活动级知识
        for (String activityId : activityIds) {
            Map<String, Object> actKnowledge = vfsManager.readKnowledge(
                processInstId, SCOPE_ACTIVITY, activityId, LAYER_OUTPUT);
            if (actKnowledge != null && !actKnowledge.isEmpty()) {
                allActivityKnowledge.add(actKnowledge);
            }
        }

        if (allActivityKnowledge.isEmpty()) {
            log.debug("[KnowledgeFlywheel] No activity knowledge to archive for process {}", processInstId);
            return;
        }

        // 2. 聚合关键变量(跨活动一致的)
        for (String key : List.of("projectId", "sceneGroupId", "mode", "originalQuery")) {
            Object lastValue = null;
            for (Map<String, Object> k : allActivityKnowledge) {
                Object v = k.get(key);
                if (v != null) lastValue = v;
            }
            if (lastValue != null) flowKnowledge.put(key, lastValue);
        }

        // 3. 聚合产出物结构
        List<Map<String, Object>> structures = new ArrayList<>();
        for (Map<String, Object> k : allActivityKnowledge) {
            Object structure = k.get("outputStructure");
            if (structure instanceof Map) {
                structures.add((Map<String, Object>) structure);
            }
        }
        if (!structures.isEmpty()) {
            flowKnowledge.put("outputStructures", structures);
        }

        // 4. 聚合路由决策
        List<Map<String, Object>> decisions = new ArrayList<>();
        for (Map<String, Object> k : allActivityKnowledge) {
            Object decision = k.get("routingDecision");
            if (decision instanceof Map) {
                decisions.add((Map<String, Object>) decision);
            }
        }
        if (!decisions.isEmpty()) {
            flowKnowledge.put("routingDecisions", decisions);
        }

        // 5. 元数据
        flowKnowledge.put("_archivedAt", System.currentTimeMillis());
        flowKnowledge.put("_activityCount", activityIds.size());
        flowKnowledge.put("_processInstId", processInstId);

        // 6. 写入流程级知识
        vfsManager.writeKnowledge(processInstId, SCOPE_FLOW, "", LAYER_CONTEXT, flowKnowledge);

        // 7. ★ T5：出口分流 —— 提炼为 flow_archive 候选（只产候选，不直接入库）
        refineToCandidatePool(processInstId, flowDefId, flowKnowledge);

        log.info("[KnowledgeFlywheel] Archived knowledge for process {}: {} activities, {} flow keys",
            processInstId, activityIds.size(), flowKnowledge.size());
    }

    /**
     * ★ T5：归档出口分流 —— 把流程级知识交提炼器产出候选。
     *
     * <p>提炼器未装配（非 Spring 容器创建场景）时跳过，不影响既有流程级归档。</p>
     */
    private void refineToCandidatePool(String processInstId, String flowDefId, Map<String, Object> flowKnowledge) {
        if (flowKnowledgeRefiner == null) {
            log.warn("[KnowledgeFlywheel] 提炼器未装配，本次归档不产出候选: processInstId={}", processInstId);
            return;
        }
        try {
            net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner.RefineCommand command =
                new net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner.RefineCommand();
            command.setProcessInstId(processInstId);
            command.setFlowDefId(flowDefId);
            command.setFlowKnowledge(flowKnowledge);
            net.ooder.scene.skill.knowledge.governance.FlowKnowledgeRefiner.RefineOutcome outcome =
                flowKnowledgeRefiner.refine(command);
            log.info("[KnowledgeFlywheel] 飞轮回流提炼: processInstId={}, flowDefId={}, 候选={}, 去重命中={}, llm={}, 耗时={}ms, notes={}",
                processInstId, flowDefId, outcome.getCandidateIds().size(),
                outcome.getDedupedCandidateIds().size(), outcome.isLlmUsed(), outcome.getElapsedMs(),
                outcome.getNotes());
        } catch (Exception e) {
            // 提炼失败不能连带归档失败，但必须留痕
            log.error("[KnowledgeFlywheel] 飞轮回流提炼失败: processInstId={}, err={}",
                processInstId, e.getMessage(), e);
        }
    }

    // ===== [消费] 知识注入 =====

    /**
     * 活动执行前注入知识 — RAG检索注入KNOWLEDGE层
     *
     * <p>注入策略：</p>
     * <ol>
     *   <li>读取流程级知识(flow scope)</li>
     *   <li>读取泳道级知识(lane scope)</li>
     *   <li>读取活动级知识(activity scope)</li>
     *   <li>按优先级叠加到KNOWLEDGE层</li>
     * </ol>
     */
    public Map<String, Object> injectKnowledgeToContext(String processInstId, String activityId, String laneId) {
        Map<String, Object> knowledge = new LinkedHashMap<>();

        // 按scope优先级注入(flow → lane → activity)
        Map<String, Object> flowKnowledge = vfsManager.readKnowledge(processInstId, SCOPE_FLOW, "", LAYER_CONTEXT);
        if (flowKnowledge != null) knowledge.putAll(flowKnowledge);

        if (laneId != null) {
            Map<String, Object> laneKnowledge = vfsManager.readKnowledge(processInstId, SCOPE_LANE, laneId, LAYER_CONTEXT);
            if (laneKnowledge != null) knowledge.putAll(laneKnowledge);
        }

        Map<String, Object> actKnowledge = vfsManager.readKnowledge(processInstId, SCOPE_ACTIVITY, activityId, LAYER_OUTPUT);
        if (actKnowledge != null) knowledge.putAll(actKnowledge);

        // 写入KNOWLEDGE层
        if (!knowledge.isEmpty()) {
            layerManager.writeActivityLayer(processInstId, activityId, ContextLayer.KNOWLEDGE, knowledge);
            log.debug("[KnowledgeFlywheel] Injected knowledge to activity {}: {} keys", activityId, knowledge.size());
        }

        return knowledge;
    }

    /**
     * ★ 2026-09-08 接线(泛活动属性消费闭环): 声明式知识绑定注入。
     *
     * <p>在原 VFS 知识注入之外，按 {@code ProcessDefinition.getKnowledgeBindings()} 的声明
     * （Level 1 流程 / Level 2 泳道 / Level 3 活动）加载知识源并注入 KNOWLEDGE 层。</p>
     *
     * <p>此前 {@code KnowledgeLayerAccessor.readFromBinding/readFromActivity/resolveBindings}
     * 全链路无任何调用方 → 设计器"知识绑定"面板配置零运行时消费。此处接线后：
     * STATIC_JSON 绑定可实际读取静态知识，LLM_GENERATED 可取 binding.defaults。</p>
     *
     * @param bindings 流程定义声明的知识绑定（可为 null → 行为与三参方法完全一致）
     */
    public Map<String, Object> injectKnowledgeToContext(String processInstId, String activityId, String laneId,
                                                        java.util.List<net.ooder.scene.flow.definition.KnowledgeBinding> bindings) {
        Map<String, Object> knowledge = injectKnowledgeToContext(processInstId, activityId, laneId);
        if (bindings == null || bindings.isEmpty()) {
            return knowledge;
        }
        Map<String, Object> declared = resolveDeclaredBindings(activityId, laneId, bindings);
        if (declared.isEmpty()) {
            return knowledge;
        }
        if (knowledge == null) {
            knowledge = new LinkedHashMap<>(declared);
        } else {
            knowledge.putAll(declared);
        }
        try {
            layerManager.writeActivityLayer(processInstId, activityId, ContextLayer.KNOWLEDGE, knowledge);
            log.info("[KnowledgeFlywheel] 声明式知识绑定注入: activity={}, bindings={}, injectedKeys={}",
                    activityId, bindings.size(), declared.size());
        } catch (Exception e) {
            log.warn("[KnowledgeFlywheel] 声明式知识绑定注入失败: {}", e.getMessage());
        }
        return knowledge;
    }

    /**
     * 按绑定层级过滤（流程级恒适用 / 泳道级须匹配 laneId / 活动级须匹配 activityId）并读取声明的知识键。
     * <p>读取策略由 {@link net.ooder.scene.knowledge.KnowledgeLayerAccessor#readFromBinding} 按 sourceType 决定；
     * 读取不到（null）的键不注入，保证未配置/不可用来源零副作用。</p>
     */
    private Map<String, Object> resolveDeclaredBindings(String activityId, String laneId,
                                                        java.util.List<net.ooder.scene.flow.definition.KnowledgeBinding> bindings) {
        Map<String, Object> out = new LinkedHashMap<>();
        net.ooder.scene.knowledge.KnowledgeLayerAccessor accessor =
                new net.ooder.scene.knowledge.KnowledgeLayerAccessor();
        for (net.ooder.scene.flow.definition.KnowledgeBinding b : bindings) {
            if (b == null) {
                continue;
            }
            String bAct = b.getActivityId();
            String bLane = b.getSwimLaneId();
            if (bAct != null && !bAct.isEmpty()) {
                if (!bAct.equals(activityId)) {
                    continue; // 活动级：不匹配当前活动
                }
            } else if (bLane != null && !bLane.isEmpty()) {
                if (laneId == null || !bLane.equals(laneId)) {
                    continue; // 泳道级：不匹配当前泳道
                }
            }
            // 流程级（activityId/swimLaneId 皆空）对所有活动适用
            java.util.List<String> keys = b.getScopeKeys();
            if (keys == null || keys.isEmpty()) {
                String k = b.getSourceRef() != null ? b.getSourceRef() : b.getBindingId();
                if (k != null) {
                    Object v = accessor.readFromBinding(b, b.getSourceRef());
                    if (v != null) {
                        out.put(k, v);
                    }
                }
            } else {
                for (String k : keys) {
                    if (k == null || k.isEmpty()) {
                        continue;
                    }
                    Object v = accessor.readFromBinding(b, k);
                    if (v != null) {
                        out.put(k, v);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 评估知识质量 — 比较知识预测与实际结果
     *
     * <p>评估维度：</p>
     * <ul>
     *   <li>路由决策一致性: 知识中的branch/route是否与实际执行一致</li>
     *   <li>产出物结构匹配: 知识中的componentType是否与实际产出匹配</li>
     *   <li>置信度更新: 根据匹配度调整知识的置信度</li>
     * </ul>
     */
    public double evaluateKnowledgeQuality(String processInstId, String activityId,
                                            Map<String, Object> predicted, Map<String, Object> actual) {
        if (predicted == null || actual == null) return 0.0;

        int matches = 0;
        int total = 0;

        // 比较路由决策
        Object predictedBranch = predicted.get("branch");
        Object actualBranch = actual.get("_branch");
        if (predictedBranch != null && actualBranch != null) {
            total++;
            if (predictedBranch.equals(actualBranch)) matches++;
        }

        // 比较产出物类型
        Object predictedType = predicted.get("componentType");
        Object actualType = actual.get("componentType");
        if (predictedType != null && actualType != null) {
            total++;
            if (predictedType.equals(actualType)) matches++;
        }

        double confidence = total > 0 ? (double) matches / total : 0.5;

        // 更新置信度缓存
        String key = processInstId + ":" + activityId;
        confidenceCache.put(key, confidence);

        // 写入反馈知识
        Map<String, Object> feedback = new LinkedHashMap<>();
        feedback.put("confidence", confidence);
        feedback.put("matches", matches);
        feedback.put("total", total);
        feedback.put("evaluatedAt", System.currentTimeMillis());
        vfsManager.writeKnowledge(processInstId, SCOPE_ACTIVITY, activityId, LAYER_FEEDBACK, feedback);

        log.debug("[KnowledgeFlywheel] Evaluated knowledge quality: activity={}, confidence={}", activityId, confidence);

        return confidence;
    }

    // ===== 辅助方法 =====

    private void extractIfPresent(Map<String, Object> source, String sourceKey,
                                   Map<String, Object> target, String targetKey) {
        Object value = source.get(sourceKey);
        if (value != null) target.put(targetKey, value);
    }

    private int countFields(Map<String, Object> genJson) {
        Object fields = genJson.get("fields");
        if (fields instanceof List) return ((List<?>) fields).size();
        if (fields instanceof Map) return ((Map<?, ?>) fields).size();
        return 0;
    }

    /** 获取知识置信度 */
    public double getConfidence(String processInstId, String activityId) {
        return confidenceCache.getOrDefault(processInstId + ":" + activityId, 0.5);
    }
}
