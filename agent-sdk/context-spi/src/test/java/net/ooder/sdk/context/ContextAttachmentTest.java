package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 附件内容生命周期状态机（T2-3 专项 / 跨节点测试计划用例 A6）。
 *
 * <p>统一后的唯一状态源：{@code ContextAttachment.state}。
 * FULL（正文在内存）→ SUMMARY_ONLY（仅摘要）→ UNLOADED（仅引用），
 * 由 {@link ContextAttachment#unload()} / {@link ContextAttachment#reload(String)} 驱动。</p>
 */
class ContextAttachmentTest {

    private static ContextAttachment attachment(String detailed, String summary) {
        ContextAttachment att = new ContextAttachment();
        att.setId("att_1");
        att.setDetailedContent(detailed);
        att.setSummary(summary);
        return att;
    }

    @Test
    @DisplayName("初始为 FULL：生效内容 = 正文，令牌按正文估算")
    void fullStateReturnsDetailedContent() {
        ContextAttachment att = attachment("正文全文", "摘要");

        assertTrue(att.isFull());
        assertFalse(att.isSummaryOnly());
        assertFalse(att.isUnloaded());
        assertEquals("正文全文", att.getEffectiveContent());
        assertTrue(att.hasDetailedContent());
        assertEquals("正文全文".length() / 4, att.estimateTokens());
    }

    @Test
    @DisplayName("unload 一次 → SUMMARY_ONLY：生效内容 = 摘要（正文不再参与提示词）")
    void firstUnloadDegradesToSummaryOnly() {
        ContextAttachment att = attachment("正文全文", "摘要");

        att.unload();

        assertTrue(att.isSummaryOnly());
        assertFalse(att.isFull());
        assertEquals("摘要", att.getEffectiveContent());
        // 状态降级不销毁正文（唯一状态源在附件对象上，正文仍可读回）
        assertTrue(att.hasDetailedContent());
    }

    @Test
    @DisplayName("unload 两次 → UNLOADED：生效内容降级为引用占位（含附件 ID 指引）")
    void secondUnloadDegradesToUnloaded() {
        ContextAttachment att = attachment("正文全文", "摘要");

        att.unload();
        att.unload();

        assertTrue(att.isUnloaded());
        assertFalse(att.isSummaryOnly());
        String effective = att.getEffectiveContent();
        assertTrue(effective.contains("att_1"), "占位文本应含附件 ID 以便回载: " + effective);
        assertFalse(effective.equals(att.getSummary()), "UNLOADED 下生效内容不应再是摘要");
    }

    @Test
    @DisplayName("reload：任意状态均可回载正文并回到 FULL（对应审计项『reload 不再可能 MISS』）")
    void reloadRestoresFullFromAnyState() {
        ContextAttachment att = attachment("旧正文", "摘要");
        att.unload();
        att.unload();
        assertTrue(att.isUnloaded());

        att.reload("回载正文");

        assertTrue(att.isFull());
        assertEquals("回载正文", att.getEffectiveContent());
    }

    @Test
    @DisplayName("estimateTokens 随状态变化（STATE 降级即可省令牌）")
    void estimateTokensFollowsState() {
        ContextAttachment att = attachment("一二三四五六七八", "短");

        int fullTokens = att.estimateTokens();
        att.unload();
        int summaryTokens = att.estimateTokens();

        assertTrue(fullTokens > summaryTokens,
                "降级为摘要后令牌应下降: full=" + fullTokens + " summary=" + summaryTokens);
    }

    @Test
    @DisplayName("无正文时 hasDetailedContent=false，但 getEffectiveContent 不抛异常")
    void emptyAttachmentIsSafe() {
        ContextAttachment att = new ContextAttachment();
        att.setId("att_empty");

        assertFalse(att.hasDetailedContent());
        assertNull(att.getEffectiveContent());
        assertEquals(0, att.estimateTokens());
    }
}
