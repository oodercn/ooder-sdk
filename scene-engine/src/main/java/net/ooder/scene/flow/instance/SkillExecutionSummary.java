package net.ooder.scene.flow.instance;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONReader;
import com.alibaba.fastjson2.JSONWriter;
import com.alibaba.fastjson2.TypeReference;
import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.bpm.enums.ActivityStatus;

import java.util.*;

/**
 * 技能执行摘要 — 每个Skill执行完毕后写入HISTORY层的结构化摘要。
 *
 * <p>用于：</p>
 * <ul>
 *   <li>SSE flow_step事件组装（本地读取，无需LLM）</li>
 *   <li>流程结束后本地生成taskSummary（替代LLM生成）</li>
 *   <li>前端任务列表+详细办理情况展示</li>
 * </ul>
 *
 * <p>★ 重构(2026-08-09): 使用 Fastjson2 替代手工 Map 序列化/反序列化。
 * 消除 fromMap/toMap/toSafeMap 手工 Map 转换，改用 JSON.parseObject/JSON.toJSONString。</p>
 */
public class SkillExecutionSummary {

    private String activityId;
    private String activityDisplayName;
    /** ★ 富化活动描述 — 包含类型上下文信息，用于前端详细展示和任务摘要 */
    private String activityRichDescription;
    private String status; // COMPLETED / FAILED / PAUSED / SKIPPED
    private long startedAt;
    private long completedAt;
    private long durationMs;

    /** 执行摘要文本（1-2句） */
    private String summary;

    /** 产出物列表 */
    private List<ArtifactInfo> artifacts = new ArrayList<>();

    /** 工具调用记录 */
    private List<ToolCallRecord> toolCalls = new ArrayList<>();

    /** LLM调用次数 */
    private int llmCalls;

    /** Token消耗 */
    private int tokensUsed;

    /** 是否需要人工确认 */
    private boolean humanConfirmRequired;

    /** 人工确认结果（如有） */
    private String humanConfirmResult;

    /** 分支信息（AND_SPLIT产生的并行分支） */
    private List<String> branchIds;

    /** 合并来源（AND_JOIN来自哪些分支） */
    private List<String> mergeFromBranches;

    /** ★ 任务分析文本 — 该活动的分析结论（如意图分类、决策依据等） */
    private String taskAnalysis;

    /** ★ LLM上下文摘要 — 该活动消耗的LLM上下文摘要（模型/温度/prompt特征等） */
    private String llmContextSummary;

    /** ★ 知识库调用记录 — 该活动从知识库读取的数据 */
    private List<KnowledgeCallRecord> knowledgeCalls = new ArrayList<>();

    /** ★★★ 重构(2026-08-09): 子流程阶段列表 — 每个子流程活动聚合为一个 ChildStageRecord */
    private List<ChildStageRecord> childStages = new ArrayList<>();

    /** ★★★ 重构(2026-08-09): 子流程实例ID — mergeChildProcessHistoryToParent 写入 */
    private String childProcessInstId;

    /** ★★★ 重构(2026-08-09): 子流程定义ID — mergeChildProcessHistoryToParent 写入 */
    private String childProcessDefId;

    /** ★★★ 重构(2026-08-09): 子流程名称 — mergeChildProcessHistoryToParent 写入 */
    private String childProcessName;


    /**
     * ★★★ 新增(2026-08-09): 从path提取文件名作为title
     * <p>规则: 统一反斜杠为斜杠后取最后一段; 空path返回null(序列化时省略)。
     * 与前端 _getArtifactTitle 的 <code>path.split('/') 取末段</code> 兜底逻辑对齐。</p>
     */
    public static String extractTitleFromPath(String path) {
        if (path == null || path.isEmpty()) return null;
        String normalized = path.replace('\\', '/');
        int idx = normalized.lastIndexOf('/');
        return idx >= 0 ? normalized.substring(idx + 1) : normalized;
    }

    // ===== 产出物信息 =====

