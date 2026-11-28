package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上下文压缩引擎 — LLM增强的上下文压缩与提取
 *
 * <p>压缩时机：</p>
 * <ul>
 *   <li>a) 活动完成后 → WORKING层压缩为HISTORY摘要</li>
 *   <li>b) AND_JOIN前 → 各分支WORKING层压缩后融合</li>
 *   <li>c) 上下文超阈值时 → HISTORY层二次压缩</li>
 * </ul>
 *
 * <p>压缩策略：</p>
 * <ul>
 *   <li>preserve_keys: 必须保留的关键变量(projectId, sceneGroupId等)</li>
 *   <li>compress_blocks: 可压缩的大块数据(genJson, componentTree等)</li>
 *   <li>summarize_history: 生成前N轮对话的结构化摘要</li>
 *   <li>conflict_resolution: 合并时检测冲突变量</li>
 * </ul>
 */
@Component
public class ContextCompressor {

    private static final Logger log = LoggerFactory.getLogger(ContextCompressor.class);

    /** 默认必须保留的关键变量(不压缩) */
    private static final Set<String> DEFAULT_PRESERVE_KEYS = Set.of(
        "projectId", "sceneGroupId", "instanceId", "definitionId",
        "userId", "query", "mode", "_branch", "_route"
    );

    /** 默认可压缩的大块数据(只保留引用，不保留内容) */
    private static final Set<String> DEFAULT_COMPRESS_BLOCKS = Set.of(
        "genJson", "componentTree", "rawLlmOutput", "fullPrompt",
        "templateContent", "schemaDefinition"
    );

    /** 默认上下文大小阈值(字符数)，超过此值触发压缩 */
    private static final int DEFAULT_COMPRESSION_THRESHOLD = 8000;

    /**
     * ★★★ Loop修复#23 (2026-07-21): SkillExecutionSummary 专属字段集合
     *
     * <p>根因: SkillFlowEngine.executeActivity FINALLY块先调用 writeExecutionSummary
     * 将 SkillExecutionSummary 写入 HISTORY 层（含 status/toolCalls/artifacts/llmCalls 等字段），
     * 随后 SkillFlowEngine 行936 调用 dataEngine.compressActivityContext 委托到本类的
     * compressActivityContext，该方法向 HISTORY 写入只含 preserveKeys+metadata 的压缩摘要，
     * <b>完全覆盖</b>了刚写入的 SkillExecutionSummary 数据。</p>
     *
     * <p>现象: generateLocalTaskSummary 读取 HISTORY 时 size=12（9 个 preserveKeys + 3 个 metadata），
     * status=null，toolCalls.size=0，artifacts.size=0 — 与 SkillExecutionSummary 字段全部丢失吻合。</p>
     *
     * <p>修复: compressActivityContext 写入 HISTORY 前先读取已存在的 HISTORY，
     * 保留这些 SkillExecutionSummary 专属字段，避免被压缩摘要覆盖。</p>
     */
    private static final Set<String> SKILL_EXECUTION_SUMMARY_KEYS = Set.of(
        "activityId", "activityDisplayName", "status",
        "startedAt", "completedAt", "durationMs",
        "summary", "llmCalls", "tokensUsed",
        "humanConfirmRequired", "humanConfirmResult",
        "artifacts", "toolCalls", "knowledgeCalls",
        "branchIds", "mergeFromBranches",
        "taskAnalysis", "llmContextSummary",
        // SUBPROCESS 子流程合并写入的额外字段
        "childStages", "childProcessInstId", "childProcessDefId", "childProcessName"
    );

    @Autowired
    private ContextLayerManager layerManager;

    /** 内存中的历史摘要缓存 */
    private final Map<String, Map<String, Object>> summaryCache = new ConcurrentHashMap<>();

    // ===== 压缩方法 =====

    /**
     * 压缩活动上下文 — 活动完成后将WORKING层压缩为HISTORY摘要
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param workingData WORKING层完整数据
     * @return 压缩后的摘要
     */
    public Map<String, Object> compressActivityContext(String processInstId, String activityId,
                                                        Map<String, Object> workingData) {
        return compressActivityContext(processInstId, activityId, workingData, null);
    }

