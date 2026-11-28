package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 键注册表与归位判定（层归属的唯一来源）。
 */
class ContextKeyTest {

    @Test
    @DisplayName("归位：每个键映射到唯一层")
    void layerLookup() {
        assertEquals(ContextLayer.WORKING, ContextKey.layerOf(ContextKey.Working.INTENT));
        assertEquals(ContextLayer.SCENE, ContextKey.layerOf(ContextKey.Scene.WORK_MODE));
        assertEquals(ContextLayer.IDENTITY, ContextKey.layerOf(ContextKey.Identity.CONVERSATION_ID));
        assertEquals(ContextLayer.RULE, ContextKey.layerOf(ContextKey.Rule.REDLINE_WHEN));
        assertEquals(ContextLayer.MEMORY, ContextKey.layerOf(ContextKey.Memory.TURN_COUNT));
        assertEquals(ContextLayer.KNOWLEDGE, ContextKey.layerOf(ContextKey.Knowledge.ARTIFACTS));
    }

    @Test
    @DisplayName("未登记键：返回 null，强制版本抛异常（取消兜底桶）")
    void unregisteredKeysAreRejected() {
        assertNull(ContextKey.layerOf("legacyUnknownKey"));
        assertFalse(ContextKey.isRegistered("legacyUnknownKey"));

        ContextContractException ex = assertThrows(ContextContractException.class,
                () -> ContextKey.requireLayer("legacyUnknownKey"));
        assertEquals("key.unregistered", ex.code());
    }

    @Test
    @DisplayName("归位审计：批量列出未登记键")
    void unregisteredList() {
        List<String> unknown = ContextKey.unregistered(Arrays.asList(
                ContextKey.Working.INTENT, "mysteryA", ContextKey.Memory.SUMMARY, "mysteryB"));
        assertEquals(Arrays.asList("mysteryA", "mysteryB"), unknown);
    }

    @Test
    @DisplayName("注册表：键不重复（重复登记在类初始化即失败）、数量稳定")
    void registryIsConsistent() {
        assertEquals(55, ContextKey.registeredCount());
        assertTrue(ContextKey.registry().containsKey(ContextKey.Identity.CORRELATION_ID));
    }
}
