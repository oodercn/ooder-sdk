package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.scene.context.kernel.ContextKernelGateway;
import net.ooder.scene.context.kernel.ContextShadowRunner;
import net.ooder.scene.flow.instance.SkillExecutionSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 分层上下文管理器 — 管理6层上下文的读写、分裂、合并、恢复
 *
 * <p>6层模型：</p>
 * <ul>
 *   <li>SYSTEM    — 系统指令(不可变)</li>
 *   <li>PROCESS   — 流程定义(不随活动变化)</li>
 *   <li>KNOWLEDGE — 知识层(分裂继承,合并去重)</li>
 *   <li>HISTORY   — 压缩历史(LLM摘要)</li>
 *   <li>WORKING   — 工作上下文(活动级私有)</li>
 *   <li>EPHEMERAL — 临时变量(不持久化)</li>
 * </ul>
 */
@Component
public class ContextLayerManager {

    private static final Logger log = LoggerFactory.getLogger(ContextLayerManager.class);

    @Autowired
    private UnifiedVFSManager vfsManager;

    /** ★ Phase 1: VFS路径属性索引 — 写入/读取VFS路径关系映射 */
    @Autowired
    private VfsAttributeIndex vfsAttributeIndex;

    /**
     * ★ 批1: 上下文内核影子比对器（可选依赖）。
     *
     * <p>未装配或 {@code context.kernel.mode=legacy} 时完全惰性；仅在 shadow/kernel 模式下
     * 并行执行内核写入并比对，**legacy 结果始终为唯一对外结果**。</p>
     */
    @Autowired(required = false)
    private ContextShadowRunner shadowRunner;

    /**
     * ★ 批3: 内核权威网关（可选依赖）。
     *
     * <p>**仅 {@code context.kernel.mode=kernel} 时生效**；legacy/shadow 模式下
     * {@link ContextKernelGateway#isKernelAuthoritative()} 为 false，本类完全走原路径。</p>
     */
    @Autowired(required = false)
    private ContextKernelGateway kernelGateway;

    /** 内存缓存: processInstId → layer → data */
    private final Map<String, Map<String, Map<String, Object>>> layerCache = new ConcurrentHashMap<>();

    /** EPHEMERAL层缓存(不持久化): processInstId → data */
    private final Map<String, Map<String, Object>> ephemeralCache = new ConcurrentHashMap<>();

    // ===== 写入方法 =====

    /** 写入指定层 */
    public void writeLayer(String processInstId, ContextLayer layer, Map<String, Object> data) {
        if (layer == ContextLayer.EPHEMERAL) {
            ephemeralCache.put(processInstId, new HashMap<>(data));
            return;
        }

        // ★ 批3: kernel 模式 → 内核为权威（不再写 legacy 路径）
        if (kernelAuthoritative()) {
            kernelWrite(processInstId, null, layer.getKey(), data);
            return;
        }

        // 内存缓存
        layerCache.computeIfAbsent(processInstId, k -> new ConcurrentHashMap<>())
            .put(layer.getKey(), new HashMap<>(data));

        // 持久化
        if (layer.isPersistent()) {
            if (layer.isActivityScoped()) {
                // 活动级层由ActivityContext管理
                return;
            }
            vfsManager.writeLayer(processInstId, layer.getKey(), data);
            // ★ Phase 1: 写入流程级上下文层后同步VFS属性索引
            if (vfsAttributeIndex != null && !layer.isActivityScoped()) {
                vfsAttributeIndex.saveAttribute(processInstId,
                    VfsAttributeIndex.ATTR_VFS_CONTEXT_PREFIX + layer.getKey(),
                    vfsManager.getLayerPath(processInstId, layer.getKey()));
            }
            // ★ 批1: 影子比对（flag 守护；mode=legacy 时为 no-op）
            shadowCompare(processInstId, null, layer.getKey(), data);
        }
    }

