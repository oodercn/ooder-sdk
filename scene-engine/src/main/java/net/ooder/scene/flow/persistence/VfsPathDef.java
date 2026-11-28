package net.ooder.scene.flow.persistence;

/**
 * VFS路径定义枚举 — 用于ProcessInstCloner等组件引用标准化的VFS文件路径。
 *
 * <p>路径模式: process-inst/{processInstId}/{fileName}</p>
 */
public enum VfsPathDef {
    /** 对话上下文（压缩后的历史+当前上下文） */
    CONVERSATION_CONTEXT("conversation-context.json"),
    /** 对话结果（最终输出） */
    CONVERSATION_RESULT("conversation-result.json"),
    /** 对话历史（完整消息记录） */
    CONVERSATION_HISTORY("conversation-history.json"),
    /** 完整对话数据（元数据+消息列表）— processInst 下对话的唯一主数据源 */
    CONVERSATION("conversation.json"),
    /** 前驱流程实例引用（用于多轮流程关联） */
    PREDECESSOR_REF("predecessor-ref.json");

    private final String fileName;

    VfsPathDef(String fileName) {
        this.fileName = fileName;
    }

    /**
     * 构建VFS路径
     *
     * <p>T2-2：实际拼接委托 {@link VfsFolder#processInst(String)}，本类不再持有路径字面量
     * （单一映射点原则；键模型 = V1 实例级寻址，见主计划 §T2-2 决策）。</p>
     *
     * @param processInstId 流程实例ID
     * @return VFS路径字符串 (如 "process-inst/pi-xxx/conversation-history.json")
     */
    public String vfsPath(String processInstId) {
        return VfsFolder.processInst(processInstId).file(fileName);
    }

    public String getFileName() {
        return fileName;
    }
}
