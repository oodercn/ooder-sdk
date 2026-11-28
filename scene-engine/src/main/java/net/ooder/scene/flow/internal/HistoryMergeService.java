package net.ooder.scene.flow.internal;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SkillExecutionSummary;
import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;
import net.ooder.scene.flow.persistence.VfsAttributeIndex;
import net.ooder.scene.flow.persistence.VfsPathDef;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 历史合并服务 — 阶段4重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担"子流程历史合并到父流程"、"活动 HISTORY 读取"、"本地 taskSummary 生成"三类职责。</p>
 *
 * <p><b>抽取的方法</b>：</p>
 * <ul>
 *   <li>{@link #mergeChildProcessHistoryToParent} — SUBPROCESS 活动聚合子流程所有活动 HISTORY 到父活动 HISTORY 层</li>
 *   <li>{@link #readActivityHistory} — 读取活动 HISTORY 层数据，供外部 (StudioChatController) 调用</li>
 *   <li>{@link #generateLocalTaskSummary} — 本地生成 taskSummary MD 文本，供 SSE flow_complete 事件使用</li>
 *   <li>{@link #buildFlowLevelTaskSummary} — 私有辅助，构建流程级任务摘要</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>原 {@code mergeChildProcessHistoryToParent} 依赖 SkillFlowEngine.{@code instances}/{@code definitions} Map
 *       查询子流程实例/定义；抽取后改为通过参数显式传入 {@link ProcessInstance childInst} 与
 *       {@link ProcessDefinition childDef}，由调用方完成 lookup，避免对 SkillFlowEngine 内部状态的反向依赖。</li>
 *   <li>原 {@code generateLocalTaskSummary} 依赖 SkillFlowEngine.{@code definitions} Map 查询流程定义；
 *       抽取后改为通过参数显式传入 {@link ProcessDefinition definition}。</li>
 *   <li>{@link #readActivityHistory} 与 {@link #generateLocalTaskSummary} 在 SkillFlowEngine 中保留 public
 *       签名做委托，避免破坏 ooder-pro 中 StudioChatController/SseEventAssembler 的外部调用。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 */
@Component
public class HistoryMergeService {

    private static final Logger log = LoggerFactory.getLogger(HistoryMergeService.class);

    /** 工具ID→中文显示名映射表 */
    private static final Map<String, String> TOOL_DISPLAY_NAME_MAP = new LinkedHashMap<>();
    static {
        TOOL_DISPLAY_NAME_MAP.put("lf_is_fallback_needed", "兜底需求判断");
        TOOL_DISPLAY_NAME_MAP.put("lf_resolve_llm_config", "LLM配置解析");
        TOOL_DISPLAY_NAME_MAP.put("lf_build_fallback_prompt", "构建兜底提示词");
        TOOL_DISPLAY_NAME_MAP.put("lf_llm_stream_call", "LLM流式调用");
        TOOL_DISPLAY_NAME_MAP.put("lf_rag_check", "RAG质量检查");
        TOOL_DISPLAY_NAME_MAP.put("lf_fallback_strategy", "降级策略选择");
        TOOL_DISPLAY_NAME_MAP.put("lf_intent_classify", "意图分类");
        TOOL_DISPLAY_NAME_MAP.put("lf_component_match", "组件匹配");
        TOOL_DISPLAY_NAME_MAP.put("human_confirm", "人工确认");
        TOOL_DISPLAY_NAME_MAP.put("search_knowledge", "知识库检索");
        TOOL_DISPLAY_NAME_MAP.put("vfs_read", "VFS文件读取");
        TOOL_DISPLAY_NAME_MAP.put("vfs_write", "VFS文件写入");
        TOOL_DISPLAY_NAME_MAP.put("gen_code", "代码生成");
        TOOL_DISPLAY_NAME_MAP.put("component_generate", "组件生成");
        TOOL_DISPLAY_NAME_MAP.put("quality_check", "质量校验");
    }

    @Autowired
    private ContextLayerManager contextLayerManager;

    /** ★ Phase 3: VFS属性索引 — 子流程合并后写入历史路径索引 */
    @Autowired(required = false)
    private VfsAttributeIndex vfsAttributeIndex;

    /**
     * ★★★ Loop修复(2026-07-21): 合并子流程所有活动 HISTORY 到父流程 SUBPROCESS 活动 HISTORY 层。
     *
     * <p><b>根因:</b> 子流程的 toolCalls/artifacts/llmCalls 写入子流程实例的活动 HISTORY 层,
     * 父流程 SUBPROCESS 活动的 HISTORY 只有 writeExecutionSummary 写入的简单摘要
     * ("理解阶段 完成 (耗时X秒)"),没有子流程的工具调用/产出物/LLM调用细节。</p>
     *
     * <p><b>影响:</b></p>
     * <ul>
     *   <li>SseEventPushListener.onActivityCompleted 推送父流程 SUBPROCESS 的 flow_step(completed)
     *       时, enrichWithHistorySummary 读到的 HISTORY 为空,导致 step.toolCalls/artifacts 为空</li>
     *   <li>SseEventAssembler.buildFlowCompleteEvent 遍历父流程活动 HISTORY 时, SUBPROCESS 活动
     *       的 stageResults 缺失子流程细节,前端 history 层无法显示完整执行历史</li>
     *   <li>前端 _renderCompletedActivityContent 拿不到 toolCalls 数据, pre 工具详情/错误无法渲染</li>
     * </ul>
     *
     * <p><b>修复策略:</b></p>
     * <ol>
     *   <li>读取子流程的 ProcessDefinition（通过参数 childDef 传入）</li>
     *   <li>遍历子流程所有活动,读取每个活动的 HISTORY 层 SkillExecutionSummary</li>
     *   <li>聚合 toolCalls/artifacts/llmCalls/tokensUsed/knowledgeCalls 到父活动</li>
     *   <li>保留每个子活动的 displayName/status/summary/durationMs 作为 childStages 数组</li>
     *   <li>覆盖父活动 HISTORY 层(包含聚合摘要 + childStages)</li>
     *   <li>更新父活动 summary 为更详细的描述(含子流程活动数量/工具调用次数)</li>
     * </ol>
     *
     * @param parentInstance      父流程实例
     * @param parentActInst      父流程 SUBPROCESS 活动实例
     * @param parentActDef       父流程 SUBPROCESS 活动定义
     * @param childProcessInstId 子流程实例ID
     * @param childInst          子流程实例（由调用方从 instances Map 查询后传入）
     * @param childDef           子流程定义（由调用方从 definitions Map 查询后传入）
     */
    public void mergeChildProcessHistoryToParent(ProcessInstance parentInstance,
                                                 ActivityInstance parentActInst,
                                                 ActivityDefinition parentActDef,
                                                 String childProcessInstId,
                                                 ProcessInstance childInst,
                                                 ProcessDefinition childDef) {
        if (contextLayerManager == null || childProcessInstId == null) return;
        if (childInst == null) {
            log.warn("[HistoryMergeService] mergeChildProcessHistory: child instance not found: {}", childProcessInstId);
            return;
        }
        if (childDef == null) {
            log.warn("[HistoryMergeService] mergeChildProcessHistory: child definition not found: {}", childInst.getDefinitionId());
            return;
        }
        try {
            // 1. 构建聚合 SkillExecutionSummary
            SkillExecutionSummary aggregated = new SkillExecutionSummary();
            aggregated.setActivityId(parentActDef.getActivityId());
            aggregated.setActivityDisplayName(parentActDef.getDisplayName());
            aggregated.setStatus("COMPLETED");
            aggregated.setStartedAt(parentActInst.getStartTimeMillis() != 0 ? parentActInst.getStartTimeMillis() : System.currentTimeMillis());
            aggregated.setCompletedAt(System.currentTimeMillis());
            aggregated.setDurationMs(parentActInst.getStartTimeMillis() > 0 ? System.currentTimeMillis() - parentActInst.getStartTimeMillis() : 0);
            aggregated.setHumanConfirmRequired(parentActDef.isHumanConfirmRequired());

            int totalLlmCalls = 0;
            int totalTokensUsed = 0;
            List<SkillExecutionSummary.ArtifactInfo> allArtifacts = new ArrayList<>();
            List<SkillExecutionSummary.ToolCallRecord> allToolCalls = new ArrayList<>();
            List<SkillExecutionSummary.KnowledgeCallRecord> allKnowledgeCalls = new ArrayList<>();
            List<SkillExecutionSummary.ChildStageRecord> childStages = new ArrayList<>();
            int childCompletedCount = 0;
            int childTotalCount = 0;

            // 2. 遍历子流程所有活动,聚合 HISTORY
            for (ActivityDefinition childActDef : childDef.getAllActivities()) {
                childTotalCount++;
                try {
                    // ★★★ 重构(2026-08-09): 使用 readActivitySummary 替代 readActivityLayer + fromMap
                    SkillExecutionSummary childSummary = contextLayerManager.readActivitySummary(
                        childProcessInstId, childActDef.getActivityId());
                    if (childSummary == null) continue;

                    if (ActivityStatus.COMPLETED.matches(childSummary.getStatus())) childCompletedCount++;

                    // 聚合数值
                    totalLlmCalls += childSummary.getLlmCalls();
                    totalTokensUsed += childSummary.getTokensUsed();
                    allArtifacts.addAll(childSummary.getArtifacts());
                    allToolCalls.addAll(childSummary.getToolCalls());
                    allKnowledgeCalls.addAll(childSummary.getKnowledgeCalls());

                    // 构建 childStage 简化结构(强类型 Bean, 替代 Map)
                    SkillExecutionSummary.ChildStageRecord stage =
                        new SkillExecutionSummary.ChildStageRecord();
                    stage.setActivityId(childActDef.getActivityId());
                    stage.setDisplayName(childSummary.getActivityDisplayName() != null
                        ? childSummary.getActivityDisplayName() : childActDef.getDisplayName());
                    stage.setStatus(childSummary.getStatus());
                    stage.setDurationMs(childSummary.getDurationMs());
                    stage.setSummary(childSummary.getSummary());
                    stage.setTaskAnalysis(childSummary.getTaskAnalysis());
                    stage.setLlmCalls(childSummary.getLlmCalls());
                    stage.setTokensUsed(childSummary.getTokensUsed());
                    stage.setHumanConfirmRequired(childSummary.isHumanConfirmRequired());
                    // 工具调用列表(直接使用 ToolCallRecord Bean)
                    stage.setToolCalls(new ArrayList<>(childSummary.getToolCalls()));
                    // 产出物列表(直接使用 ArtifactInfo Bean)
                    stage.setArtifacts(new ArrayList<>(childSummary.getArtifacts()));
                    childStages.add(stage);
                } catch (Exception e) {
                    log.debug("[HistoryMergeService] mergeChildProcessHistory: skip child activity {}: {}",
                        childActDef.getActivityId(), e.getMessage());
                }
            }

            aggregated.setLlmCalls(totalLlmCalls);
            aggregated.setTokensUsed(totalTokensUsed);
            aggregated.setArtifacts(allArtifacts);
            aggregated.setToolCalls(allToolCalls);
            aggregated.setKnowledgeCalls(allKnowledgeCalls);

            // 3. 构建详细 summary
            String detailedSummary = String.format(
                "子流程 %s 执行完成: %d/%d 个活动, %d 个工具调用, %d 个产出物, %d 次 LLM 调用, 消耗 %d tokens",
                childDef.getName() != null ? childDef.getName() : childInst.getDefinitionId(),
                childCompletedCount, childTotalCount,
                allToolCalls.size(), allArtifacts.size(), totalLlmCalls, totalTokensUsed);
            aggregated.setSummary(detailedSummary);

            // 4. 强类型 Bean 化 — 直接设置到 SkillExecutionSummary, 替代手工 Map 操作
            aggregated.setChildStages(childStages);
            aggregated.setChildProcessInstId(childProcessInstId);
            aggregated.setChildProcessDefId(childInst.getDefinitionId());
            aggregated.setChildProcessName(childDef.getName());

            // 5. 使用 writeActivitySummary 替代 toMap + writeActivityLayer (Fastjson2 直接序列化)
            contextLayerManager.writeActivitySummary(
                parentInstance.getInstanceId(), parentActDef.getActivityId(), aggregated);

            // ★ 传播子流程 genJson/className 到父流程上下文（供后续 .cls 文件生成使用）
            if (childInst.getContext() != null) {
                String childGenJson = (String) childInst.getContext().get("genJson");
                String childClassName = (String) childInst.getContext().get("className");
                if (childGenJson != null) {
                    parentInstance.getContext().put("genJson", childGenJson);
                    log.info("[HistoryMergeService] ★ 传播 genJson 到父流程: childInst={}, genJsonLen={}",
                        childProcessInstId, childGenJson.length());
                }
                if (childClassName != null) {
                    parentInstance.getContext().put("className", childClassName);
                    log.info("[HistoryMergeService] ★ 传播 className 到父流程: childInst={}, className={}",
                        childProcessInstId, childClassName);
                }
            }

            log.info("[HistoryMergeService] ★ mergeChildProcessHistory: parent activity={}, childInst={}, " +
                    "childStages={}, toolCalls={}, artifacts={}, llmCalls={}, tokens={}",
                parentActDef.getActivityId(), childProcessInstId,
                childStages.size(), allToolCalls.size(), allArtifacts.size(),
                totalLlmCalls, totalTokensUsed);

            // ★ Phase 3: 子流程合并后写入VFS属性索引（历史路径）
            if (vfsAttributeIndex != null) {
                String historyVfsPath = contextLayerManager.getVfsManager()
                    .getActivityHistoryPath(parentInstance.getInstanceId(), parentActDef.getActivityId());
                vfsAttributeIndex.saveAttribute(parentInstance.getInstanceId(),
                    VfsAttributeIndex.ATTR_VFS_HISTORY_PATH, historyVfsPath);
                // 同时写入子流程实例的路径引用
                vfsAttributeIndex.saveAttribute(parentInstance.getInstanceId(),
                    VfsAttributeIndex.ATTR_VFS_PREDECESSOR_REF,
                    VfsPathDef.PREDECESSOR_REF.vfsPath(parentInstance.getInstanceId()));
            }
        } catch (Exception e) {
            log.warn("[HistoryMergeService] mergeChildProcessHistory failed (non-fatal): parent activity={}, child={}, err={}",
                parentActDef.getActivityId(), childProcessInstId, e.getMessage());
        }
    }

    /**
     * ★ 读取活动 HISTORY 层数据。
     *
     * <p>外部调用：ooder-pro StudioChatController.java L535 通过 skillFlowEngine.readActivityHistory 访问。
     * SkillFlowEngine 中保留 public 签名做委托。</p>
     *
     * @param processInstId 流程实例ID
     * @param activityId   活动 ID
     * @return HISTORY层数据Map，包含 SkillExecutionSummary 的所有字段；无数据时返回 null
     */
    public Map<String, Object> readActivityHistory(String processInstId, String activityId) {
        if (contextLayerManager == null) {
            log.warn("[HistoryMergeService] ContextLayerManager not available, cannot read activity history");
            return null;
        }
        try {
            Map<String, Object> histData = contextLayerManager.readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
            if (histData != null && !histData.isEmpty()) {
                // 追加 historyVfsPath 便于前端定位VFS文件
                String vfsPath = contextLayerManager.getVfsManager().getActivityHistoryPath(processInstId, activityId);
                histData.put("historyVfsPath", vfsPath);
            }
            return histData;
        } catch (Exception e) {
            log.warn("[HistoryMergeService] Failed to read activity history: inst={}, activity={}, error={}",
                processInstId, activityId, e.getMessage());
            return null;
        }
    }

    /**
     * ★ 本地生成 taskSummary — 从 HISTORY 层读取所有 SkillExecutionSummary。
     *
     * <p>替代 LLM 生成 taskSummary，完全基于结构化数据本地组装 MD 文本。</p>
     *
     * <p>★ 长期方案重构：MD 结构包含 任务摘要/任务分析/LLM上下文/工具调用/知识库调用/产出物/执行步骤/资源消耗 共 8 段。
     * 仅在数据存在时渲染对应段落，避免空段落污染。</p>
     *
     * <p>外部调用：ooder-pro SseEventAssembler.java L431, L1080 通过 skillFlowEngine.generateLocalTaskSummary 访问。
     * SkillFlowEngine 中保留 public 签名做委托。</p>
     *
     * @param instance   流程实例
     * @param definition 流程定义（由调用方从 definitions Map 查询后传入）
     * @return taskSummary MD 文本
     */
    public String generateLocalTaskSummary(ProcessInstance instance, ProcessDefinition definition) {
        try {
            if (definition == null) return "流程定义未找到";

            List<SkillExecutionSummary> summaries = new ArrayList<>();
            int totalLlmCalls = 0;
            int totalTokensUsed = 0;
            int totalToolCalls = 0;
            int totalKnowledgeCalls = 0;
            List<SkillExecutionSummary.ArtifactInfo> allArtifacts = new ArrayList<>();
            StringBuilder taskAnalysisBuf = new StringBuilder();
            StringBuilder llmContextBuf = new StringBuilder();
            StringBuilder toolCallsBuf = new StringBuilder();
            StringBuilder knowledgeCallsBuf = new StringBuilder();

            // 从所有活动的HISTORY层读取执行摘要
            for (ActivityDefinition actDef : definition.getAllActivities()) {
                try {
                    // ★★★ 重构(2026-08-09): 使用 readActivitySummary 替代 readActivityLayer + fromMap
                    SkillExecutionSummary summary = contextLayerManager.readActivitySummary(
                        instance.getInstanceId(), actDef.getActivityId());
                    // ★★★ Loop修复#21审计日志(2026-07-21): 戳入HISTORY层读取审计
                    int histDataSize = summary != null ? 1 : -1;
                    int histToolCallsSize = summary != null ? summary.getToolCalls().size() : 0;
                    int histArtifactsSize = summary != null ? summary.getArtifacts().size() : 0;
                    String histStatus = summary != null ? summary.getStatus() : "null";
                    int histLlmCalls = summary != null ? summary.getLlmCalls() : 0;
                    int histTokensUsed = summary != null ? summary.getTokensUsed() : 0;
                    log.info("[HistoryMergeService-AUDIT.generateLocalTaskSummary] activity={} displayName={} | "
                            + "HISTORY.size={} HISTORY.status={} HISTORY.toolCalls.size={} HISTORY.artifacts.size={} "
                            + "HISTORY.llmCalls={} HISTORY.tokensUsed={}",
                        actDef.getActivityId(), actDef.getDisplayName(),
                        histDataSize, histStatus, histToolCallsSize, histArtifactsSize,
                        histLlmCalls, histTokensUsed);
                    if (summary != null) {
                        summaries.add(summary);
                        totalLlmCalls += summary.getLlmCalls();
                        totalTokensUsed += summary.getTokensUsed();
                        totalToolCalls += summary.getToolCalls().size();
                        totalKnowledgeCalls += summary.getKnowledgeCalls().size();
                        allArtifacts.addAll(summary.getArtifacts());

                        String actLabel = summary.getActivityRichDescription() != null && !summary.getActivityRichDescription().isEmpty()
                            ? summary.getActivityRichDescription()
                            : (summary.getActivityDisplayName() != null
                                ? summary.getActivityDisplayName() : summary.getActivityId());

                        // 任务分析聚合
                        if (summary.getTaskAnalysis() != null && !summary.getTaskAnalysis().isEmpty()) {
                            if (taskAnalysisBuf.length() > 0) taskAnalysisBuf.append("\n");
                            taskAnalysisBuf.append("**").append(actLabel).append(":** ")
                                .append(summary.getTaskAnalysis()).append("\n");
                        }
                        // LLM上下文聚合
                        if (summary.getLlmContextSummary() != null && !summary.getLlmContextSummary().isEmpty()) {
                            if (llmContextBuf.length() > 0) llmContextBuf.append("\n");
                            llmContextBuf.append("**").append(actLabel).append(":** ")
                                .append(summary.getLlmContextSummary()).append("\n");
                        }
                        // 工具调用聚合（去重 + 中文名 + 时间 + 用途）
                        if (!summary.getToolCalls().isEmpty()) {
                            // ★ 按 (toolName, durationMs) 去重
                            Set<String> dedupSet = new HashSet<>();
                            List<SkillExecutionSummary.ToolCallRecord> uniqueCalls = new ArrayList<>();
                            for (SkillExecutionSummary.ToolCallRecord tc : summary.getToolCalls()) {
                                String dedupKey = tc.getToolName() + ":" + tc.getDurationMs();
                                if (dedupSet.add(dedupKey)) {
                                    uniqueCalls.add(tc);
                                }
                            }
                            if (!uniqueCalls.isEmpty()) {
                                toolCallsBuf.append("**").append(actLabel).append(":**\n");
                                for (SkillExecutionSummary.ToolCallRecord tc : uniqueCalls) {
                                    // 中文显示名
                                    String displayName = TOOL_DISPLAY_NAME_MAP.get(tc.getToolName());
                                    if (displayName == null) displayName = tc.getToolName();
                                    // 调用时间
                                    String timeStr = "";
                                    if (tc.getTimestamp() > 0) {
                                        timeStr = new SimpleDateFormat("HH:mm:ss").format(new Date(tc.getTimestamp()));
                                    }
                                    // 用途：从 input 中提取 query/description/字段
                                    String purpose = "";
                                    if (tc.getInput() != null && !tc.getInput().isEmpty()) {
                                        Object query = tc.getInput().get("query");
                                        if (query != null) purpose = query.toString();
                                        else {
                                            Object desc = tc.getInput().get("description");
                                            if (desc != null) purpose = desc.toString();
                                            else {
                                                Object field = tc.getInput().get("fields");
                                                if (field != null) purpose = field.toString();
                                            }
                                        }
                                        if (purpose.length() > 80) purpose = purpose.substring(0, 80) + "...";
                                    }
                                    String icon = tc.isSuccess() ? "✅" : "❌";
                                    toolCallsBuf.append("- ").append(icon).append(" **").append(displayName).append("**");
                                    if (tc.getDurationMs() > 0) {
                                        toolCallsBuf.append(" (").append(tc.getDurationMs()).append("ms)");
                                    }
                                    if (!timeStr.isEmpty()) {
                                        toolCallsBuf.append(" 🕐").append(timeStr);
                                    }
                                    if (!purpose.isEmpty()) {
                                        toolCallsBuf.append(" — ").append(purpose);
                                    }
                                    if (tc.getError() != null && !tc.getError().isEmpty()) {
                                        toolCallsBuf.append(" ❌").append(tc.getError());
                                    }
                                    toolCallsBuf.append("\n");
                                }
                            }
                        }
                        // 知识库调用聚合
                        if (!summary.getKnowledgeCalls().isEmpty()) {
                            knowledgeCallsBuf.append("**").append(actLabel).append(":**\n");
                            for (SkillExecutionSummary.KnowledgeCallRecord kc : summary.getKnowledgeCalls()) {
                                String scopeLabel = kc.getScope() +
                                    (kc.getScopeId() != null && !kc.getScopeId().isEmpty()
                                        ? "/" + kc.getScopeId() : "");
                                knowledgeCallsBuf.append("- 📚 ").append(scopeLabel)
                                    .append(" [").append(kc.getLayer()).append("]")
                                    .append(" (").append(kc.getKeyCount()).append("条)");
                                if (kc.getKeyNames() != null && !kc.getKeyNames().isEmpty()) {
                                    knowledgeCallsBuf.append(" — ").append(kc.getKeyNames());
                                }
                                knowledgeCallsBuf.append("\n");
                            }
                        }
                    }
                } catch (Exception e) {
                    log.debug("[HistoryMergeService] Skip activity summary: {}", actDef.getActivityId());
                }
            }

            // ★ 重构：长期方案MD结构 — 任务摘要 / 任务分析 / LLM上下文 / 工具调用 / 知识库调用 / 交付成果 / 资源消耗
            StringBuilder sb = new StringBuilder();

            // ★ A-05: 空摘要防御 — 当所有活动的HISTORY层为空时，生成默认摘要而非空字符串
            if (summaries.isEmpty()) {
                // ★ 2026-11-08（SSE 审计 E-1 / 顺带 4）：不把"没有记录"说成"流程执行完成"，
                //   也不留一个永远为 0 的装饰性资源数字。
                sb.append("## 本次执行记录\n\n");
                sb.append("⚠️ 没有可展示的执行摘要（活动执行摘要未写入存储层）\n\n");
                sb.append("### 活动列表\n\n");
                sb.append("| 活动 | 状态 | 耗时 |\n");
                sb.append("|------|------|------|\n");
                for (ActivityDefinition ad : definition.getAllActivities()) {
                    String displayName = ad.getDisplayName() != null ? ad.getDisplayName() : ad.getActivityId();
                    // 从 ProcessInstance 的活动实例获取运行时状态作为降级数据源
                    String actStatus = "—";
                    long actDuration = 0;
                    try {
                        ActivityInstance ai = instance.findActivityInstance(ad.getActivityId());
                        if (ai != null) {
                            actStatus = ai.getStatus() != null ? ai.getStatus().name() : "—";
                            if (ai.getEndTimeMillis() > 0 && ai.getStartTimeMillis() > 0) {
                                actDuration = ai.getEndTimeMillis() - ai.getStartTimeMillis();
                            }
                        }
                    } catch (Exception ignored) {}
                    sb.append("| ").append(displayName).append(" | ").append(actStatus)
                      .append(" | ").append(actDuration > 0 ? (actDuration / 1000) + "s" : "—").append(" |\n");
                }
                sb.append("\n### 资源消耗\n");
                sb.append("- 未统计（缺少活动执行摘要，无法汇总 LLM 调用次数 / Token / 步骤数）\n");
                log.warn("[HistoryMergeService-AUDIT.generateLocalTaskSummary] summaries为空，使用默认模板（processInstId={}）", instance.getInstanceId());
                return sb.toString();
            }

            // 0. 任务摘要（流程级，综合描述）
            sb.append("## 任务摘要\n\n");
            String flowTaskSummary = buildFlowLevelTaskSummary(instance, definition, summaries);
            sb.append(flowTaskSummary).append("\n\n");

            // 1. 任务分析（每活动的分析结论）
            if (taskAnalysisBuf.length() > 0) {
                sb.append("## 任务分析\n\n").append(taskAnalysisBuf).append("\n");
            }

            // 2. LLM 上下文情况
            if (llmContextBuf.length() > 0) {
                sb.append("## LLM 上下文情况\n\n").append(llmContextBuf).append("\n");
            }

            // 3. 工具调用情况（Skills/FC-Loop结果）
            if (toolCallsBuf.length() > 0) {
                sb.append("## 工具调用情况\n\n").append(toolCallsBuf).append("\n");
            }

            // 4. 知识库调用情况总结
            if (knowledgeCallsBuf.length() > 0) {
                sb.append("## 知识库调用情况\n\n").append(knowledgeCallsBuf).append("\n");
            }

            // 5. 交付成果（产出物清单 + 执行步骤）
            sb.append("## 交付成果\n\n");

            // 5.1 产出物清单
            // ★★★ 修复(2026-08-10): 过滤非文件类型(genJson/className)和空路径产出物
            //   根因: genJson/className 是设计数据/类名引用,非真实文件,不应出现在交付成果中
            // ★★★ P0/audit(2026-08-14): 统一使用 SkillExecutionSummary.isDesignDataArtifact 过滤
            List<SkillExecutionSummary.ArtifactInfo> filteredArtifacts = new ArrayList<>();
            for (SkillExecutionSummary.ArtifactInfo a : allArtifacts) {
                if (SkillExecutionSummary.isDesignDataArtifact(a)) {
                    log.debug("[HistoryMergeService] 过滤非文件类型产出物: type={}, path={}", a.getType(), a.getPath());
                    continue;
                }
                if (a.getPath() == null || a.getPath().isEmpty()) {
                    log.warn("[HistoryMergeService] 过滤空路径产出物: type={}, title={}", a.getType(), a.getTitle());
                    continue;
                }
                filteredArtifacts.add(a);
            }
            if (!filteredArtifacts.isEmpty()) {
                sb.append("### 产出物清单\n");
                Map<String, List<SkillExecutionSummary.ArtifactInfo>> grouped = new LinkedHashMap<>();
                for (SkillExecutionSummary.ArtifactInfo a : filteredArtifacts) {
                    String actionLabel = "created".equals(a.getAction()) ? "新建" :
                                         "updated".equals(a.getAction()) ? "更新" : "删除";
                    grouped.computeIfAbsent(actionLabel, k -> new ArrayList<>()).add(a);
                }
                for (Map.Entry<String, List<SkillExecutionSummary.ArtifactInfo>> entry : grouped.entrySet()) {
                    sb.append("**").append(entry.getKey()).append(":**\n");
                    for (SkillExecutionSummary.ArtifactInfo a : entry.getValue()) {
                        sb.append("- `").append(a.getPath()).append("`");
                        if (a.getType() != null && !a.getType().isEmpty()) {
                            sb.append(" (").append(a.getType()).append(")");
                        }
                        sb.append("\n");
                    }
                }
                sb.append("\n");
            }

            // 5.2 执行步骤
            sb.append("### 执行步骤\n");
            for (SkillExecutionSummary s : summaries) {
                String statusIcon = ActivityStatus.COMPLETED.matches(s.getStatus()) ? "✅" :
                                    ActivityStatus.FAILED.matches(s.getStatus()) ? "❌" :
                                    ActivityStatus.PAUSED.matches(s.getStatus()) ? "⏸️" : "⏭️";
                sb.append("- ").append(statusIcon).append(" **").append(
                    s.getActivityDisplayName() != null ? s.getActivityDisplayName() : s.getActivityId()).append("**");
                if (s.getDurationMs() > 0) sb.append(" (").append(s.getDurationMs() / 1000).append("s)");
                if (s.getSummary() != null && !s.getSummary().isEmpty()) {
                    sb.append(" — ").append(s.getSummary());
                }
                sb.append("\n");
            }

            // 6. 资源消耗（综合统计）
            sb.append("\n### 资源消耗\n");
            sb.append("- LLM调用: ").append(totalLlmCalls).append("次 | ");
            sb.append("Token: ").append(String.format("%,d", totalTokensUsed)).append(" | ");
            sb.append("步骤数: ").append(summaries.size()).append(" | ");
            sb.append("工具调用: ").append(totalToolCalls).append("次 | ");
            sb.append("知识库调用: ").append(totalKnowledgeCalls).append("次\n");

            // ★★★ Loop修复#21审计日志(2026-07-21): 输出最终汇总审计
            log.info("[HistoryMergeService-AUDIT.generateLocalTaskSummary.SUMMARY] inst={} def={} | "
                    + "summaries.size={} totalLlmCalls={} totalTokensUsed={} totalToolCalls={} "
                    + "totalKnowledgeCalls={} allArtifacts.size={}",
                instance.getInstanceId(), instance.getDefinitionId(),
                summaries.size(), totalLlmCalls, totalTokensUsed, totalToolCalls,
                totalKnowledgeCalls, allArtifacts.size());

            return sb.toString();
        } catch (Exception e) {
            log.warn("[HistoryMergeService] Failed to generate local task summary: {}", e.getMessage());
            return "任务总结生成失败";
        }
    }

    /**
     * ★ 构建流程级任务摘要 — 综合描述本次流程执行的目标/输入/输出/结果。
     *
     * <p>结构：流程名称 + 步骤数 + 总体状态 + 产出物数量 + 关键活动列表</p>
     */
    private String buildFlowLevelTaskSummary(ProcessInstance instance, ProcessDefinition definition,
                                             List<SkillExecutionSummary> summaries) {
        StringBuilder sb = new StringBuilder();
        // 流程名称
        String flowName = definition.getName() != null ? definition.getName() :
                           definition.getDefinitionId();
        sb.append("**流程:** ").append(flowName).append("\n");
        // 实例ID（截短显示）
        String instId = instance.getInstanceId();
        if (instId != null && instId.length() > 12) {
            instId = instId.substring(0, 12) + "...";
        }
        sb.append("**实例:** `").append(instId).append("`\n");

        // 步骤数 + 完成状态分布
        int completed = 0, failed = 0, paused = 0, skipped = 0;
        for (SkillExecutionSummary s : summaries) {
            if (ActivityStatus.COMPLETED.matches(s.getStatus())) completed++;
            else if (ActivityStatus.FAILED.matches(s.getStatus())) failed++;
            else if (ActivityStatus.PAUSED.matches(s.getStatus())) paused++;
            else if (ActivityStatus.SKIPPED.matches(s.getStatus())) skipped++;
        }
        sb.append("**步骤执行情况:** 共 ").append(summaries.size()).append(" 步 — ");
        sb.append("✅").append(completed).append(" ❌").append(failed)
          .append(" ⏸️").append(paused).append(" ⏭️").append(skipped).append("\n");

        // 关键活动清单
        if (!summaries.isEmpty()) {
            sb.append("**关键活动:** ");
            int shown = 0;
            for (SkillExecutionSummary s : summaries) {
                if (shown >= 5) {
                    sb.append("...");
                    break;
                }
                if (shown > 0) sb.append(" → ");
                sb.append(s.getActivityDisplayName() != null ? s.getActivityDisplayName() : s.getActivityId());
                shown++;
            }
            sb.append("\n");
        }

        return sb.toString();
    }
}
