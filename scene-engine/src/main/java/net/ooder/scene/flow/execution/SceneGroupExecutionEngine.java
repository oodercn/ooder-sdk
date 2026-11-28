package net.ooder.scene.flow.execution;

import net.ooder.scene.bridge.SceneGroupBridge;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.LlmSource;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.VfsFlowDefinitionLoader;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.group.SceneGroupEvent;
import net.ooder.scene.group.SceneGroupManager;
import net.ooder.scene.llm.config.SceneLlmConfigInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 场景组执行引擎 — 桥接SkillFlowEngine和SceneGroup的执行模型。
 *
 * <p>核心职责：</p>
 * <ul>
 *   <li>TASK(taskMode=SCENE_GROUP) 的执行入口</li>
 *   <li>SG上下文注入: 流程上下文 → SG.businessContext</li>
 *   <li>SG自驱动执行: 激活SG, 等待SG完成交付</li>
 *   <li>SG产出回写: SceneGroupOutput → processInst.context</li>
 *   <li>SG生命周期VFS存储: 定义/运行状况/运行历程</li>
 * </ul>
 *
 * <h3>SG vs SUBPROCESS 关键区别：</h3>
 * <ul>
 *   <li>流程不可调度SG内部节点</li>
 *   <li>SG内HUMAN不阻断外部流程推进</li>
 *   <li>SG独立管理快照/进度/任务调度</li>
 *   <li>SG自驱动完成交付后整体返回</li>
 * </ul>
 *
 * @author Ooder Team
 * @version 4.0
 */
@Component
public class SceneGroupExecutionEngine {

    private static final Logger log = LoggerFactory.getLogger(SceneGroupExecutionEngine.class);

    @Autowired(required = false)
    private SceneGroupManager sceneGroupManager;

    @Autowired(required = false)
    private SceneGroupBridge sceneGroupBridge;

    @Autowired(required = false)
    private ContextLayerManager contextLayerManager;

    /** ★ Phase 4: VFS属性索引 — 场景组路径索引写入 */
    @Autowired(required = false)
    private net.ooder.scene.flow.persistence.VfsAttributeIndex vfsAttributeIndex;

    /**
     * ★ Phase B: VFS 流程定义加载器 — 用于运行时加载场景模板活动（如 rad-scene）
     */
    @Autowired(required = false)
    private VfsFlowDefinitionLoader vfsFlowDefinitionLoader;

    /**
     * 执行场景组任务 — SUBPROCESS+activitysSet 的核心入口。
     *
     * <p>★ v4：原 TASK(taskMode=SCENE_GROUP) 入口已随 TaskMode 枚举移除，场景组统一由
     * SUBPROCESS+embeddedActivities (activitysSet) 承载，sceneGroupId 取自
     * actDef.getActivitysSetSceneGroupId()。</p>
     *
     * @param processInst 流程实例
     * @param activityInst 活动实例
     * @param actDef 活动定义（SUBPROCESS+activitysSet）
     * @return SG输出契约
     */
    public SceneGroupOutput executeSceneGroup(ProcessInstance processInst,
                                               ActivityInstance activityInst,
                                               ActivityDefinition actDef) {
        // ★ v4: 场景组统一由 SUBPROCESS+activitysSet 承载（原 TASK(SCENE_GROUP) 入口已移除）
        String sceneGroupId = actDef.getActivitysSetSceneGroupId();
        String processInstId = processInst.getInstanceId();
        String activityId = actDef.getActivityId();

        log.info("[SceneGroupExecutionEngine] 启动SG执行(activitysSet): sgId={}, piId={}, aiId={}",
                sceneGroupId, processInstId, activityId);

        long startTime = System.currentTimeMillis();

        try {
            // 1. 获取或创建SG实例（★ Phase B: 内部加载 rad-scene 模板活动副本）
            SceneGroup sg = getOrCreateSceneGroup(sceneGroupId, actDef);
            if (sg == null) {
                return buildFailedOutput(sceneGroupId, processInstId, activityId,
                        "SceneGroup not found: " + sceneGroupId, startTime);
            }

            // 2. ★ Phase A: 解析 LLM 来源（SG_OWN / PROCESS_FALLBACK），驱动后续合并规则
            LlmSource llmSource = resolveLlmSource(actDef, sg);

            // 3. ★ Phase A: 注入上下文（按 LlmSource 分派合并优先级 + 默认 llmMode 注入）
            injectContext(sg, processInst, actDef, llmSource);

            // 4. ★ Phase A: 应用 LLM 配置（按 LlmSource 区分 cache 路径）
            applyLlmConfigFromSg(sg, processInst, activityId, actDef, llmSource);

            // 5. 激活SG
            sg.activate();

            // 6. SG开始自驱动执行 — 在实际实现中, 这里通过SceneGroupBridge触发SG内部执行
            // 当前为同步模型, 实际SG可能异步执行
            SceneGroupOutput output = waitForSgCompletion(sg, processInst, activityInst, actDef);

            // 7. 产出回写: SceneGroupOutput → processInst.context
            writeOutputToProcess(output, processInst, activityId);

            long durationMs = System.currentTimeMillis() - startTime;
            output.setDurationMs(durationMs);

            log.info("[SceneGroupExecutionEngine] SG执行完成: sgId={}, status={}, duration={}ms",
                    sceneGroupId, output.getTaskStatus(), durationMs);

            return output;

        } catch (Exception e) {
            log.error("[SceneGroupExecutionEngine] SG执行异常: sgId={}, error={}",
                    sceneGroupId, e.getMessage(), e);
            return buildFailedOutput(sceneGroupId, processInstId, activityId,
                    e.getMessage(), startTime);
        }
    }