    /**
     * ★★★ P0/audit(2026-08-14): 是否为设计数据(非真实文件产物)
     *
     * <p>设计数据(genJson/className)是 LLM 生成的设计载荷或类名引用。
     * <b>className 类型</b>永远无落盘文件，应过滤；
     * <b>genJson 类型</b>仅在 className 缺失(path 为空)时视为设计数据，
     * className 存在时 path 为真实 .cls 路径格式(view/Studio.cls)，代表预期落盘文件，应保留展示
     * (与前端 NlpChatInlineFlow.js L3790 "genJson 不再过滤" 语义对齐)。</p>
     *
     * <p>统一过滤规则，供以下消费端使用:</p>
     * <ul>
     *   <li>HistoryMergeService.generateSummaryMd — 产出物清单</li>
     *   <li>SkillFlowEngine.generateLocalTaskSummary — mdContent 产出物清单</li>
     *   <li>SkillExecutionSummary.toStepMarkdown — flow_step mdContent 产出物</li>
     *   <li>SseEventAssembler.buildFlowCompleteEvent — artifactSummary/stageResults</li>
     *   <li>SseEventPushListener.enrichWithHistorySummary — flow_step artifacts</li>
     * </ul>
     *
     * @param a 产出物
     * @return true=设计数据,应过滤; false=真实文件产物
     */
    public static boolean isDesignDataArtifact(ArtifactInfo a) {
        if (a == null) return true;
        String type = a.getType() != null ? a.getType().toLowerCase() : "";
        if ("classname".equals(type)) return true;
        if ("genjson".equals(type)) {
            return a.getPath() == null || a.getPath().isEmpty();
        }
        return false;
    }

    public static class ArtifactInfo {
        private String type;    // cls / java / json / vfs-path
        private String path;    // 文件路径
        private String action;  // created / updated / deleted
        /** ★ B-4b: 产出物标题 — 优先使用显式title，否则从path提取文件名 */
        private String title;
        /** ★ P0/audit: 生产者标识 — 工具名/LLM标识/编排器名，如 vfs_file_write / nlp_pipeline / db_first */
        private String producer;
        /** ★ P0/audit: 生产时间戳 — 产出物实际生成时间，与事件时间解耦 */
        private long createdAt;
        /** ★ P0/audit: 内容概要 — 产出物用途说明，前端展示时帮助用户理解 */
        private String description;
        /** ★ P0/audit: 文件大小(字节) — VfsFileWriteTool 等工具返回的实际大小 */
        private int size;
        /** ★ P3/audit: 产出物版本号 — 同路径文件每次变更递增，用于追踪变更历史 */
        private int version;

        public ArtifactInfo() {}

        /**
         * ★★★ 新增(2026-08-09): 构造时自动从path提取文件名作为title
         * <p>与前端 _getArtifactTitle 兜底规则一致(取最后一个路径段)，
         * 生产端统一免去手工 title 赋值。</p>
         */
        public ArtifactInfo(String type, String path, String action) {
            this.type = type; this.path = path; this.action = action;
            this.title = extractTitleFromPath(path);
            this.createdAt = System.currentTimeMillis();
            this.version = 1;
        }

        /**
         * ★★★ P0/audit(2026-08-14): 全参构造 — 含 producer/createdAt
         */
        public ArtifactInfo(String type, String path, String action, String producer, long createdAt) {
            this.type = type; this.path = path; this.action = action;
            this.title = extractTitleFromPath(path);
            this.producer = producer;
            this.createdAt = createdAt;
            this.version = 1;
        }

        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getPath() { return path; }
        public void setPath(String path) { this.path = path; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getProducer() { return producer; }
        public void setProducer(String producer) { this.producer = producer; }
        public long getCreatedAt() { return createdAt; }
        public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public int getSize() { return size; }
        public void setSize(int size) { this.size = size; }
        public int getVersion() { return version; }
        public void setVersion(int version) { this.version = version; }
    }

    // ===== 工具调用记录 =====

    public static class ToolCallRecord {
        /** ★ 工具名 — 兼容 WORKING 层旧数据 "tool" key(fastjson2 alternateNames) */
        @JSONField(name = "toolName", alternateNames = {"tool"})
        private String toolName;
        private boolean success;
        private long durationMs;
        private String error;
        /** ★ D-01-B1: 工具分类 — thinking/file_read/file_write/cli_execute/knowledge_search/code_search/mcp/other */
        private String type;
        /** ★ D-01-B1: 工具输入参数(完整JSON) — 使用Fastjson2 JSONObject, 保留动态字段弹性 */
        private Map<String, Object> input;
        /** ★ D-01-B1: 工具输出结果(可以是String/Map/List),VFS持久化时截断至10KB */
        private Object output;
        /** ★ D-01-B1: 流式状态 — running/completed/failed */
        private String status;
        /** ★★★ 重构(2026-08-09): 工具调用时间戳 — 由 BaseChatScene.persistFcLoopResultToWorkflow 写入 */
        private long timestamp;

        public ToolCallRecord() {}

        public ToolCallRecord(String toolName, boolean success, long durationMs) {
            this.toolName = toolName; this.success = success; this.durationMs = durationMs;
        }