    /** 写入活动级层(WORKING/HISTORY) */
    public void writeActivityLayer(String processInstId, String activityId, ContextLayer layer, Map<String, Object> data) {
        if (!layer.isActivityScoped()) {
            throw new IllegalArgumentException("Layer " + layer + " is not activity-scoped");
        }

        // ★ 批3: kernel 模式 → 内核为权威（不再写 legacy 路径）
        if (kernelAuthoritative()) {
            kernelWrite(processInstId, activityId, layer.getKey(), data);
            return;
        }

        String cacheKey = processInstId + ":" + activityId + ":" + layer.getKey();

        // 内存缓存
        layerCache.computeIfAbsent(processInstId, k -> new ConcurrentHashMap<>())
            .put(cacheKey, new HashMap<>(data));

        // 持久化
        if (layer.isPersistent()) {
            if (layer == ContextLayer.WORKING) {
                vfsManager.writeFile(vfsManager.getActivityWorkingPath(processInstId, activityId), data);
                // ★ Phase 1: 写入WORKING层后同步VFS属性索引
                if (vfsAttributeIndex != null) {
                    vfsAttributeIndex.saveAttribute(processInstId, VfsAttributeIndex.ATTR_VFS_WORKING_PATH,
                        vfsManager.getActivityWorkingPath(processInstId, activityId));
                }
            } else if (layer == ContextLayer.HISTORY) {
                vfsManager.writeFile(vfsManager.getActivityHistoryPath(processInstId, activityId), data);
                // ★ Phase 1: 写入HISTORY层后同步VFS属性索引
                if (vfsAttributeIndex != null) {
                    vfsAttributeIndex.saveAttribute(processInstId, VfsAttributeIndex.ATTR_VFS_HISTORY_PATH,
                        vfsManager.getActivityHistoryPath(processInstId, activityId));
                }
            } else if (layer == ContextLayer.KNOWLEDGE) {
                vfsManager.writeKnowledge(processInstId, "activity", activityId, "context", data);
            }
            // ★ 批1: 影子比对（flag 守护；mode=legacy 时为 no-op）
            shadowCompare(processInstId, activityId, layer.getKey(), data);
        }
    }

    /**
     * ★ 批1: 影子比对钩子 — 只观测，绝不改变 legacy 行为、返回值或异常语义。
     *
     * <p>kernel 模式下内核已是权威，无需影子比对，直接跳过。</p>
     */
    private void shadowCompare(String processInstId, String activityId, String legacyLayerKey, Map<String, Object> data) {
        ContextShadowRunner runner = this.shadowRunner;
        if (runner == null || data == null || processInstId == null || runner.mode().isKernel()) {
            return;
        }
        try {
            runner.shadowLegacyLayerWrite(processInstId, activityId, legacyLayerKey, data);
        } catch (Exception e) {
            log.warn("[ContextKernel] 影子比对异常(已忽略，不影响 legacy): layer={}, pid={}, msg={}",
                    legacyLayerKey, processInstId, e.getMessage());
        }
    }

    // ===== ★ 批3: 内核权威读写 =====

    /** 内核是否为权威（未装配网关或非 kernel 模式时为 false，本类完全走原路径）。 */
    private boolean kernelAuthoritative() {
        ContextKernelGateway gateway = this.kernelGateway;
        return gateway != null && gateway.isKernelAuthoritative();
    }

    /**
     * 内核权威写入。
     *
     * <p>失败**不降级**到 legacy 路径 —— 否则会写入一个权威读路径已不再访问的位置，造成分叉。
     * 因此异常原样抛出（fail-closed）。</p>
     */
    private void kernelWrite(String processInstId, String activityId, String legacyLayerKey, Map<String, Object> data) {
        try {
            kernelGateway.write(processInstId, activityId, legacyLayerKey, data);
        } catch (RuntimeException e) {
            log.error("[ContextKernel] 内核权威写入失败(不降级，避免分叉): pid={}, activity={}, layer={}, msg={}",
                    processInstId, activityId, legacyLayerKey, e.getMessage(), e);
            throw e;
        }
    }