    /**
     * 获取SG当前状态 — 供流程通过agent-task VFS读取
     */
    public Map<String, Object> getSceneGroupStatus(String sceneGroupId) {
        if (sceneGroupManager == null) return new HashMap<>();
        SceneGroup sg = sceneGroupManager.getSceneGroup(sceneGroupId);
        if (sg == null) return new HashMap<>();

        Map<String, Object> status = new HashMap<>();
        status.put("sceneGroupId", sg.getSceneGroupId());
        status.put("status", sg.getStatus().name());
        status.put("taskStatus", sg.getTaskStatus());
        status.put("taskSummary", sg.getTaskSummary());
        status.put("participantCount", sg.getParticipantCount());
        status.put("capabilityBindingCount", sg.getCapabilityBindingCount());
        status.put("lastUpdateTime", sg.getLastUpdateTime().toString());
        return status;
    }

    // ===== 内部方法 =====

    private SceneGroup getOrCreateSceneGroup(String sceneGroupId, ActivityDefinition actDef) {
        if (sceneGroupManager == null) {
            log.warn("[SceneGroupExecutionEngine] SceneGroupManager未注入, 无法创建SG");
            return null;
        }

        SceneGroup sg = sceneGroupManager.getSceneGroup(sceneGroupId);
        if (sg != null) {
            return sg;
        }

        // 创建新SG
        sg = sceneGroupManager.createSceneGroup(
                sceneGroupId,
                actDef.getActivitysSetSceneGroupId(),
                "system",
                SceneGroup.CreatorType.SYSTEM
        );

        // 设置SG配置
        sg.setName(actDef.getDisplayName());
        sg.setDescription(actDef.getDescription());
        sg.setProcessDefId(actDef.getSwimLaneId());

        // ★ Phase B: 以场景 process-def 为模板加载活动副本到 SG.config
        List<ActivityDefinition> templateActivities = loadSceneTemplateActivities(sceneGroupId);
        if (!templateActivities.isEmpty()) {
            sg.setConfig("templateActivities", templateActivities);
            sg.setConfig("templateSource", sceneGroupId + "-scene");
            log.info("[SceneGroupExecutionEngine] SG模板活动加载: sgId={}, activities={}",
                    sceneGroupId, templateActivities.size());
        }

        return sg;
    }

    /**
     * ★ Phase A1: 解析 LLM 来源 — 决定上下文合并优先级与 cache 规则
     *
     * <p>优先级规则（v4：原 TASK(SCENE_GROUP) 模式已随 TaskMode 移除，场景组统一由 SUBPROCESS+activitysSet 承载）：</p>
     * <ol>
     *   <li>SUBPROCESS+activitysSet 模式：直接读 actDef.activitysSetLlmSource（SG_OWN / PROCESS_FALLBACK）</li>
     *   <li>非 activitysSet 活动：默认 PROCESS_FALLBACK</li>
     * </ol>
     */
    private LlmSource resolveLlmSource(ActivityDefinition actDef, SceneGroup sg) {
        // ★ v4: activitysSet(SUBPROCESS 承载场景组) 模式读取 activitysSetLlmSource 字段
        if (actDef.isActivitysSet()) {
            LlmSource explicit = actDef.getActivitysSetLlmSource();
            return explicit != null ? explicit : LlmSource.SG_OWN;
        }
        // 原 TASK(SCENE_GROUP) 模式已随 TaskMode 枚举移除——非 activitysSet 活动默认走流程级配置
        return LlmSource.PROCESS_FALLBACK;
    }

