package net.ooder.scene.context.kernel;

import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.sdk.context.ApplyResult;
import net.ooder.sdk.context.ApplyStatus;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextScope;
import net.ooder.sdk.context.ContextTimeline;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.DefaultContextStore;
import net.ooder.sdk.context.MergeFunctions;
import net.ooder.sdk.context.MergeOp;
import net.ooder.sdk.context.VfsSegment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * VFS 上下文存储后端（scene-engine 侧，方案 A）。
 *
 * <p>用内存替身替换底层 VFS 通道，验证「唯一映射 → 路径」「自描述序列化往返」
 * 「段级写语义」「幂等台账跨实例」四项行为。</p>
 */
class VfsContextStorageTest {

    /** 内存 VFS 替身：仅覆盖底层通道，其余逻辑保持真实。 */
    static class FakeVfsManager extends UnifiedVFSManager {
        private final Map<String, String> files = new ConcurrentHashMap<>();

        @Override
        public String readFileString(String vfsPath) {
            return files.get(vfsPath);
        }

        @Override
        public void writeFileString(String vfsPath, String content) {
            files.put(vfsPath, content);
        }

        @Override
        public boolean exists(String vfsPath) {
            return files.containsKey(vfsPath);
        }

        @Override
        public List<String> listFiles(String dirPath) {
            String prefix = (dirPath == null || dirPath.isEmpty()) ? "" : dirPath + "/";
            Set<String> names = new LinkedHashSet<>();
            for (String path : files.keySet()) {
                if (!path.startsWith(prefix)) {
                    continue;
                }
                String rest = path.substring(prefix.length());
                if (rest.isEmpty()) {
                    continue;
                }
                int slash = rest.indexOf('/');
                names.add(slash < 0 ? rest : rest.substring(0, slash));
            }
            return new ArrayList<>(names);
        }

        Map<String, String> files() {
            return files;
        }
    }

    private static final ContextScope SCOPE = ContextScope.builder()
            .correlationId("corr_1").conversationId("conv_1").processInstId("pi_1").build();

    private static ContextAddress working(String activityId) {
        return ContextAddress.of(VfsSegment.INST_CTX, "pi_1", activityId, "working");
    }

    private static ContextDelta writeDelta(ContextAddress address, MergeOp op, ContextLayer layer,
                                           Map<String, Object> payload) {
        return ContextDelta.builder()
                .deltaId("dlt_" + address.toRelativePath() + "_" + payload.hashCode())
                .address(address).layer(layer).op(op)
                .scope(SCOPE).owner("tester").reason("unit test")
                .payload(payload).build();
    }

    // ===== 唯一映射 =====

    @Test
    @DisplayName("U3 唯一映射：路径由 ContextAddress.toPath(root) 单点产出")
    void usesSingleMapping() {
        VfsContextStorage withRoot = new VfsContextStorage(new FakeVfsManager(), "kernel-root/");
        assertEquals("kernel-root/instctx/pi_1/act_1/working", withRoot.pathOf(working("act_1")));

        VfsContextStorage noRoot = new VfsContextStorage(new FakeVfsManager(), "");
        assertEquals("instctx/pi_1/act_1/working", noRoot.pathOf(working("act_1")));
    }

    // ===== 序列化往返 =====

