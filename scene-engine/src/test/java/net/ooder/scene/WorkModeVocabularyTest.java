package net.ooder.scene;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * workMode 词汇表回归测试（★ T36-④，2026-09-29）。
 *
 * <p>背景：workMode 曾在三层并存两套词汇（权威 {@code architect/business/chat} 与旧词
 * {@code designer/work/build}），而"面板写 designer、引擎判 architect"是**静默错配**：
 * 匹配不上只会表现为"找不到流程"，没有异常可抓。本测试把兼容映射与缺省归一钉死，
 * 防止后续再改词表时悄悄丢掉旧值兼容。</p>
 */
@DisplayName("workMode 词汇表（scene.WorkMode）：权威值 + 旧值兼容 + 缺省归一")
class WorkModeVocabularyTest {

    @Test
    @DisplayName("权威词汇表：architect / business / chat 三个 code 逐一对应")
    void authoritativeCodes() {
        assertEquals(WorkMode.ARCHITECT, WorkMode.from("architect"));
        assertEquals(WorkMode.BUSINESS, WorkMode.from("business"));
        assertEquals(WorkMode.CHAT, WorkMode.from("chat"));
    }

    @Test
    @DisplayName("旧值兼容：designer/build → ARCHITECT，work → BUSINESS（历史数据仍可解析）")
    void legacyAliases() {
        assertEquals(WorkMode.ARCHITECT, WorkMode.from("designer"));
        assertEquals(WorkMode.ARCHITECT, WorkMode.from("build"));
        assertEquals(WorkMode.BUSINESS, WorkMode.from("work"));
    }

    @Test
    @DisplayName("大小写不敏感：ARCHITECT/DESIGNER 均能解析")
    void caseInsensitive() {
        assertEquals(WorkMode.ARCHITECT, WorkMode.from("ARCHITECT"));
        assertEquals(WorkMode.ARCHITECT, WorkMode.from("Designer"));
        assertEquals(WorkMode.BUSINESS, WorkMode.from("WORK"));
    }

    @Test
    @DisplayName("未知值不抛异常：from 返回 null、normalize 原样小写透传")
    void unknownValue() {
        assertNull(WorkMode.from("no-such-mode"));
        assertNull(WorkMode.from(null));
        assertEquals("no-such-mode", WorkMode.normalize("no-such-mode"));
    }

    @Test
    @DisplayName("缺省归一：null 与空白 → chat（v3 起的降级默认值；空白视同未指定，不得改回 architect/空串透传）")
    void blankAndNullNormalizeToChat() {
        assertEquals("chat", WorkMode.normalize(null));
        assertEquals(WorkMode.CHAT.code(), WorkMode.normalize(""));
        assertEquals(WorkMode.CHAT.code(), WorkMode.normalize("   "));
        assertEquals("architect", WorkMode.normalize("  designer  ")); // 空白包裹的旧值也要能解析
    }

    @Test
    @DisplayName("归一保持幂等：designer → architect → architect")
    void normalizeIsIdempotent() {
        String once = WorkMode.normalize("designer");
        assertEquals("architect", once);
        assertEquals(once, WorkMode.normalize(once));
    }
}
