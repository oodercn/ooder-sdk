package net.ooder.scene.flow.persistence;

/**
 * 上下文层定义 — 6层上下文模型
 *
 * SYSTEM:    系统指令，不可变，流程级共享
 * PROCESS:   流程定义上下文(pipeline定义+路由规则)，流程级共享
 * KNOWLEDGE: 知识层(RAG检索结果+动态知识)，分裂时继承，合并时去重
 * HISTORY:   压缩历史(前N轮对话摘要)，活动完成后由Compressor生成
 * WORKING:   当前工作上下文(本活动的输入/输出/状态)，活动级私有
 * EPHEMERAL: 临时变量(活动间传递)，不持久化
 */
public enum ContextLayer {
    SYSTEM("system", true, false),       // 持久化, 不随活动变化
    PROCESS("process", true, false),     // 持久化, 不随活动变化
    KNOWLEDGE("knowledge", true, true),  // 持久化, 分裂时继承
    HISTORY("history", true, true),      // 持久化, 压缩摘要
    WORKING("working", true, true),      // 持久化, 活动级私有
    EPHEMERAL("ephemeral", false, true); // 不持久化, 临时

    private final String key;
    private final boolean persistent;
    private final boolean activityScoped;

    ContextLayer(String key, boolean persistent, boolean activityScoped) {
        this.key = key;
        this.persistent = persistent;
        this.activityScoped = activityScoped;
    }

    public String getKey() { return key; }
    public boolean isPersistent() { return persistent; }
    public boolean isActivityScoped() { return activityScoped; }

    /** 流程级共享层(不随活动变化) */
    public static boolean isProcessShared(ContextLayer layer) {
        return layer == SYSTEM || layer == PROCESS;
    }
}