    /**
     * 压缩活动上下文 — 支持从ActivityExtensionConfig.compressionStrategy读取配置
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param workingData WORKING层完整数据
     * @param config 活动扩展配置(null时使用默认值)
     * @return 压缩后的摘要
     */
    public Map<String, Object> compressActivityContext(String processInstId, String activityId,
                                                        Map<String, Object> workingData,
                                                        net.ooder.scene.flow.definition.ActivityExtensionConfig config) {
        if (workingData == null || workingData.isEmpty()) {
            return new HashMap<>();
        }

        // 从config读取压缩策略(对齐ActivityExtensionConfig.compressionStrategy)
        Set<String> preserveKeys = DEFAULT_PRESERVE_KEYS;
        Set<String> compressBlocks = DEFAULT_COMPRESS_BLOCKS;
        int compressionThreshold = DEFAULT_COMPRESSION_THRESHOLD;

        if (config != null && config.getCompressionStrategy() != null) {
            var cs = config.getCompressionStrategy();
            if (!cs.getPreserveKeys().isEmpty()) {
                preserveKeys = new HashSet<>(cs.getPreserveKeys());
            }
            if (!cs.getCompressBlocks().isEmpty()) {
                compressBlocks = new HashSet<>(cs.getCompressBlocks());
            }
            compressionThreshold = cs.getThresholdChars();
        }

        Map<String, Object> summary = new HashMap<>();

        // 1. 保留关键变量(不压缩)
        for (String key : preserveKeys) {
            Object value = workingData.get(key);
            if (value != null) {
                summary.put(key, value);
            }
        }

        // 2. 压缩大块数据(保留引用标记，不保留内容)
        for (String key : compressBlocks) {
            Object value = workingData.get(key);
            if (value != null) {
                // 只保留存在标记和大小信息
                String ref = activityId + "/" + key;
                int size = value instanceof String ? ((String) value).length() : JSON.toJSONString(value).length();
                summary.put(key + "_ref", ref);
                summary.put(key + "_size", size);
                summary.put(key + "_compressed", true);
            }
        }

        // 3. 提取非保留/非压缩变量的摘要
        Map<String, Object> otherData = new HashMap<>();
        for (Map.Entry<String, Object> entry : workingData.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("_")) continue; // 跳过元数据
            if (preserveKeys.contains(key)) continue;
            if (compressBlocks.contains(key)) continue;
            otherData.put(key, entry.getValue());
        }

        if (!otherData.isEmpty()) {
            // 检查总大小是否需要进一步压缩
            String otherJson = JSON.toJSONString(otherData);
            if (otherJson.length() > compressionThreshold) {
                // 结构化压缩: 提取key列表和类型信息
                Map<String, Object> compressed = new HashMap<>();
                compressed.put("_keys", new ArrayList<>(otherData.keySet()));
                compressed.put("_size", otherJson.length());
                compressed.put("_compressed", true);
                // 保留小型值(字符串<200字符，数字，布尔)
                for (Map.Entry<String, Object> entry : otherData.entrySet()) {
                    if (entry.getValue() instanceof Number || entry.getValue() instanceof Boolean) {
                        compressed.put(entry.getKey(), entry.getValue());
                    } else if (entry.getValue() instanceof String && ((String) entry.getValue()).length() < 200) {
                        compressed.put(entry.getKey(), entry.getValue());
                    }
                }
                summary.put("_otherCompressed", compressed);
            } else {
                summary.putAll(otherData);
            }
        }

        // 4. 元数据
        summary.put("_compressedAt", System.currentTimeMillis());
        summary.put("_sourceActivity", activityId);
        summary.put("_compressionVersion", 1);

