package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.AssembledView;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextScope;
import net.ooder.sdk.context.ContextStorage;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.DefaultContextStore;
import net.ooder.sdk.context.MergeOp;
import net.ooder.sdk.context.VfsSegment;
import net.ooder.sdk.context.WriteSemantics;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 双跑影子比对：模式开关、五层等价改写端到端、L1 多源合成、L4 追加时间线、缺口可见性、异常隔离。
 */
class ContextShadowRunnerTest {

    private InMemoryContextStorage kernelStorage;

    @BeforeEach
    void setUp() {
        kernelStorage = new InMemoryContextStorage();
    }

    private ContextShadowRunner runner(ContextKernelMode mode) {
        return new ContextShadowRunner(new DefaultContextStore(kernelStorage), mode);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    // ===== 模式开关：legacy 必须完全惰性 =====

    @Test
    @DisplayName("mode=legacy：完全惰性 —— 不写内核、返回 SKIPPED")
    void legacyModeIsInert() {
        ContextShadowRunner runner = runner(ContextKernelMode.LEGACY);
        assertFalse(runner.mode().isEnabled());

        ShadowOutcome outcome = runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_WORKING, map("intent", "grid"));

        assertEquals(ShadowOutcome.Kind.SKIPPED, outcome.kind());
        assertEquals(0, kernelStorage.size());
        assertEquals(1L, runner.stats().skippedByMode());
    }

    @Test
    @DisplayName("未知 mode 值回落 legacy（fail-safe，绝不影响权威）")
    void unknownModeFallsBackToLegacy() {
        assertEquals(ContextKernelMode.LEGACY, ContextKernelMode.from("shadow-typo"));
        assertEquals(ContextKernelMode.LEGACY, ContextKernelMode.from(null));
        assertEquals(ContextKernelMode.SHADOW, ContextKernelMode.from(" SHADOW "));
        assertEquals(ContextKernelMode.KERNEL, ContextKernelMode.from("kernel"));
    }

    // ===== 五层等价改写端到端 =====