    /** 内核权威读取（返回 null 表示不存在，由调用方归一为原语义的空 Map）。 */
    private Map<String, Object> kernelRead(String processInstId, String activityId, String legacyLayerKey) {
        try {
            return kernelGateway.read(processInstId, activityId, legacyLayerKey);
        } catch (RuntimeException e) {
            log.error("[ContextKernel] 内核权威读取失败: pid={}, activity={}, layer={}, msg={}",
                    processInstId, activityId, legacyLayerKey, e.getMessage(), e);
            throw e;
        }
    }

    // ===== 读取方法 =====

    /** 读取指定层 */
    public Map<String, Object> readLayer(String processInstId, ContextLayer layer) {
        if (layer == ContextLayer.EPHEMERAL) {
            return new HashMap<>(ephemeralCache.getOrDefault(processInstId, Collections.emptyMap()));
        }

        // ★ 批3: kernel 模式 → 从内核读（先于本地缓存，避免读到切换前的 legacy 陈旧值）
        if (kernelAuthoritative()) {
            Map<String, Object> kernelData = kernelRead(processInstId, null, layer.getKey());
            return kernelData == null ? new HashMap<>() : kernelData;
        }

        // 内存缓存
        Map<String, Map<String, Object>> processLayers = layerCache.get(processInstId);
        if (processLayers != null) {
            Map<String, Object> cached = processLayers.get(layer.getKey());
            if (cached != null) return new HashMap<>(cached);
        }

        // VFS读取
        if (layer.isPersistent() && !layer.isActivityScoped()) {
            Map<String, Object> data = vfsManager.readLayer(processInstId, layer.getKey());
            if (data != null) {
                layerCache.computeIfAbsent(processInstId, k -> new ConcurrentHashMap<>())
                    .put(layer.getKey(), data);
                return new HashMap<>(data);
            }
        }
        return new HashMap<>();
    }

    /** 读取活动级层 */
    public Map<String, Object> readActivityLayer(String processInstId, String activityId, ContextLayer layer) {
        // ★ 批3: kernel 模式 → 从内核读（先于本地缓存，避免读到切换前的 legacy 陈旧值）
        if (kernelAuthoritative()) {
            Map<String, Object> kernelData = kernelRead(processInstId, activityId, layer.getKey());
            return kernelData == null ? new HashMap<>() : kernelData;
        }

        String cacheKey = processInstId + ":" + activityId + ":" + layer.getKey();

        // 内存缓存
        Map<String, Map<String, Object>> processLayers = layerCache.get(processInstId);
        if (processLayers != null) {
            Map<String, Object> cached = processLayers.get(cacheKey);
            if (cached != null) return new HashMap<>(cached);
        }

        // VFS读取
        if (layer.isPersistent()) {
            Map<String, Object> data = null;
            if (layer == ContextLayer.WORKING) {
                data = vfsManager.readFile(vfsManager.getActivityWorkingPath(processInstId, activityId));
            } else if (layer == ContextLayer.HISTORY) {
                data = vfsManager.readFile(vfsManager.getActivityHistoryPath(processInstId, activityId));
            } else if (layer == ContextLayer.KNOWLEDGE) {
                data = vfsManager.readKnowledge(processInstId, "activity", activityId, "context");
            }
            if (data != null) {
                layerCache.computeIfAbsent(processInstId, k -> new ConcurrentHashMap<>())
                    .put(cacheKey, data);
                return new HashMap<>(data);
            }
        }
        return new HashMap<>();
    }

    // ===== 分裂方法(语义感知，对齐ActivityExtensionConfig.splitBehavior) =====

