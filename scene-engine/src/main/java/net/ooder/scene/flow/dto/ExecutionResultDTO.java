package net.ooder.scene.flow.dto;

import java.util.Map;

/**
 * 执行结果 DTO — 替换 SkillFlowEngine.getResult 的手动 Map 构建
 *
 * <p>context 字段保留 Map 类型，因其结构为动态数据。</p>
 */
public class ExecutionResultDTO {

    private String instanceId;
    private String definitionId;
    private String status;
    private String currentActivityId;
    private Map<String, Object> context;
    private long duration;
    private String error;

    public static ExecutionResultDTO fromInstance(String instanceId, String definitionId,
                                                   String status, String currentActivityId,
                                                   Map<String, Object> context, long duration,
                                                   String error) {
        ExecutionResultDTO dto = new ExecutionResultDTO();
        dto.instanceId = instanceId;
        dto.definitionId = definitionId;
        dto.status = status;
        dto.currentActivityId = currentActivityId;
        dto.context = context;
        dto.duration = duration;
        dto.error = error;
        return dto;
    }

    public String getInstanceId() { return instanceId; }
    public void setInstanceId(String instanceId) { this.instanceId = instanceId; }

    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getCurrentActivityId() { return currentActivityId; }
    public void setCurrentActivityId(String currentActivityId) { this.currentActivityId = currentActivityId; }

    public Map<String, Object> getContext() { return context; }
    public void setContext(Map<String, Object> context) { this.context = context; }

    public long getDuration() { return duration; }
    public void setDuration(long duration) { this.duration = duration; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
}