        public String getToolName() { return toolName; }
        public void setToolName(String toolName) { this.toolName = toolName; }
        public boolean isSuccess() { return success; }
        public void setSuccess(boolean success) { this.success = success; }
        public long getDurationMs() { return durationMs; }
        public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
        public String getError() { return error; }
        public void setError(String error) { this.error = error; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public Map<String, Object> getInput() { return input; }
        public void setInput(Map<String, Object> input) { this.input = input; }
        public Object getOutput() { return output; }
        public void setOutput(Object output) { this.output = output; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public long getTimestamp() { return timestamp; }
        public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
    }

    // ===== 知识库调用记录 =====

    public static class KnowledgeCallRecord {
        /** 知识作用域: flow/lane/activity/page/conversation */
        private String scope;
        /** 知识层级: context/output/feedback/config/rule */
        private String layer;
        /** scope内的标识符 (如 activityId) */
        private String scopeId;
        /** 知识条数 */
        private int keyCount;
        /** 关键键名 (逗号分隔) */
        private String keyNames;
        /** ★ D-03-B3: 查询文本 */
        private String query;
        /** ★ D-03-B3: 返回条数(topK) */
        private int topK;
        /** ★ D-03-B3: 检索结果详情 — 强类型 Bean, 替代 Map<String, Object> */
        private List<KnowledgeSearchResult> results;

        public KnowledgeCallRecord() {}

        public KnowledgeCallRecord(String scope, String layer, String scopeId, int keyCount, String keyNames) {
            this.scope = scope; this.layer = layer; this.scopeId = scopeId;
            this.keyCount = keyCount; this.keyNames = keyNames;
        }

        public String getScope() { return scope; }
        public void setScope(String scope) { this.scope = scope; }
        public String getLayer() { return layer; }
        public void setLayer(String layer) { this.layer = layer; }
        public String getScopeId() { return scopeId; }
        public void setScopeId(String scopeId) { this.scopeId = scopeId; }
        public int getKeyCount() { return keyCount; }
        public void setKeyCount(int keyCount) { this.keyCount = keyCount; }
        public String getKeyNames() { return keyNames; }
        public void setKeyNames(String keyNames) { this.keyNames = keyNames; }
        public String getQuery() { return query; }
        public void setQuery(String query) { this.query = query; }
        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }
        public List<KnowledgeSearchResult> getResults() { return results; }
        public void setResults(List<KnowledgeSearchResult> results) { this.results = results; }
    }

    // ===== 子流程阶段记录 =====

    /**
     * ★★★ 重构(2026-08-09): 子流程阶段记录 — 强类型 Bean 替代 Map<String, Object>
     *
     * <p>对应 HistoryMergeService.mergeChildProcessHistoryToParent 中构建的 childStages 列表。
     * 每个条目表示子流程中一个活动的执行摘要。</p>
     */
    public static class ChildStageRecord {
        private String activityId;
        private String displayName;
        private String status;
        private long durationMs;
        private String summary;
        private String taskAnalysis;
        private int llmCalls;
        private int tokensUsed;
        private boolean humanConfirmRequired;
        private List<ToolCallRecord> toolCalls = new ArrayList<>();
        private List<ArtifactInfo> artifacts = new ArrayList<>();

        public ChildStageRecord() {}

        public String getActivityId() { return activityId; }
        public void setActivityId(String activityId) { this.activityId = activityId; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public long getDurationMs() { return durationMs; }
        public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
        public String getSummary() { return summary; }
        public void setSummary(String summary) { this.summary = summary; }
        public String getTaskAnalysis() { return taskAnalysis; }
        public void setTaskAnalysis(String taskAnalysis) { this.taskAnalysis = taskAnalysis; }
        public int getLlmCalls() { return llmCalls; }
        public void setLlmCalls(int llmCalls) { this.llmCalls = llmCalls; }
        public int getTokensUsed() { return tokensUsed; }
        public void setTokensUsed(int tokensUsed) { this.tokensUsed = tokensUsed; }
        public boolean isHumanConfirmRequired() { return humanConfirmRequired; }
        public void setHumanConfirmRequired(boolean humanConfirmRequired) { this.humanConfirmRequired = humanConfirmRequired; }
        public List<ToolCallRecord> getToolCalls() { return toolCalls; }
        public void setToolCalls(List<ToolCallRecord> toolCalls) { this.toolCalls = toolCalls; }
        public List<ArtifactInfo> getArtifacts() { return artifacts; }
        public void setArtifacts(List<ArtifactInfo> artifacts) { this.artifacts = artifacts; }
    }

    // ===== Fastjson2 序列化/反序列化 =====

