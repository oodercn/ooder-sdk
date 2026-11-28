package net.ooder.scene.flow.constant;

/**
 * 流程实例扩展属性KEY枚举 — 替代所有硬编码的扩展属性字符串KEY。
 * 用于EIProcessInst.setAttribute()/getAttribute()。
 * 编译器校验确保前后端+aiserver的KEY一致性。
 */
public enum ProcessInstAttr {
    CONVERSATION_ID("conversationId", "对话ID"),
    SESSION_ID("sessionId", "会话ID"),
    SCENE_ID("sceneId", "场景ID"),
    PAGE_ID("pageId", "页面ID"),
    WORK_MODE("workMode", "工作模式: architect/business/chat"),
    VFS_ROOT_PATH("vfsRootPath", "VFS根路径"),
    LAST_MESSAGE_AT("lastMessageAt", "最后消息时间戳"),
    MESSAGE_COUNT("messageCount", "消息计数"),
    TITLE("title", "对话标题"),
    PARENT_CONVERSATION_ID("parentConversationId", "父对话ID（场景切换时关联）"),
    TASK_SUMMARY("taskSummary", "任务摘要"),
    PROCESS_DEF_ID("processDefId", "流程定义ID"),
    FLOW_DEF_ID("flowDefId", "流程定义ID（与processDefId对齐）"),

    /** 对话VFS路径 — 完整对话JSON的VFS地址，消费方通过此路径读取对话数据 */
    CONVERSATION_VFS_PATH("conversationVfsPath", "对话VFS路径（process-inst/{pid}/conversation.json）");

    private final String key;
    private final String description;

    ProcessInstAttr(String key, String description) {
        this.key = key;
        this.description = description;
    }

    public String key() { return key; }
    public String description() { return description; }

    public static ProcessInstAttr fromKey(String key) {
        if (key == null) return null;
        for (ProcessInstAttr a : values()) {
            if (a.key.equals(key)) return a;
        }
        return null;
    }
}
