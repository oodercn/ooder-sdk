package net.ooder.scene.action;

import java.util.HashMap;
import java.util.Map;

/**
 * 动作执行上下文
 *
 * <p>携带动作执行所需的上下文信息，区分 REST API 调用和 ToolCall 调用。</p>
 */
public class ActionContext {

    private final String sceneGroupId;
    private final String userId;
    private final String participantRole;
    private final Map<String, Object> params;
    private final Object chatContext;
    private final Map<String, Object> attributes;

    public ActionContext(String sceneGroupId, String userId, String participantRole, Map<String, Object> params) {
        this(sceneGroupId, userId, participantRole, params, null);
    }

    public ActionContext(String sceneGroupId, String userId, String participantRole,
                         Map<String, Object> params, Object chatContext) {
        this.sceneGroupId = sceneGroupId;
        this.userId = userId;
        this.participantRole = participantRole;
        this.params = params != null ? params : new HashMap<>();
        this.chatContext = chatContext;
        this.attributes = new HashMap<>();
    }

    /**
     * 从 REST API 调用创建上下文
     */
    public static ActionContext fromApi(String sceneGroupId, String userId, String role, Map<String, Object> params) {
        return new ActionContext(sceneGroupId, userId, role, params, null);
    }

    /**
     * 从 ToolCall 调用创建上下文
     */
    public static ActionContext fromToolCall(String sceneGroupId, String userId, String role,
                                             Map<String, Object> params, Object chatContext) {
        return new ActionContext(sceneGroupId, userId, role, params, chatContext);
    }

    /** 是否来自 ToolCall（LLM工具调用） */
    public boolean isFromToolCall() {
        return chatContext != null;
    }

    /** 是否来自 REST API */
    public boolean isFromApi() {
        return chatContext == null;
    }

    public String getSceneGroupId() { return sceneGroupId; }
    public String getUserId() { return userId; }
    public String getParticipantRole() { return participantRole; }
    public Map<String, Object> getParams() { return params; }
    public Object getChatContext() { return chatContext; }
    public Map<String, Object> getAttributes() { return attributes; }

    public Object getAttribute(String key) { return attributes.get(key); }
    public void setAttribute(String key, Object value) { attributes.put(key, value); }
}
