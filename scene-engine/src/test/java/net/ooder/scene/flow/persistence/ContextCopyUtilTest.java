package net.ooder.scene.flow.persistence;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B3 上下文隔离回归用例：子流程上下文必须与父流程<b>逐层独立</b>。
 *
 * <p>审计结论（B3 残余风险）：{@code new HashMap<>(parentContext)} 是浅拷贝，子流程对嵌套
 * 结构做就地 put 会污染父流程。本用例锁定修复后的三条不变量：</p>
 * <ol>
 *   <li>嵌套容器（Map/List/Set/数组）在任意深度都不共享实例；</li>
 *   <li>非容器对象（运行时句柄/不可变值）保持同一引用，不被"序列化式"改写；</li>
 *   <li>病态结构（环、超深链）不递归爆栈、不无限复制。</li>
 * </ol>
 */
class ContextCopyUtilTest {

    // ===== 1. 嵌套容器隔离 =====

    @Test
    @DisplayName("B3-1 嵌套 Map 隔离：子拷贝的就地改写不污染源")
    void nestedMapIsIsolated() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("intent", "original");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("_conv", nested);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertNotSame(source.get("_conv"), copy.get("_conv"), "嵌套 Map 必须复刻为新实例");
        assertEquals("original", ((Map<?, ?>) copy.get("_conv")).get("intent"));

        // 模拟子流程对继承来的嵌套结构就地改写
        @SuppressWarnings("unchecked")
        Map<String, Object> copiedNested = (Map<String, Object>) copy.get("_conv");
        copiedNested.put("intent", "child-mutated");
        copiedNested.put("childOnly", true);

        assertEquals("original", nested.get("intent"), "父流程嵌套结构不得被子流程就地改写污染");
        assertEquals(1, nested.size(), "父流程嵌套结构键集合不得被污染");
    }

    @Test
    @DisplayName("B3-2 深层嵌套（Map > List > Map）逐层独立")
    void deeplyNestedStructuresAreIsolated() {
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("v", "inner");
        List<Object> list = new ArrayList<>();
        list.add(inner);
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("items", list);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertNotSame(list, copy.get("items"), "List 层必须复刻");
        @SuppressWarnings("unchecked")
        List<Object> copiedList = (List<Object>) copy.get("items");
        assertNotSame(inner, copiedList.get(0), "List 内元素 Map 必须复刻");

        @SuppressWarnings("unchecked")
        Map<String, Object> copiedInner = (Map<String, Object>) copiedList.get(0);
        copiedInner.put("v", "mutated");
        assertEquals("inner", inner.get("v"), "第三层就地改写不得外泄到源");
    }

    @Test
    @DisplayName("B3-3 Set 与数组同样复刻")
    void setsAndArraysAreCopied() {
        Set<String> set = new LinkedHashSet<>(Arrays.asList("a", "b"));
        Object[] array = new Object[]{"x", new LinkedHashMap<String, Object>()};
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("roles", set);
        source.put("row", array);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertNotSame(set, copy.get("roles"));
        assertEquals(set, copy.get("roles"));
        assertNotSame(array, copy.get("row"));
        assertNotSame(array[1], ((Object[]) copy.get("row"))[1], "数组元素容器必须复刻");
    }

    // ===== 2. 非容器对象保持引用 =====

    @Test
    @DisplayName("B3-4 非容器对象保持同一引用（运行时句柄不被复制/改写）")
    void nonContainerObjectsKeepIdentity() {
        Object runtimeHandle = new Object();
        StringBuilder mutableText = new StringBuilder("handled-by-reference");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("_llmDelegate", runtimeHandle);
        source.put("_sb", mutableText);
        source.put("count", 3);
        source.put("flag", Boolean.TRUE);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertSame(runtimeHandle, copy.get("_llmDelegate"), "运行时句柄必须保持同一引用");
        assertSame(mutableText, copy.get("_sb"), "非容器可变对象按引用共享（不改变其身份语义）");
        assertEquals(3, copy.get("count"));
        assertEquals(Boolean.TRUE, copy.get("flag"));
    }

    @Test
    @DisplayName("B3-5 Map 键保持引用（避免哈希语义漂移导致查不到）")
    void mapKeysAreNotCopied() {
        Object keyHolder = new Object();
        Map<Object, Object> inner = new LinkedHashMap<>();
        inner.put(keyHolder, "v");
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("byKey", inner);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        @SuppressWarnings("unchecked")
        Map<Object, Object> copiedInner = (Map<Object, Object>) copy.get("byKey");
        assertNotSame(inner, copiedInner);
        assertTrue(copiedInner.containsKey(keyHolder), "键必须按原引用保留，否则按原键查不到");
    }

    // ===== 3. 边界与健壮性 =====

    @Test
    @DisplayName("B3-6 null 与空字典")
    void nullAndEmptyAreHandled() {
        assertNull(ContextCopyUtil.deepCopy(null));
        assertNull(ContextCopyUtil.deepCopyValue(null));

        Map<String, Object> empty = new LinkedHashMap<>();
        Map<String, Object> copy = ContextCopyUtil.deepCopy(empty);
        assertNotSame(empty, copy);
        assertTrue(copy.isEmpty());
    }

    @Test
    @DisplayName("B3-7 值含 null：键保留且值为 null")
    void nullValuesSurvive() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("maybe", null);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertTrue(copy.containsKey("maybe"));
        assertNull(copy.get("maybe"));
    }

    @Test
    @DisplayName("B3-8 环引用收敛为环，不栈溢出")
    void cyclicReferenceDoesNotOverflow() {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("self", source);
        List<Object> list = new ArrayList<>();
        list.add(list);
        source.put("listSelf", list);

        Map<String, Object> copy = ContextCopyUtil.deepCopy(source);

        assertSame(copy, copy.get("self"), "自引用应指向拷贝自身，而非无限递归");
        @SuppressWarnings("unchecked")
        List<Object> copiedList = (List<Object>) copy.get("listSelf");
        assertNotSame(list, copiedList);
        assertSame(copiedList, copiedList.get(0), "List 自引用同样收敛");
    }

    @Test
    @DisplayName("B3-9 超深链在上限处停止复制（保持引用），不爆栈")
    void depthLimitStopsRecursion() {
        Map<String, Object> root = new LinkedHashMap<>();
        Map<String, Object> cursor = root;
        for (int i = 0; i < 40; i++) {
            Map<String, Object> next = new LinkedHashMap<>();
            cursor.put("n", next);
            cursor = next;
        }
        cursor.put("leaf", "bottom");

        Map<String, Object> copy = ContextCopyUtil.deepCopy(root);

        Object sourceCursor = root;
        Object copiedCursor = copy;
        for (int step = 1; step <= ContextCopyUtil.MAX_DEPTH; step++) {
            sourceCursor = ((Map<?, ?>) sourceCursor).get("n");
            copiedCursor = ((Map<?, ?>) copiedCursor).get("n");
        }
        assertSame(sourceCursor, copiedCursor,
            "深度达到上限后应保持引用（不再复制），防止超深链开销失控");
    }
}
