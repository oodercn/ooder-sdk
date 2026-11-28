package net.ooder.scene.flow.definition;

import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.scene.flow.persistence.ContextLayerManager;

import java.util.*;

/**
 * 对话-流程桥接 — 将ChatContext与ProcessInstance上下文对齐。
 *
 * <p>解决ChatContextManager（会话级ConcurrentHashMap）与
 * ContextLayerManager（流程级6层上下文）之间的断裂。</p>
 *
 * <h3>对齐策略：</h3>
 * <ul>
 *   <li>ChatContext.messageHistory → HISTORY层（压缩摘要）</li>
 *   <li>ChatContext.variables → WORKING层（当前活动变量）</li>
 *   <li>ChatContext.attachments → VFS文件引用</li>
 *   <li>ChatContext.sceneId → PROCESS层.sceneGroupId</li>
 *   <li>ChatContext.turnCount → PROCESS层.turnCount</li>
 *   <li>ChatContext.currentIntent → WORKING层.currentIntent</li>
 * </ul>
 *
 * <h3>桥接时机：</h3>
 * <ul>
 *   <li>nlp-chat请求到达时：从ChatContext同步到ProcessInstance</li>
 *   <li>活动执行完成后：从ProcessInstance同步回ChatContext</li>
 *   <li>SSE流式输出时：增量同步WORKING层到ChatContext.variables</li>
 * </ul>
 */
public class ChatProcessBridge {

    /**
     * 将Chat上下文同步到流程实例上下文
     *
     * <p>在nlp-chat请求到达时调用，将ChatContext中的会话状态
     * 写入ContextLayerManager的对应层。</p>
     *
     * @param contextLayerManager 分层上下文管理器
     * @param processInstId 流程实例ID
     * @param chatVariables ChatContext.variables
     * @param messageHistory ChatContext.messageHistory（最近N条）
     * @param sceneId 场景ID
     * @param turnCount 对话轮次
     */
    public static void syncChatToProcess(
            ContextLayerManager contextLayerManager,
            String processInstId,
            Map<String, Object> chatVariables,
            List<Map<String, Object>> messageHistory,
            String sceneId,
            int turnCount) {

        if (contextLayerManager == null || processInstId == null) return;

        // 1. PROCESS层：写入流程级不变量
        Map<String, Object> processData = new HashMap<>();
        if (sceneId != null) processData.put("sceneGroupId", sceneId);
        processData.put("turnCount", turnCount);
        contextLayerManager.writeLayer(processInstId, ContextLayer.PROCESS, processData);

        // 2. WORKING层：写入当前活动变量
        if (chatVariables != null && !chatVariables.isEmpty()) {
            contextLayerManager.writeLayer(processInstId, ContextLayer.WORKING, chatVariables);
        }

        // 3. HISTORY层：写入消息历史（压缩摘要）
        if (messageHistory != null && !messageHistory.isEmpty()) {
            Map<String, Object> historyData = new HashMap<>();
            historyData.put("messageCount", messageHistory.size());
            // 最近5条消息保留完整内容
            int keepRecent = Math.min(5, messageHistory.size());
            List<Map<String, Object>> recent = messageHistory.subList(
                    messageHistory.size() - keepRecent, messageHistory.size());
            historyData.put("recentMessages", recent);
            // 更早的消息只保留角色和长度（摘要）
            if (messageHistory.size() > keepRecent) {
                List<Map<String, Object>> older = messageHistory.subList(
                        0, messageHistory.size() - keepRecent);
                List<Map<String, Object>> summary = new ArrayList<>();
                for (Map<String, Object> msg : older) {
                    Map<String, Object> s = new HashMap<>();
                    s.put("role", msg.get("role"));
                    Object content = msg.get("content");
                    s.put("contentLength", content != null ? content.toString().length() : 0);
                    summary.add(s);
                }
                historyData.put("olderSummary", summary);
            }
            contextLayerManager.writeLayer(processInstId, ContextLayer.HISTORY, historyData);
        }
    }