    /**
     * ★ Phase A2: 注入上下文 — 按 LlmSource 分派合并优先级
     *
     * <p>Cache 规则：</p>
     * <ul>
     *   <li>SG_OWN: SG-Context 优先 + 追加流程 Context（流程键不覆盖 SG 已有键）</li>
     *   <li>PROCESS_FALLBACK: 流程 Context 优先 + 最佳 SG Context（SG 键不覆盖流程已有键），同时注入流程 llmMode 作为降级</li>
     * </ul>
     * <p>活动级 sceneGroupContextInjection / activitysSetContextInjection 始终最后写入（最高优先级）</p>
     */
    private void injectContext(SceneGroup sg, ProcessInstance processInst,
                               ActivityDefinition actDef, LlmSource llmSource) {
        Map<String, Object> processContext = contextLayerManager != null
                ? contextLayerManager.readLayer(processInst.getInstanceId(), ContextLayer.PROCESS)
                : new HashMap<>();

        // 流程级 llmMode 默认值（用于 PROCESS_FALLBACK 降级路径）
        Object flowLlmMode = processInst.getContext() != null
                ? processInst.getContext().get("_llmMode") : null;
        if (flowLlmMode == null) {
            flowLlmMode = ActivityDefinition.LlmMode.SINGLE.getCode();
        }

        Map<String, Object> sgCtx = extractSgBusinessContext(sg);
        Map<String, Object> merged = new HashMap<>();

        if (llmSource == LlmSource.SG_OWN) {
            // SG-Context 优先 + 追加流程 Context（流程键不覆盖 SG 已有键）
            merged.putAll(sgCtx);
            for (Map.Entry<String, Object> e : processContext.entrySet()) {
                merged.putIfAbsent(e.getKey(), e.getValue());
            }
        } else {
            // PROCESS_FALLBACK: 流程 Context 优先 + 最佳 SG Context（SG 键不覆盖流程已有键）
            merged.putAll(processContext);
            for (Map.Entry<String, Object> e : sgCtx.entrySet()) {
                merged.putIfAbsent(e.getKey(), e.getValue());
            }
            // 注入流程 llmMode 作为降级（供 SG 内部 LLM 调用读取）
            merged.put("_llmMode", flowLlmMode);
        }

        // 活动级注入（最高优先级，覆盖同名键）— v4: 统一读 activitysSetContextInjection
        Map<String, Object> injection = actDef.getActivitysSetContextInjection();
        if (injection != null && !injection.isEmpty()) {
            merged.putAll(injection);
        }

        // 写回 SG.businessContext
        for (Map.Entry<String, Object> e : merged.entrySet()) {
            sg.setConfig("businessContext." + e.getKey(), e.getValue());
        }
        // 同时保留 process.* 子命名空间供 SG 内部访问
        for (Map.Entry<String, Object> e : processContext.entrySet()) {
            sg.setConfig("businessContext.process." + e.getKey(), e.getValue());
        }

        log.info("[SceneGroupExecutionEngine] 上下文合并: sgId={}, llmSource={}, mergedKeys={}",
                sg.getSceneGroupId(), llmSource, merged.size());
    }

    /**
     * 提取 SG 自身的 businessContext（排除 businessContext.process.* 子命名空间）
     */
    private Map<String, Object> extractSgBusinessContext(SceneGroup sg) {
        Map<String, Object> result = new HashMap<>();
        Map<String, Object> sgConfig = sg.getAllConfig();
        if (sgConfig != null) {
            for (Map.Entry<String, Object> e : sgConfig.entrySet()) {
                if (e.getKey().startsWith("businessContext.")
                        && !e.getKey().startsWith("businessContext.process.")) {
                    result.put(e.getKey().substring("businessContext.".length()), e.getValue());
                }
            }
        }
        return result;
    }

