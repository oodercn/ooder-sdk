package net.ooder.scene.flow.instance;

import net.ooder.scene.flow.LlmAgentDelegate;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.persistence.VfsFolder;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.client.ActivityDef;
import net.ooder.bpm.client.ActivityInst;
import net.ooder.bpm.client.ActivityInstHistory;
import net.ooder.bpm.client.ProcessInst;
import net.ooder.bpm.client.RouteDef;

import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 活动实例 - 运行时活动执行状态。
 *
 * <p>每个活动实例引用一个 ActivityDefinition，记录运行时状态、输入输出上下文、
 * 检查点等信息，支持失败恢复和重试。</p>
 */
public class ActivityInstance  {

    /** 实例唯一ID */
    private String instanceId;

    /** 引用的活动定义ID */
    private String activityId;

    /** 所属流程实例ID */
    private String processInstanceId;

    /** 所属泳道实例ID */
    private String swimLaneInstanceId;

    /** 活动状态 */
    private ActivityStatus status;

    /** 输入上下文 */
    private Map<String, Object> inputContext = new HashMap<>();

    /** 输出上下文 */
    private Map<String, Object> outputContext = new HashMap<>();

    /** 开始时间 */
    private long startTime;

    /** 结束时间 */
    private long endTime;

    /** 重试次数 */
    private int retryCount;

    /** 错误信息 */
    private String error;

    /** 执行前状态快照（用于检查点恢复） */
    private Map<String, Object> checkpoint = new HashMap<>();

    /** 扩展属性 - 存储关键上下文引用信息（VFS-path, sceneGroup快照ID, 知识库关联KEY等） */
    private Map<String, Object> extensions = new HashMap<>();

    /** ★ LLM委托 — Step通过此接口获取LLM调用能力 */
    private transient LlmAgentDelegate llmDelegate;

    /** ★ 活动定义引用 — transient委托，不参与序列化，由引擎在执行时注入 */
    @JSONField(serialize = false)
    private transient ActivityDefinition activityDefinition;

    /** ★ 流程定义引用 — transient委托，不参与序列化，由引擎在执行时注入 */
    @JSONField(serialize = false)
    private transient ProcessDefinition processDefinition;

    public ActivityInstance() {}

