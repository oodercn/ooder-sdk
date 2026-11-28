package net.ooder.sdk.context;

/**
 * 上下文 Token 预算（**全仓唯一定义**）。
 *
 * <p>T1-1 收敛：本类由 scene-engine {@code net.ooder.scene.core.context.ContextBudget}
 * 整体迁入（API 与语义零改动，仅包名变更），并删除此前 context-spi 中未被任何生产代码使用的
 * 实验版定义 —— 从「两处同名定义」收敛为「一处」。</p>
 *
 * <p><b>现状模型（有状态）</b>：预算对象同时承载「限额」与「当前用量」（各分项 token 由使用方
 * 通过 setter 写入）。{@link net.ooder.sdk.context.UnifiedContext#getBudget()} 暴露的就是这个
 * 状态对象，故 pro 侧三处调用点（ChatContextAdapter / StudioChatRouter / PromptEngine）
 * 可直接读取 {@link #isOverBudget()}、{@link #getUsageRatio()} 等判定结果。</p>
 *
 * <p><b>演进说明（记为 T1-1b，不在等价收敛批次内）</b>：更理想的设计是把「不可变限额」与
 * 「用量累加器」分离（`ContextBudget` + `ContextUsage`，判定方法接受 usage 入参）。
 * 该改动会变更契约签名与三处调用语义，属**契约演进**，需单独立项与回归，故本批不做。</p>
 */
public class ContextBudget {

    /** 默认总预算（token）。 */
    public static final int DEFAULT_TOTAL_TOKENS = 128000;

    /** 默认预留（token）。 */
    public static final int DEFAULT_RESERVED_TOKENS = 4096;

    public enum AllocationStrategy {
        BALANCED,
        HISTORY_PRIORITY,
        KNOWLEDGE_PRIORITY,
        ATTACHMENT_PRIORITY
    }

    private int totalTokens = DEFAULT_TOTAL_TOKENS;
    private int systemPromptTokens;
    private int historyTokens;
    private int attachmentTokens;
    private int knowledgeTokens;
    private int toolTokens;
    private int reservedTokens = DEFAULT_RESERVED_TOKENS;
    private AllocationStrategy strategy = AllocationStrategy.BALANCED;

    public ContextBudget() {
    }

    public ContextBudget(int totalTokens) {
        this.totalTokens = totalTokens;
    }

    /** 剩余可用 token（已扣除各分项与预留）。 */
    public int getAvailableTokens() {
        return totalTokens - systemPromptTokens - historyTokens
                - attachmentTokens - knowledgeTokens - toolTokens - reservedTokens;
    }

    public boolean isOverBudget() {
        return getAvailableTokens() < 0;
    }

    /** 用量占比（含预留）。 */
    public double getUsageRatio() {
        int used = systemPromptTokens + historyTokens + attachmentTokens
                + knowledgeTokens + toolTokens + reservedTokens;
        return totalTokens > 0 ? (double) used / totalTokens : 0;
    }

    public CompressionSuggestion suggestCompression() {
        if (getAvailableTokens() >= 0) {
            return CompressionSuggestion.none();
        }

        CompressionSuggestion suggestion = new CompressionSuggestion();

        if (historyTokens > totalTokens * 0.4) {
            suggestion.addTarget(CompressionTarget.HISTORY, "历史消息占用超过40%，建议压缩");
        }
        if (attachmentTokens > totalTokens * 0.3) {
            suggestion.addTarget(CompressionTarget.ATTACHMENT, "附件占用超过30%，建议卸载详细内容");
        }
        if (knowledgeTokens > totalTokens * 0.3) {
            suggestion.addTarget(CompressionTarget.KNOWLEDGE, "知识占用超过30%，建议降低加载级别");
        }

        if (suggestion.getTargets().isEmpty()) {
            suggestion.addTarget(CompressionTarget.HISTORY, "默认压缩历史消息");
        }

        return suggestion;
    }

    /** token 估算（沿用全仓口径：字符数 / 4）。 */
    public static int estimateTokens(CharSequence text) {
        return text == null ? 0 : (int) (text.length() / 4.0);
    }

    public int getTotalTokens() { return totalTokens; }
    public void setTotalTokens(int totalTokens) { this.totalTokens = totalTokens; }
    public int getSystemPromptTokens() { return systemPromptTokens; }
    public void setSystemPromptTokens(int systemPromptTokens) { this.systemPromptTokens = systemPromptTokens; }
    public int getHistoryTokens() { return historyTokens; }
    public void setHistoryTokens(int historyTokens) { this.historyTokens = historyTokens; }
    public int getAttachmentTokens() { return attachmentTokens; }
    public void setAttachmentTokens(int attachmentTokens) { this.attachmentTokens = attachmentTokens; }
    public int getKnowledgeTokens() { return knowledgeTokens; }
    public void setKnowledgeTokens(int knowledgeTokens) { this.knowledgeTokens = knowledgeTokens; }
    public int getToolTokens() { return toolTokens; }
    public void setToolTokens(int toolTokens) { this.toolTokens = toolTokens; }
    public int getReservedTokens() { return reservedTokens; }
    public void setReservedTokens(int reservedTokens) { this.reservedTokens = reservedTokens; }
    public AllocationStrategy getStrategy() { return strategy; }
    public void setStrategy(AllocationStrategy strategy) { this.strategy = strategy; }

    public enum CompressionTarget {
        HISTORY, ATTACHMENT, KNOWLEDGE, SYSTEM_PROMPT
    }

    public static class CompressionSuggestion {
        private java.util.List<CompressionEntry> targets = new java.util.ArrayList<>();

        public static CompressionSuggestion none() {
            return new CompressionSuggestion();
        }

        public void addTarget(CompressionTarget target, String reason) {
            targets.add(new CompressionEntry(target, reason));
        }

        public java.util.List<CompressionEntry> getTargets() { return targets; }
        public boolean hasSuggestions() { return !targets.isEmpty(); }
    }

    public static class CompressionEntry {
        private CompressionTarget target;
        private String reason;

        public CompressionEntry(CompressionTarget target, String reason) {
            this.target = target;
            this.reason = reason;
        }

        public CompressionTarget getTarget() { return target; }
        public String getReason() { return reason; }
    }
}