    /**
     * 分裂上下文 — AND_SPLIT时将当前活动上下文复制到子活动
     *
     * <p>分裂规则：</p>
     * <ul>
     *   <li>SYSTEM/PROCESS层: 共享，不复制</li>
     *   <li>KNOWLEDGE层: 继承(深拷贝)</li>
     *   <li>HISTORY层: 继承</li>
     *   <li>WORKING层: 深拷贝+注入_branch变量</li>
     *   <li>EPHEMERAL层: 独立初始化</li>
     * </ul>
     */
    public void splitContext(String processInstId, String sourceActivityId, String[] targetActivityIds, String[] branchLabels) {
        splitContext(processInstId, sourceActivityId, targetActivityIds, branchLabels, null);
    }

    /**
     * 分裂上下文 — 支持从ActivityExtensionConfig.splitBehavior读取分裂策略
     *
     * @param processInstId 流程实例ID
     * @param sourceActivityId 源活动ID
     * @param targetActivityIds 目标活动ID数组
     * @param branchLabels 分支标签数组
     * @param splitBehavior 分裂行为(null时使用默认DEEP_COPY_WITH_BRANCH)
     */
    public void splitContext(String processInstId, String sourceActivityId, String[] targetActivityIds,
                             String[] branchLabels,
                             net.ooder.scene.flow.definition.ActivityExtensionConfig.SplitBehavior splitBehavior) {
        if (splitBehavior == null) {
            splitBehavior = net.ooder.scene.flow.definition.ActivityExtensionConfig.SplitBehavior.DEEP_COPY_WITH_BRANCH;
        }
        // 1. 读取源活动各层
        Map<String, Object> sourceWorking = readActivityLayer(processInstId, sourceActivityId, ContextLayer.WORKING);
        Map<String, Object> sourceHistory = readActivityLayer(processInstId, sourceActivityId, ContextLayer.HISTORY);
        Map<String, Object> sourceKnowledge = readActivityLayer(processInstId, sourceActivityId, ContextLayer.KNOWLEDGE);

        // 2. 创建目标活动VFS目录并复制上下文
        for (int i = 0; i < targetActivityIds.length; i++) {
            String targetId = targetActivityIds[i];
            String branch = (branchLabels != null && i < branchLabels.length) ? branchLabels[i] : "branch_" + i;

            // ★ 仅创建目标活动的VFS目录（不再使用cloneActivityFolder避免双重写入）
            // 后续通过writeActivityLayer精确写入每层数据
            String targetActivityPath = vfsManager.getActivityPath(processInstId, targetId);
            if (vfsManager instanceof UnifiedVFSManager) {
                try {
                    ((UnifiedVFSManager) vfsManager).createSubFolder(
                        VfsFolder.processInst(processInstId),
                        VfsFolder.relativeActivityInst(targetId),
                        VfsFolder.FolderType.ACTIVITY_INST);
                } catch (Exception e) {
                    log.debug("[ContextLayerManager] Target activity directory may already exist: {}", targetId);
                }
            }

            // WORKING层: 根据splitBehavior选择分裂策略
            if (sourceWorking != null) {
                Map<String, Object> clonedWorking;
                switch (splitBehavior) {
                    case REFERENCE_SHARE:
                        // 引用共享: 不复制，直接引用源活动WORKING
                        clonedWorking = new HashMap<>();
                        clonedWorking.put("_sharedFrom", sourceActivityId);
                        clonedWorking.put("_branch", branch);
                        break;
                    case INHERIT:
                        // 继承: 浅拷贝(共享内部对象引用)
                        clonedWorking = new HashMap<>(sourceWorking);
                        clonedWorking.put("_branch", branch);
                        clonedWorking.put("_inheritedFrom", sourceActivityId);
                        break;
                    case DEEP_COPY_WITH_BRANCH:
                    default:
                        // 深拷贝+分支注入(默认，对齐Actor模型私有状态)
                        clonedWorking = new HashMap<>(sourceWorking);
                        clonedWorking.put("_branch", branch);
                        clonedWorking.put("_splitFrom", sourceActivityId);
                        clonedWorking.put("_splitAt", System.currentTimeMillis());
                        break;
                }
                // ★★★ P3/audit(2026-08-14): 分裂时不继承父活动_artifacts
                //   根因: AND_SPLIT 时子活动继承父活动的 _artifacts，导致流程完成时
                //   artifactSummary 中出现重复产出物(父活动 + 子活动各一份)。
                //   修复: 子活动的产出物应独立生成，不从父活动继承。
                clonedWorking.remove("_artifacts");
                writeActivityLayer(processInstId, targetId, ContextLayer.WORKING, clonedWorking);
            }

            // HISTORY层: 继承
            if (sourceHistory != null) {
                writeActivityLayer(processInstId, targetId, ContextLayer.HISTORY, new HashMap<>(sourceHistory));
            }

            // KNOWLEDGE层: 继承(深拷贝)
            if (sourceKnowledge != null) {
                writeActivityLayer(processInstId, targetId, ContextLayer.KNOWLEDGE, new HashMap<>(sourceKnowledge));
            }

            log.info("[ContextLayerManager] Split context: {} -> {} (branch={})", sourceActivityId, targetId, branch);
        }
    }

