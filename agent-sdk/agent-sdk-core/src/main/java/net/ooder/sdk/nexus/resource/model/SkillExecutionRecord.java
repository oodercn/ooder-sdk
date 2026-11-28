package net.ooder.sdk.nexus.resource.model;

import java.util.Map;

/**
 * 技能**执行记录**（异步执行的富结果）。
 *
 * <p>★ 2026-10-07（批 2b-5）：由 {@code SkillResult} **重命名**而来 —— 与 L0 技能契约
 * {@code net.ooder.skills.executor.SkillResult}（同步一次调用的 {@code {ok,data,error}} 值对象）
 * **同名不同物**。二者语义不同（前者是执行记录：executionId/耗时/输出/错误码；后者是调用结果），
 * 强行并集会产生泄漏类型，故按"消除同名"原则重命名本类。</p>
 */
public class SkillExecutionRecord {

    private String executionId;
    private String skillId;
    private boolean success;
    private Map<String, Object> output;
    private String errorMessage;
    private String errorCode;
    private long startTime;
    private long endTime;
    private long duration;

    public String getExecutionId() { return executionId; }
    public void setExecutionId(String executionId) { this.executionId = executionId; }

    public String getSkillId() { return skillId; }
    public void setSkillId(String skillId) { this.skillId = skillId; }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public Map<String, Object> getOutput() { return output; }
    public void setOutput(Map<String, Object> output) { this.output = output; }

    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }

    public long getStartTime() { return startTime; }
    public void setStartTime(long startTime) { this.startTime = startTime; }

    public long getEndTime() { return endTime; }
    public void setEndTime(long endTime) { this.endTime = endTime; }

    public long getDuration() { return duration; }
    public void setDuration(long duration) { this.duration = duration; }
}
