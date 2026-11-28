package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SkillExecutionSummary;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.KnowledgeFlywheel;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行摘要写入器 — 阶段4重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担"活动执行摘要"的构建与持久化职责：每个活动完成后调用
 * {@link #writeExecutionSummary} 写入结构化 {@link SkillExecutionSummary} 到 HISTORY 层，
 * 供 SSE flow_step 和本地 taskSummary 消费。</p>
 *
 * <p><b>抽取的方法</b>：</p>
 * <ul>
 *   <li>{@link #writeExecutionSummary} — 主入口（~190 LOC），构建摘要并写入 HISTORY 层</li>
 *   <li>{@link #collectKnowledgeCalls} — 私有辅助，读取活动相关的知识层调用记录</li>
 *   <li>{@link #addKnowledgeCallRecord} — 私有辅助，将单个知识层 Map 转换为 KnowledgeCallRecord</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>原 {@code writeExecutionSummary} 在 SkillFlowEngine 中为 private，7 处内部调用点（executeActivity
 *       finally 块、resumeActivity、continueExecution 等）。抽取后由 SkillFlowEngine 委托调用。</li>
 *   <li>SUBPROCESS 活动的合并逻辑（保留 mergeChildProcessHistoryToParent 已写入的数据）保留在本方法中，
 *       依赖 {@link HistoryMergeService#mergeChildProcessHistoryToParent} 在本方法之前先行写入。</li>
 *   <li>依赖 {@link ContextLayerManager} 与 {@link UnifiedVFSManager} 通过 @Autowired 注入，
 *       避免对 SkillFlowEngine 的反向依赖。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 */
@Component
public class ExecutionSummaryWriter {

    private static final Logger log = LoggerFactory.getLogger(ExecutionSummaryWriter.class);

    @Autowired
    private ContextLayerManager contextLayerManager;

    @Autowired
    private UnifiedVFSManager vfsManager;

    /**
     * ★ 写入技能执行摘要到 HISTORY 层。
     *
     * <p>每个活动完成后调用，写入结构化摘要供 SSE flow_step 和本地 taskSummary 消费。</p>
     *
     * <p>包含字段：activityId/displayName/status/startedAt/completedAt/durationMs/summary/
     * humanConfirmRequired/llmCalls/tokensUsed/toolCalls(含 type/status/input/output)/
     * artifacts/taskAnalysis/llmContextSummary/knowledgeCalls。</p>
     *
     * <p>对于 SUBPROCESS 活动，会先读取已有 HISTORY（由 HistoryMergeService.mergeChildProcessHistoryToParent
     * 写入的子流程聚合数据），合并 toolCalls/artifacts/llmCalls/tokensUsed 等字段后再写入，避免覆盖。</p>
     *
     * @param instance    流程实例
     * @param actInstance 活动实例
     * @param actDef      活动定义
     * @param status      活动结束状态（COMPLETED/PAUSED/EVENT_WAITING/SKIPPED/FAILED）
     * @param summary     摘要文本
     */
    public void writeExecutionSummary(ProcessInstance instance, ActivityInstance actInstance,
                                      ActivityDefinition actDef, String status, String summary) {
        writeExecutionSummaryInternal(instance.getInstanceId(), actDef,
                actInstance.getStartTimeMillis(),
                actInstance.getExtensions() == null ? null : new HashMap<>(actInstance.getExtensions()),
                (instance.getContext() != null && instance.getContext().get("_fcLoopHistory") instanceof List)
                        ? ((List<?>) instance.getContext().get("_fcLoopHistory")).size() : 0,
                status, summary);
    }

    /**
     * ★★★ 2026-11-15（收尾链优化）：**快速骨架同步 + 全量摘要异步补全**。
     *
     * <p>实测（报销付款导出 rp_youcheng_sync）：活动逻辑 20:20:19 就转 end_node，
     * 但 `ExecutionSummaryWriter` 的完整摘要要读 4 次 VFS（fcHistory / artifacts / WORKING / 知识层×3），
     * 到 20:20:51 才写完 ⇒ **活动收尾白等 32s**，占该活动 42.6s 的四分之三。</p>
     *
     * <p>口径：先**同步**写一份骨架摘要（只用内存字段，不读 VFS），保证紧随其后的
     * HISTORY 校验/SSE/taskSummary 能立即读到；再**异步**读 VFS 补全并覆盖写。</p>
     */
    public void writeExecutionSummaryFastAsync(ProcessInstance instance, ActivityInstance actInstance,
                                               ActivityDefinition actDef, String status, String summary) {
        final String instId = instance.getInstanceId();
        final long startTime = actInstance.getStartTimeMillis();
        final Map<String, Object> exts = actInstance.getExtensions() == null
                ? null : new HashMap<>(actInstance.getExtensions());
        final int ctxFcHistSize = (instance.getContext() != null
                && instance.getContext().get("_fcLoopHistory") instanceof List)
                ? ((List<?>) instance.getContext().get("_fcLoopHistory")).size() : 0;
        // ① 骨架：同步写，不读 VFS
        try {
            SkillExecutionSummary fast = new SkillExecutionSummary();
            fast.setActivityId(actDef.getActivityId());
            fast.setActivityDisplayName(actDef.getDisplayName());
            fast.setActivityRichDescription(ActivityDefinition.buildRichActivityDescription(actDef));
            fast.setStatus(status);
            fast.setStartedAt(startTime != 0 ? startTime : System.currentTimeMillis());
            fast.setCompletedAt(System.currentTimeMillis());
            fast.setDurationMs(startTime > 0 ? System.currentTimeMillis() - startTime : 0);
            fast.setSummary(summary);
            fast.setHumanConfirmRequired(actDef.isHumanConfirmRequired());
            if (exts != null) {
                Object lc = exts.get("_llm_loop_count");
                Object tk = exts.get("_activity_tokens_used");
                fast.setLlmCalls(lc instanceof Number ? ((Number) lc).intValue() : 0);
                fast.setTokensUsed(tk instanceof Number ? ((Number) tk).intValue() : 0);
            }
            contextLayerManager.writeActivitySummary(instId, actDef.getActivityId(), fast);
            log.info("[ExecutionSummaryWriter] fast skeleton written: activity={}, status={}",
                    actDef.getActivityId(), status);
        } catch (Exception e) {
            log.warn("[ExecutionSummaryWriter] fast skeleton write failed: activity={}, err={}",
                    actDef.getActivityId(), e.getMessage());
        }
        // ② 全量（读 VFS）放异步，单线程保序
        SUMMARY_POOL.submit(() -> {
            long t0 = System.currentTimeMillis();
            try {
                writeExecutionSummaryInternal(instId, actDef, startTime, exts, ctxFcHistSize, status, summary);
            } catch (Throwable t) {
                log.warn("[ExecutionSummaryWriter] async full summary failed: activity={}, err={}",
                        actDef.getActivityId(), t.getMessage());
                return;
            }
            log.info("[ExecutionSummaryWriter] async full summary done: activity={}, cost={}ms",
                    actDef.getActivityId(), System.currentTimeMillis() - t0);
        });
    }

    /** ★ 2026-11-15：摘要补全线程（单线程，保证同实例内先后顺序） */
    private static final java.util.concurrent.ExecutorService SUMMARY_POOL =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "exec-summary-writer");
                t.setDaemon(true);
                return t;
            });

    /** 快照版完整实现（异步安全：不持有可变 instance/actInstance 引用） */
    private void writeExecutionSummaryInternal(String instId, ActivityDefinition actDef, long startTime,
                                               Map<String, Object> exts, int ctxFcHistSize,
                                               String status, String summary) {
        try {
            SkillExecutionSummary execSummary = new SkillExecutionSummary();
            execSummary.setActivityId(actDef.getActivityId());
            execSummary.setActivityDisplayName(actDef.getDisplayName());
            execSummary.setActivityRichDescription(ActivityDefinition.buildRichActivityDescription(actDef));
            execSummary.setStatus(status);
            execSummary.setStartedAt(startTime != 0 ? startTime : System.currentTimeMillis());
            execSummary.setCompletedAt(System.currentTimeMillis());
            execSummary.setDurationMs(startTime > 0 ? System.currentTimeMillis() - startTime : 0);
            execSummary.setSummary(summary);
            execSummary.setHumanConfirmRequired(actDef.isHumanConfirmRequired());

            // 读取LLM调用和Token统计
            int llmCalls = exts != null
                ? (int) exts.getOrDefault("_llm_loop_count", 0) : 0;
            int tokensUsed = exts != null
                ? (int) exts.getOrDefault("_activity_tokens_used", 0) : 0;
            execSummary.setLlmCalls(llmCalls);
            execSummary.setTokensUsed(tokensUsed);

            // ★★★ 重构(2026-08-09): 使用类型化方法替代 Map 手动转换 — 读取FC-Loop历史与产出物
            if (contextLayerManager != null) {
                try {
                    // 读取FC-Loop历史中的工具调用记录
                    List<SkillExecutionSummary.ToolCallRecord> fcHistory = contextLayerManager.readActivityFcLoopHistory(
                        instId, actDef.getActivityId());
                    int workingFcHistSize = fcHistory.size();
                    // 读取产出物列表
                    List<SkillExecutionSummary.ArtifactInfo> artifactsList = contextLayerManager.readActivityArtifacts(
                        instId, actDef.getActivityId());
                    boolean workingHasArtifacts = !artifactsList.isEmpty();
                    // 审计日志（★ 2026-11-15：context 计数已由调用方快照传入，避免持有可变 instance）
                    int instCtxFcHistSize = ctxFcHistSize;
                    log.info("[ExecutionSummaryWriter-AUDIT.writeExecutionSummary] activity={} status={} | "
                            + "WORKING._fcLoopHistory.size={} WORKING._artifacts.size={} | "
                            + "instance.context._fcLoopHistory.size={} | "
                            + "actInstance.exts._llm_loop_count={} actInstance.exts._activity_tokens_used={}",
                        actDef.getActivityId(), status, workingFcHistSize, artifactsList.size(),
                        instCtxFcHistSize,
                        exts != null ? exts.getOrDefault("_llm_loop_count", 0) : "null",
                        exts != null ? exts.getOrDefault("_activity_tokens_used", 0) : "null");
                    // 将类型化结果写入 execSummary
                    execSummary.getToolCalls().addAll(fcHistory);
                    execSummary.getArtifacts().addAll(artifactsList);
                    // ★ 读取任务分析文本（NLP pipeline可写入_taskAnalysis）
                    Map<String, Object> working = contextLayerManager.readActivityLayer(
                        instId, actDef.getActivityId(), ContextLayer.WORKING);
                    if (working != null && working.get("_taskAnalysis") instanceof String) {
                        execSummary.setTaskAnalysis((String) working.get("_taskAnalysis"));
                    }
                    // ★ 读取LLM上下文摘要（如FC-Loop或LlmAgentDelegate写入的模型/温度/prompt特征）
                    if (working != null && working.get("_llmContextSummary") instanceof String) {
                        execSummary.setLlmContextSummary((String) working.get("_llmContextSummary"));
                    }
                    // ★ 兜底：若WORKING层无_llmContextSummary，则从actInstance.extensions._llm_model等组装
                    if ((execSummary.getLlmContextSummary() == null || execSummary.getLlmContextSummary().isEmpty())
                        && exts != null && !exts.isEmpty()) {
                        StringBuilder ctxBuf = new StringBuilder();
                        Object model = exts.get("_llm_model");
                        Object temperature = exts.get("_llm_temperature");
                        Object promptTokens = exts.get("_llm_prompt_tokens");
                        Object completionTokens = exts.get("_llm_completion_tokens");
                        if (model != null) ctxBuf.append("模型: ").append(model);
                        if (temperature != null) {
                            if (ctxBuf.length() > 0) ctxBuf.append(" | ");
                            ctxBuf.append("温度: ").append(temperature);
                        }
                        if (promptTokens != null || completionTokens != null) {
                            if (ctxBuf.length() > 0) ctxBuf.append(" | ");
                            ctxBuf.append("Prompt tokens: ").append(promptTokens != null ? promptTokens : 0)
                                  .append(" / Completion tokens: ").append(completionTokens != null ? completionTokens : 0);
                        }
                        if (ctxBuf.length() > 0) execSummary.setLlmContextSummary(ctxBuf.toString());
                    }
                } catch (Exception e) {
                    log.debug("[ExecutionSummaryWriter] Failed to read FC-Loop history for summary: {}", e.getMessage());
                }
            }

            // ★ 读取知识库调用记录（通过KnowledgeFlywheel聚合活动级知识层）
            collectKnowledgeCalls(execSummary, instId, actDef.getActivityId());

            // ★★★ Loop修复#22(2026-07-21): SUBPROCESS 活动需要保留 mergeChildProcessHistoryToParent 写入的数据
            // 根因: mergeChildProcessHistoryToParent 在 executeSubProcessActivity 中直接写入 HISTORY 层,
            // 紧接着 executeActivity FINALLY 块会调用 writeExecutionSummary,
            // 此时 WORKING 层没有 _fcLoopHistory(SUBPROCESS 活动本身不执行 skill),
            // 导致 execSummary.toolCalls 为空, 最后覆盖 HISTORY 层时丢失子流程聚合数据。
            // 修复: 对于 SUBPROCESS 类型活动, 先读取已有 HISTORY(mergeChildProcessHistoryToParent 写入的),
            // 合并 toolCalls/artifacts/llmCalls/tokensUsed 等字段后再写入, 避免覆盖。
            // ★★★ 重构(2026-08-09): 使用 ChildStageRecord/childProcessInstId 等 Bean 字段替代 Map 手工操作
            if (actDef.getType() == ActivityType.SUBPROCESS && contextLayerManager != null) {
                try {
                    // ★★★ 重构(2026-08-09): 使用 readActivitySummary 替代 readActivityLayer + fromMap
                    SkillExecutionSummary existingSummary = contextLayerManager.readActivitySummary(
                        instId, actDef.getActivityId());
                    if (existingSummary != null) {
                            // 保留 mergeChildProcessHistoryToParent 写入的子流程聚合数据
                            if (!existingSummary.getToolCalls().isEmpty() && execSummary.getToolCalls().isEmpty()) {
                                execSummary.setToolCalls(existingSummary.getToolCalls());
                            }
                            if (!existingSummary.getArtifacts().isEmpty() && execSummary.getArtifacts().isEmpty()) {
                                execSummary.setArtifacts(existingSummary.getArtifacts());
                            }
                            if (!existingSummary.getKnowledgeCalls().isEmpty() && execSummary.getKnowledgeCalls().isEmpty()) {
                                execSummary.setKnowledgeCalls(existingSummary.getKnowledgeCalls());
                            }
                            // 数值字段取较大值（避免被 0 覆盖）
                            if (existingSummary.getLlmCalls() > execSummary.getLlmCalls()) {
                                execSummary.setLlmCalls(existingSummary.getLlmCalls());
                            }
                            if (existingSummary.getTokensUsed() > execSummary.getTokensUsed()) {
                                execSummary.setTokensUsed(existingSummary.getTokensUsed());
                            }
                            // 保留子流程阶段/子流程实例ID等 Bean 字段(替代旧的 Map extras)
                            if (!existingSummary.getChildStages().isEmpty() && execSummary.getChildStages().isEmpty()) {
                                execSummary.setChildStages(existingSummary.getChildStages());
                            }
                            if (existingSummary.getChildProcessInstId() != null && execSummary.getChildProcessInstId() == null) {
                                execSummary.setChildProcessInstId(existingSummary.getChildProcessInstId());
                            }
                            if (existingSummary.getChildProcessDefId() != null && execSummary.getChildProcessDefId() == null) {
                                execSummary.setChildProcessDefId(existingSummary.getChildProcessDefId());
                            }
                            if (existingSummary.getChildProcessName() != null && execSummary.getChildProcessName() == null) {
                                execSummary.setChildProcessName(existingSummary.getChildProcessName());
                            }
                            log.info("[ExecutionSummaryWriter-AUDIT.writeExecutionSummary.SUBPROCESS_MERGE] activity={} | "
                                    + "merged: toolCalls={} artifacts={} llmCalls={} tokensUsed={} childStages={}",
                                actDef.getActivityId(),
                                execSummary.getToolCalls().size(), execSummary.getArtifacts().size(),
                                execSummary.getLlmCalls(), execSummary.getTokensUsed(),
                                execSummary.getChildStages().size());
                        }
                } catch (Exception mergeEx) {
                    log.warn("[ExecutionSummaryWriter] SUBPROCESS history merge failed: activity={}, error={}",
                        actDef.getActivityId(), mergeEx.getMessage());
                }
            }

            // ★ 写入HISTORY层(Fastjson2 直接序列化, Bean 字段自动包含 childStages 等)
            contextLayerManager.writeActivitySummary(
                instId, actDef.getActivityId(), execSummary);

            log.info("[ExecutionSummaryWriter] Execution summary written: activity={}, status={}, duration={}ms, " +
                    "toolCalls={}, artifacts={}, knowledgeCalls={}",
                actDef.getActivityId(), status, execSummary.getDurationMs(),
                execSummary.getToolCalls().size(), execSummary.getArtifacts().size(),
                execSummary.getKnowledgeCalls().size());
        } catch (Exception e) {
            log.warn("[ExecutionSummaryWriter] Failed to write execution summary: {}", e.getMessage());
        }
    }

    /**
     * ★ 收集知识库调用记录 — 读取该活动相关的知识层(LAYER_OUTPUT/CONTEXT/FEEDBACK)。
     *
     * <p>从活动级、流程级、泳道级知识中读取已注入的知识摘要，记录调用轨迹。</p>
     */
    private void collectKnowledgeCalls(SkillExecutionSummary execSummary, String processInstId, String activityId) {
        if (vfsManager == null) return;
        try {
            // 1. 活动级知识（output层，由extractKnowledgeFromOutput写入）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_ACTIVITY,
                KnowledgeFlywheel.LAYER_OUTPUT, activityId);
            // 2. 活动级反馈知识（feedback层）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_ACTIVITY,
                KnowledgeFlywheel.LAYER_FEEDBACK, activityId);
            // 3. 流程级知识（context层）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_FLOW,
                KnowledgeFlywheel.LAYER_CONTEXT, "");
            // ★★★ 重构(2026-08-09): 使用类型化方法 readActivityFcLoopHistory 替代 Map 手动读取
            //   从 WORKING 层 _fcLoopHistory 中读取知识库调用记录
            //   根因: search_knowledge 工具调用后，KnowledgeRetrievalCapability 只读不写 VFS 知识层，
            //   KnowledgeFlywheel.extractKnowledgeFromOutput 也不提取工具调用历史，
            //   导致 collectKnowledgeCalls 只从 VFS 知识层读取时，知识库调用始终为0。
            //   修复: 从 WORKING 层的 _fcLoopHistory 中读取 toolType="knowledge_search" 的条目，
            //   直接构造 KnowledgeCallRecord，确保知识库调用统计正确。
            if (contextLayerManager != null) {
                try {
                    List<SkillExecutionSummary.ToolCallRecord> fcHistory = contextLayerManager.readActivityFcLoopHistory(
                        processInstId, activityId);
                    int knowledgeCallCount = 0;
                    for (SkillExecutionSummary.ToolCallRecord tcr : fcHistory) {
                        String toolType = tcr.getType();
                        String toolName = tcr.getToolName();
                        boolean isKnowledgeCall = "knowledge_search".equals(toolType)
                            || (toolName != null && (toolName.contains("knowledge") || toolName.contains("search_knowledge")));
                        if (isKnowledgeCall) {
                            knowledgeCallCount++;
                            // 从工具调用记录中提取查询信息
                            String query = "";
                            Map<String, Object> inputObj = tcr.getInput();
                            if (inputObj != null) {
                                Object q = inputObj.get("query");
                                if (q != null) query = q.toString();
                                else {
                                    q = inputObj.get("question");
                                    if (q != null) query = q.toString();
                                }
                            }
                            int resultCount = 0;
                            Object outputObj = tcr.getOutput();
                            if (outputObj instanceof List) {
                                resultCount = ((List<?>) outputObj).size();
                            } else if (outputObj instanceof Map) {
                                Object results = ((Map<?, ?>) outputObj).get("results");
                                if (results instanceof List) {
                                    resultCount = ((List<?>) results).size();
                                }
                            }
                            execSummary.getKnowledgeCalls().add(
                                new SkillExecutionSummary.KnowledgeCallRecord(
                                    "activity", "fc_loop", activityId, resultCount,
                                    toolName + (query.isEmpty() ? "" : ": " + query)));
                        }
                    }
                    if (knowledgeCallCount > 0) {
                        log.info("[ExecutionSummaryWriter] ★ Knowledge calls from _fcLoopHistory: activity={}, count={}",
                            activityId, knowledgeCallCount);
                    }
                } catch (Exception fcEx) {
                    log.debug("[ExecutionSummaryWriter] Failed to read _fcLoopHistory for knowledge calls: {}", fcEx.getMessage());
                }
            }
        } catch (Exception e) {
            log.debug("[ExecutionSummaryWriter] Failed to collect knowledge calls for {}: {}", activityId, e.getMessage());
        }
    }

    /** 读取一个知识层的Map数据，转换为KnowledgeCallRecord */
    private void addKnowledgeCallRecord(SkillExecutionSummary execSummary, String processInstId,
                                        String scope, String layer, String scopeId) {
        try {
            Map<String, Object> kData = vfsManager.readKnowledge(processInstId, scope, scopeId, layer);
            if (kData == null || kData.isEmpty()) return;
            // 过滤内部元数据键
            List<String> keyNames = new ArrayList<>();
            for (Map.Entry<String, Object> e : kData.entrySet()) {
                if (e.getKey() == null || e.getKey().startsWith("_")) continue;
                keyNames.add(e.getKey());
            }
            if (keyNames.isEmpty()) return;
            String scopeLabel = scope + (scopeId != null && !scopeId.isEmpty() ? "/" + scopeId : "");
            String keysJoined = String.join(", ", keyNames);
            execSummary.getKnowledgeCalls().add(
                new SkillExecutionSummary.KnowledgeCallRecord(scope, layer, scopeId, keyNames.size(), keysJoined));
            log.debug("[ExecutionSummaryWriter] Knowledge call recorded: activity={}, scope={}, layer={}, keys={}",
                scopeLabel, scope, layer, keyNames.size());
        } catch (Exception e) {
            log.debug("[ExecutionSummaryWriter] Skip knowledge layer read: scope={}, layer={}, err={}",
                scope, layer, e.getMessage());
        }
    }
}
