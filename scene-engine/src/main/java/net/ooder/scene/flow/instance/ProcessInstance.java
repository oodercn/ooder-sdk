package net.ooder.scene.flow.instance;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.persistence.VfsFolder;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.bpm.client.ActivityInst;
import net.ooder.bpm.client.ActivityInstHistory;
import net.ooder.bpm.client.ProcessDef;
import net.ooder.bpm.client.ProcessDefVersion;
import net.ooder.bpm.client.ProcessInst;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程实例 - 运行时流程执行状态。
 *
 * <p>每个流程实例引用一个 ProcessDefinition，记录运行时状态、执行上下文、
 * 检查点等信息，支持暂停/恢复/回滚等生命周期管理。</p>
 */
public class ProcessInstance  {

    /** 实例唯一ID */
    private String instanceId;

    /** 引用的流程定义ID */
    private String definitionId;

    /** 流程状态 */
    private ProcessStatus status;

    /** 绑定的SceneGroup ID */
    private String sceneGroupId;

    /** 绑定的项目ID */
    private String projectId;

    /** 发起人ID */
    private String userId;

    /** 执行上下文 */
    private Map<String, Object> context = new HashMap<>();

    /** 泳道实例列表 */
    private List<SwimLaneInstance> swimLaneInstances = new ArrayList<>();

    /** 执行令牌列表 */
    private List<Token> tokens = new ArrayList<>();

    /** 当前活动ID */
    private String currentActivityId;

    /** 当前重试计数 */
    private int currentRetryCount;

    /** 开始时间 */
    private long startTime;

    /** 结束时间 */
    private long endTime;

    /** 最近错误 */
    private String lastError;

    /** 检查点快照（用于恢复） */
    private Map<String, Object> snapshot = new HashMap<>();

    /** 扩展属性 - 存储关键上下文引用信息（VFS-path, sceneGroup快照ID, 知识库关联KEY等） */
    private Map<String, Object> extensions = new HashMap<>();

    public ProcessInstance() {}

