package net.ooder.scene.spi;

import net.ooder.scene.skill.conversation.Conversation;
import java.util.List;
import java.util.Map;

/**
 * Scene-engine 自身的最小数据 SPI — 阶段解耦方案1（2026-07-25）。
 *
 * <p>用于替代对 {@code net.ooder.bpm.engine.DataEngine} 的依赖，
 * 消除 {@code scene-engine → ooder-bpm-web} 反向编译边，从而打破
 * {@code scene-engine → ooder-bpm-web → ouc-core → scene-engine} 的循环依赖链。</p>
 *
 * <p>本接口仅包含 scene-engine 实际使用的 5 个方法（全部为 JDK 签名），
 * 对应 {@code DataEngine} 的 5 个 {@code default} 方法：</p>
 * <ul>
 *   <li>{@link #saveConversationMessage} / {@link #loadConversationHistory}
 *       — 对话历史持久化（由 ConversationServiceImpl 调用）</li>
 *   <li>{@link #writeSceneContext} — 场景上下文写入（由 SkillFlowEngine 活动完成分支调用）</li>
 *   <li>{@link #compressActivityContext} — 活动上下文压缩（同上）</li>
 *   <li>{@link #extractKnowledge} — 知识抽取（同上）</li>
 * </ul>
 *
 * <p>实现者：ooder-bpm-web 的 {@code DBDataEngine}、aiserver 的 {@code VfsDataEngine}
 * 与 {@code DefaultDataEngine} 通过同时 {@code implements DataEngine, SceneDataEngine}
 * 来兼容本 SPI（方法签名完全一致，0 行为实现改动）。</p>
 *
 * <p><b>throws 子句约定</b>：本 SPI 方法声明 {@code throws Exception}，
 * 以兼容 {@code DataEngine} 默认方法已声明的 {@code throws BPMException}
 * （{@code BPMException extends JDSException extends ExecutionException extends Exception}，
 * 属 {@code Exception} 的子类型，JLS 8.4.8.1 允许实现方声明更窄的 throws）。
 * 调用方（SkillFlowEngine、ConversationServiceImpl）已在 {@code try { ... } catch (Exception e)}
 * 块中包裹本 SPI 的调用，因此 throws 子句的扩展不会引入新的编译期处理负担。</p>
 *
 * @author ooder
 * @since 2.3
 * @see net.ooder.bpm.engine.DataEngine
 */
public interface SceneDataEngine {

    /**
     * 保存对话消息到流程实例上下文。
     * <p>对应 {@code DataEngine#saveConversationMessage(String, Map)} L397。</p>
     *
     * @param processInstId 流程实例 ID
     * @param message       消息体（含 messageId/role/content/timestamp 等字段）
     * @throws Exception 若实现方在委托底层 Bridge 时发生 BPMException 或其他异常
     */
    void saveConversationMessage(String processInstId, Map<String, Object> message) throws Exception;

    /**
     * 加载对话历史。
     * <p>对应 {@code DataEngine#loadConversationHistory(String)} L405。</p>
     *
     * @param processInstId 流程实例 ID
     * @return 历史消息列表，无数据时返回空 List（不返回 null）
     * @throws Exception 若实现方在委托底层 Bridge 时发生 BPMException 或其他异常
     */
    List<Map<String, Object>> loadConversationHistory(String processInstId) throws Exception;

    /**
     * 写入场景上下文。
     * <p>对应 {@code DataEngine#writeSceneContext(String, String, String, Map)} L423。</p>
     *
     * @param processInstId 流程实例 ID
     * @param scope         作用域：system/process/activity/lane/page/conversation
     * @param scopeId       作用域 ID（如 activityId）
     * @param data          上下文数据
     * @throws Exception 若实现方在委托底层 Bridge 时发生 BPMException 或其他异常
     */
    void writeSceneContext(String processInstId, String scope, String scopeId, Map<String, Object> data) throws Exception;

    /**
     * 压缩活动上下文（WORKING → HISTORY 摘要）。
     * <p>对应 {@code DataEngine#compressActivityContext(String, String, Map)} L432。</p>
     *
     * @param processInstId 流程实例 ID
     * @param activityId    活动 ID
     * @param context       待压缩的上下文
     * @throws Exception 若实现方在委托底层 Bridge 时发生 BPMException 或其他异常
     */
    void compressActivityContext(String processInstId, String activityId, Map<String, Object> context) throws Exception;

    /**
     * 知识提取（活动输出 → 知识库）。
     * <p>对应 {@code DataEngine#extractKnowledge(String, String, Map)} L476。</p>
     *
     * @param processInstId 流程实例 ID
     * @param activityId    活动 ID
     * @param output        活动输出（知识源数据）
     * @throws Exception 若实现方在委托底层 Bridge 时发生 BPMException 或其他异常
     */
    void extractKnowledge(String processInstId, String activityId, Map<String, Object> output) throws Exception;

    /**
     * 加载对话列表 — 从 aiserver 统一查询
     * <p>对应 {@code DataEngine#loadConversations()}。</p>
     *
     * @return 对话列表，失败返回空列表
     */
    default List<Conversation> loadConversations() {
        return java.util.Collections.emptyList();
    }
}