    /**
     * 将流程实例上下文同步回Chat上下文
     *
     * <p>在活动执行完成后调用，将流程中的产出
     * 写回ChatContext供下一轮对话使用。</p>
     *
     * @param contextLayerManager 分层上下文管理器
     * @param processInstId 流程实例ID
     * @param currentActivityId 当前活动ID
     * @return 需要同步回ChatContext的变量
     */
    public static Map<String, Object> syncProcessToChat(
            ContextLayerManager contextLayerManager,
            String processInstId,
            String currentActivityId) {

        if (contextLayerManager == null || processInstId == null) return new HashMap<>();

        Map<String, Object> chatVars = new HashMap<>();

        // 1. 从PROCESS层读取不变量
        Map<String, Object> processData = contextLayerManager.readLayer(processInstId, ContextLayer.PROCESS);
        if (processData != null) {
            chatVars.putAll(processData);
        }

        // 2. 从WORKING层读取当前活动产出
        Map<String, Object> workingData = contextLayerManager.readActivityLayer(
                processInstId, currentActivityId, ContextLayer.WORKING);
        if (workingData != null) {
            // 只同步关键变量，不同步大块数据（genJson等）
            for (String key : workingData.keySet()) {
                Object value = workingData.get(key);
                if (value != null) {
                    // 大块数据只放引用标记
                    if (value instanceof String && ((String) value).length() > 500) {
                        chatVars.put(key + "Ref", "[large_data:" + key + ":len=" + ((String) value).length() + "]");
                    } else {
                        chatVars.put(key, value);
                    }
                }
            }
        }

        // 3. 从KNOWLEDGE层读取注入标记
        Map<String, Object> knowledgeData = contextLayerManager.readLayer(processInstId, ContextLayer.KNOWLEDGE);
        if (knowledgeData != null) {
            chatVars.put("_knowledgeKeys", new ArrayList<>(knowledgeData.keySet()));
        }

        return chatVars;
    }

    /**
     * 构建LLM请求上下文 — 从流程上下文组装完整的LLM输入
     *
     * <p>按ActivityExtensionConfig中定义的contextReadLayers
     * 选择性地组装上下文，支持LLM节点的层选择。</p>
     *
     * @param contextLayerManager 分层上下文管理器
     * @param processInstId 流程实例ID
     * @param currentActivityId 当前活动ID
     * @param readLayers 要读取的上下文层列表
     * @return 组装后的完整上下文
     */
    public static Map<String, Object> buildLlmContext(
            ContextLayerManager contextLayerManager,
            String processInstId,
            String currentActivityId,
            List<ContextLayer> readLayers) {

        if (contextLayerManager == null || processInstId == null) return new HashMap<>();
        if (readLayers == null || readLayers.isEmpty()) {
            readLayers = Arrays.asList(ContextLayer.SYSTEM, ContextLayer.PROCESS,
                    ContextLayer.KNOWLEDGE, ContextLayer.HISTORY, ContextLayer.WORKING);
        }

        Map<String, Object> llmContext = new LinkedHashMap<>();

        for (ContextLayer layer : readLayers) {
            if (layer == ContextLayer.EPHEMERAL) continue; // 临时层不传给LLM

            Map<String, Object> layerData;

            // WORKING层优先读取活动级
            if (layer == ContextLayer.WORKING && currentActivityId != null) {
                layerData = contextLayerManager.readActivityLayer(processInstId, currentActivityId, layer);
                if (layerData == null || layerData.isEmpty()) {
                    layerData = contextLayerManager.readLayer(processInstId, layer);
                }
            } else {
                layerData = contextLayerManager.readLayer(processInstId, layer);
            }

            if (layerData != null && !layerData.isEmpty()) {
                llmContext.put(layer.getKey(), layerData);
            }
        }

        return llmContext;
    }
}
