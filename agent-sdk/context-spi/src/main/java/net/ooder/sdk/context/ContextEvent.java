package net.ooder.sdk.context;

import java.util.HashMap;
import java.util.Map;

/**
 * 上下文事件（D2 契约下沉：自 scene-engine {@code net.ooder.scene.core.context.event.ContextEvent}
 * 迁入，内容零改动，仅包名变更）。
 *
 * <p>事件**词汇表**（{@link Type}）属契约，故随事件类一并下沉；
 * 事件**总线**（分发/异步/审计）是宿主实现，留在 scene-engine。</p>
 */
public class ContextEvent {

    public enum Type {
        CREATED,
        ACCESSED,
        UPDATED,
        COMPRESSED,
        ATTACHMENT_ADDED,
        ATTACHMENT_REMOVED,
        ATTACHMENT_UNLOADED,
        ATTACHMENT_RELOADED,
        SUMMARY_UPDATED,
        EXPIRED,
        DESTROYED,
        GUARD_WARNING,
        GUARD_PAUSED,
        // ===== Agent-Event 事件类型 =====
        AGENT_EVENT_PUBLISHED,
        AGENT_EVENT_RECEIVED,
        AGENT_EVENT_MATCHED,
        AGENT_EVENT_TIMEOUT,
        AGENT_EVENT_SKIPPED,
        /** ★ Activity执行完成事件 — SkillFlowEngine发射, SSE桥接转发flow_step */
        ACTIVITY_COMPLETED,
        /** ★ Activity开始执行事件 — SkillFlowEngine发射, SSE桥接转发flow_step(phase=executing) */
        ACTIVITY_STARTED,
        /** ★ Process归档/完成事件 — SkillFlowEngine发射, SSE桥接转发flow_complete */
        PROCESS_ARCHIVED,
        /** ★ 附件解析完成事件 — AttachmentParseSkill发射, SSE桥接转发attachment_analysis */
        ATTACHMENT_ANALYZED,
        /** ★ 字段甄别建议事件 — AttachmentParseSkill发射, SSE桥接转发field_suggestion */
        FIELD_SUGGESTION,
        /** ★ HUMAN暂停等待人工确认事件 — SkillFlowEngine发射, SSE桥接转发human_confirm */
        HUMAN_CONFIRM_REQUIRED,
        /** ★ HUMAN自动放行事件 (2026-07-29) — config.autoPass=true时HUMAN节点不暂停，直接自动通过，SSE桥接转发human_auto_passed */
        HUMAN_AUTO_PASSED
    }

    private Type type;
    private String contextId;
    private String level;
    private Map<String, Object> data = new HashMap<>();
    private long timestamp;

    public ContextEvent() {
        this.timestamp = System.currentTimeMillis();
    }

    public ContextEvent(Type type, String contextId) {
        this.type = type;
        this.contextId = contextId;
        this.timestamp = System.currentTimeMillis();
    }

    public static ContextEvent created(String contextId) {
        return new ContextEvent(Type.CREATED, contextId);
    }

    public static ContextEvent updated(String contextId) {
        return new ContextEvent(Type.UPDATED, contextId);
    }

    public static ContextEvent compressed(String contextId, int originalTokens, int compressedTokens) {
        ContextEvent event = new ContextEvent(Type.COMPRESSED, contextId);
        event.data.put("originalTokens", originalTokens);
        event.data.put("compressedTokens", compressedTokens);
        return event;
    }

    public static ContextEvent attachmentUnloaded(String contextId, String attachmentId) {
        ContextEvent event = new ContextEvent(Type.ATTACHMENT_UNLOADED, contextId);
        event.data.put("attachmentId", attachmentId);
        return event;
    }

    public static ContextEvent attachmentAdded(String contextId, String attachmentId) {
        ContextEvent event = new ContextEvent(Type.ATTACHMENT_ADDED, contextId);
        event.data.put("attachmentId", attachmentId);
        return event;
    }

    public static ContextEvent attachmentReloaded(String contextId, String attachmentId) {
        ContextEvent event = new ContextEvent(Type.ATTACHMENT_RELOADED, contextId);
        event.data.put("attachmentId", attachmentId);
        return event;
    }

    public static ContextEvent expired(String contextId) {
        return new ContextEvent(Type.EXPIRED, contextId);
    }

    public static ContextEvent destroyed(String contextId) {
        return new ContextEvent(Type.DESTROYED, contextId);
    }

    public Type getType() { return type; }
    public void setType(Type type) { this.type = type; }
    public String getContextId() { return contextId; }
    public void setContextId(String contextId) { this.contextId = contextId; }
    public String getLevel() { return level; }
    public void setLevel(String level) { this.level = level; }
    public Map<String, Object> getData() { return data; }
    public void setData(Map<String, Object> data) { this.data = data != null ? data : new HashMap<>(); }
    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }
}
