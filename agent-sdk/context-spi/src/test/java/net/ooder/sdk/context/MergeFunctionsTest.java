package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 六算子语义穷举（统一迭代算法的合并核心）。
 */
class MergeFunctionsTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    @Test
    @DisplayName("REPLACE：整体替换，允许显式 null（唯一例外）")
    void replace() {
        Map<String, Object> out = MergeFunctions.mergeValues(map("a", 1, "b", 2), MergeOp.REPLACE, map("a", null, "c", 3));
        assertEquals(2, out.size());
        assertTrue(out.containsKey("a"));
        assertNull(out.get("a"));
        assertEquals(3, out.get("c"));
        assertFalse(out.containsKey("b"));
    }

    @Test
    @DisplayName("MERGE_FILL_NULL：非空不覆盖；入参 null 不写入（I3）")
    void mergeFillNull() {
        Map<String, Object> cur = map("a", 1, "b", null);
        Map<String, Object> out = MergeFunctions.mergeValues(cur, MergeOp.MERGE_FILL_NULL, map("a", 9, "b", 8, "c", 7, "d", null));
        assertEquals(1, out.get("a"));
        assertEquals(8, out.get("b"));
        assertEquals(7, out.get("c"));
        assertFalse(out.containsKey("d"));
    }

    @Test
    @DisplayName("PATCH：只覆盖显式给出的非 null 键，保留其他键")
    void patch() {
        Map<String, Object> out = MergeFunctions.mergeValues(map("a", 1, "b", 2), MergeOp.PATCH, map("a", 9, "c", 3, "d", null));
        assertEquals(9, out.get("a"));
        assertEquals(2, out.get("b"));
        assertEquals(3, out.get("c"));
        assertFalse(out.containsKey("d"));
    }

    @Test
    @DisplayName("APPEND：新增允许、同值跳过、异值拒绝（I6 历史不可改写）")
    void append() {
        Map<String, Object> cur = map("a", 1);
        assertEquals(2, MergeFunctions.mergeValues(cur, MergeOp.APPEND, map("b", 2)).get("b"));
        assertEquals(1, MergeFunctions.mergeValues(cur, MergeOp.APPEND, map("a", 1)).get("a"));

        ContextContractException ex = assertThrows(ContextContractException.class,
                () -> MergeFunctions.mergeValues(cur, MergeOp.APPEND, map("a", 2)));
        assertEquals("I6", ex.code());
    }

    @Test
    @DisplayName("DROP：按键集合删除")
    void drop() {
        Map<String, Object> out = MergeFunctions.mergeValues(map("a", 1, "b", 2, "c", 3), MergeOp.DROP, map("a", 1, "c", 3));
        assertEquals(1, out.size());
        assertEquals(2, out.get("b"));
    }

    @Test
    @DisplayName("UNION_BY_REF：值按补 null，引用按 hash 去重")
    void unionByRef() {
        ContextRef r1 = ContextRef.of("ctx://instart/pi_1/a1", "h1");
        ContextRef r2 = ContextRef.of("ctx://instart/pi_1/a2", "h2");
        ContextRef r1Again = ContextRef.of("ctx://instart/pi_1/a1", "h1");

        List<ContextRef> out = MergeFunctions.mergeRefs(
                Collections.singletonList(r1),
                MergeOp.UNION_BY_REF,
                Arrays.asList(r2, r1Again));

        assertEquals(2, out.size());
        assertEquals("h1", out.get(0).hash());
        assertEquals("h2", out.get(1).hash());

        Map<String, Object> values = MergeFunctions.mergeValues(map("a", 1), MergeOp.UNION_BY_REF, map("a", 9, "b", 2));
        assertEquals(1, values.get("a"));
        assertEquals(2, values.get("b"));
    }

    @Test
    @DisplayName("APPEND 引用：同 uri 异 hash 视为改写历史，拒绝")
    void appendRefConflict() {
        ContextRef oldRef = ContextRef.of("ctx://instart/pi_1/a1", "h1");
        ContextRef newRef = ContextRef.of("ctx://instart/pi_1/a1", "h2");
        ContextContractException ex = assertThrows(ContextContractException.class,
                () -> MergeFunctions.mergeRefs(Collections.singletonList(oldRef), MergeOp.APPEND,
                        Collections.singletonList(newRef)));
        assertEquals("I6", ex.code());
    }

    @Test
    @DisplayName("指纹：内容相同（键序不同）指纹一致；内容变化指纹变化")
    void fingerprintStability() {
        String fp1 = MergeFunctions.fingerprint(map("a", 1, "b", 2), Collections.<ContextRef>emptyList());
        String fp2 = MergeFunctions.fingerprint(map("b", 2, "a", 1), Collections.<ContextRef>emptyList());
        String fp3 = MergeFunctions.fingerprint(map("a", 1, "b", 3), Collections.<ContextRef>emptyList());

        assertEquals(fp1, fp2);
        assertNotEquals(fp1, fp3);
    }

    @Test
    @DisplayName("apply：不存在 → 版本 1；内容未变 → 版本不推进")
    void applyVersioning() {
        ContextScope scope = ContextScope.of("corr_1");
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");

        ContextDelta first = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(scope).owner("tester").reason("init").put("intent", "grid").deriveId().build();

        ContextView created = MergeFunctions.apply(ContextView.empty(address), first);
        assertTrue(created.exists());
        assertEquals(1L, created.version());

        ContextDelta second = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(scope).owner("tester").reason("same-content").put("intent", "grid").deriveId().build();

        ContextView unchanged = MergeFunctions.apply(created, second);
        assertEquals(1L, unchanged.version());
        assertEquals(created.fingerprint(), unchanged.fingerprint());
    }

    @Test
    @DisplayName("canonicalize：Map 键序无关、嵌套结构稳定")
    void canonicalizeDeterministic() {
        Map<String, Object> nestedA = map("x", map("p", 1, "q", 2), "y", new ArrayList<>(Arrays.asList(1, 2)));
        Map<String, Object> nestedB = map("y", new ArrayList<>(Arrays.asList(1, 2)), "x", map("q", 2, "p", 1));
        assertEquals(MergeFunctions.canonicalize(nestedA), MergeFunctions.canonicalize(nestedB));
    }

    @Test
    @DisplayName("数值按值比较：Double 与 BigDecimal 同值 → 指纹一致、深比较相等（序列化往返不误判）")
    void numericRepresentationIsIrrelevant() {
        Map<String, Object> asDouble = map("confidence", 0.75d);
        Map<String, Object> asDecimal = map("confidence", new java.math.BigDecimal("0.75"));

        assertEquals(MergeFunctions.canonicalize(0.75d), MergeFunctions.canonicalize(new java.math.BigDecimal("0.75")));
        assertEquals(MergeFunctions.fingerprint(asDouble, Collections.<ContextRef>emptyList()),
                MergeFunctions.fingerprint(asDecimal, Collections.<ContextRef>emptyList()));
        assertTrue(MergeFunctions.deepEquals(asDouble, asDecimal));

        // 整数与长整数同值亦等价
        assertTrue(MergeFunctions.deepEquals(1, 1L));
        assertTrue(MergeFunctions.deepEquals(100, new java.math.BigDecimal("100")));
        // 值不同仍必须判为不等
        assertFalse(MergeFunctions.deepEquals(0.75d, new java.math.BigDecimal("0.76")));
    }
}