    /**
     * ★ Phase A3: 应用 LLM 配置 — 按 LlmSource 区分 cache 路径
     *
     * <ul>
     *   <li>SG_OWN: 将 config.sgLlmConfig 应用到 WORKING 层（覆盖流程 LLM），同步到 sg.llmConfig 供 SG 内部 cache</li>
     *   <li>PROCESS_FALLBACK: 不覆盖 WORKING 层，但把流程 LLM 配置缓存到 sg.llmConfig（供 SG 内部 LLM 调用复用流程 cache key）</li>
     * </ul>
     */
    private void applyLlmConfigFromSg(SceneGroup sg, ProcessInstance processInst,
                                       String activityId, ActivityDefinition actDef, LlmSource llmSource) {
        if (contextLayerManager == null) return;
        Map<String, Object> working = contextLayerManager.readActivityLayer(
                processInst.getInstanceId(), activityId, ContextLayer.WORKING);

        if (llmSource == LlmSource.SG_OWN) {
            // 应用 SG LLM 配置（覆盖流程）
            Object sgLlmRaw = actDef.getConfig() != null ? actDef.getConfig().get("sgLlmConfig") : null;
            if (sgLlmRaw instanceof Map) {
                Map<?, ?> sgLlm = (Map<?, ?>) sgLlmRaw;
                working.put("llmProvider", sgLlm.get("provider"));
                working.put("llmModel", sgLlm.get("model"));
                working.put("llmTemperature", sgLlm.get("temperature"));
                working.put("llmMaxTokens", sgLlm.get("maxTokens"));
                // 同步到 sg.llmConfig Map 供 SG 内部 cache
                @SuppressWarnings("unchecked")
                Map<String, Object> sgLlmMap = (Map<String, Object>) sgLlmRaw;
                sg.getLlmConfig().putAll(sgLlmMap);
            }
        } else {
            // PROCESS_FALLBACK: 缓存流程 LLM 配置到 sg.llmConfig（不覆盖 WORKING 层）
            Map<String, Object> processCtx = contextLayerManager.readLayer(
                    processInst.getInstanceId(), ContextLayer.PROCESS);
            Object flowProvider = processCtx.get("llmProvider");
            Object flowModel = processCtx.get("llmModel");
            if (flowProvider != null) sg.getLlmConfig().put("provider", flowProvider);
            if (flowModel != null) sg.getLlmConfig().put("model", flowModel);
            // 同时把流程级 _llmMode 注入 SG.llmConfig 供 SG 内部读取
            Object flowLlmMode = processInst.getContext() != null
                    ? processInst.getContext().get("_llmMode") : null;
            if (flowLlmMode != null) sg.getLlmConfig().put("llmMode", flowLlmMode);
        }

        contextLayerManager.writeActivityLayer(
                processInst.getInstanceId(), activityId, ContextLayer.WORKING, working);

        log.info("[SceneGroupExecutionEngine] LLM配置应用: sgId={}, llmSource={}",
                sg.getSceneGroupId(), llmSource);
    }

    /**
     * ★ 2026-08-12 重构: 场景模板活动加载 — 由于 rad-scene 已废弃并删除，
     * 改为从 architect-pipeline 的 embeddedActivities 加载模板。
     * 若无法加载则返回空列表（SG 模板从简）。
     */
    private List<ActivityDefinition> loadSceneTemplateActivities(String sceneGroupId) {
        if (vfsFlowDefinitionLoader == null) {
            log.warn("[SceneGroupExecutionEngine] VfsFlowDefinitionLoader未注入, 跳过模板加载");
            return Collections.emptyList();
        }
        // ★ 2026-08-12: rad-scene 已废弃删除，改用 architect-pipeline 作为模板源
        String templateDefId = "architect-pipeline";
        try {
            ProcessDefinition templateDef = vfsFlowDefinitionLoader.loadDefinition(templateDefId);
            if (templateDef == null) {
                log.warn("[SceneGroupExecutionEngine] 模板流程未找到: {}", templateDefId);
                return Collections.emptyList();
            }
            List<ActivityDefinition> activities = templateDef.getAllActivities();
            List<ActivityDefinition> copy = new ArrayList<>();
            for (ActivityDefinition act : activities) {
                copy.add(deepCopyActivity(act));
            }
            log.info("[SceneGroupExecutionEngine] 模板活动加载成功: defId={}, count={}",
                    templateDefId, copy.size());
            return copy;
        } catch (Exception e) {
            log.error("[SceneGroupExecutionEngine] 加载SG模板失败: defId={}", templateDefId, e);
            return Collections.emptyList();
        }
    }

