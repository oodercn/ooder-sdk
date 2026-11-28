package net.ooder.sdk.nlp.context;

import java.io.Serializable;

/**
 * 环境层Context — 请求级不变量
 * 替代 config/metadata 中的环境字段（如 sessionId, conversationId 等）
 *
 * <p>连接级ID (v2.0新增):
 * <ul>
 *   <li>sseId — SSE连接标识，替代旧 _sessionId/sessionId(SSE)</li>
 *   <li>convoId — 对话标识，替代旧 _conversationId/_chatSessionId</li>
 *   <li>dispatchId — 调度连接标识(PageDispatcher)，新增</li>
 * </ul>
 *
 * @since v2.0
 */
public class EnvironmentContext implements Serializable {

    private static final long serialVersionUID = 1L;

    // ===== 连接级ID (v2.0新增) =====
    private String sseId;
    private String convoId;
    private String dispatchId;

    // ===== 用户级 =====
    private String domainId;
    private String domainType;
    private String userSpace;
    private String rootPackage;
    private String userId;
    private String sceneId;

    // ===== 页面级 =====
    private String pageId;
    private String snapshotId;

    // ===== LLM配置 =====
    private String llmProvider;
    private boolean forceLlmAnalysis;
    private String llmIntensifyLevel;

    public EnvironmentContext() {}

    // ===== 便捷工厂方法 =====

    /**
     * 从 ChatContext.variables Map 中构建 EnvironmentContext
     * 兼容旧KEY名，同时支持新KEY名
     */
    public static EnvironmentContext fromVariables(java.util.Map<String, Object> variables) {
        EnvironmentContext ctx = new EnvironmentContext();
        if (variables == null) return ctx;

        // 连接级ID — 优先使用新KEY，兼容旧KEY
        ctx.sseId = getStr(variables, ContextKey.SSE_ID, "_sessionId");
        ctx.convoId = getStr(variables, ContextKey.CONVO_ID, "_conversationId");
        ctx.dispatchId = getStr(variables, ContextKey.DISPATCH_ID);

        // 用户级
        ctx.domainId = getStr(variables, ContextKey.DOMAIN_ID);
        ctx.domainType = getStr(variables, ContextKey.DOMAIN_TYPE, "_sceneGroupId");
        ctx.userSpace = getStr(variables, ContextKey.USER_SPACE);
        ctx.rootPackage = getStr(variables, ContextKey.ROOT_PACKAGE);
        ctx.userId = getStr(variables, ContextKey.USER_ID);
        ctx.sceneId = getStr(variables, ContextKey.SCENE_ID);

        // 页面级 — 兼容旧KEY
        ctx.pageId = getStr(variables, ContextKey.PAGE_ID, "_pageId");
        ctx.snapshotId = getStr(variables, ContextKey.SNAPSHOT_ID, "_snapshotId");

        // LLM配置
        ctx.llmProvider = getStr(variables, ContextKey.LLM_PROVIDER);
        ctx.forceLlmAnalysis = getBool(variables, ContextKey.FORCE_LLM_ANALYSIS);
        ctx.llmIntensifyLevel = getStr(variables, ContextKey.LLM_INTENSIFY_LEVEL);

        return ctx;
    }

    /**
     * 将 EnvironmentContext 写回 variables Map（兼容旧KEY）
     */
    public void toVariables(java.util.Map<String, Object> variables) {
        if (variables == null) return;

        // 写入新KEY + 旧KEY兼容
        putIfNotNull(variables, ContextKey.SSE_ID, sseId);
        putIfNotNull(variables, "_sessionId", sseId); // 兼容旧KEY

        putIfNotNull(variables, ContextKey.CONVO_ID, convoId);
        putIfNotNull(variables, "_conversationId", convoId); // 兼容旧KEY

        putIfNotNull(variables, ContextKey.DISPATCH_ID, dispatchId);

        putIfNotNull(variables, ContextKey.DOMAIN_ID, domainId);
        putIfNotNull(variables, ContextKey.DOMAIN_TYPE, domainType);
        putIfNotNull(variables, "_sceneGroupId", domainType); // 兼容旧KEY

        putIfNotNull(variables, ContextKey.USER_SPACE, userSpace);
        putIfNotNull(variables, ContextKey.ROOT_PACKAGE, rootPackage);
        putIfNotNull(variables, ContextKey.USER_ID, userId);
        putIfNotNull(variables, ContextKey.SCENE_ID, sceneId);

        putIfNotNull(variables, ContextKey.PAGE_ID, pageId);
        putIfNotNull(variables, "_pageId", pageId); // 兼容旧KEY

        putIfNotNull(variables, ContextKey.SNAPSHOT_ID, snapshotId);
        putIfNotNull(variables, "_snapshotId", snapshotId); // 兼容旧KEY

        putIfNotNull(variables, ContextKey.LLM_PROVIDER, llmProvider);
        variables.put(ContextKey.FORCE_LLM_ANALYSIS, forceLlmAnalysis);
        putIfNotNull(variables, ContextKey.LLM_INTENSIFY_LEVEL, llmIntensifyLevel);
    }

    // ===== Helper =====

    private static String getStr(java.util.Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null && !val.toString().isEmpty()) return val.toString();
        }
        return null;
    }

    private static boolean getBool(java.util.Map<String, Object> map, String key) {
        Object val = map.get(key);
        return val != null && Boolean.parseBoolean(val.toString());
    }

    private static void putIfNotNull(java.util.Map<String, Object> map, String key, Object val) {
        if (val != null) map.put(key, val);
    }

    // ===== Getters & Setters =====

    public String getSseId() { return sseId; }
    public void setSseId(String sseId) { this.sseId = sseId; }

    public String getConvoId() { return convoId; }
    public void setConvoId(String convoId) { this.convoId = convoId; }

    public String getDispatchId() { return dispatchId; }
    public void setDispatchId(String dispatchId) { this.dispatchId = dispatchId; }

    public String getDomainId() { return domainId; }
    public void setDomainId(String domainId) { this.domainId = domainId; }

    public String getDomainType() { return domainType; }
    public void setDomainType(String domainType) { this.domainType = domainType; }

    public String getUserSpace() { return userSpace; }
    public void setUserSpace(String userSpace) { this.userSpace = userSpace; }

    public String getRootPackage() { return rootPackage; }
    public void setRootPackage(String rootPackage) { this.rootPackage = rootPackage; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }

    public String getPageId() { return pageId; }
    public void setPageId(String pageId) { this.pageId = pageId; }

    public String getSnapshotId() { return snapshotId; }
    public void setSnapshotId(String snapshotId) { this.snapshotId = snapshotId; }

    public String getLlmProvider() { return llmProvider; }
    public void setLlmProvider(String llmProvider) { this.llmProvider = llmProvider; }

    public boolean isForceLlmAnalysis() { return forceLlmAnalysis; }
    public void setForceLlmAnalysis(boolean forceLlmAnalysis) { this.forceLlmAnalysis = forceLlmAnalysis; }

    public String getLlmIntensifyLevel() { return llmIntensifyLevel; }
    public void setLlmIntensifyLevel(String llmIntensifyLevel) { this.llmIntensifyLevel = llmIntensifyLevel; }

    @Override
    public String toString() {
        return "EnvironmentContext{sseId=" + sseId + ", convoId=" + convoId +
               ", dispatchId=" + dispatchId + ", pageId=" + pageId +
               ", userId=" + userId + ", domainType=" + domainType + "}";
    }
}
