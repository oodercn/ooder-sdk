package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 预算契约（T1-1 收敛后为全仓唯一定义）。
 *
 * <p>断言口径与迁移前 scene-engine 版完全一致，确保「等价收敛」有据可依。</p>
 */
class ContextBudgetTest {

    @Test
    @DisplayName("默认值：总额 128000、预留 4096")
    void defaults() {
        ContextBudget budget = new ContextBudget();
        assertEquals(ContextBudget.DEFAULT_TOTAL_TOKENS, budget.getTotalTokens());
        assertEquals(ContextBudget.DEFAULT_RESERVED_TOKENS, budget.getReservedTokens());
        assertEquals(ContextBudget.DEFAULT_TOTAL_TOKENS - ContextBudget.DEFAULT_RESERVED_TOKENS,
                budget.getAvailableTokens());
        assertFalse(budget.isOverBudget());
    }

    @Test
    @DisplayName("自定义总额：可用量 = 总额 - 预留")
    void customTotal() {
        ContextBudget budget = new ContextBudget(10000);
        assertEquals(10000, budget.getTotalTokens());
        assertEquals(10000 - ContextBudget.DEFAULT_RESERVED_TOKENS, budget.getAvailableTokens());
    }

    @Test
    @DisplayName("分项写入后：可用量递减、用量占比上升、超限判定生效")
    void usageAccounting() {
        ContextBudget budget = new ContextBudget(10000);
        budget.setHistoryTokens(3000);
        budget.setAttachmentTokens(2000);

        assertEquals(10000 - 4096 - 5000, budget.getAvailableTokens());
        assertFalse(budget.isOverBudget());
        assertEquals((3000 + 2000 + 4096) / 10000.0, budget.getUsageRatio(), 1e-9);

        budget.setKnowledgeTokens(2000);
        assertTrue(budget.isOverBudget(), "5000+2000+4096 > 10000 应判定超限");
    }

    @Test
    @DisplayName("压缩建议：未超限无建议；超限时按 40%/30%/30% 规则给出目标")
    void compressionSuggestion() {
        ContextBudget ok = new ContextBudget(10000);
        assertFalse(ok.suggestCompression().hasSuggestions());

        ContextBudget historyHeavy = new ContextBudget(10000);
        historyHeavy.setHistoryTokens(7000); // > 40% 且已超限（7000 + 4096 > 10000）
        assertTrue(historyHeavy.isOverBudget());
        ContextBudget.CompressionSuggestion suggestion = historyHeavy.suggestCompression();
        assertTrue(suggestion.hasSuggestions());
        assertEquals(ContextBudget.CompressionTarget.HISTORY, suggestion.getTargets().get(0).getTarget());

        ContextBudget unspecified = new ContextBudget(10000);
        unspecified.setReservedTokens(11000); // 仅预留即超限，无分项命中规则 → 默认压缩历史
        assertTrue(unspecified.suggestCompression().hasSuggestions());
        assertEquals(ContextBudget.CompressionTarget.HISTORY,
                unspecified.suggestCompression().getTargets().get(0).getTarget());
    }

    @Test
    @DisplayName("token 估算口径：字符数 / 4")
    void estimateTokens() {
        assertEquals(0, ContextBudget.estimateTokens(null));
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            text.append('x');
        }
        assertEquals(25, ContextBudget.estimateTokens(text));
    }

    @Test
    @DisplayName("策略字段可存取（当前为装饰性，保留以避免语义漂移）")
    void strategyField() {
        ContextBudget budget = new ContextBudget();
        assertEquals(ContextBudget.AllocationStrategy.BALANCED, budget.getStrategy());
        budget.setStrategy(ContextBudget.AllocationStrategy.HISTORY_PRIORITY);
        assertEquals(ContextBudget.AllocationStrategy.HISTORY_PRIORITY, budget.getStrategy());
    }
}