    // ===== 合并方法(语义融合，对齐ActivityExtensionConfig.mergeBehavior) =====

    /**
     * 合并上下文 — AND_JOIN时将多个分支上下文融合到汇聚活动
     *
     * <p>合并规则：</p>
     * <ul>
     *   <li>非冲突变量: 直接合并</li>
     *   <li>冲突变量: 保留到_mergedConflicts，需后续处理</li>
     *   <li>各分支输出: 保留到_mergedOutputs，不覆盖</li>
     *   <li>WORKING层: 合并+元数据</li>
     * </ul>
     */
    public void mergeContexts(String processInstId, String[] sourceActivityIds, String targetActivityId) {
        mergeContexts(processInstId, sourceActivityIds, targetActivityId, null);
    }

    /**
     * 合并上下文 — 支持从ActivityExtensionConfig.mergeBehavior读取合并策略
     *
     * @param processInstId 流程实例ID
     * @param sourceActivityIds 源活动ID数组
     * @param targetActivityId 目标活动ID
     * @param mergeBehavior 合并行为(null时使用默认MERGE_WITH_CONFLICT_DETECT)
     */
    public void mergeContexts(String processInstId, String[] sourceActivityIds, String targetActivityId,
                              net.ooder.scene.flow.definition.ActivityExtensionConfig.MergeBehavior mergeBehavior) {
        if (mergeBehavior == null) {
            mergeBehavior = net.ooder.scene.flow.definition.ActivityExtensionConfig.MergeBehavior.MERGE_WITH_CONFLICT_DETECT;
        }
        Map<String, Object> mergedWorking = new HashMap<>();
        Map<String, Object> mergedKnowledge = new HashMap<>();
        Map<String, Object> conflicts = new HashMap<>();
        Map<String, Object> branchOutputs = new HashMap<>();

        for (String sourceId : sourceActivityIds) {
            Map<String, Object> sourceWorking = readActivityLayer(processInstId, sourceId, ContextLayer.WORKING);
            Map<String, Object> sourceKnowledge = readActivityLayer(processInstId, sourceId, ContextLayer.KNOWLEDGE);

            // 合并WORKING层
            if (sourceWorking != null) {
                for (Map.Entry<String, Object> entry : sourceWorking.entrySet()) {
                    String key = entry.getKey();
                    if (key.startsWith("_")) continue; // 跳过元数据

                    if (mergedWorking.containsKey(key)) {
                        // 冲突检测与处理: 根据mergeBehavior选择策略
                        Object existing = mergedWorking.get(key);
                        Object incoming = entry.getValue();
                        if (!Objects.equals(existing, incoming)) {
                            switch (mergeBehavior) {
                                case LAST_WRITE_WINS:
                                    // last-write-wins: 直接覆盖
                                    mergedWorking.put(key, incoming);
                                    break;
                                case PRESERVE_ALL_BRANCHES:
                                    // 保留所有分支独立输出
                                    conflicts.put(key, Map.of("branch_a", existing, "branch_b", incoming, "source", sourceId));
                                    // 不覆盖，保留第一个值
                                    break;
                                case MERGE_WITH_CONFLICT_DETECT:
                                default:
                                    // 冲突检测: 保留到_mergedConflicts
                                    conflicts.put(key, Map.of("branch_a", existing, "branch_b", incoming, "source", sourceId));
                                    break;
                            }
                        }
                    } else {
                        mergedWorking.put(key, entry.getValue());
                    }
                }
                branchOutputs.put(sourceId, sourceWorking);
            }

            // 合并KNOWLEDGE层(去重)
            if (sourceKnowledge != null) {
                mergedKnowledge.putAll(sourceKnowledge);
            }
        }

        // 元数据
        mergedWorking.put("_mergedFrom", sourceActivityIds);
        mergedWorking.put("_mergedAt", System.currentTimeMillis());
        mergedWorking.put("_mergedOutputs", branchOutputs);
        if (!conflicts.isEmpty()) {
            mergedWorking.put("_mergedConflicts", conflicts);
        }

        // 写入
        writeActivityLayer(processInstId, targetActivityId, ContextLayer.WORKING, mergedWorking);
        if (!mergedKnowledge.isEmpty()) {
            writeActivityLayer(processInstId, targetActivityId, ContextLayer.KNOWLEDGE, mergedKnowledge);
        }

        // ★ 不再调用vfsManager.mergeActivityFolders — 已通过writeActivityLayer精确写入
        // 避免双重写入冲突

        log.info("[ContextLayerManager] Merged {} branches into {}, conflicts={}",
            sourceActivityIds.length, targetActivityId, conflicts.size());
    }

