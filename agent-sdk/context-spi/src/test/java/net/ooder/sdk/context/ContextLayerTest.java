package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 六层模型：默认算子、层↔算子矩阵、层序与作用域。
 */
class ContextLayerTest {

    @Test
    @DisplayName("六层且层序唯一 L0–L5")
    void sixLayersWithUniqueLevels() {
        assertEquals(6, ContextLayer.values().length);
        assertEquals(0, ContextLayer.IDENTITY.level());
        assertEquals(1, ContextLayer.RULE.level());
        assertEquals(2, ContextLayer.SCENE.level());
        assertEquals(3, ContextLayer.WORKING.level());
        assertEquals(4, ContextLayer.MEMORY.level());
        assertEquals(5, ContextLayer.KNOWLEDGE.level());
    }

    @Test
    @DisplayName("默认算子：每层唯一且必在允许集合内")
    void defaultOpsAreAllowed() {
        assertEquals(MergeOp.REPLACE, ContextLayer.IDENTITY.defaultOp());
        assertEquals(MergeOp.REPLACE, ContextLayer.RULE.defaultOp());
        assertEquals(MergeOp.PATCH, ContextLayer.SCENE.defaultOp());
        assertEquals(MergeOp.MERGE_FILL_NULL, ContextLayer.WORKING.defaultOp());
        assertEquals(MergeOp.APPEND, ContextLayer.MEMORY.defaultOp());
        assertEquals(MergeOp.UNION_BY_REF, ContextLayer.KNOWLEDGE.defaultOp());

        for (ContextLayer layer : ContextLayer.values()) {
            assertTrue(layer.allows(layer.defaultOp()), layer + " 的默认算子必须被允许");
        }
    }

    @Test
    @DisplayName("层↔算子矩阵：身份/规则层禁追加，记忆层禁替换，工作层禁追加")
    void allowedOpsMatrix() {
        assertFalse(ContextLayer.IDENTITY.allows(MergeOp.MERGE_FILL_NULL));
        assertFalse(ContextLayer.RULE.allows(MergeOp.APPEND));
        assertFalse(ContextLayer.MEMORY.allows(MergeOp.REPLACE));
        assertFalse(ContextLayer.MEMORY.allows(MergeOp.MERGE_FILL_NULL));
        assertTrue(ContextLayer.MEMORY.allows(MergeOp.APPEND));
        assertTrue(ContextLayer.WORKING.allows(MergeOp.DROP));
        assertFalse(ContextLayer.SCENE.allows(MergeOp.APPEND));
        assertTrue(ContextLayer.KNOWLEDGE.allows(MergeOp.UNION_BY_REF));
    }

    @Test
    @DisplayName("持久化与活动作用域标记")
    void persistenceAndScopeFlags() {
        assertFalse(ContextLayer.IDENTITY.isPersistent());
        assertTrue(ContextLayer.RULE.isPersistent());
        assertFalse(ContextLayer.RULE.isActivityScoped());
        assertTrue(ContextLayer.WORKING.isActivityScoped());
        assertTrue(ContextLayer.MEMORY.isActivityScoped());
        assertTrue(ContextLayer.KNOWLEDGE.isActivityScoped());
    }

    @Test
    @DisplayName("fromKey：大小写无关，未知层拒绝")
    void fromKey() {
        assertEquals(ContextLayer.WORKING, ContextLayer.fromKey("WORKING"));
        assertEquals(ContextLayer.MEMORY, ContextLayer.fromKey(" memory "));
        assertEquals("layer.unknown", assertThrows(ContextContractException.class,
                () -> ContextLayer.fromKey("phase")).code());
    }

    @Test
    @DisplayName("算子枚举：code 往返一致，未知算子拒绝")
    void mergeOpCodes() {
        for (MergeOp op : MergeOp.values()) {
            assertEquals(op, MergeOp.fromCode(op.code()));
        }
        assertEquals("op.unknown", assertThrows(ContextContractException.class,
                () -> MergeOp.fromCode("upsert")).code());
    }
}