    @Test
    @DisplayName("序列化自描述：地址/层/版本/值/引用可无损往返；指纹按读回内容重算（不信任落盘副本）")
    void serializationRoundTrip() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_ART, "pi_1", "art_1");
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("scope", "instart");
        values.put("count", 3);
        List<ContextRef> refs = new ArrayList<>();
        refs.add(new ContextRef("ctx://instart/pi_1/art_1", "hash_a", 128L, "text/markdown"));

        ContextView view = new ContextView(address, ContextLayer.KNOWLEDGE, values, refs, 7L, "fp_stale", true);

        String json = VfsContextStorage.serialize(view);
        ContextView restored = VfsContextStorage.deserialize(address.toRelativePath(), json);

        assertEquals(address, restored.address());
        assertEquals(ContextLayer.KNOWLEDGE, restored.layer());
        assertEquals(7L, restored.version());
        // 落盘里的指纹只是缓存；读回后必须以「实际内容」为准，否则有损往返会让它说谎
        assertEquals(MergeFunctions.fingerprint(restored.values(), restored.refs()), restored.fingerprint());
        assertTrue(restored.exists());
        assertEquals("instart", restored.get("scope"));
        assertEquals(3, restored.get("count"));
        assertEquals(1, restored.refs().size());
        assertEquals("hash_a", restored.refs().get(0).hash());
        assertEquals(128L, restored.refs().get(0).size());
        assertEquals("text/markdown", restored.refs().get(0).mime());
    }

    @Test
    @DisplayName("落盘 → 重读：值与视图一致（经统一迭代算法）")
    void saveThenLoadThroughStore() {
        FakeVfsManager vfs = new FakeVfsManager();
        VfsContextStorage storage = new VfsContextStorage(vfs, "");
        DefaultContextStore store = new DefaultContextStore(storage);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("intent", "grid");
        payload.put("confidence", 0.75);

        ApplyResult result = store.apply(writeDelta(working("act_1"), MergeOp.REPLACE, ContextLayer.WORKING, payload));
        assertEquals(ApplyStatus.APPLIED, result.status());

        ContextView reloaded = store.read(working("act_1"));
        assertTrue(reloaded.exists());
        assertEquals(1L, reloaded.version());
        assertEquals("grid", reloaded.get("intent"));
        // 注：JSON 往返会把 Double 变为 BigDecimal，故按数值断言（契约层已按值比较）
        assertEquals(0.75d, ((Number) reloaded.get("confidence")).doubleValue());
        assertEquals(ContextLayer.WORKING, reloaded.layer());

        // 路径确实落在 VFS 上，且为唯一映射结果
        assertTrue(vfs.files().containsKey("instctx/pi_1/act_1/working"));
    }

    @Test
    @DisplayName("不存在的地址读出空视图")
    void loadAbsentReturnsNullThenEmptyView() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        assertNull(storage.load(working("act_missing")));
        assertFalse(new DefaultContextStore(storage).read(working("act_missing")).exists());
    }

    // ===== 段级写语义 =====

    @Test
    @DisplayName("U4 APPEND_ONLY：同一地址重复写被拒")
    void appendOnlyRejected() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextAddress snapshot = ContextAddress.of(VfsSegment.INST_SNAP, "pi_1", "snap_1");

        assertEquals(ApplyStatus.APPLIED, store.apply(writeDelta(snapshot, MergeOp.APPEND, ContextLayer.MEMORY,
                Collections.<String, Object>singletonMap("snapshotId", "snap_1"))).status());

        ApplyResult second = store.apply(writeDelta(snapshot, MergeOp.APPEND, ContextLayer.MEMORY,
                Collections.<String, Object>singletonMap("summary", "another")));

        assertEquals(ApplyStatus.REJECTED, second.status());
        assertTrue(second.detail().contains("append_only"), second.detail());
    }

    @Test
    @DisplayName("U4 CREATE_ONLY：流程定义同版本重复创建被拒")
    void createOnlyRejected() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextAddress def = ContextAddress.of(VfsSegment.DEF, java.util.Arrays.asList("flow_a", "1.0.0"), "definition.json");

        assertEquals(ApplyStatus.APPLIED, store.apply(writeDelta(def, MergeOp.REPLACE, ContextLayer.RULE,
                Collections.<String, Object>singletonMap("flowDefinitionId", "flow_a"))).status());

        ApplyResult second = store.apply(writeDelta(def, MergeOp.REPLACE, ContextLayer.RULE,
                Collections.<String, Object>singletonMap("flowVersion", "1.0.0")));

        assertEquals(ApplyStatus.REJECTED, second.status());
        assertTrue(second.detail().contains("create_only"), second.detail());
    }

    // ===== 幂等台账 =====

    @Test
    @DisplayName("I4 幂等：重复 deltaId 重放；台账落 VFS，跨存储实例仍生效")
    void idempotencyLedgerSurvivesRestart() {
        FakeVfsManager vfs = new FakeVfsManager();
        VfsContextStorage first = new VfsContextStorage(vfs, "");
        DefaultContextStore firstStore = new DefaultContextStore(first);

        ContextDelta delta = writeDelta(working("act_1"), MergeOp.REPLACE, ContextLayer.WORKING,
                Collections.<String, Object>singletonMap("intent", "grid"));

        assertEquals(ApplyStatus.APPLIED, firstStore.apply(delta).status());
        assertEquals(ApplyStatus.REPLAYED, firstStore.apply(delta).status());

        // 模拟进程重启：新存储实例（本地快路径为空），台账仍应从 VFS 命中
        VfsContextStorage restarted = new VfsContextStorage(vfs, "");
        DefaultContextStore restartedStore = new DefaultContextStore(restarted);
        assertEquals(ApplyStatus.REPLAYED, restartedStore.apply(delta).status());

        assertTrue(restarted.seen(delta.deltaId()));
        assertTrue(vfs.files().keySet().stream().anyMatch(path -> path.startsWith("sys/idem/")),
                "幂等台账应落在 sys/idem 段: " + vfs.files().keySet());
    }

    @Test
    @DisplayName("未登记 deltaId 不视为已处理")
    void unseenDeltaIsNotSeen() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        assertFalse(storage.seen("dlt_never_applied"));
        assertFalse(storage.seen(null));
        assertFalse(storage.seen(""));
    }

    @Test
    @DisplayName("幂等台账：deltaId 含路径分隔符/中文/URL 字符也能安全落账（内部摘要化）")
    void arbitraryDeltaIdCharactersAreSafe() {
        FakeVfsManager vfs = new FakeVfsManager();
        VfsContextStorage storage = new VfsContextStorage(vfs, "");
        String weirdId = "dlt_instctx/pi_1/act_1/working_员工#1?x=2";

        storage.markSeen(weirdId);

        assertTrue(storage.seen(weirdId));
        assertTrue(vfs.files().keySet().stream().allMatch(path -> path.startsWith("sys/idem/")),
                "台账路径应全部落在 sys/idem 段: " + vfs.files().keySet());
        assertTrue(vfs.files().keySet().stream().noneMatch(path -> path.contains("员工")),
                "台账键应为摘要，不含原始特殊字符: " + vfs.files().keySet());
    }

    @Test
    @DisplayName("端点段语义：tmp 段可重复写（TTL 语义放行）")
    void ttlSegmentAllowsRewrite() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextAddress tmp = ContextAddress.of(VfsSegment.TMP, "session_1", "draft");

        assertEquals(ApplyStatus.APPLIED, store.apply(writeDelta(tmp, MergeOp.REPLACE, ContextLayer.WORKING,
                Collections.<String, Object>singletonMap("v", 1))).status());
        assertEquals(ApplyStatus.APPLIED, store.apply(writeDelta(tmp, MergeOp.REPLACE, ContextLayer.WORKING,
                Collections.<String, Object>singletonMap("v", 2))).status());
        assertNotNull(store.read(tmp).get("v"));
    }

    @Test
    @DisplayName("自描述序列化：null 值键必须往返保留（否则读回与指纹不一致 → 误判重放/静默丢键）")
    void nullValuedKeysSurviveRoundTrip() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextAddress addr = working("pi_null");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("confirmedIntent", null);
        payload.put("executionPlan", null);
        payload.put("intent", "grid");
        payload.put("pageId", null);
        payload.put("sourceProcessInstId", null);

        assertEquals(ApplyStatus.APPLIED,
                store.apply(writeDelta(addr, MergeOp.REPLACE, ContextLayer.WORKING, payload)).status());

        ContextView loaded = store.read(addr);
        assertTrue(loaded.values().keySet().containsAll(payload.keySet()),
                "读回视图必须保留 null 值键，实际键=" + loaded.values().keySet());
        assertEquals(MergeFunctions.fingerprint(loaded.values(), loaded.refs()), loaded.fingerprint(),
                "读回视图的指纹必须与其内容一致（否则「内容未变/replay」判定会失真）");
    }

    /** 仅用于验证「JSON 往返后有损的运行时对象」场景的替身（如 _llmDelegate 之类的委托句柄）。 */
    public static class OpaqueHandle {
        public String id = "h1";
    }

    @Test
    @DisplayName("读回视图的指纹必须由读回内容导出（否则有损往返对象会让重放/未变判定失真）")
    void fingerprintIsDerivedFromLoadedContent() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextAddress addr = working("pi_opaque");

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("_llmDelegate", new OpaqueHandle());
        payload.put("intent", "grid");

        assertEquals(ApplyStatus.APPLIED,
                store.apply(writeDelta(addr, MergeOp.REPLACE, ContextLayer.WORKING, payload)).status());

        ContextView loaded = store.read(addr);
        assertEquals(MergeFunctions.fingerprint(loaded.values(), loaded.refs()), loaded.fingerprint(),
                "读回视图的指纹必须与读回内容一致（落盘前算的旧指纹描述的是序列化前的内容）");
    }

    @Test
    @DisplayName("children：追加型层可列举既有条目（L4 时间线依赖）")
    void childrenListsAppendedEntries() {
        VfsContextStorage storage = new VfsContextStorage(new FakeVfsManager(), "");
        DefaultContextStore store = new DefaultContextStore(storage);
        ContextTimeline timeline = new ContextTimeline(store);
        ContextAddress folder = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "memory");

        assertEquals(0, store.children(folder).size(), "空目录应返回空列表而非异常");

        timeline.append(folder, ContextLayer.MEMORY,
                Collections.<String, Object>singletonMap("summary", "第一轮"),
                Collections.<ContextRef>emptyList(), SCOPE, "tester", "round 1");
        timeline.append(folder, ContextLayer.MEMORY,
                Collections.<String, Object>singletonMap("summary", "第二轮"),
                Collections.<ContextRef>emptyList(), SCOPE, "tester", "round 2");

        assertEquals(2, store.children(folder).size());
        assertEquals("000000000001", timeline.entries(folder).get(0));
        assertEquals("第二轮", timeline.latest(folder).get().get("summary"));
    }
}
