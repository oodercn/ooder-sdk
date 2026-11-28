package net.ooder.a2a.spi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ 2026-10-18（P0 越权审计回传）：A2A 域门阀**拒绝事件**。
 *
 * <p>由 {@code A2aAuthzGuard} 在拒绝入站请求时构造，经 {@link A2aAuthzAuditPort}
 * 交给宿主落库/上报。字段与 {@code SC_AUTHZ_AUDIT} 一一对应，便于中心聚合。</p>
 *
 * <p>本类保持 Java 11 兼容（ooder-a2a 的编译目标），不使用 record。</p>
 */
public class A2aAuthzAuditEvent {

    private String messageId;
    private String messageType;
    private String toAgentId;
    private String targetDomain;
    private String callerDomain;
    private String caller;
    private String subject;
    private String operation;
    private String dataDomain;
    private String code;
    private String reason;
    private String traceId;
    private long at;

    public String getMessageId() {
        return messageId;
    }

    public void setMessageId(String messageId) {
        this.messageId = messageId;
    }

    public String getMessageType() {
        return messageType;
    }

    public void setMessageType(String messageType) {
        this.messageType = messageType;
    }

    public String getToAgentId() {
        return toAgentId;
    }

    public void setToAgentId(String toAgentId) {
        this.toAgentId = toAgentId;
    }

    public String getTargetDomain() {
        return targetDomain;
    }

    public void setTargetDomain(String targetDomain) {
        this.targetDomain = targetDomain;
    }

    public String getCallerDomain() {
        return callerDomain;
    }

    public void setCallerDomain(String callerDomain) {
        this.callerDomain = callerDomain;
    }

    public String getCaller() {
        return caller;
    }

    public void setCaller(String caller) {
        this.caller = caller;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getOperation() {
        return operation;
    }

    public void setOperation(String operation) {
        this.operation = operation;
    }

    public String getDataDomain() {
        return dataDomain;
    }

    public void setDataDomain(String dataDomain) {
        this.dataDomain = dataDomain;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public long getAt() {
        return at;
    }

    public void setAt(long at) {
        this.at = at;
    }

    /** 事件 → 通用 Map（宿主可直接落库/序列化上报）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("messageId", messageId);
        m.put("messageType", messageType);
        m.put("toAgentId", toAgentId);
        m.put("targetDomain", targetDomain);
        m.put("callerDomain", callerDomain);
        m.put("caller", caller);
        m.put("subject", subject);
        m.put("operation", operation);
        m.put("dataDomain", dataDomain);
        m.put("code", code);
        m.put("reason", reason);
        m.put("traceId", traceId);
        m.put("at", at);
        return m;
    }
}