        // ★★★ Loop修复#23 (2026-07-21): 保留已存在的 SkillExecutionSummary 字段
        // 根因: writeExecutionSummary 在 executeActivity FINALLY块中已先写入 HISTORY 层，
        // 含 status/toolCalls/artifacts/llmCalls/tokensUsed/summary 等结构化字段。
        // 本方法若直接 writeActivityLayer(HISTORY, summary) 会覆盖这些字段，
        // 导致 generateLocalTaskSummary 读取时 toolCalls.size=0、status=null。
        // 修复: 写入前先读取已存在的 HISTORY，将 SkillExecutionSummary 专属字段合并到 summary。
        int preservedSkillSummaryCount = 0;
        try {
            Map<String, Object> existingHistory = layerManager.readActivityLayer(
                processInstId, activityId, ContextLayer.HISTORY);
            if (existingHistory != null && !existingHistory.isEmpty()) {
                for (String skillKey : SKILL_EXECUTION_SUMMARY_KEYS) {
                    Object existingVal = existingHistory.get(skillKey);
                    if (existingVal != null) {
                        // 已存在的 SkillExecutionSummary 字段优先保留（不被压缩摘要覆盖）
                        summary.put(skillKey, existingVal);
                        preservedSkillSummaryCount++;
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[ContextCompressor] Failed to preserve SkillExecutionSummary fields for activity={}: {}",
                activityId, e.getMessage());
        }

        // 5. 写入HISTORY层
        layerManager.writeActivityLayer(processInstId, activityId, ContextLayer.HISTORY, summary);

        // 6. 缓存
        summaryCache.put(processInstId + ":" + activityId, summary);

        log.info("[ContextCompressor] ★ Compressed activity context: activity={}, originalKeys={}, summaryKeys={}, preservedSkillSummaryKeys={}",
            activityId, workingData.size(), summary.size(), preservedSkillSummaryCount);

        return summary;
    }

    /**
     * 构建完整的LLM上下文 — 从各层组装发送给LLM的完整上下文
     *
     * <p>组装顺序(优先级从高到低)：</p>
     * <ol>
     *   <li>SYSTEM层 — 系统指令</li>
     *   <li>PROCESS层 — 流程定义</li>
     *   <li>KNOWLEDGE层 — 知识数据</li>
     *   <li>HISTORY层 — 压缩历史摘要</li>
     *   <li>WORKING层 — 当前工作数据</li>
     * </ol>
     */
    public Map<String, Object> buildFullContext(String processInstId, String activityId) {
        Map<String, Object> fullContext = new LinkedHashMap<>();

        // 按优先级叠加各层
        Map<String, Object> system = layerManager.readLayer(processInstId, ContextLayer.SYSTEM);
        if (system != null && !system.isEmpty()) fullContext.putAll(system);

        Map<String, Object> process = layerManager.readLayer(processInstId, ContextLayer.PROCESS);
        if (process != null && !process.isEmpty()) fullContext.putAll(process);

        Map<String, Object> knowledge = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.KNOWLEDGE);
        if (knowledge != null && !knowledge.isEmpty()) fullContext.putAll(knowledge);

        Map<String, Object> history = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
        if (history != null && !history.isEmpty()) fullContext.putAll(history);

        Map<String, Object> working = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.WORKING);
        if (working != null && !working.isEmpty()) fullContext.putAll(working);

