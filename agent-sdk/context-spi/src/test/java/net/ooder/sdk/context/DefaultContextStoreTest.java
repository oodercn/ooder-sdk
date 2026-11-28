package net.ooder.sdk.context;

import net.ooder.sdk.context.support.InMemoryContextStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 统一迭代算法（九步 apply）端到端闭环。
 */
class DefaultContextStoreTest {

    private InMemoryContextStorage storage;
    private DefaultContextStore store;

    private static final ContextScope SCOPE = ContextScope.builder()
            .correlationId("corr_1")
            .conversationId("conv_1")
            .processInstId("pi_1")
            .activityInstId("ai_1")
            .userId("u1")
            .build();

    @BeforeEach
    void setUp() {
        storage = new InMemoryContextStorage();
        store = new DefaultContextStore(storage);
    }

    private static ContextAddress working(String pid) {
        return ContextAddress.of(VfsSegment.INST_CTX, pid, "_", "working");
    }

    // ===== 步骤 3/4/6/8：创建 =====

    @Test
    @DisplayName("3–8：地址不存在 → 创建，版本 1，可回读")
    void applyOnAbsentCreates() {
        ApplyResult result = store.apply(ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        assertEquals(ApplyStatus.APPLIED, result.status());
        assertTrue(result.view().exists());
        assertEquals(1L, result.view().version());
        assertEquals("grid", store.read(working("pi_1")).get(ContextKey.Working.INTENT));
    }

    @Test
    @DisplayName("4：不存在的地址读出空视图（exists=false, version=0）")
    void readAbsentReturnsEmpty() {
        ContextView view = store.read(working("pi_missing"));
        assertFalse(view.exists());
        assertEquals(ContextView.NO_VERSION, view.version());
        assertNotNull(view.address());
    }

    // ===== 步骤 3：幂等（I4） =====

    @Test
    @DisplayName("I4：同一 deltaId 重复提交 → REPLAYED，无二次副作用")
    void duplicateDeltaIdReplays() {
        ContextDelta delta = ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build();

        assertEquals(ApplyStatus.APPLIED, store.apply(delta).status());
        ApplyResult second = store.apply(delta);

        assertEquals(ApplyStatus.REPLAYED, second.status());
        assertEquals(1L, second.view().version());
        assertEquals(1, storage.size());
    }

    @Test
    @DisplayName("I4 边界：同一内容在中间被别的写入改写后再次提交 → 必须重新生效（不得误判重放而丢写）")
    void replayMustNotSkipStateChangingWrite() {
        ContextDelta first = ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.REPLACE)
                .scope(SCOPE).owner("u1").reason("w1")
                .put(ContextKey.Working.INTENT, "grid")
                .put(ContextKey.Working.COMPONENT_TYPE, "table")
                .deriveId().build();
        ContextDelta middle = ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.REPLACE)
                .scope(SCOPE).owner("u1").reason("w2")
                .put(ContextKey.Working.INTENT, "canvas")
                .deriveId().build();

        assertEquals(ApplyStatus.APPLIED, store.apply(first).status());
        assertEquals(ApplyStatus.APPLIED, store.apply(middle).status());

