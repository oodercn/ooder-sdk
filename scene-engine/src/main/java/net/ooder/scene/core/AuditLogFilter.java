package net.ooder.scene.core;

/**
 * 审计日志过滤条件
 */
public class AuditLogFilter {
    private String userId;
    private String eventType;
    private String severity;
    private String action;
    private String result;
    private Long startTime;
    private Long endTime;
    private String keyword;
    /**
     * 跨系统串联键精确过滤（2026-09-26）：
     * 由 console 出站 {@code X-Trace-Id} 头（{@code TraceIdMdcFilter}）或
     * {@code /rad/audit/log} 的 body/头落入审计记录。
     */
    private String traceId;

    public AuditLogFilter() {}

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getResult() { return result; }
    public void setResult(String result) { this.result = result; }
    public Long getStartTime() { return startTime; }
    public void setStartTime(Long startTime) { this.startTime = startTime; }
    public Long getEndTime() { return endTime; }
    public void setEndTime(Long endTime) { this.endTime = endTime; }
    public String getKeyword() { return keyword; }
    public void setKeyword(String keyword) { this.keyword = keyword; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
}