        return fullContext;
    }

    /**
     * 二次压缩历史 — 当HISTORY层累积超过阈值时触发
     *
     * <p>将多个活动的HISTORY摘要进一步压缩为流程级摘要。</p>
     */
    public Map<String, Object> compressHistoryChain(String processInstId, List<String> activityIds) {
        Map<String, Object> chainSummary = new LinkedHashMap<>();
        List<Map<String, Object>> activitySummaries = new ArrayList<>();

        for (String activityId : activityIds) {
            Map<String, Object> history = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
            if (history != null && !history.isEmpty()) {
                activitySummaries.add(history);
            }
        }

        // 提取关键变量(跨活动一致的)
        for (String key : DEFAULT_PRESERVE_KEYS) {
            Object lastValue = null;
            for (Map<String, Object> summary : activitySummaries) {
                Object value = summary.get(key);
                if (value != null) lastValue = value;
            }
            if (lastValue != null) chainSummary.put(key, lastValue);
        }

        // 保留各活动的压缩标记
        List<Map<String, Object>> compressedActivities = new ArrayList<>();
        for (Map<String, Object> summary : activitySummaries) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("activity", summary.get("_sourceActivity"));
            entry.put("compressedAt", summary.get("_compressedAt"));
            // 只保留小型值
            for (Map.Entry<String, Object> e : summary.entrySet()) {
                if (e.getKey().startsWith("_")) continue;
                if (DEFAULT_PRESERVE_KEYS.contains(e.getKey())) continue;
                if (e.getValue() instanceof Number || e.getValue() instanceof Boolean) {
                    entry.put(e.getKey(), e.getValue());
                } else if (e.getValue() instanceof String && ((String) e.getValue()).length() < 100) {
                    entry.put(e.getKey(), e.getValue());
                }
            }
            compressedActivities.add(entry);
        }
        chainSummary.put("_activities", compressedActivities);
        chainSummary.put("_chainCompressedAt", System.currentTimeMillis());

        log.info("[ContextCompressor] Compressed history chain: {} activities -> {} entries",
            activityIds.size(), compressedActivities.size());

        return chainSummary;
    }

    /**
     * 解压缩 — 从HISTORY摘要中恢复上下文(用于BACKWARD回退等需要回看原始数据的场景)
     *
     * <p>解压规则：</p>
     * <ul>
     *   <li>如果WORKING层未压缩(包含非压缩数据)，直接返回</li>
     *   <li>如果WORKING层已被压缩(只包含摘要)，从HISTORY层重建</li>
     *   <li>被压缩的大块数据(genJson等)从VFS的活动output.json中恢复</li>
     * </ul>
     */
    public Map<String, Object> decompressActivityContext(String processInstId, String activityId) {
        Map<String, Object> working = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.WORKING);

        // 判断WORKING层是否已被压缩：如果包含_compressedAt且不含大块数据，说明已被压缩
        boolean workingIsCompressed = working != null && !working.isEmpty()
            && working.containsKey("_compressedAt") && !working.containsKey("genJson");

        if (!workingIsCompressed && working != null && !working.isEmpty()) {
            return working; // WORKING层未压缩，直接返回
        }

        // WORKING层已被压缩或为空，从HISTORY摘要重建
        Map<String, Object> history = layerManager.readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
        if (history == null || history.isEmpty()) {
            return working != null ? working : new HashMap<>();
        }

        Map<String, Object> decompressed = new HashMap<>(history);

        // 恢复被压缩的大块数据 — 通过VfsFolder读取活动实例目录
        for (String key : DEFAULT_COMPRESS_BLOCKS) {
            String refKey = key + "_ref";
            String compressedKey = key + "_compressed";
            if (decompressed.containsKey(refKey) || decompressed.containsKey(compressedKey)) {
                // 1. 先尝试从当前WORKING层读取（可能包含未压缩的原始数据）
                Map<String, Object> outputData = layerManager.readActivityLayer(
                    processInstId, activityId, ContextLayer.WORKING);
                if (outputData != null && outputData.containsKey(key)) {
                    decompressed.put(key, outputData.get(key));
                } else {
                    // 2. ★ 通过VfsFolder读取活动实例的output.json
                    try {
                        net.ooder.scene.flow.persistence.VfsFolder actFolder =
                            net.ooder.scene.flow.persistence.VfsFolder.activityInst(processInstId, activityId);
                        Map<String, Object> vfsOutput = layerManager.getVfsManager() != null
                            ? layerManager.getVfsManager().readFile(actFolder, "output.json") : null;
                        if (vfsOutput != null && vfsOutput.containsKey(key)) {
                            decompressed.put(key, vfsOutput.get(key));
                        }
                    } catch (Exception e) {
                        log.debug("[ContextCompressor] Failed to read output.json for decompression: {}", e.getMessage());
                    }
                }
                // 清除压缩标记
                decompressed.remove(refKey);
                decompressed.remove(key + "_size");
                decompressed.remove(compressedKey);
            }
        }

        // 清除压缩元数据
        decompressed.remove("_compressedAt");
        decompressed.remove("_sourceActivity");
        decompressed.remove("_compressionVersion");
        decompressed.remove("_otherCompressed");

        log.info("[ContextCompressor] Decompressed context for activity={}: from {} keys to {} keys",
            activityId, history.size(), decompressed.size());

        return decompressed;
    }

    /** 检查是否需要压缩(使用默认阈值) */
    public boolean needsCompression(Map<String, Object> data) {
        return needsCompression(data, DEFAULT_COMPRESSION_THRESHOLD);
    }

    /** 检查是否需要压缩(使用自定义阈值，从ActivityExtensionConfig读取) */
    public boolean needsCompression(Map<String, Object> data, int threshold) {
        if (data == null) return false;
        String json = JSON.toJSONString(data);
        return json.length() > threshold;
    }
}