    /**
     * ★ Phase B2: 深拷贝 ActivityDefinition — 通过 builder 重建避免引用共享
     */
    private ActivityDefinition deepCopyActivity(ActivityDefinition src) {
        ActivityDefinition copy = ActivityDefinition.builder()
                .activityId(src.getActivityId())
                .displayName(src.getDisplayName())
                .description(src.getDescription())
                .type(src.getType())
                .swimLaneId(src.getSwimLaneId())
                .order(src.getOrder())
                .skillId(src.getSkillId())
                .joinMode(src.getJoinMode())
                .splitMode(src.getSplitMode())
                .noMatchPolicy(src.getNoMatchPolicy())
                .requiredInputs(src.getRequiredInputs())
                .producedOutputs(src.getProducedOutputs())
                .humanConfirmRequired(src.isHumanConfirmRequired())
                .config(src.getConfig() != null ? new HashMap<>(src.getConfig()) : new HashMap<>())
                .enabled(src.isEnabled())
                .displayAnnotation(src.getDisplayAnnotation() != null
                        ? new HashMap<>(src.getDisplayAnnotation()) : new HashMap<>())
                .llmMode(src.getLlmMode())
                .humanMode(src.getHumanMode())
                .eventMergeMode(src.getEventMergeMode())
                .build();
        // 拷贝新字段（Phase C）
        if (src.getEmbeddedActivities() != null && !src.getEmbeddedActivities().isEmpty()) {
            List<ActivityDefinition> embeddedCopy = new ArrayList<>();
            for (ActivityDefinition emb : src.getEmbeddedActivities()) {
                embeddedCopy.add(deepCopyActivity(emb));
            }
            copy.setEmbeddedActivities(embeddedCopy);
        }
        copy.setActivitysSetSceneGroupId(src.getActivitysSetSceneGroupId());
        if (src.getActivitysSetContextInjection() != null) {
            copy.setActivitysSetContextInjection(new HashMap<>(src.getActivitysSetContextInjection()));
        }
        copy.setActivitysSetLlmSource(src.getActivitysSetLlmSource());
        return copy;
    }

    /**
     * ★★★ SG内HUMAN策略枚举 — 决定SG内部HUMAN节点的处理方式
     *
     * <p>核心原则(对齐workflow-concept-alignment.md B-06):
     * SG内HUMAN仅驱动场景演变，不阻断父流程推进。
     * 外部流程只感知SG整体交付状态，不感知SG内部HUMAN细节。</p>
     */
    public enum SgHumanStrategy {
        /** 自动处理 — 简单HUMAN自动处理(使用默认值/自动确认)，不暂停SG */
        AUTO_HANDLE,
        /** 场景驱动 — 由场景演变驱动HUMAN操作(SG内部逻辑决定) */
        SCENE_DRIVE,
        /** 关键决策点暂停SG — SG内部PAUSED，不影响外部流程 */
        CRITICAL_PAUSE
    }

