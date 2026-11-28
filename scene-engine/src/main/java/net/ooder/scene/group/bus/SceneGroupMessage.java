package net.ooder.scene.group.bus;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * SceneGroup 间通讯消息（《SceneGroup 场景通讯规范》v1.0）
 *
 * <p>规范字段：</p>
 * <ul>
 *   <li><b>messageId</b> - 全局唯一消息ID</li>
 *   <li><b>sourceGroupId</b> - 源场景组ID（必填）</li>
 *   <li><b>targetGroupId</b> - 目标场景组ID（必填，"*" 表示广播）</li>
 *   <li><b>eventType</b> - 事件类型（与 SceneEventType.code 对齐，如 scene.group.destroyed）</li>
 *   <li><b>payload</b> - 类型化业务负载</li>
 *   <li><b>traceId</b> - 链路追踪ID（与 SceneEvent.traceId 一致）</li>
 *   <li><b>correlationId</b> - 请求/响应关联ID（用于点对点请求-响应模式）</li>
 *   <li><b>causationId</b> - 因果链ID（标识触发本消息的上游消息）</li>
 *   <li><b>priority</b> - 优先级（0-9，数值越大越高）</li>
 *   <li><b>createTime</b> - 创建时间戳</li>
 *   <li><b>expireTime</b> - 过期时间戳（0=永不过期）</li>
 * </ul>
 */
public class SceneGroupMessage {

    /** 广播目标 */
    public static final String TARGET_BROADCAST = "*";

    private final String messageId;
    private final String sourceGroupId;
    private final String targetGroupId;
    private final String eventType;
    private final Map<String, Object> payload;
    private final String traceId;
    private final String correlationId;
    private final String causationId;
    private final int priority;
    private final long createTime;
    private final long expireTime;

    private SceneGroupMessage(Builder b) {
        this.messageId = b.messageId != null ? b.messageId : UUID.randomUUID().toString();
        this.sourceGroupId = b.sourceGroupId;
        this.targetGroupId = b.targetGroupId;
        this.eventType = b.eventType;
        this.payload = b.payload != null ? b.payload : new HashMap<>();
        this.traceId = b.traceId;
        this.correlationId = b.correlationId;
        this.causationId = b.causationId;
        this.priority = b.priority;
        this.createTime = b.createTime > 0 ? b.createTime : System.currentTimeMillis();
        this.expireTime = b.expireTime;
    }

    public String getMessageId() { return messageId; }
    public String getSourceGroupId() { return sourceGroupId; }
    public String getTargetGroupId() { return targetGroupId; }
    public String getEventType() { return eventType; }
    public Map<String, Object> getPayload() { return payload; }
    public String getTraceId() { return traceId; }
    public String getCorrelationId() { return correlationId; }
    public String getCausationId() { return causationId; }
    public int getPriority() { return priority; }
    public long getCreateTime() { return createTime; }
    public long getExpireTime() { return expireTime; }

    public boolean isBroadcast() { return TARGET_BROADCAST.equals(targetGroupId); }
    public boolean isExpired() { return expireTime > 0 && System.currentTimeMillis() > expireTime; }

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private String messageId;
        private String sourceGroupId;
        private String targetGroupId;
        private String eventType;
        private Map<String, Object> payload;
        private String traceId;
        private String correlationId;
        private String causationId;
        private int priority = 5;
        private long createTime;
        private long expireTime;

        public Builder messageId(String messageId) { this.messageId = messageId; return this; }
        public Builder sourceGroupId(String sourceGroupId) { this.sourceGroupId = sourceGroupId; return this; }
        public Builder targetGroupId(String targetGroupId) { this.targetGroupId = targetGroupId; return this; }
        public Builder eventType(String eventType) { this.eventType = eventType; return this; }
        public Builder payload(Map<String, Object> payload) { this.payload = payload; return this; }
        public Builder traceId(String traceId) { this.traceId = traceId; return this; }
        public Builder correlationId(String correlationId) { this.correlationId = correlationId; return this; }
        public Builder causationId(String causationId) { this.causationId = causationId; return this; }
        public Builder priority(int priority) { this.priority = priority; return this; }
        public Builder createTime(long createTime) { this.createTime = createTime; return this; }
        public Builder expireTime(long expireTime) { this.expireTime = expireTime; return this; }

        public SceneGroupMessage build() {
            if (sourceGroupId == null) throw new IllegalArgumentException("sourceGroupId is required");
            if (targetGroupId == null) throw new IllegalArgumentException("targetGroupId is required");
            if (eventType == null) throw new IllegalArgumentException("eventType is required");
            return new SceneGroupMessage(this);
        }
    }
}