    /** ★★★ 重构(2026-08-09): 使用 Fastjson2 替代手工 Map 反序列化 */
    public static SkillExecutionSummary fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            return JSON.parseObject(json, SkillExecutionSummary.class,
                JSONReader.Feature.FieldBased);
        } catch (Exception e) {
            return null;
        }
    }

    /** ★★★ 重构(2026-08-09): 使用 Fastjson2 序列化为 JSON 字符串 */
    public String toJsonString() {
        return JSON.toJSONString(this,
            JSONWriter.Feature.FieldBased,
            JSONWriter.Feature.NotWriteDefaultValue);
    }

    /** ★★★ 重构(2026-08-09): 安全序列化 — 所有字段保证非 null, 用于 SSE 事件组装 */
    public String toSafeJsonString() {
        return JSON.toJSONString(this,
            JSONWriter.Feature.FieldBased,
            JSONWriter.Feature.WriteNulls,
            JSONWriter.Feature.NotWriteDefaultValue);
    }

    // ===== 产物/工具调用记录 归一化工具 (fastjson2) =====
    // ★★★ 重构(2026-08-09): 统一 WORKING 层(context/instance.context) List<Map> 载荷
    //   与类型化 Bean 列表间的转换，消除各生产/消费端的重复手工 Map 转换。
    //   生产端(写 WORKING 层): List<Bean> → List<Map>；消费端(读 WORKING 层): List<Map> → List<Bean>。

    /** List&lt;ArtifactInfo&gt; → context/WORKING层通用载荷 List&lt;Map&gt; */
    public static List<Map<String, Object>> artifactsToMaps(List<ArtifactInfo> artifacts) {
        if (artifacts == null) return new ArrayList<>();
        String json = JSON.toJSONString(artifacts,
            JSONWriter.Feature.FieldBased, JSONWriter.Feature.NotWriteDefaultValue);
        return JSON.parseObject(json, new TypeReference<List<Map<String, Object>>>() {});
    }

    /** context/WORKING层载荷(JSON化的List) → List&lt;ArtifactInfo&gt;，非List返回空列表 */
    public static List<ArtifactInfo> mapsToArtifacts(Object obj) {
        if (!(obj instanceof List)) return new ArrayList<>();
        String json = JSON.toJSONString(obj);
        return JSON.parseArray(json, ArtifactInfo.class);
    }

    /** List&lt;ToolCallRecord&gt; → context/WORKING层通用载荷 List&lt;Map&gt; */
    public static List<Map<String, Object>> toolCallsToMaps(List<ToolCallRecord> records) {
        if (records == null) return new ArrayList<>();
        String json = JSON.toJSONString(records,
            JSONWriter.Feature.FieldBased, JSONWriter.Feature.NotWriteDefaultValue);
        return JSON.parseObject(json, new TypeReference<List<Map<String, Object>>>() {});
    }

    /** context/WORKING层载荷(JSON化的List) → List&lt;ToolCallRecord&gt;，非List返回空列表 */
    public static List<ToolCallRecord> mapsToToolCalls(Object obj) {
        if (!(obj instanceof List)) return new ArrayList<>();
        String json = JSON.toJSONString(obj);
        return JSON.parseArray(json, ToolCallRecord.class);
    }

    /** ★ 生成本地MD格式的步骤摘要（供SSE flow_step推送） */
    public String toStepMarkdown() {
        StringBuilder sb = new StringBuilder();
        String statusIcon = ActivityStatus.COMPLETED.matches(status) ? "✅" :
                            ActivityStatus.FAILED.matches(status) ? "❌" :
                            ActivityStatus.PAUSED.matches(status) ? "⏸️" : "⏭️";
        sb.append("### ").append(statusIcon).append(" ").append(activityDisplayName != null ? activityDisplayName : activityId);
        if (durationMs > 0) {
            sb.append(" (").append(durationMs / 1000).append("s)");
        }
        sb.append("\n");

        if (summary != null && !summary.isEmpty()) {
            sb.append(summary).append("\n");
        }

        if (!artifacts.isEmpty()) {
            sb.append("\n**产出物:**\n");
            for (ArtifactInfo a : artifacts) {
                // ★★★ P0/audit(2026-08-14): 过滤设计数据(genJson/className)
                if (isDesignDataArtifact(a)) continue;
                if (a.path == null || a.path.isEmpty()) continue;
                String actionLabel = "created".equals(a.action) ? "新建" :
                                     "updated".equals(a.action) ? "更新" : "删除";
                sb.append("- `").append(a.path).append("` (").append(actionLabel).append(")\n");
            }
        }

        return sb.toString();
    }

