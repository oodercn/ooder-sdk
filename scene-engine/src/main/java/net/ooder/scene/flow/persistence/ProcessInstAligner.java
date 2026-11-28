package net.ooder.scene.flow.persistence;

import net.ooder.scene.flow.constant.ProcessInstAttr;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 流程实例ID对齐器。
 * <p>
 * 将 conversationId/sessionId/sceneId/pageId/workMode 等ID
 * 对齐到EIProcessInst的扩展属性中，方便归一查询。
 * <p>
 * 所有VFS根路径也存入扩展属性，禁止自行硬编码VFS路径。
 * <p>
 * ★ 重构: 使用 ProcessInstAttr 枚举替代硬编码属性KEY
 */
@Component
public class ProcessInstAligner {

    private static final Logger log = LoggerFactory.getLogger(ProcessInstAligner.class);

    @Autowired
    private UnifiedVFSManager vfsManager;

    @Autowired(required = false)
    private ProcessInstAttributeAccessor attributeAccessor;

    /**
     * 对齐所有ID到流程实例扩展属性。
     * <p>
     * 在创建流程实例后调用，将所有相关ID写入扩展属性。
     *
     * @param processInstId 流程实例ID
     * @param conversationId 对话ID
     * @param sessionId      会话ID
     * @param sceneId        场景ID
     * @param pageId         页面ID
     * @param workMode       工作模式 (designer/build/work)
     */
    public void alignIds(String processInstId, String conversationId,
                         String sessionId, String sceneId,
                         String pageId, String workMode) {
        if (processInstId == null) {
            log.warn("[ProcessInstAligner] processInstId为空，跳过对齐");
            return;
        }
        if (attributeAccessor == null) {
            log.warn("[ProcessInstAligner] ProcessInstAttributeAccessor未注入，跳过对齐");
            return;
        }

        log.info("[ProcessInstAligner] 对齐ID: processInstId={}, convId={}, sessionId={}, sceneId={}, pageId={}, workMode={}",
            processInstId, conversationId, sessionId, sceneId, pageId, workMode);

        // ★ 对齐所有ID到流程扩展属性
        setAttrSafe(processInstId, ContextAccessor.ATTR_CONVERSATION_ID, conversationId);
        setAttrSafe(processInstId, ContextAccessor.ATTR_SESSION_ID, sessionId);
        setAttrSafe(processInstId, ContextAccessor.ATTR_SCENE_ID, sceneId);
        setAttrSafe(processInstId, ContextAccessor.ATTR_PAGE_ID, pageId);
        setAttrSafe(processInstId, ContextAccessor.ATTR_WORK_MODE, workMode);

        // ★ VFS根路径存入扩展属性
        String vfsRootPath = vfsManager.getProcessInstPath(processInstId);
        setAttrSafe(processInstId, ContextAccessor.ATTR_VFS_ROOT_PATH, vfsRootPath);

        // ★ 初始化对话元数据
        setAttrSafe(processInstId, ContextAccessor.ATTR_LAST_MESSAGE_AT, String.valueOf(System.currentTimeMillis()));
        setAttrSafe(processInstId, ContextAccessor.ATTR_MESSAGE_COUNT, "0");
    }

    /**
     * 更新对话标题（委托给流程实例name）
     */
    public void updateTitle(String processInstId, String title) {
        // title对应EIProcessInst.name，由BPM接口直接更新
        // 此处通过扩展属性也存一份，方便查询
        setAttrSafe(processInstId, "title", title);
    }

    /**
     * 更新最后消息时间
     */
    public void updateLastMessageAt(String processInstId) {
        setAttrSafe(processInstId, ContextAccessor.ATTR_LAST_MESSAGE_AT, String.valueOf(System.currentTimeMillis()));
    }

    /**
     * 增加消息计数
     */
    public void incrementMessageCount(String processInstId) {
        if (attributeAccessor == null) return;
        String countStr = attributeAccessor.getAttribute(processInstId, ContextAccessor.ATTR_MESSAGE_COUNT);
        int count = 0;
        try {
            if (countStr != null) count = Integer.parseInt(countStr);
        } catch (NumberFormatException e) {
            log.debug("[ProcessInstAligner] 解析messageCount失败: {}", countStr);
        }
        setAttrSafe(processInstId, ContextAccessor.ATTR_MESSAGE_COUNT, String.valueOf(count + 1));
    }

    /**
     * 更新场景ID（场景切换时调用）
     */
    public void updateSceneId(String processInstId, String sceneId) {
        setAttrSafe(processInstId, ContextAccessor.ATTR_SCENE_ID, sceneId);
    }

    /**
     * 更新页面ID
     */
    public void updatePageId(String processInstId, String pageId) {
        setAttrSafe(processInstId, ContextAccessor.ATTR_PAGE_ID, pageId);
    }

    /**
     * 通过conversationId查找processInstId
     */
    public String findProcessInstIdByConversationId(String conversationId) {
        if (attributeAccessor == null || conversationId == null) return null;
        // 遍历流程实例列表，匹配扩展属性
        // 注意：此方法需要BPM侧实现反向查询接口
        // 临时方案：通过conversationId作为processInstId（如果两者一致）
        log.debug("[ProcessInstAligner] findProcessInstIdByConversationId: {}", conversationId);
        return conversationId; // 临时方案，后续BPM接口支持后改为真正查询
    }

    /**
     * 获取所有扩展属性
     */
    public Map<String, String> getAllAttributes(String processInstId) {
        if (attributeAccessor == null) return new HashMap<>();
        return attributeAccessor.getAllAttributes(processInstId);
    }

    private void setAttrSafe(String processInstId, String name, String value) {
        if (value == null) return;
        try {
            attributeAccessor.setAttribute(processInstId, name, value);
        } catch (Exception e) {
            log.warn("[ProcessInstAligner] 设置扩展属性失败: instId={}, attr={}, error={}",
                processInstId, name, e.getMessage());
        }
    }
}