    @Test
    @DisplayName("L3 WORKING：等价改写 MATCHED 且内核落盘")
    void workingMatches() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);

        ShadowOutcome outcome = runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_WORKING, map("intent", "grid", "confidence", 0.9));

        assertEquals(ShadowOutcome.Kind.MATCHED, outcome.kind());
        assertEquals(1L, runner.stats().matched());
        assertEquals(0L, runner.stats().mismatched());
        assertEquals(1, kernelStorage.size());
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "working");
        assertEquals("grid", kernelStorage.raw(address).get("intent"));
    }

    @Test
    @DisplayName("L4 MEMORY：每次写入 = 一条新快照（追加语义），序号单调递增")
    void historyAppendsSnapshots() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);

        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_HISTORY, map("summary", "第一轮")).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_HISTORY, map("summary", "第二轮")).kind());

        assertEquals(2L, runner.stats().matched());

        ContextAddress folder = LegacyLayerBridge.layerFolder("pi_1", "act_1", ContextLayer.MEMORY);
        List<String> entries = runner.timeline().entries(folder);
        assertEquals(2, entries.size());
        assertEquals("000000000001", entries.get(0));
        assertEquals("000000000002", entries.get(1));

        // 旧快照未被改写（append-only）：第 1 条仍是「第一轮」，最新为「第二轮」
        List<ContextView> history = runner.timeline().history(folder);
        assertEquals(2, history.size());
        assertEquals("第一轮", history.get(0).get("summary"));
        assertEquals("第二轮", runner.timeline().latest(folder).get().get("summary"));
    }

    @Test
    @DisplayName("L5 KNOWLEDGE：内容寻址；同内容重写幂等（不新增地址）")
    void knowledgeIsContentAddressedAndIdempotent() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        Map<String, Object> data = map("scope", "form-review");

        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_KNOWLEDGE, data).kind());
        int afterFirst = kernelStorage.size();
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_KNOWLEDGE, data).kind());

        assertEquals(afterFirst, kernelStorage.size(), "同内容不应新增落点");
        assertEquals(0L, runner.stats().mismatched());
    }

    @Test
    @DisplayName("L1 RULE：SYSTEM 与 PROCESS 各自落源分区，互不覆盖")
    void ruleSourcesDoNotClobber() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);

        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", null,
                LegacyLayerBridge.KEY_SYSTEM, map("systemPrompt", "你是财务助手")).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", null,
                LegacyLayerBridge.KEY_PROCESS, map("flowDefinitionId", "human-interaction")).kind());

        ContextAddress systemAddress = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "rule", "system");
        ContextAddress processAddress = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "rule", "process");
        assertEquals("你是财务助手", kernelStorage.raw(systemAddress).get("systemPrompt"));
        assertEquals("human-interaction", kernelStorage.raw(processAddress).get("flowDefinitionId"));
    }

    // ===== L1 读侧多源合成 =====

    @Test
    @DisplayName("L1 多源合成：不同键自由合并，各键可追溯到来源")
    void ruleAssemblyMergesDistinctKeys() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        runner.shadowLegacyLayerWrite("pi_1", null, LegacyLayerBridge.KEY_SYSTEM, map("systemPrompt", "S"));
        runner.shadowLegacyLayerWrite("pi_1", null, LegacyLayerBridge.KEY_PROCESS, map("flowDefinitionId", "F"));

        AssembledView assembled = runner.assembleRule("pi_1");

        assertFalse(assembled.hasConflicts());
        assertEquals("S", assembled.get("systemPrompt"));
        assertEquals("F", assembled.get("flowDefinitionId"));
        assertEquals(LegacyLayerBridge.SOURCE_SYSTEM, assembled.ownerByKey().get("systemPrompt"));
        assertEquals(LegacyLayerBridge.SOURCE_PROCESS, assembled.ownerByKey().get("flowDefinitionId"));
        assertEquals(2, assembled.presentSources().size());
    }

    @Test
    @DisplayName("L1 多源合成：同键异值 → 高优先级胜出且冲突可见（不静默覆盖）")
    void ruleAssemblyKeepsConflictsVisible() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        runner.shadowLegacyLayerWrite("pi_1", null, LegacyLayerBridge.KEY_SYSTEM, map("mode", "strict"));
        runner.shadowLegacyLayerWrite("pi_1", null, LegacyLayerBridge.KEY_PROCESS, map("mode", "lax"));

        AssembledView assembled = runner.assembleRule("pi_1");

        assertTrue(assembled.hasConflicts());
        assertEquals("strict", assembled.get("mode"), "高优先级源（system）应胜出");
        assertEquals(LegacyLayerBridge.SOURCE_SYSTEM, assembled.ownerByKey().get("mode"));
        assertEquals(Collections.singletonList(LegacyLayerBridge.SOURCE_PROCESS),
                assembled.conflicts().get("mode"));
    }

    @Test
    @DisplayName("L1 多源合成：未写入的源不影响合成（presentSources 可判）")
    void ruleAssemblyWithSingleSource() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        runner.shadowLegacyLayerWrite("pi_1", null, LegacyLayerBridge.KEY_SYSTEM, map("systemPrompt", "S"));

        AssembledView assembled = runner.assembleRule("pi_1");
        assertEquals(1, assembled.presentSources().size());
        assertEquals(2, assembled.sources().size());
        assertFalse(assembled.hasConflicts());
    }

    // ===== 缺口可见性 =====

    @Test
    @DisplayName("语义缺口：仅 EPHEMERAL 保留为不可表达（五层已修复）")
    void onlyEphemeralRemainsUnsupported() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);

        assertEquals(ShadowOutcome.Kind.UNSUPPORTED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_EPHEMERAL, map("tmp", 1)).kind());
        assertEquals(1L, runner.stats().unsupported());
        assertTrue(runner.stats().unsupportedLayers().containsKey(LegacyLayerBridge.KEY_EPHEMERAL));

        // 五层都应可表达
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_WORKING, map("a", 1)).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_HISTORY, map("a", 1)).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_KNOWLEDGE, map("a", 1)).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", null,
                LegacyLayerBridge.KEY_SYSTEM, map("a", 1)).kind());
        assertEquals(ShadowOutcome.Kind.MATCHED, runner.shadowLegacyLayerWrite("pi_1", null,
                LegacyLayerBridge.KEY_PROCESS, map("a", 1)).kind());
        assertEquals(5L, runner.stats().matched());
    }

    @Test
    @DisplayName("L5 超长正文且未装配落盘端口 → 缺口（附精确原因，而非无解释差异）")
    void knowledgeWithoutBlobWriterIsUnsupported() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            big.append('k');
        }

        ShadowOutcome outcome = runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_KNOWLEDGE, map("doc", big.toString()));

        assertEquals(ShadowOutcome.Kind.UNSUPPORTED, outcome.kind());
        assertTrue(outcome.detail().contains("ContextBlobWriter"), outcome.detail());
    }

    // ===== 差异检测 =====

    @Test
    @DisplayName("差异检测：值不同 → MISMATCH，且保留差异样本")
    void mismatchDetected() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "working");

        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.REPLACE)
                .scope(ContextScope.of("corr_1")).owner("tester").reason("shadow")
                .put("intent", "grid").deriveId().build();

        ContextView expected = new ContextView(address, ContextLayer.WORKING, map("intent", "chart"),
                Collections.<ContextRef>emptyList(), 0L, null, true);

        ShadowOutcome outcome = runner.shadowApply(delta, expected);

        assertEquals(ShadowOutcome.Kind.MISMATCH, outcome.kind());
        assertEquals(1L, runner.stats().mismatched());
        assertEquals(1, runner.stats().recentMismatches().size());
        assertTrue(runner.stats().recentMismatches().get(0).contains("值不同键=intent"));
    }

    @Test
    @DisplayName("差异检测：键集合不同 → 明确指出缺失/多余键")
    void keySetDifferenceDescribed() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "act_1", "working");

        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.REPLACE)
                .scope(ContextScope.of("corr_1")).owner("tester").reason("shadow")
                .put("a", 1).put("extra", 2).deriveId().build();

        ContextView expected = new ContextView(address, ContextLayer.WORKING, map("a", 1, "missing", 3),
                Collections.<ContextRef>emptyList(), 0L, null, true);

        ShadowOutcome outcome = runner.shadowApply(delta, expected);

        assertEquals(ShadowOutcome.Kind.MISMATCH, outcome.kind());
        assertTrue(outcome.detail().contains("内核缺失键=[missing]"), outcome.detail());
        assertTrue(outcome.detail().contains("内核多余键=[extra]"), outcome.detail());
    }

    @Test
    @DisplayName("差异检测：引用数不同也计入差异")
    void refsCountMatters() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        ContextAddress address = ContextAddress.of(VfsSegment.INST_ART, "pi_1", "art_1");

        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.KNOWLEDGE).op(MergeOp.UNION_BY_REF)
                .scope(ContextScope.of("corr_1")).owner("tester").reason("shadow")
                .addRef(ContextRef.of("ctx://instart/pi_1/art_1", "h1")).deriveId().build();

        ContextView expected = new ContextView(address, ContextLayer.KNOWLEDGE,
                Collections.<String, Object>emptyMap(), Collections.<ContextRef>emptyList(), 0L, null, true);

        assertEquals(ShadowOutcome.Kind.MISMATCH, runner.shadowApply(delta, expected).kind());
        assertTrue(runner.stats().recentMismatches().get(0).contains("引用数不同"));
    }

    // ===== 异常隔离 =====

    @Test
    @DisplayName("内核侧异常被吞掉 → FAILED，不影响调用方")
    void kernelFailureIsIsolated() {
        ContextStorage exploding = new ContextStorage() {
            @Override
            public ContextView load(ContextAddress address) {
                return null;
            }

            @Override
            public void save(ContextAddress address, ContextView view, WriteSemantics semantics) {
                throw new IllegalStateException("vfs down");
            }

            @Override
            public boolean exists(ContextAddress address) {
                return false;
            }

            @Override
            public List<String> children(ContextAddress folder) {
                return Collections.emptyList();
            }

            @Override
            public boolean seen(String deltaId) {
                return false;
            }

            @Override
            public void markSeen(String deltaId) {
            }
        };
        ContextShadowRunner runner = new ContextShadowRunner(new DefaultContextStore(exploding),
                ContextKernelMode.SHADOW);

        ShadowOutcome outcome = runner.shadowLegacyLayerWrite("pi_1", "act_1",
                LegacyLayerBridge.KEY_WORKING, map("intent", "grid"));

        assertEquals(ShadowOutcome.Kind.FAILED, outcome.kind());
        assertEquals(1L, runner.stats().failed());
        assertTrue(outcome.detail().contains("vfs down"));
    }

    @Test
    @DisplayName("统计快照可取证（供验收脚本输出）")
    void statsSnapshot() {
        ContextShadowRunner runner = runner(ContextKernelMode.SHADOW);
        runner.shadowLegacyLayerWrite("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING, map("a", 1));
        runner.shadowLegacyLayerWrite("pi_1", "act_1", LegacyLayerBridge.KEY_EPHEMERAL, map("b", 2));

        Map<String, Object> snapshot = runner.stats().snapshot();
        assertEquals(1L, snapshot.get("shadowed"));
        assertEquals(1L, snapshot.get("matched"));
        assertEquals(1L, snapshot.get("unsupported"));
        assertEquals(0L, snapshot.get("mismatched"));
        assertEquals(0L, snapshot.get("failed"));
    }
}
