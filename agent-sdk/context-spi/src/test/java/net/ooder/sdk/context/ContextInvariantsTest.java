package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 不变式 I1–I8 的校验（可校验部分）。
 */
class ContextInvariantsTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static ContextView view(ContextAddress address, ContextLayer layer, Map<String, Object> values, long version) {
        return new ContextView(address, layer, values, Collections.<ContextRef>emptyList(), version, "fp" + version, true);
    }

    @Test
    @DisplayName("I1：owner / reason / at 缺失即拒（构造期 fail-fast）")
    void i1RequiresOwnerReasonAt() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");

        assertEquals("delta.owner_blank", assertThrows(ContextContractException.class,
                () -> ContextDelta.builder()
                        .deltaId("d_i1a")
                        .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                        .scope(ContextScope.of("corr_1")).reason("r").build()).code());

        assertEquals("delta.reason_blank", assertThrows(ContextContractException.class,
                () -> ContextDelta.builder()
                        .deltaId("d_i1b")
                        .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                        .scope(ContextScope.of("corr_1")).owner("u1").build()).code());
    }

    @Test
    @DisplayName("I2：层↔算子不匹配即拒（构造期 fail-fast）")
    void i2LayerOpMatrix() {
        ContextAddress address = ContextAddress.of(VfsSegment.CONV, "conv_1");
        assertEquals("I2", assertThrows(ContextContractException.class,
                () -> ContextDelta.builder()
                        .address(address).layer(ContextLayer.IDENTITY).op(MergeOp.APPEND)
                        .scope(ContextScope.of("corr_1")).owner("u1").reason("r").build()).code());
    }

    @Test
    @DisplayName("I3：非 null 值被 null 覆盖 → 违规（MERGE_FILL_NULL）")
    void i3RejectsNullOverwrite() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(ContextScope.of("corr_1")).owner("u1").reason("r").deltaId("d1").build();

        ContextView cur = view(address, ContextLayer.WORKING, map("intent", "grid"), 1L);
        ContextView violating = view(address, ContextLayer.WORKING, map("intent", null), 2L);

        assertEquals("I3", assertThrows(ContextContractException.class,
                () -> ContextInvariants.check(delta, cur, violating)).code());
    }

    @Test
    @DisplayName("I3 例外：REPLACE 允许显式置 null")
    void i3AllowsReplaceNull() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.REPLACE)
                .scope(ContextScope.of("corr_1")).owner("u1").reason("explicit reset").deltaId("d2").build();

        ContextView cur = view(address, ContextLayer.WORKING, map("intent", "grid"), 1L);
        ContextView replaced = view(address, ContextLayer.WORKING, map("intent", null), 2L);

        assertDoesNotThrow(() -> ContextInvariants.check(delta, cur, replaced));
    }

    @Test
    @DisplayName("I5：作用域缺少 correlationId → 违规")
    void i5RequiresCorrelationId() {
        assertEquals("I5", assertThrows(ContextContractException.class,
                () -> ContextScope.of("   ")).code());
        assertEquals("I5", assertThrows(ContextContractException.class,
                () -> ContextScope.builder().build()).code());
    }

    @Test
    @DisplayName("I7：L5 层内联超长正文 → 违规（应改用引用）")
    void i7RejectsInlineBody() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_KNOW, "pi_1", "nlp");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < ContextInvariants.MAX_INLINE_CHARS + 10; i++) {
            big.append('x');
        }
        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.KNOWLEDGE).op(MergeOp.UNION_BY_REF)
                .scope(ContextScope.of("corr_1")).owner("u1").reason("knowledge").deltaId("d3")
                .put(ContextKey.Knowledge.ARTIFACTS, big.toString()).build();

        ContextView cur = ContextView.empty(address);
        ContextView next = MergeFunctions.apply(cur, delta);

        assertEquals("I7", assertThrows(ContextContractException.class,
                () -> ContextInvariants.check(delta, cur, next)).code());
    }

    @Test
    @DisplayName("I8：层归属与地址不一致 → 违规")
    void i8AddressLayerConsistency() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(ContextScope.of("corr_1")).owner("u1").reason("wrong layer").deltaId("d4").build();

        ContextView cur = ContextView.empty(address);
        assertEquals("I8", assertThrows(ContextContractException.class,
                () -> ContextInvariants.check(delta, cur, MergeFunctions.apply(cur, delta))).code());
    }

    @Test
    @DisplayName("I6：MEMORY 层不可用 REPLACE（历史只追加）")
    void i6MemoryAppendOnly() {
        ContextAddress address = ContextAddress.of(VfsSegment.CONV_ROUND, "conv_1", "round_1");
        assertEquals("I2", assertThrows(ContextContractException.class,
                () -> ContextDelta.builder()
                        .address(address).layer(ContextLayer.MEMORY).op(MergeOp.REPLACE)
                        .scope(ContextScope.of("corr_1")).owner("u1").reason("r").build()).code());
    }
}
