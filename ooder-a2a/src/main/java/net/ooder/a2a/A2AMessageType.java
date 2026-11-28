package net.ooder.a2a;

/**
 * A2A 消息类型枚举
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public enum A2AMessageType {
    
    TASK_REQUEST("task_request", "任务请求"),
    
    TASK_RESPONSE("task_response", "任务响应"),
    
    TASK_STATUS("task_status", "任务状态更新"),
    
    COLLABORATION_INVITE("collaboration_invite", "协作邀请"),
    
    COLLABORATION_ACCEPT("collaboration_accept", "接受协作"),
    
    COLLABORATION_REJECT("collaboration_reject", "拒绝协作"),
    
    DATA_SHARE("data_share", "数据共享"),
    
    DATA_REQUEST("data_request", "数据请求"),
    
    NOTIFICATION("notification", "通知"),
    
    ALERT("alert", "警报"),

    /**
     * ★ C′(2026-09-11) 智能体记录（studio 多实例 A2A 记录通道）。
     *
     * <p>此前 {@code A2aRecordController} 以**裸字符串** {@code "AGENT_RECORD"} 发布该类型，
     * 协议枚举里没有对应值 —— 属"协议外类型"。收敛到 L2 后补入枚举；fastjson2 默认按**枚举名**
     * 序列化（即 {@code "AGENT_RECORD"}），与旧裸字符串**线上兼容**。</p>
     */
    AGENT_RECORD("agent_record", "智能体记录"),
    
    CHAT("chat", "聊天"),
    
    COMMAND("command", "命令"),
    
    QUERY("query", "查询"),
    
    HEARTBEAT("heartbeat", "心跳"),
    
    HANDSHAKE("handshake", "握手"),
    
    DISCONNECT("disconnect", "断开连接"),

    // ===== Agent-Event 事件类型 =====

    EVENT_PUBLISH("event_publish", "事件发布"),

    EVENT_SUBSCRIBE("event_subscribe", "事件订阅"),

    EVENT_UNSUBSCRIBE("event_unsubscribe", "取消订阅"),

    EVENT_TRIGGER("event_trigger", "事件触发"),

    EVENT_ACK("event_ack", "事件确认");
    
    private final String code;
    private final String description;
    
    A2AMessageType(String code, String description) {
        this.code = code;
        this.description = description;
    }
    
    public String getCode() {
        return code;
    }
    
    public String getDescription() {
        return description;
    }
    
    public static A2AMessageType fromCode(String code) {
        for (A2AMessageType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        return CHAT;
    }
}
