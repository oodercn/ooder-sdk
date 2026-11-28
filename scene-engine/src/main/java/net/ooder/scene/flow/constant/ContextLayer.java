package net.ooder.scene.flow.constant;

/**
 * 上下文层级枚举 — 替代硬编码的"system"/"process"/"knowledge"等字符串。
 * 用于VFS路径: process-inst/{id}/context/{layer}.json
 */
public enum ContextLayer {
    SYSTEM("system", "系统级上下文 — 项目名、工作模式、用户ID"),
    PROCESS("process", "流程级上下文 — plan, taskSummary, intentSummary"),
    KNOWLEDGE("knowledge", "知识层 — 组件知识、意图字典"),
    HISTORY("history", "对话历史 — 消息记录"),
    WORKING("working", "当前工作上下文 — 组件类型、字段配置"),
    EPHEMERAL("ephemeral", "临时上下文 — 单次请求级");

    private final String layerName;
    private final String description;

    ContextLayer(String layerName, String description) {
        this.layerName = layerName;
        this.description = description;
    }

    public String layerName() { return layerName; }
    public String description() { return description; }

    public static ContextLayer fromName(String name) {
        if (name == null) return null;
        for (ContextLayer l : values()) {
            if (l.layerName.equals(name)) return l;
        }
        return null;
    }
}
