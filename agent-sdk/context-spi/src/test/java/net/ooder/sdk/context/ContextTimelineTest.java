package net.ooder.sdk.context;

import net.ooder.sdk.context.support.InMemoryContextStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L4 追加语义：新地址 + APPEND + 序号单调（时间线唯一实现）。
 */
class ContextTimelineTest {

    private static final ContextScope SCOPE = ContextScope.of("corr_1");

    private InMemoryContextStorage storage;
    private DefaultContextStore store;
    private ContextTimeline timeline;

    @BeforeEach
    void setUp() {
        storage = new InMemoryContextStorage();
        store = new DefaultContextStore(storage);
        timeline = new ContextTimeline(store);
    }

    private static ContextAddress memoryFolder() {
        return ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "memory");
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    @Test
    @DisplayName("空目录：序号从 1 开始，entries 为空")
    void emptyFolderStartsAtOne() {
        ContextAddress folder = memoryFolder();
        assertEquals(1L, timeline.next(folder));
        assertTrue(timeline.entries(folder).isEmpty());
        assertFalse(timeline.latest(folder).isPresent());
    }

    @Test
    @DisplayName("追加：序号单调递增，旧条目永不被改写")
    void appendIsMonotonicAndNonDestructive() {
        ContextAddress folder = memoryFolder();

        ContextView first = timeline.append(folder, ContextLayer.MEMORY, map("summary", "第一轮"),
                Collections.<ContextRef>emptyList(), SCOPE, "u1", "round 1");
        ContextView second = timeline.append(folder, ContextLayer.MEMORY, map("summary", "第二轮"),
                Collections.<ContextRef>emptyList(), SCOPE, "u1", "round 2");

        assertEquals(1L, first.get(ContextKey.Memory.SEQ));
        assertEquals(2L, second.get(ContextKey.Memory.SEQ));
        assertEquals("instctx/pi_1/act_1/memory/000000000001", first.address().toRelativePath());
        assertEquals("instctx/pi_1/act_1/memory/000000000002", second.address().toRelativePath());

        List<String> entries = timeline.entries(folder);
        assertEquals(2, entries.size());
        assertEquals(3L, timeline.next(folder));

        List<ContextView> history = timeline.history(folder);
        assertEquals(2, history.size());
        assertEquals("第一轮", history.get(0).get("summary"));
        assertEquals("第二轮", timeline.latest(folder).get().get("summary"));
    }

    @Test
    @DisplayName("序号零填充 12 位：字典序 = 数值序（跨 10 进位仍正确）")
    void sequenceSortsLexicographically() {
        ContextAddress folder = memoryFolder();
        for (int i = 0; i < 11; i++) {
            timeline.append(folder, ContextLayer.MEMORY, map("i", i),
                    Collections.<ContextRef>emptyList(), SCOPE, "u1", "round " + i);
        }
        List<String> entries = timeline.entries(folder);
        assertEquals("000000000009", entries.get(8));
        assertEquals("000000000010", entries.get(9));
        assertEquals("000000000011", entries.get(10));
        assertEquals(11L, timeline.latest(folder).get().get(ContextKey.Memory.SEQ));
    }

    @Test
    @DisplayName("非数字子项不参与时间线（不干扰序号推导）")
    void nonNumericChildrenIgnored() {
        ContextAddress folder = memoryFolder();
        // 直接落一个非序号文件到同目录
        ContextAddress stray = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "memory", "index");
        store.apply(ContextDelta.builder()
                .address(stray).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("stray file").put("x", 1).deriveId().build());

        assertEquals(1, store.children(folder).size());
        assertTrue(timeline.entries(folder).isEmpty());
        assertEquals(1L, timeline.next(folder));
    }

    @Test
    @DisplayName("APPEND 语义：向已有条目的地址再次写入（异值）被拒 —— 历史不可改写")
    void existingEntryCannotBeRewritten() {
        ContextAddress folder = memoryFolder();
        ContextView first = timeline.append(folder, ContextLayer.MEMORY, map("summary", "原始"),
                Collections.<ContextRef>emptyList(), SCOPE, "u1", "round 1");

        ApplyResult rewrite = store.apply(ContextDelta.builder()
                .address(first.address()).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("try rewrite")
                .put("summary", "被篡改").deriveId().build());

        assertEquals(ApplyStatus.REJECTED, rewrite.status());
        assertEquals("原始", store.read(first.address()).get("summary"));
    }

    @Test
    @DisplayName("构造约束：无 store 拒建；序号地址键数超出段上界时拒绝")
    void guards() {
        assertEquals("timeline.store_null", assertThrows(ContextContractException.class,
                () -> new ContextTimeline(null)).code());

        // CONV_MSG 段上限 2 键，3 键的"目录 + 序号"应被地址校验拒绝
        ContextAddress illegal = ContextAddress.of(VfsSegment.CONV_MSG, "conv_1", "msg_1");
        assertEquals("address.key_count", assertThrows(ContextContractException.class,
                () -> ContextTimeline.entryAddress(illegal, 1L)).code());
    }
}