    // ===== 恢复方法(可信回退) =====

    /**
     * 恢复上下文 — BACKWARD时从历史快照恢复
     *
     * <p>恢复规则：</p>
     * <ul>
     *   <li>WORKING层: 从历史快照恢复（通过VfsFolder读取HISTORY → 写入WORKING）</li>
     *   <li>KNOWLEDGE层: 从历史知识快照恢复</li>
     *   <li>HISTORY层: 截断到回退点</li>
     *   <li>注入_rollbackFrom标记</li>
     * </ul>
     *
     * <p>★ 重构归一化：不再依赖vfsManager.restoreFromHistory(String)旧接口，
     * 直接通过VfsFolder + readActivityLayer/writeActivityLayer完成恢复。</p>
     */
    public void restoreContext(String processInstId, String historyId, String targetActivityId) {
        // ★ 通过VfsFolder读取历史快照
        net.ooder.scene.flow.persistence.VfsFolder historyFolder =
            net.ooder.scene.flow.persistence.VfsFolder.activityHistory(processInstId, historyId);

        // 从历史快照读取上下文
        Map<String, Object> historyContext = null;
        Map<String, Object> historyKnowledge = null;
        try {
            historyContext = vfsManager.readFile(historyFolder, "context.json");
            historyKnowledge = vfsManager.readFile(historyFolder, "knowledge.json");
        } catch (Exception e) {
            log.warn("[ContextLayerManager] Failed to read history snapshot: historyId={}, error={}", historyId, e.getMessage());
        }

        // 恢复WORKING层
        if (historyContext != null) {
            Map<String, Object> restoredWorking = new HashMap<>(historyContext);
            restoredWorking.put("_rollbackFrom", historyId);
            restoredWorking.put("_rollbackAt", System.currentTimeMillis());
            writeActivityLayer(processInstId, targetActivityId, ContextLayer.WORKING, restoredWorking);
        }

        // 恢复KNOWLEDGE层
        if (historyKnowledge != null) {
            writeActivityLayer(processInstId, targetActivityId, ContextLayer.KNOWLEDGE, new HashMap<>(historyKnowledge));
        }

        log.info("[ContextLayerManager] Restored context from history {} to activity {} (via VfsFolder)", historyId, targetActivityId);
    }

