package net.ooder.sdk.context;

import net.ooder.sdk.context.support.InMemoryContextStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L1 多源合并：写侧源分区 + 读侧按优先级合成 + 冲突可见。
 */
class ContextLayerAssemblerTest {

    private static final ContextScope SCOPE = ContextScope.of("corr_1");

    private InMemoryContextStorage storage;
    private DefaultContextStore store;

    @BeforeEach
    void setUp() {
        storage = new InMemoryContextStorage();
        store = new DefaultContextStore(storage);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private ContextAddress ruleFolder() {
        return ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "rule");
    }

    private void writeSource(ContextAddress folder, String source, Map<String, Object> values) {
        ContextAddress address = ContextLayerAssembler.sourceAddress(folder, source);
        ApplyResult result = store.apply(ContextDelta.builder()
                .address(address).layer(ContextLayer.RULE).op(MergeOp.REPLACE)
                .scope(SCOPE).owner(source).reason("源写入 " + source)
                .payload(values).deriveId().build());
        assertEquals(ApplyStatus.APPLIED, result.status());
    }

    private Map<String, ContextAddress> sources(ContextAddress folder, String... names) {
        Map<String, ContextAddress> map = new LinkedHashMap<>();
        for (String name : names) {
            map.put(name, ContextLayerAssembler.sourceAddress(folder, name));
        }
        return map;
    }

    @Test
    @DisplayName("源分区地址：{folder}/{source}，多源互不覆盖")
    void sourceAddressIsPartitioned() {
        ContextAddress folder = ruleFolder();
        ContextAddress system = ContextLayerAssembler.sourceAddress(folder, "system");
        ContextAddress process = ContextLayerAssembler.sourceAddress(folder, "process");

        assertEquals("instctx/pi_1/_/rule/system", system.toRelativePath());
        assertEquals("instctx/pi_1/_/rule/process", process.toRelativePath());
        assertFalse(system.equals(process));

        writeSource(folder, "system", map("systemPrompt", "S"));
        writeSource(folder, "process", map("flowDefinitionId", "F"));

        assertEquals("S", store.read(system).get("systemPrompt"));
        assertNull(store.read(system).get("flowDefinitionId"), "源之间不应互相污染");
        assertEquals("F", store.read(process).get("flowDefinitionId"));
    }

    @Test
    @DisplayName("不同键自由合并，各键可追溯到来源")
    void mergesDistinctKeysWithOwnership() {
        ContextAddress folder = ruleFolder();
        writeSource(folder, "system", map("systemPrompt", "S", "redlineWhen", "amount > 100"));
        writeSource(folder, "process", map("flowDefinitionId", "F"));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "system", "process"));

        assertFalse(view.hasConflicts());
        assertEquals(3, view.values().size());
        assertEquals("S", view.get("systemPrompt"));
        assertEquals("F", view.get("flowDefinitionId"));
        assertEquals("system", view.ownerByKey().get("redlineWhen"));
        assertEquals("process", view.ownerByKey().get("flowDefinitionId"));
        assertEquals(2, view.presentSources().size());
    }

    @Test
    @DisplayName("同键异值：高优先级胜出 + 冲突保留（不静默覆盖）")
    void keepsConflictsVisible() {
        ContextAddress folder = ruleFolder();
        writeSource(folder, "system", map("mode", "strict"));
        writeSource(folder, "process", map("mode", "lax"));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "system", "process"));

        assertTrue(view.hasConflicts());
        assertEquals("strict", view.get("mode"));
        assertEquals("system", view.ownerByKey().get("mode"));
        assertEquals(Collections.singletonList("process"), view.conflicts().get("mode"));
    }

    @Test
    @DisplayName("同键同值：不算冲突")
    void identicalValueIsNotConflict() {
        ContextAddress folder = ruleFolder();
        writeSource(folder, "system", map("mode", "strict"));
        writeSource(folder, "process", map("mode", "strict"));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "system", "process"));

        assertFalse(view.hasConflicts());
        assertEquals("strict", view.get("mode"));
    }

    @Test
    @DisplayName("优先级由声明顺序决定（先者优先），与写入顺序无关")
    void priorityFollowsDeclarationOrder() {
        ContextAddress folder = ruleFolder();
        // 先写 process，再写 system；但声明顺序为 process → system
        writeSource(folder, "process", map("mode", "lax"));
        writeSource(folder, "system", map("mode", "strict"));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "process", "system"));

        assertEquals("lax", view.get("mode"));
        assertEquals("process", view.ownerByKey().get("mode"));
        assertEquals(Collections.singletonList("system"), view.conflicts().get("mode"));
    }

    @Test
    @DisplayName("未写入的源：不影响合成，presentSources 可判")
    void absentSourceIsSkipped() {
        ContextAddress folder = ruleFolder();
        writeSource(folder, "system", map("systemPrompt", "S"));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "system", "process", "policy"));

        assertEquals(1, view.presentSources().size());
        assertEquals(3, view.sources().size());
        assertEquals("S", view.get("systemPrompt"));
    }

    @Test
    @DisplayName("null 值不参与合成")
    void nullValuesIgnored() {
        ContextAddress folder = ruleFolder();
        writeSource(folder, "system", map("a", "A", "b", null));

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                sources(folder, "system"));

        assertEquals("A", view.get("a"));
        assertFalse(view.values().containsKey("b"));
    }

    @Test
    @DisplayName("引用按 hash 并入（跨源去重）")
    void refsUnionByHash() {
        ContextAddress folder = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "knowledge");
        ContextRef shared = ContextRef.of("ctx://instart/pi_1/art_a", "hash_a");
        ContextRef other = ContextRef.of("ctx://instart/pi_1/art_b", "hash_b");

        store.apply(ContextDelta.builder()
                .address(ContextLayerAssembler.sourceAddress(folder, "rag")).layer(ContextLayer.KNOWLEDGE)
                .op(MergeOp.UNION_BY_REF).scope(SCOPE).owner("rag").reason("rag 源")
                .addRef(shared).deriveId().build());
        store.apply(ContextDelta.builder()
                .address(ContextLayerAssembler.sourceAddress(folder, "upload")).layer(ContextLayer.KNOWLEDGE)
                .op(MergeOp.UNION_BY_REF).scope(SCOPE).owner("upload").reason("upload 源")
                .addRef(shared).addRef(other).deriveId().build());

        AssembledView view = ContextLayerAssembler.assemble(store, ContextLayer.KNOWLEDGE,
                sources(folder, "rag", "upload"));

        assertEquals(2, view.refs().size());
        assertEquals("hash_a", view.refs().get(0).hash());
    }

    @Test
    @DisplayName("参数校验：store/layer/sources 缺失即拒")
    void guards() {
        assertEquals("assemble.args_invalid", assertThrows(ContextContractException.class,
                () -> ContextLayerAssembler.assemble(null, ContextLayer.RULE, sources(ruleFolder(), "system"))).code());
        assertEquals("assemble.args_invalid", assertThrows(ContextContractException.class,
                () -> ContextLayerAssembler.assemble(store, null, sources(ruleFolder(), "system"))).code());
        assertEquals("assemble.args_invalid", assertThrows(ContextContractException.class,
                () -> ContextLayerAssembler.assemble(store, ContextLayer.RULE,
                        Collections.<String, ContextAddress>emptyMap())).code());
    }
}