    /**
     * ★★★ 等待SG完成交付 — 策略驱动实现(对齐Phase B-1)
     *
     * <p>SG内HUMAN处理策略：</p>
     * <ul>
     *   <li>AUTO_HANDLE: 简单HUMAN自动处理，不暂停SG</li>
     *   <li>SCENE_DRIVE: 由场景演变驱动HUMAN操作</li>
     *   <li>CRITICAL_PAUSE: 仅关键决策点暂停SG(SG内部PAUSED，外部流程不感知)</li>
     * </ul>
     *
     * <p>关键: 无论SG内部HUMAN如何处理，外部流程只感知SG整体交付状态。
     * 这是SG与SUBPROCESS的核心区别 — SUBPROCESS的HUMAN会阻断父流程，
     * SG的HUMAN仅驱动场景演变。</p>
     */
    private SceneGroupOutput waitForSgCompletion(SceneGroup sg, ProcessInstance processInst,
                                                  ActivityInstance activityInst, ActivityDefinition actDef) {
        // 1. 解析SG内HUMAN处理策略
        SgHumanStrategy strategy = resolveSgHumanStrategy(actDef);
        log.info("[SceneGroupExecutionEngine] SG内HUMAN策略: sgId={}, strategy={}",
                sg.getSceneGroupId(), strategy);

        // 2. 记录SG激活事件 — 使用SceneGroupEvent标准构造
        sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                actDef.getActivityId(), "SG_ACTIVATED: strategy=" + strategy.name()));

        // 3. 按策略执行SG内部流程 — 关键: SG内部HUMAN处理不传播PAUSED到父流程
        switch (strategy) {
            case AUTO_HANDLE:
            case SCENE_DRIVE:
            case CRITICAL_PAUSE:
                // 三种策略统一调用 handleSgInternalHuman，内部按策略分派
                handleSgInternalHuman(sg, actDef, strategy);
                break;
        }

        // 4. 构建SG输出契约
        SceneGroupOutput output = SceneGroupOutput.builder()
                .sceneGroupId(sg.getSceneGroupId())
                .processInstId(processInst.getInstanceId())
                .activityId(actDef.getActivityId())
                .build();

        // 读取SG产出
        String taskStatus = sg.getTaskStatus();
        output.setTaskStatus(taskStatus != null ?
                SceneGroupOutput.TaskStatus.valueOf(taskStatus.toUpperCase()) :
                SceneGroupOutput.TaskStatus.COMPLETED);

        output.setTaskSummary(sg.getTaskSummary());

        // SG上下文变更 — 从SG.config中读取businessContext前缀的键
        Map<String, Object> sgContext = new HashMap<>();
        Map<String, Object> sgConfig = sg.getAllConfig();
        if (sgConfig != null) {
            for (Map.Entry<String, Object> entry : sgConfig.entrySet()) {
                if (entry.getKey().startsWith("businessContext.")) {
                    sgContext.put(entry.getKey().substring("businessContext.".length()), entry.getValue());
                }
            }
        }
        output.setContextUpdates(sgContext);

        // 运行历程 — 包含SG内部HUMAN处理记录
        List<SceneGroupEvent> auditLog = sg.getEventLog(100);
        output.setAuditLog(auditLog);

        // 5. SG完成事件
        sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                actDef.getActivityId(), "SG_COMPLETED: status=" + output.getTaskStatus().getCode()));

        return output;
    }

    /**
     * ★★★ SG内部HUMAN处理 — 不阻断外部流程(对齐Phase B-2)
     *
     * <p>与流程级HUMAN的核心区别：</p>
     * <ul>
     *   <li>流程级HUMAN → PAUSED → 阻断父流程 → 等待外部操作</li>
     *   <li>SG内HUMAN → SG内部处理 → 不影响外部流程 → 仅记录auditLog</li>
     * </ul>
     *
     * <p>关键实现：不调用 instance.setStatus(PAUSED) 或 processInst PAUSED，
     * 仅在SG自身的auditLog中记录HUMAN处理过程。</p>
     */
    private void handleSgInternalHuman(SceneGroup sg, ActivityDefinition actDef, SgHumanStrategy strategy) {
        // 记录到SG审计日志 — 不传播到父流程
        sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                actDef.getActivityId(), "SG_HUMAN_STRATEGY: " + strategy.name()));

        switch (strategy) {
            case AUTO_HANDLE:
                // 自动处理 — 简单HUMAN自动确认/使用默认值
                sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                        actDef.getActivityId(),
                        "HUMAN_AUTO: auto_confirmed, humanMode=" + (actDef.getHumanMode() != null ?
                                actDef.getHumanMode().name() : "CONFIRM")));
                log.debug("[SceneGroupExecutionEngine] SG内HUMAN自动处理: sgId={}, activity={}",
                        sg.getSceneGroupId(), actDef.getActivityId());
                break;

            case SCENE_DRIVE:
                // 场景驱动 — 等待SG内部逻辑决定HUMAN操作
                sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                        actDef.getActivityId(), "HUMAN_SCENE: scene_driven"));
                log.debug("[SceneGroupExecutionEngine] SG内HUMAN场景驱动: sgId={}, activity={}",
                        sg.getSceneGroupId(), actDef.getActivityId());
                break;

            case CRITICAL_PAUSE:
                // SG内部暂停(不影响外部流程) — 关键: 不设置instance PAUSED状态
                sg.addEvent(new SceneGroupEvent(sg.getSceneGroupId(), SceneGroupEvent.Type.STATUS_CHANGED,
                        actDef.getActivityId(),
                        "HUMAN_INTERNAL_PAUSE: internal_paused, external_flow_not_affected"));
                log.debug("[SceneGroupExecutionEngine] SG内HUMAN关键决策点暂停(SG内部): sgId={}, activity={}",
                        sg.getSceneGroupId(), actDef.getActivityId());
                // ★ 关键: 此处不设置 instance PAUSED 状态，不传播到父流程
                break;
        }
    }

    /**
     * 解析SG内HUMAN处理策略
     *
     * <p>策略来源(优先级从高到低)：</p>
     * <ol>
     *   <li>ActivityDefinition.config.sgHumanStrategy</li>
     *   <li>ActivityDefinition.config.humanStrategy</li>
     *   <li>默认策略: AUTO_HANDLE</li>
     * </ol>
     */
    private SgHumanStrategy resolveSgHumanStrategy(ActivityDefinition actDef) {
        if (actDef == null || actDef.getConfig() == null) {
            return SgHumanStrategy.AUTO_HANDLE;
        }
        Object strategyObj = actDef.getConfig().get("sgHumanStrategy");
        if (strategyObj == null) {
            strategyObj = actDef.getConfig().get("humanStrategy");
        }
        if (strategyObj != null) {
            try {
                return SgHumanStrategy.valueOf(strategyObj.toString().toUpperCase());
            } catch (IllegalArgumentException e) {
                log.warn("[SceneGroupExecutionEngine] 未知SG HUMAN策略: {}, 使用默认AUTO_HANDLE", strategyObj);
            }
        }
        return SgHumanStrategy.AUTO_HANDLE;
    }

    private void writeOutputToProcess(SceneGroupOutput output, ProcessInstance processInst, String activityId) {
        if (contextLayerManager == null) return;

        String piId = processInst.getInstanceId();

        // 写入WORKING层: SG产出物
        Map<String, Object> working = contextLayerManager.readActivityLayer(piId, activityId, ContextLayer.WORKING);
        working.put("sgOutput.status", output.getTaskStatus().getCode());
        working.put("sgOutput.summary", output.getTaskSummary());
        working.put("sgOutput.artifacts", output.getArtifacts());
        working.put("sgOutput.deliverables", output.getPhaseDeliverables());
        contextLayerManager.writeActivityLayer(piId, activityId, ContextLayer.WORKING, working);

        // 写入PROCESS层: SG上下文变更
        if (output.getContextUpdates() != null && !output.getContextUpdates().isEmpty()) {
            Map<String, Object> processCtx = contextLayerManager.readLayer(piId, ContextLayer.PROCESS);
            for (Map.Entry<String, Object> entry : output.getContextUpdates().entrySet()) {
                processCtx.put("sg." + output.getSceneGroupId() + "." + entry.getKey(), entry.getValue());
            }
            contextLayerManager.writeLayer(piId, ContextLayer.PROCESS, processCtx);
        }

        log.debug("[SceneGroupExecutionEngine] 产出回写完成: piId={}, sgId={}", piId, output.getSceneGroupId());

        // ★ Phase 4: 场景组完成后写入VFS属性索引（场景组路径）
        if (vfsAttributeIndex != null) {
            try {
                vfsAttributeIndex.saveAttribute(piId,
                    "vfsSceneGroup_" + output.getSceneGroupId(),
                    VfsFolder.sceneGroup(piId, activityId, output.getSceneGroupId()).getPath());
            } catch (Exception e) {
                log.debug("[SceneGroupExecutionEngine] VFS属性索引写入失败(非致命): {}", e.getMessage());
            }
        }
    }

    private SceneGroupOutput buildFailedOutput(String sceneGroupId, String processInstId,
                                                String activityId, String error, long startTime) {
        return SceneGroupOutput.builder()
                .sceneGroupId(sceneGroupId)
                .processInstId(processInstId)
                .activityId(activityId)
                .taskStatus(SceneGroupOutput.TaskStatus.FAILED)
                .taskSummary("SG执行失败: " + error)
                .durationMs(System.currentTimeMillis() - startTime)
                .build();
    }
}