        // first 的 deltaId 由内容指纹派生，与首次相同；但当前状态已被 middle 改写，
        // 因此本次提交是一次真实的状态改写，绝不能按 REPLAYED 跳过。
        ApplyResult replay = store.apply(first);
        assertEquals(ApplyStatus.APPLIED, replay.status());
        assertEquals("grid", replay.view().get(ContextKey.Working.INTENT));
        assertEquals("table", replay.view().get(ContextKey.Working.COMPONENT_TYPE));
    }

    @Test
    @DisplayName("内容未变（不同 deltaId）→ 视为已应用但版本不推进")
    void unchangedContentDoesNotBumpVersion() {
        store.apply(ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        ApplyResult again = store.apply(ContextDelta.builder()
                .deltaId("dlt_manual_2")
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("re-apply").put(ContextKey.Working.INTENT, "grid").build());

        assertEquals(ApplyStatus.APPLIED, again.status());
        assertEquals(1L, again.view().version());
    }

    // ===== 步骤 5：乐观锁 =====

    @Test
    @DisplayName("5：baseVersion 不匹配 → CONFLICT（可重试，未写入）")
    void optimisticLockConflict() {
        store.apply(ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        ApplyResult conflict = store.apply(ContextDelta.builder()
                .deltaId("dlt_stale")
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u2").reason("stale write").baseVersion(99L)
                .put(ContextKey.Working.MODULE_NAME, "Employee").build());

        assertEquals(ApplyStatus.CONFLICT, conflict.status());
        assertNull(store.read(working("pi_1")).get(ContextKey.Working.MODULE_NAME));

        ApplyResult retried = store.apply(ContextDelta.builder()
                .deltaId("dlt_fresh")
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u2").reason("retry with correct version").baseVersion(1L)
                .put(ContextKey.Working.MODULE_NAME, "Employee").build());

        assertEquals(ApplyStatus.APPLIED, retried.status());
        assertEquals("Employee", store.read(working("pi_1")).get(ContextKey.Working.MODULE_NAME));
    }

    // ===== 步骤 7：不变式 fail-closed =====

    @Test
    @DisplayName("7：I7 违规 → REJECTED，且未写入任何内容")
    void invariantViolationIsRejectedWithoutWrite() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_KNOW, "pi_1", "nlp");
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < ContextInvariants.MAX_INLINE_CHARS + 1; i++) {
            big.append('x');
        }
        ApplyResult result = store.apply(ContextDelta.builder()
                .address(address).layer(ContextLayer.KNOWLEDGE).op(MergeOp.UNION_BY_REF)
                .scope(SCOPE).owner("u1").reason("inline too big")
                .put(ContextKey.Knowledge.ARTIFACTS, big.toString()).deriveId().build());

        assertEquals(ApplyStatus.REJECTED, result.status());
        assertTrue(result.detail().startsWith("I7"), result.detail());
        assertFalse(store.exists(address));
        assertEquals(0, storage.size());
    }

    // ===== 步骤 8：段级写语义 =====

    @Test
    @DisplayName("8：APPEND_ONLY 段重复写 → REJECTED")
    void appendOnlySegmentRejectsSecondWrite() {
        ContextAddress snapshot = ContextAddress.of(VfsSegment.INST_SNAP, "pi_1", "snap_1");

        ApplyResult first = store.apply(ContextDelta.builder()
                .address(snapshot).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("checkpoint").put(ContextKey.Memory.SNAPSHOT_ID, "snap_1").deriveId().build());
        assertEquals(ApplyStatus.APPLIED, first.status());

        ApplyResult second = store.apply(ContextDelta.builder()
                .address(snapshot).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("duplicate checkpoint")
                .put(ContextKey.Memory.SUMMARY, "another").deriveId().build());

        assertEquals(ApplyStatus.REJECTED, second.status());
        assertTrue(second.detail().contains("append_only"), second.detail());
    }

    @Test
    @DisplayName("8：CREATE_ONLY 段（流程定义）重复创建 → REJECTED")
    void createOnlySegmentRejectsSecondWrite() {
        ContextAddress def = ContextAddress.of(VfsSegment.DEF, Arrays.asList("flow_a", "1.0.0"), "definition.json");

        assertEquals(ApplyStatus.APPLIED, store.apply(ContextDelta.builder()
                .address(def).layer(ContextLayer.RULE).op(MergeOp.REPLACE)
                .scope(SCOPE).owner("designer").reason("publish")
                .put(ContextKey.Rule.FLOW_DEFINITION_ID, "flow_a").deriveId().build()).status());

        ApplyResult second = store.apply(ContextDelta.builder()
                .address(def).layer(ContextLayer.RULE).op(MergeOp.REPLACE)
                .scope(SCOPE).owner("designer").reason("re-publish same version")
                .put(ContextKey.Rule.FLOW_DEFINITION_ID, "flow_a")
                .put(ContextKey.Rule.FLOW_VERSION, "1.0.0")
                .deriveId().build());

        assertEquals(ApplyStatus.REJECTED, second.status());
        assertTrue(second.detail().contains("create_only"), second.detail());
    }

    // ===== 算子语义端到端 =====

    @Test
    @DisplayName("MERGE_FILL_NULL：端到端不覆盖已有非空值")
    void mergeFillNullEndToEnd() {
        store.apply(ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("step_a").reason("first").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        store.apply(ContextDelta.builder()
                .deltaId("dlt_second")
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("step_b").reason("second").put(ContextKey.Working.INTENT, "chart").build());

        assertEquals("grid", store.read(working("pi_1")).get(ContextKey.Working.INTENT));
    }

    @Test
    @DisplayName("MEMORY 层：APPEND 多次写作递增版本（追加不覆盖）")
    void memoryLayerAppends() {
        ContextAddress round1 = ContextAddress.of(VfsSegment.CONV_ROUND, "conv_1", "round_1");
        ContextAddress round2 = ContextAddress.of(VfsSegment.CONV_ROUND, "conv_1", "round_2");

        assertEquals(ApplyStatus.APPLIED, store.apply(ContextDelta.builder()
                .address(round1).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("round 1").put(ContextKey.Memory.TURN_COUNT, 1).deriveId().build()).status());

        ApplyResult second = store.apply(ContextDelta.builder()
                .address(round2).layer(ContextLayer.MEMORY).op(MergeOp.APPEND)
                .scope(SCOPE).owner("u1").reason("round 2").put(ContextKey.Memory.TURN_COUNT, 2).deriveId().build());

        assertEquals(ApplyStatus.APPLIED, second.status());
        assertEquals(1L, store.read(round1).version());
        assertEquals(1L, store.read(round2).version());
    }

    @Test
    @DisplayName("KNOWLEDGE 层：引用式写入（I7 合规路径）")
    void knowledgeLayerAcceptsRefs() {
        ContextAddress address = ContextAddress.of(VfsSegment.INST_ART, "pi_1", "art_1");
        ApplyResult result = store.apply(ContextDelta.builder()
                .address(address).layer(ContextLayer.KNOWLEDGE).op(MergeOp.UNION_BY_REF)
                .scope(SCOPE).owner("u1").reason("artifact emitted")
                .put(ContextKey.Knowledge.KNOWLEDGE_SCOPE, "instart")
                .addRef(ContextRef.of("ctx://instart/pi_1/art_1", "hash_a"))
                .deriveId().build());

        assertEquals(ApplyStatus.APPLIED, result.status());
        assertEquals(1, result.view().refs().size());
        assertEquals("hash_a", result.view().refs().get(0).hash());
    }

    // ===== 批量 / 信封 / 审计 =====

    @Test
    @DisplayName("applyAll：单个失败不中断，结果与入参一一对应")
    void applyAllContinuesAfterFailure() {
        ContextAddress ok1 = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextAddress bad = ContextAddress.of(VfsSegment.INST_KNOW, "pi_1", "nlp");
        ContextAddress ok2 = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "ai_2", "working");

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < ContextInvariants.MAX_INLINE_CHARS + 1; i++) {
            big.append('y');
        }

        List<ContextDelta> deltas = Arrays.asList(
                ContextDelta.builder().address(ok1).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                        .scope(SCOPE).owner("u1").reason("ok1").put(ContextKey.Working.INTENT, "grid").deriveId().build(),
                ContextDelta.builder().address(bad).layer(ContextLayer.KNOWLEDGE).op(MergeOp.UNION_BY_REF)
                        .scope(SCOPE).owner("u1").reason("bad").put(ContextKey.Knowledge.ARTIFACTS, big.toString()).deriveId().build(),
                ContextDelta.builder().address(ok2).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                        .scope(SCOPE).owner("u1").reason("ok2").put(ContextKey.Working.MODULE_NAME, "Employee").deriveId().build());

        List<ApplyResult> results = store.applyAll(deltas);

        assertEquals(3, results.size());
        assertEquals(ApplyStatus.APPLIED, results.get(0).status());
        assertEquals(ApplyStatus.REJECTED, results.get(1).status());
        assertEquals(ApplyStatus.APPLIED, results.get(2).status());
    }

    @Test
    @DisplayName("信封：同 correlationId 的多个增量按序应用；不一致即拒")
    void envelopeAppliesInOrder() {
        ContextAddress address = working("pi_1");
        List<ContextDelta> deltas = new ArrayList<>();
        deltas.add(ContextDelta.builder().address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("a").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        ApplyResult applied = store.apply(ContextEnvelope.of(SCOPE, deltas));
        assertEquals(ApplyStatus.APPLIED, applied.status());

        ContextDelta foreign = ContextDelta.builder()
                .address(ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "ai_9", "working"))
                .layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(ContextScope.of("corr_other")).owner("u2").reason("foreign")
                .put(ContextKey.Working.INTENT, "chart").deriveId().build();

        assertEquals("I5", org.junit.jupiter.api.Assertions.assertThrows(ContextContractException.class,
                () -> ContextEnvelope.of("env_1", SCOPE, Collections.singletonList(foreign), System.currentTimeMillis())).code());
    }

    @Test
    @DisplayName("步骤 9：审计出口收到每次成功应用")
    void auditSinkReceivesAppliedDeltas() {
        AtomicInteger counter = new AtomicInteger();
        DefaultContextStore audited = new DefaultContextStore(storage, (delta, next) -> counter.incrementAndGet());

        audited.apply(ContextDelta.builder()
                .address(working("pi_1")).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        assertEquals(1, counter.get());
    }

    @Test
    @DisplayName("U3：存储后端经唯一映射落盘（路径可断言）")
    void storageUsesSingleMapping() {
        ContextAddress address = working("pi_1");
        store.apply(ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("init").put(ContextKey.Working.INTENT, "grid").deriveId().build());

        assertNotNull(storage.raw(address));
        assertEquals("instctx/pi_1/_/working", address.toRelativePath());
        assertEquals("instctx/pi_1/_/working", storage.pathOf(address));
    }

    @Test
    @DisplayName("DISTINCT：不同作用域写同一地址互不干扰（作用域隔离）")
    void scopeIsolation() {
        ContextAddress address = working("pi_1");
        ContextScope other = ContextScope.builder().correlationId("corr_2").conversationId("conv_2").build();

        store.apply(ContextDelta.builder().address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(SCOPE).owner("u1").reason("a").put(ContextKey.Working.INTENT, "grid").deriveId().build());
        store.apply(ContextDelta.builder().deltaId("dlt_other_scope").address(address).layer(ContextLayer.WORKING)
                .op(MergeOp.MERGE_FILL_NULL).scope(other).owner("u2").reason("b")
                .put(ContextKey.Working.MODULE_NAME, "Employee").build());

        Map<String, Object> values = store.read(address).values();
        assertEquals("grid", values.get(ContextKey.Working.INTENT));
        assertEquals("Employee", values.get(ContextKey.Working.MODULE_NAME));
    }
}