    // ===== Getters & Setters =====

    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }

    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }

    public ProcessStatus getStatus() { return status; }
    public void setStatus(ProcessStatus status) { this.status = status; }

    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }

    public String getProjectId() { return projectId; }
    public void setProjectId(String projectId) { this.projectId = projectId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public Map<String, Object> getContext() { return context; }
    public void setContext(Map<String, Object> context) { this.context = context != null ? context : new HashMap<>(); }

    public List<SwimLaneInstance> getSwimLaneInstances() { return swimLaneInstances; }
    public void setSwimLaneInstances(List<SwimLaneInstance> swimLaneInstances) { this.swimLaneInstances = swimLaneInstances != null ? swimLaneInstances : new ArrayList<>(); }

    public List<Token> getTokens() { return tokens; }
    public void setTokens(List<Token> tokens) { this.tokens = tokens != null ? tokens : new ArrayList<>(); }

    public String getCurrentActivityId() { return currentActivityId; }
    public void setCurrentActivityId(String currentActivityId) { this.currentActivityId = currentActivityId; }

    /**
     * ★★★ A-2 修复 (2026-07-23): 获取活动状态的活动ID（过滤 SUSPENDED/WAITING_MERGE 中止状态）
     *
     * <p>用于 resumeActivity 等需要找真正激活状态的场景。当 currentActivityId 对应活动
     * 处于 SUSPENDED/WAITING_MERGE（子流程完成但存在分裂，等待汇聚）时，
     * 遍历泳道找真正激活的活动（RUNNING/PAUSED/EVENT_WAITING）。</p>
     */
    public String getActiveActivityId() {
        if (currentActivityId != null) {
            ActivityInstance current = findActivityInstance(currentActivityId);
            if (current != null && current.getStatus() != ActivityStatus.SUSPENDED
                && current.getStatus() != ActivityStatus.WAITING_MERGE) {
                return currentActivityId;
            }
        }
        for (SwimLaneInstance lane : swimLaneInstances) {
            for (ActivityInstance ai : lane.getActivities()) {
                ActivityStatus st = ai.getStatus();
                if (st == ActivityStatus.RUNNING
                    || st == ActivityStatus.PAUSED
                    || st == ActivityStatus.EVENT_WAITING) {
                    return ai.getActivityId();
                }
            }
        }
        return currentActivityId;
    }

    /**
     * ★★★ 2026-11-06（D-W17 续跑语义）：获取"未完成活动集合"，供流程恢复时按集合续跑。
     *
     * <p><b>为什么不复用 {@link #getActiveActivityId()}</b>：该方法只返回<b>一个</b>活动，
     * 用于 resumeActivity 这类单点场景。而本引擎存在两类"多活动同时在途"：</p>
     * <ul>
     *   <li><b>真并行</b>：{@code splitMode=AND_SPLIT} + {@code joinMode=AND_JOIN}
     *       （实测 62 个流程定义中有 2 个：{@code persistence-layer-subflow}、{@code patent-review-scene}）；</li>
     *   <li><b>事件旁支</b>：{@code AGENT_EVENT} 自活埋点，主流程推进的同时事件分支独立激活，
     *       其活动实例状态为 {@code EVENT_WAITING}（实测 {@code integrate-subflow}、{@code understand-subflow}、
     *       {@code bpm-scene}、{@code architect-pipeline}）。</li>
     * </ul>
     *
     * <p>因此续跑必须取集合：{@code currentActivityId} + 各泳道中状态为
     * RUNNING / PAUSED / <b>EVENT_WAITING</b> 的活动 + 各令牌指向的活动（去重、保序）。
     * {@code SUSPENDED} / {@code WAITING_MERGE} 与 {@link #getActiveActivityId()} 口径一致，
     * 视为"等待汇聚的中止态"，不主动续跑。</p>
     *
     * @return 未完成活动ID集合；空集合表示无可续跑活动
     */
    public java.util.List<String> getActiveActivityIds() {
        java.util.List<String> ids = new java.util.ArrayList<>();
        if (currentActivityId != null) {
            // ★ 2026-11-06 实测修正：快照里的"当前活动"状态通常是 PENDING（未被标记 RUNNING），
            //   若只认 RUNNING/PAUSED/EVENT_WAITING 会把全部可续跑实例判成 NO_RESUMABLE_ACTIVITY。
            //   故 currentActivityId 采用"排除法"：只有终态/等待汇聚态才不续跑。
            ActivityInstance cur = findActivityInstance(currentActivityId);
            if (cur == null || !isResumeBlockedStatus(cur.getStatus())) {
                ids.add(currentActivityId);
            }
        }
        for (SwimLaneInstance lane : swimLaneInstances) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai == null || ai.getActivityId() == null) {
                    continue;
                }
                if (!isResumableStatus(ai.getStatus())) {
                    continue;
                }
                if (!ids.contains(ai.getActivityId())) {
                    ids.add(ai.getActivityId());
                }
            }
        }
        if (tokens != null) {
            for (Token t : tokens) {
                if (t == null || t.getCurrentActivityId() == null) {
                    continue;
                }
                ActivityInstance ai = findActivityInstance(t.getCurrentActivityId());
                if (ai != null && !isResumableStatus(ai.getStatus())) {
                    continue;
                }
                if (!ids.contains(t.getCurrentActivityId())) {
                    ids.add(t.getCurrentActivityId());
                }
            }
        }
        return ids;
    }

    /** 续跑可接受的活动状态（与 getActiveActivityId 同口径，另确保覆盖 EVENT_WAITING）。 */
    private static boolean isResumableStatus(ActivityStatus st) {
        return st == ActivityStatus.RUNNING
            || st == ActivityStatus.PAUSED
            || st == ActivityStatus.EVENT_WAITING;
    }

    /** 当前活动"不可续跑"的阻塞态：终态 + 等待汇聚（与 getActiveActivityId 口径一致）。 */
    private static boolean isResumeBlockedStatus(ActivityStatus st) {
        if (st == null) {
            return false;
        }
        return st.isTerminal()
            || st == ActivityStatus.SUSPENDED
            || st == ActivityStatus.WAITING_MERGE
            || st == ActivityStatus.WITHDRAWN
            || st == ActivityStatus.RETURNED;
    }

    public int getCurrentRetryCount() { return currentRetryCount; }
    public void setCurrentRetryCount(int currentRetryCount) { this.currentRetryCount = currentRetryCount; }

    public long getStartTimeMillis() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }

    public long getEndTimeMillis() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }

    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }

    public Map<String, Object> getSnapshot() { return snapshot; }
    public void setSnapshot(Map<String, Object> snapshot) { this.snapshot = snapshot != null ? snapshot : new HashMap<>(); }

    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) { this.extensions = extensions != null ? extensions : new HashMap<>(); }

    /** 设置扩展属性 */
    public void setExtension(String key, Object value) { this.extensions.put(key, value); }

    /** 获取扩展属性 */
    public Object getExtension(String key) { return this.extensions.get(key); }

    /**
     * 查找指定活动ID的实例
     */
    public ActivityInstance findActivityInstance(String activityId) {
        for (SwimLaneInstance lane : swimLaneInstances) {
            ActivityInstance instance = lane.findActivityInstance(activityId);
            if (instance != null) {
                return instance;
            }
        }
        return null;
    }

    /**
     * 更新指定活动的状态
     */
    public void updateActivityStatus(String activityId, ActivityStatus status) {
        ActivityInstance instance = findActivityInstance(activityId);
        if (instance != null) {
            instance.setStatus(status);
        }
    }

    /**
     * 保存检查点（当前流程状态的快照）
     */
    public void saveCheckpoint() {
        this.snapshot = new HashMap<>();
        this.snapshot.put("instanceId", instanceId);
        this.snapshot.put("definitionId", definitionId);
        this.snapshot.put("status", status != null ? status.name() : null);
        this.snapshot.put("currentActivityId", currentActivityId);
        this.snapshot.put("currentRetryCount", currentRetryCount);
        this.snapshot.put("context", new HashMap<>(context));
        this.snapshot.put("timestamp", System.currentTimeMillis());
    }

    // ===== 事件分支管理（AGENT_EVENT自活分裂） =====

    /**
     * ★ 记录事件分支关系 — AGENT_EVENT自活触发后，产生与主流程平级的一级图层分支。
     *
     * <p>事件分支拥有全新的activityInstId，与主流程平级渲染，
     * 后续内容（工具调用、产出物等）安全渲染到该activityInstId下。</p>
     *
     * @param mainTokenId 主分支Token ID
     * @param eventTokenId 事件分支Token ID
     * @param activityId 触发分裂的AGENT_EVENT活动ID
     * @param eventActivityInstId 自活产生的全新ActivityInstance ID（一级图层）
     */
    public void registerEventBranch(String mainTokenId, String eventTokenId,
                                     String activityId, String eventActivityInstId) {
        @SuppressWarnings("unchecked")
        Map<String, List<Map<String, String>>> branches =
            (Map<String, List<Map<String, String>>>) context.computeIfAbsent(
                "_eventBranches", k -> new HashMap<String, List<Map<String, String>>>());
        List<Map<String, String>> branchList = branches.computeIfAbsent(
            activityId, k -> new ArrayList<>());
        Map<String, String> branchInfo = new HashMap<>();
        branchInfo.put("mainTokenId", mainTokenId);
        branchInfo.put("eventTokenId", eventTokenId);
        branchInfo.put("eventActivityInstId", eventActivityInstId);
        branchInfo.put("status", "WAITING");
        branchInfo.put("createdAt", String.valueOf(System.currentTimeMillis()));
        branchList.add(branchInfo);
    }

    /**
     * ★ 获取指定活动的事件分支列表
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, String>> getEventBranches(String activityId) {
        Map<String, List<Map<String, String>>> branches =
            (Map<String, List<Map<String, String>>>) context.get("_eventBranches");
        if (branches == null) return null;
        List<Map<String, String>> list = branches.get(activityId);
        return list != null && !list.isEmpty() ? list : null;
    }

    /**
     * ★ 事件分支完成通知 — 更新分支状态
     */
    @SuppressWarnings("unchecked")
    public void notifyEventBranchCompleted(String eventTokenId, String activityId) {
        Map<String, List<Map<String, String>>> branches =
            (Map<String, List<Map<String, String>>>) context.get("_eventBranches");
        if (branches == null) return;
        List<Map<String, String>> list = branches.get(activityId);
        if (list == null) return;
        for (Map<String, String> branch : list) {
            if (eventTokenId.equals(branch.get("eventTokenId"))) {
                branch.put("status", "COMPLETED");
                branch.put("completedAt", String.valueOf(System.currentTimeMillis()));
                break;
            }
        }
    }

    // ===== VFS Folder接口 — 所有文件操作通过此接口获取Folder =====
    // 注意：以下getter方法添加@JSONField(serialize = false)，
    // 避免fastjson序列化时递归调用导致StackOverflowError

    /**
     * ★ 获取流程实例的VFS根Folder — 读写权限
     * 所有流程参与者可通过此Folder读写流程实例数据。
     * 路径: process-inst/{instanceId}
     */
    @JSONField(serialize = false)
    public VfsFolder getVfsRoot() {
        return VfsFolder.processInst(instanceId);
    }

    /**
     * ★ 获取流程定义的VFS Folder — 只读权限
     * 用于读取流程定义的静态配置（definition.json, prompt.md等）。
     * 路径: process-def/{definitionId}
     */
    @JSONField(serialize = false)
    public VfsFolder getDefinitionFolder() {
        return VfsFolder.processDef(definitionId);
    }

    /**
     * ★ 获取当前活动实例的VFS Folder — 当前参与者读写
     * 路径: process-inst/{instanceId}/activities/{activityId}
     */
    @JSONField(serialize = false)
    public VfsFolder getCurrentActivityFolder() {
        return currentActivityId != null ? VfsFolder.activityInst(instanceId, currentActivityId) : null;
    }

    /**
     * ★ 获取指定活动实例的VFS Folder
     */
    @JSONField(serialize = false)
    public VfsFolder getActivityFolder(String activityId) {
        return VfsFolder.activityInst(instanceId, activityId);
    }

    /**
     * ★ 获取知识缓存VFS Folder — 读写
     * 路径: process-inst/{instanceId}/.nlp-cache
     */
    @JSONField(serialize = false)
    public VfsFolder getKnowledgeFolder() {
        return VfsFolder.knowledgeCache(instanceId);
    }

    /**
     * ★ 获取归档VFS Folder — 读写
     */
    @JSONField(serialize = false)
    public VfsFolder getArchiveFolder() {
        return VfsFolder.archive(instanceId);
    }

    /**
     * ★ 获取历史VFS Folder — 增量写
     */
    @JSONField(serialize = false)
    public VfsFolder getHistoryFolder(String historyId) {
        return VfsFolder.activityHistory(instanceId, historyId);
    }

    /**
     * ★ 申请创建新子文件夹 — 用于Skills执行中的临时文件存储
     * 在当前活动实例目录下创建子目录。
     */
    @JSONField(serialize = false)
    public VfsFolder createActivitySubFolder(String subFolderName, VfsFolder.FolderType type) {
        VfsFolder activityFolder = getCurrentActivityFolder();
        if (activityFolder == null) {
            activityFolder = getVfsRoot();
        }
        return activityFolder.subFolder(subFolderName, type);
    }

    /**
     * ★ 获取临时文件VFS Folder — 读写
     * 用于Skill执行中的临时产出物。
     */
    @JSONField(serialize = false)
    public VfsFolder getTempFolder() {
        return VfsFolder.temp(instanceId);
    }

    /**
     * ★ 获取场景组VFS Folder — 读写
     * 路径: process-inst/{instanceId}/activities/{activityId}/scene-group/{sceneGroupId}
     */
    @JSONField(serialize = false)
    public VfsFolder getSceneGroupFolder(String activityId, String sceneGroupId) {
        return VfsFolder.sceneGroup(instanceId, activityId, sceneGroupId);
    }

    /** 执行耗时（毫秒） */
    public long getDuration() {
        if (startTime > 0 && endTime > 0) {
            return endTime - startTime;
        }
        return 0;
    }

    /** 是否在终态 */
    public boolean isTerminal() {
        return status == ProcessStatus.COMPLETED || status == ProcessStatus.FAILED
            || status == ProcessStatus.CANCELLED || status == ProcessStatus.ARCHIVED;
    }

    /** 是否已归档（归档后不允许回退） */
    public boolean isArchived() {
        return status == ProcessStatus.ARCHIVED;
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final ProcessInstance instance = new ProcessInstance();

        public Builder instanceId(String instanceId) { instance.instanceId = instanceId; return this; }
        public Builder definitionId(String definitionId) { instance.definitionId = definitionId; return this; }
        public Builder status(ProcessStatus status) { instance.status = status; return this; }
        public Builder sceneGroupId(String sceneGroupId) { instance.sceneGroupId = sceneGroupId; return this; }
        public Builder projectId(String projectId) { instance.projectId = projectId; return this; }
        public Builder userId(String userId) { instance.userId = userId; return this; }
        public Builder context(Map<String, Object> context) { instance.context = context != null ? context : new HashMap<>(); return this; }
        public Builder swimLaneInstances(List<SwimLaneInstance> swimLaneInstances) { instance.swimLaneInstances = swimLaneInstances != null ? swimLaneInstances : new ArrayList<>(); return this; }
        public Builder tokens(List<Token> tokens) { instance.tokens = tokens != null ? tokens : new ArrayList<>(); return this; }
        public Builder currentActivityId(String currentActivityId) { instance.currentActivityId = currentActivityId; return this; }
        public Builder currentRetryCount(int currentRetryCount) { instance.currentRetryCount = currentRetryCount; return this; }
        public Builder startTime(long startTime) { instance.startTime = startTime; return this; }
        public Builder endTime(long endTime) { instance.endTime = endTime; return this; }
        public Builder lastError(String lastError) { instance.lastError = lastError; return this; }
        public Builder snapshot(Map<String, Object> snapshot) { instance.snapshot = snapshot != null ? snapshot : new HashMap<>(); return this; }
        public Builder extensions(Map<String, Object> extensions) { instance.extensions = extensions != null ? extensions : new HashMap<>(); return this; }

        public ProcessInstance build() { return instance; }
    }

    @Override
    public String toString() {
        return "ProcessInstance{" +
                "instanceId='" + instanceId + '\'' +
                ", definitionId='" + definitionId + '\'' +
                ", status=" + status +
                ", currentActivityId='" + currentActivityId + '\'' +
                ", lanes=" + swimLaneInstances.size() +
                '}';
    }
}
