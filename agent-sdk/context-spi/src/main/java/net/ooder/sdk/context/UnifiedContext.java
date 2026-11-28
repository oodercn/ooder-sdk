package net.ooder.sdk.context;

import java.util.List;
import java.util.Map;

/**
 * 统一上下文抽象（**全仓唯一定义**）。
 *
 * <p>T1-2 契约下沉：本接口由 scene-engine {@code net.ooder.scene.core.context.UnifiedContext}
 * 整体迁入（方法签名零改动），其依赖的 5 个类型（{@link ContextLevel}、{@link ContextBudget}、
 * {@link ContextMessage}、{@link ContextAttachment}、{@link ContextSummary}）已在 D2/T1-1 先行下沉，
 * 因此本接口迁入后**不再需要任何 import**（全部同包）。</p>
 *
 * <p>实现方：ooder-pro {@code net.ooder.studio.chat.context.ChatContextAdapter}（适配 `ChatContext`）。
 * 即「接口在下、实现在上」的既有范式。</p>
 */
public interface UnifiedContext {

    String getContextId();

    ContextLevel getLevel();

    ContextBudget getBudget();

    <T extends UnifiedContext> T getSubContext(String key, Class<T> type);

    <T extends UnifiedContext> void setSubContext(String key, T context);

    Map<String, ? extends UnifiedContext> getAllSubContexts();

    void addMessage(ContextMessage message);

    List<ContextMessage> getMessages();

    List<ContextMessage> getRecentMessages(int limit);

    void clearMessages();

    void setVariable(String key, Object value);

    <T> T getVariable(String key, Class<T> type);

    Map<String, Object> getVariables();

    void addAttachment(ContextAttachment attachment);

    void updateAttachment(String id, ContextAttachment attachment);

    boolean removeAttachment(String id);

    List<ContextAttachment> getAttachments();

    String getAttachmentsSummary();

    ContextSummary getSummary();

    void updateSummary(ContextSummary summary);

    boolean needsSummarization();

    long getCreateTime();

    long getLastAccessTime();

    void touch();

    boolean isExpired();

    void destroy();

    String serialize();

    void deserialize(String data);
}
