package net.ooder.bpm.engine;

import java.util.List;
import java.util.Map;

/**
 * SceneEngine 上下文能力桥接接口 — 让 DBDataEngine 委托 scene-engine 的上下文管理能力。
 *
 * <p>架构说明：</p>
 * <ul>
 *   <li><b>接口位置</b>：bpm-web（net.ooder.bpm.engine），DBDataEngine 可直接引用</li>
 *   <li><b>实现位置</b>：ooder-pro（net.ooder.studio.chat.engine.SceneContextBridgeImpl），可访问 scene-engine 的 ContextLayerManager/ContextCompressor/KnowledgeFlywheel</li>
 *   <li><b>注册方式</b>：通过 @EsbBeanAnnotation(id = "sceneContextBridge") 注册到 ESB</li>
 *   <li><b>消费方式</b>：DBDataEngine 通过 EsbUtil.parExpression("$sceneContextBridge") 获取实例</li>
 * </ul>
 *
 * <p>核心能力：</p>
 * <ul>
 *   <li>分层上下文管理（system/process/activity/lane）</li>
 *   <li>上下文压缩/合并/恢复/分裂</li>
 *   <li>知识注入/提取/归档</li>
 *   <li>对话记录持久化</li>
 *   <li>场景数据读写</li>
 * </ul>
 *
 * @author ARCH-002 Engine-Context Refactoring
 * @since 2026-07-20
 */
public interface SceneContextBridge {

    // ===== 分层上下文管理 =====

    /**
     * 写入分层上下文（system/process/activity/lane）
     * @param processInstId 流程实例ID
     * @param layer 层级名称（system/process/activity/lane）
     * @param scopeId 作用域ID（layer=activity时为activityId，layer=lane时为laneId，其他为null）
     * @param data 上下文数据
     */
    void writeContextLayer(String processInstId, String layer, String scopeId, Map<String, Object> data);

    /**
     * 读取分层上下文
     */
    Map<String, Object> readContextLayer(String processInstId, String layer, String scopeId);

    /**
     * ★ 归一 P2(2026-09-06): 整体替换流程对话镜像 messages（person VFS 权威重建用）。
     *
     * <p>语义：以传入 messages 覆盖 process-inst conversation.json 的 messages 数组，
     * 更新 messageCount/lastMessageAt，并合并 meta（userId/conversationId 等）。
     * 默认实现抛不支持；SceneContextBridgeImpl 覆盖为真实 VFS 覆盖写。</p>
     */
    default void replaceConversationMessages(String processInstId,
                                             List<Map<String, Object>> messages,
                                             Map<String, Object> meta) {
        throw new UnsupportedOperationException("SceneContextBridge.replaceConversationMessages not implemented");
    }

    // ===== 上下文压缩合并恢复 =====

    /**
     * 压缩活动上下文（WORKING → HISTORY 摘要）
     */
    void compressActivityContext(String processInstId, String activityId, Map<String, Object> context);

    /**
     * 合并多个活动上下文（用于 combineActivityInsts）
     */
    Map<String, Object> mergeActivityContexts(String processInstId, String[] activityIds);

    /**
     * 恢复上下文到指定历史节点（用于 routeBack）
     */
    Map<String, Object> restoreContext(String processInstId, String historyId);

    /**
     * 分裂活动上下文（用于 splitActivityInst）
     */
    void splitActivityContext(String processInstId, String srcActivityId, String[] subActivityIds);

    /**
     * 构建完整上下文（system + process + activity + history）
     */
    Map<String, Object> buildFullContext(String processInstId, String activityId);

    // ===== 知识注入与提取 =====

    /**
     * 知识注入（RAG 检索 → 上下文）
     */
    void injectKnowledge(String processInstId, String activityId, Map<String, Object> ragResult);

    /**
     * 知识提取（活动输出 → 知识库）
     */
    void extractKnowledge(String processInstId, String activityId, Map<String, Object> output);

    /**
     * 归档知识（流程完成时）
     */
    void archiveKnowledge(String processInstId);

    // ===== 历史快照 =====

    /**
     * 保存历史快照（routeBack/tackBack 时使用）
     */
    void saveHistorySnapshot(String processInstId, String historyId, Map<String, Object> snapshot);

    // ===== 对话记录管理 =====

    /**
     * 保存对话消息到流程实例 VFS
     */
    void saveConversationMessage(String processInstId, Map<String, Object> message);

    /**
     * 加载对话历史
     */
    List<Map<String, Object>> loadConversationHistory(String processInstId);

    // ===== 场景数据管理 =====

    /**
     * 读取场景上下文
     * @param scope system/process/activity/lane/page/conversation
     * @param scopeId 作用域ID（scope=activity时为activityId，scope=lane时为laneId，其他为null）
     */
    Map<String, Object> readSceneContext(String processInstId, String scope, String scopeId);

    /**
     * 写入场景上下文
     * @param scope system/process/activity/lane/page/conversation
     * @param scopeId 作用域ID（scope=activity时为activityId，scope=lane时为laneId，其他为null）
     * @param data 场景数据
     */
    void writeSceneContext(String processInstId, String scope, String scopeId, Map<String, Object> data);
}