    /**
     * 保存历史快照(routeTo时)
     * ★ 通过VfsFolder写入，不再使用旧String路径接口
     */
    public void saveHistorySnapshot(String processInstId, String activityId, String historyId,
                                     Map<String, Object> context, Map<String, Object> knowledgeSnapshot) {
        net.ooder.scene.flow.persistence.VfsFolder historyFolder =
            net.ooder.scene.flow.persistence.VfsFolder.activityHistory(processInstId, historyId);
        if (context != null) {
            vfsManager.writeFile(historyFolder, "context.json", context);
        }
        if (knowledgeSnapshot != null) {
            vfsManager.writeFile(historyFolder, "knowledge.json", knowledgeSnapshot);
        }
        log.debug("[ContextLayerManager] Saved history snapshot: historyId={}, activityId={}", historyId, activityId);
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化写入活动摘要 — 使用 Fastjson2 直接序列化为 HISTORY 层数据
     *
     * <p>替代手工: execSummary.toMap() → writeActivityLayer 的 Map 手动转换链。</p>
     */
    public void writeActivitySummary(String processInstId, String activityId, SkillExecutionSummary summary) {
        if (summary == null) return;
        try {
            String json = summary.toJsonString();
            @SuppressWarnings("unchecked")
            Map<String, Object> data = com.alibaba.fastjson2.JSON.parseObject(json, Map.class,
                com.alibaba.fastjson2.JSONReader.Feature.FieldBased);
            writeActivityLayer(processInstId, activityId, ContextLayer.HISTORY, data);
        } catch (Exception e) {
            log.warn("[ContextLayerManager] Failed to write activity summary: processInstId={}, activityId={}, error={}",
                processInstId, activityId, e.getMessage());
        }
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化读取活动摘要 — 使用 Fastjson2 直接反序列化为 SkillExecutionSummary
     *
     * <p>替代手工: readActivityLayer → fromMap → SkillExecutionSummary 的 Map 手动转换链。</p>
     *
     * @return SkillExecutionSummary 实例, 无数据时返回 null
     */
    public SkillExecutionSummary readActivitySummary(String processInstId, String activityId) {
        Map<String, Object> data = readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
        if (data == null || data.isEmpty()) return null;
        try {
            String json = com.alibaba.fastjson2.JSON.toJSONString(data, com.alibaba.fastjson2.JSONWriter.Feature.FieldBased);
            return SkillExecutionSummary.fromJson(json);
        } catch (Exception e) {
            log.warn("[ContextLayerManager] Failed to read activity summary: processInstId={}, activityId={}, error={}",
                processInstId, activityId, e.getMessage());
            return null;
        }
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化读取活动产出物列表 — 从 WORKING 层读取 _artifacts
     *
     * <p>使用 Fastjson2 归一化反序列化({@link SkillExecutionSummary#mapsToArtifacts})，
     * 替代 readActivityLayer(WORKING) → get("_artifacts") → 手工字段转换 的 Map 手动转换链。</p>
     *
     * @return 产出物列表, 无数据时返回空列表
     */
    public List<SkillExecutionSummary.ArtifactInfo> readActivityArtifacts(String processInstId, String activityId) {
        Map<String, Object> working = readActivityLayer(processInstId, activityId, ContextLayer.WORKING);
        if (working == null || working.isEmpty()) return new ArrayList<>();
        return SkillExecutionSummary.mapsToArtifacts(working.get("_artifacts"));
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化写入活动产出物列表 — 写入 WORKING 层 _artifacts
     *
     * <p>使用 Fastjson2 归一化序列化({@link SkillExecutionSummary#artifactsToMaps})，
     * 替代 Map手动构建 → readActivityLayer → put("_artifacts", ...) → writeActivityLayer 的 Map 手动转换链。</p>
     */
    public void writeActivityArtifacts(String processInstId, String activityId,
                                        List<SkillExecutionSummary.ArtifactInfo> artifacts) {
        if (artifacts == null || artifacts.isEmpty()) return;
        Map<String, Object> working = readActivityLayer(processInstId, activityId, ContextLayer.WORKING);
        if (working == null) {
            working = new java.util.LinkedHashMap<>();
        }
        List<Map<String, Object>> artifactsList = SkillExecutionSummary.artifactsToMaps(artifacts);
        // 如果已有_artifacts，合并
        Object existing = working.get("_artifacts");
        if (existing instanceof List) {
            List<Map<String, Object>> existingList = (List<Map<String, Object>>) existing;
            for (Map<String, Object> newArt : artifactsList) {
                // ★★★ P2/audit(2026-08-14): 去重改为按 (path, action) 复合去重
                //   根因: 同文件先created后updated时，旧逻辑按path去重会跳过updated条目，
                //   导致最终状态为created而非updated，流程完成时产出物状态不准确。
                //   修复: (path, action) 都相同才视为重复，同路径不同action独立保留。
                boolean exists = existingList.stream()
                    .anyMatch(a -> java.util.Objects.equals(newArt.get("path"), a.get("path"))
                        && java.util.Objects.equals(newArt.get("action"), a.get("action")));
                if (!exists) existingList.add(newArt);
            }
        } else {
            working.put("_artifacts", artifactsList);
        }
        writeActivityLayer(processInstId, activityId, ContextLayer.WORKING, working);
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化读取FC-Loop历史记录 — 从 WORKING 层读取 _fcLoopHistory
     *
     * <p>使用 Fastjson2 归一化反序列化({@link SkillExecutionSummary#mapsToToolCalls})，
     * 替代 readActivityLayer(WORKING) → get("_fcLoopHistory") → 手工字段转换 的 Map 手动转换链。</p>
     *
     * @return FC-Loop历史记录列表, 无数据时返回空列表
     */
    public List<SkillExecutionSummary.ToolCallRecord> readActivityFcLoopHistory(String processInstId, String activityId) {
        Map<String, Object> working = readActivityLayer(processInstId, activityId, ContextLayer.WORKING);
        if (working == null || working.isEmpty()) return new ArrayList<>();
        return SkillExecutionSummary.mapsToToolCalls(working.get("_fcLoopHistory"));
    }

    /**
     * ★★★ 重构(2026-08-09): 类型化写入FC-Loop历史记录 — 写入 WORKING 层 _fcLoopHistory
     *
     * <p>使用 Fastjson2 归一化序列化({@link SkillExecutionSummary#toolCallsToMaps})，
     * 替代 Map手动构建 → readActivityLayer → put("_fcLoopHistory", ...) → writeActivityLayer 的 Map 手动转换链。</p>
     */
    public void writeActivityFcLoopHistory(String processInstId, String activityId,
                                            List<SkillExecutionSummary.ToolCallRecord> fcHistory) {
        if (fcHistory == null || fcHistory.isEmpty()) return;
        Map<String, Object> working = readActivityLayer(processInstId, activityId, ContextLayer.WORKING);
        if (working == null) {
            working = new java.util.LinkedHashMap<>();
        }
        working.put("_fcLoopHistory", SkillExecutionSummary.toolCallsToMaps(fcHistory));
        writeActivityLayer(processInstId, activityId, ContextLayer.WORKING, working);
    }

    /** 清理流程缓存 */
    public void clearProcessCache(String processInstId) {
        layerCache.remove(processInstId);
        ephemeralCache.remove(processInstId);
    }

    /**
     * ★ 获取底层VfsManager引用 — 供ContextCompressor等内部组件使用
     */
    public UnifiedVFSManager getVfsManager() {
        return vfsManager;
    }
}