    /** ★ 生成本地MD格式的任务总结（流程结束后从全部摘要生成） */
    public String toSummaryLine() {
        String statusIcon = ActivityStatus.COMPLETED.matches(status) ? "✅" :
                            ActivityStatus.FAILED.matches(status) ? "❌" :
                            ActivityStatus.PAUSED.matches(status) ? "⏸️" : "⏭️";
        String duration = durationMs > 0 ? " (" + (durationMs / 1000) + "s)" : "";
        String displayName = activityDisplayName != null ? activityDisplayName :
                             activityId != null ? activityId : "未知步骤";
        return statusIcon + " " + displayName + duration;
    }

    // ===== Getters & Setters =====

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }
    public String getActivityDisplayName() { return activityDisplayName; }
    public void setActivityDisplayName(String activityDisplayName) { this.activityDisplayName = activityDisplayName; }
    public String getActivityRichDescription() { return activityRichDescription; }
    public void setActivityRichDescription(String activityRichDescription) { this.activityRichDescription = activityRichDescription; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public long getStartedAt() { return startedAt; }
    public void setStartedAt(long startedAt) { this.startedAt = startedAt; }
    public long getCompletedAt() { return completedAt; }
    public void setCompletedAt(long completedAt) { this.completedAt = completedAt; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public List<ArtifactInfo> getArtifacts() { return artifacts; }
    public void setArtifacts(List<ArtifactInfo> artifacts) { this.artifacts = artifacts; }
    public List<ToolCallRecord> getToolCalls() { return toolCalls; }
    public void setToolCalls(List<ToolCallRecord> toolCalls) { this.toolCalls = toolCalls; }
    public int getLlmCalls() { return llmCalls; }
    public void setLlmCalls(int llmCalls) { this.llmCalls = llmCalls; }
    public int getTokensUsed() { return tokensUsed; }
    public void setTokensUsed(int tokensUsed) { this.tokensUsed = tokensUsed; }
    public boolean isHumanConfirmRequired() { return humanConfirmRequired; }
    public void setHumanConfirmRequired(boolean humanConfirmRequired) { this.humanConfirmRequired = humanConfirmRequired; }
    public String getHumanConfirmResult() { return humanConfirmResult; }
    public void setHumanConfirmResult(String humanConfirmResult) { this.humanConfirmResult = humanConfirmResult; }
    public List<String> getBranchIds() { return branchIds; }
    public void setBranchIds(List<String> branchIds) { this.branchIds = branchIds; }
    public List<String> getMergeFromBranches() { return mergeFromBranches; }
    public void setMergeFromBranches(List<String> mergeFromBranches) { this.mergeFromBranches = mergeFromBranches; }

    /** ★ 任务分析文本 */
    public String getTaskAnalysis() { return taskAnalysis; }
    public void setTaskAnalysis(String taskAnalysis) { this.taskAnalysis = taskAnalysis; }

    /** ★ LLM上下文摘要 */
    public String getLlmContextSummary() { return llmContextSummary; }
    public void setLlmContextSummary(String llmContextSummary) { this.llmContextSummary = llmContextSummary; }

    /** ★ 知识库调用记录 */
    public List<KnowledgeCallRecord> getKnowledgeCalls() { return knowledgeCalls; }
    public void setKnowledgeCalls(List<KnowledgeCallRecord> knowledgeCalls) { this.knowledgeCalls = knowledgeCalls; }

    /** ★★★ 重构(2026-08-09): 子流程阶段列表 */
    public List<ChildStageRecord> getChildStages() { return childStages; }
    public void setChildStages(List<ChildStageRecord> childStages) { this.childStages = childStages; }

    /** ★★★ 重构(2026-08-09): 子流程实例ID */
    public String getChildProcessInstId() { return childProcessInstId; }
    public void setChildProcessInstId(String childProcessInstId) { this.childProcessInstId = childProcessInstId; }

    /** ★★★ 重构(2026-08-09): 子流程定义ID */
    public String getChildProcessDefId() { return childProcessDefId; }
    public void setChildProcessDefId(String childProcessDefId) { this.childProcessDefId = childProcessDefId; }

    /** ★★★ 重构(2026-08-09): 子流程名称 */
    public String getChildProcessName() { return childProcessName; }
    public void setChildProcessName(String childProcessName) { this.childProcessName = childProcessName; }

    /** ★ 该活动是否有任何调用记录（工具/知识库/LLM） */
    public boolean hasAnyCallRecords() {
        return !toolCalls.isEmpty() || !knowledgeCalls.isEmpty() || llmCalls > 0;
    }
}