    // ===== Getters & Setters =====

    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }

    public String getActivityId() { return activityId; }
    public void setActivityId(String activityId) { this.activityId = activityId; }

    public String getProcessInstanceId() { return processInstanceId; }
    public void setProcessInstanceId(String processInstanceId) { this.processInstanceId = processInstanceId; }

    public String getSwimLaneInstanceId() { return swimLaneInstanceId; }
    public void setSwimLaneInstanceId(String swimLaneInstanceId) { this.swimLaneInstanceId = swimLaneInstanceId; }

    public ActivityStatus getStatus() { return status; }
    public void setStatus(ActivityStatus status) { this.status = status; }

    public Map<String, Object> getInputContext() { return inputContext; }
    public void setInputContext(Map<String, Object> inputContext) { this.inputContext = inputContext != null ? inputContext : new HashMap<>(); }

    public Map<String, Object> getOutputContext() { return outputContext; }
    public void setOutputContext(Map<String, Object> outputContext) { this.outputContext = outputContext != null ? outputContext : new HashMap<>(); }

    /** 返回原始 long 类型的时间戳（毫秒） */
    public long getStartTimeMillis() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }

    public Date getEndTime() { return endTime > 0 ? new Date(endTime) : null; }
    /** 返回原始 long 类型的时间戳（毫秒） */
    public long getEndTimeMillis() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }

    public int getRetryCount() { return retryCount; }
    public void setRetryCount(int retryCount) { this.retryCount = retryCount; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public Map<String, Object> getCheckpoint() { return checkpoint; }
    public void setCheckpoint(Map<String, Object> checkpoint) { this.checkpoint = checkpoint != null ? checkpoint : new HashMap<>(); }

    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) { this.extensions = extensions != null ? extensions : new HashMap<>(); }

    /** 设置扩展属性 */
    public void setExtension(String key, Object value) { this.extensions.put(key, value); }

    /** 获取扩展属性 */
    public Object getExtension(String key) { return this.extensions.get(key); }

    // ===== LLM委托接口 =====

    /** ★ 获取LLM委托 — Step通过此接口统一调用LLM */
    @JSONField(serialize = false)
    public LlmAgentDelegate getLlmDelegate() { return llmDelegate; }

    /** ★ 设置LLM委托 — 由SkillFlowEngine在执行活动时注入 */
    public void setLlmDelegate(LlmAgentDelegate delegate) { this.llmDelegate = delegate; }

    // ===== 定义引用委托接口 =====

    /** ★ 获取活动定义引用 — 由SkillFlowEngine在执行活动时注入 */
    @JSONField(serialize = false)
    public ActivityDefinition getActivityDefinition() { return activityDefinition; }

    /** ★ 设置活动定义引用 */
    public void setActivityDefinition(ActivityDefinition def) { this.activityDefinition = def; }

    /** ★ 获取流程定义引用 — 由SkillFlowEngine在执行活动时注入 */
    @JSONField(serialize = false)
    public ProcessDefinition getProcessDefinition() { return processDefinition; }

    /** ★ 设置流程定义引用 */
    public void setProcessDefinition(ProcessDefinition def) { this.processDefinition = def; }

    // ===== 枚举 =====


    // ===== 便捷方法 =====

    /** 执行耗时（毫秒） */
    public long getDuration() {
        if (startTime > 0 && endTime > 0) {
            return endTime - startTime;
        }
        return 0;
    }

    /** 是否已完成（含跳过） */
    public boolean isTerminal() {
        return status == ActivityStatus.COMPLETED || status == ActivityStatus.FAILED || status == ActivityStatus.SKIPPED;
    }



    // ===== VFS Folder接口 — 所有文件操作通过此接口获取Folder =====
    // 注意：以下getter方法添加@JSONField(serialize = false)，
    // 避免fastjson序列化时递归调用导致StackOverflowError

    /**
     * ★ 获取活动实例的VFS根Folder — 当前参与者读写
     * 路径: process-inst/{processInstanceId}/activities/{activityId}
     */
    @JSONField(serialize = false)
    public VfsFolder getVfsRoot() {
        return VfsFolder.activityInst(processInstanceId, activityId);
    }

    /**
     * ★ 获取所属流程实例的VFS根Folder — 读写
     */
    @JSONField(serialize = false)
    public VfsFolder getProcessInstFolder() {
        return VfsFolder.processInst(processInstanceId);
    }

    /**
     * ★ 获取活动定义的VFS Folder — 只读
     * 需要流程定义ID，从extensions中读取。
     */
    @JSONField(serialize = false)
    public VfsFolder getActivityDefFolder() {
        String flowDefId = extensions != null ? (String) extensions.get("flowDefinitionId") : null;
        return flowDefId != null ? VfsFolder.activityDef(flowDefId, activityId) : null;
    }

    /**
     * ★ 获取历史VFS Folder — 增量写
     */
    @JSONField(serialize = false)
    public VfsFolder getHistoryFolder(String historyId) {
        return VfsFolder.activityHistory(processInstanceId, historyId);
    }

    /**
     * ★ 申请创建新子文件夹 — 用于Skills执行中的临时文件存储
     */
    @JSONField(serialize = false)
    public VfsFolder createSubFolder(String subFolderName, VfsFolder.FolderType type) {
        return getVfsRoot().subFolder(subFolderName, type);
    }

    /**
     * ★ 获取临时文件VFS Folder — 读写
     */
    @JSONField(serialize = false)
    public VfsFolder getTempFolder() {
        return VfsFolder.temp(processInstanceId);
    }

    /**
     * ★ 获取场景组VFS Folder — 读写
     * 路径: process-inst/{processInstanceId}/activities/{activityId}/scene-group/{sceneGroupId}
     */
    @JSONField(serialize = false)
    public VfsFolder getSceneGroupFolder(String sceneGroupId) {
        return VfsFolder.sceneGroup(processInstanceId, activityId, sceneGroupId);
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final ActivityInstance instance = new ActivityInstance();

        public Builder instanceId(String instanceId) { instance.instanceId = instanceId; return this; }
        public Builder activityId(String activityId) { instance.activityId = activityId; return this; }
        public Builder processInstanceId(String processInstanceId) { instance.processInstanceId = processInstanceId; return this; }
        public Builder swimLaneInstanceId(String swimLaneInstanceId) { instance.swimLaneInstanceId = swimLaneInstanceId; return this; }
        public Builder status(ActivityStatus status) { instance.status = status; return this; }
        public Builder inputContext(Map<String, Object> inputContext) { instance.inputContext = inputContext != null ? inputContext : new HashMap<>(); return this; }
        public Builder outputContext(Map<String, Object> outputContext) { instance.outputContext = outputContext != null ? outputContext : new HashMap<>(); return this; }
        public Builder startTime(long startTime) { instance.startTime = startTime; return this; }
        public Builder endTime(long endTime) { instance.endTime = endTime; return this; }
        public Builder retryCount(int retryCount) { instance.retryCount = retryCount; return this; }
        public Builder error(String error) { instance.error = error; return this; }
        public Builder checkpoint(Map<String, Object> checkpoint) { instance.checkpoint = checkpoint != null ? checkpoint : new HashMap<>(); return this; }
        public Builder extensions(Map<String, Object> extensions) { instance.extensions = extensions != null ? extensions : new HashMap<>(); return this; }

        public ActivityInstance build() { return instance; }
    }

    @Override
    public String toString() {
        return "ActivityInstance{" +
                "instanceId='" + instanceId + '\'' +
                ", activityId='" + activityId + '\'' +
                ", status=" + status +
                ", duration=" + getDuration() + "ms" +
                '}';
    }
}
