package net.ooder.scene.context.kernel;

import net.ooder.scene.flow.persistence.ContextLayer;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextInvariants;
import net.ooder.sdk.context.ContextKey;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextSequence;
import net.ooder.sdk.context.MergeFunctions;
import net.ooder.sdk.context.MergeOp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * legacy 六层 → 新六层的等价改写表（批 2：五层可表达，仅 EPHEMERAL 保留为缺口）。
 */
class LegacyLayerBridgeTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static final ContextSequence FIRST_SEQ = folder -> 1L;

    @Test
    @DisplayName("映射表：legacy 六层各有明确去向（legacy 枚举键一致性由本测试锁定）")
    void mapLayerForAllLegacyKeys() {
        assertEquals(net.ooder.sdk.context.ContextLayer.RULE, LegacyLayerBridge.mapLayer(ContextLayer.SYSTEM.getKey()));
        assertEquals(net.ooder.sdk.context.ContextLayer.RULE, LegacyLayerBridge.mapLayer(ContextLayer.PROCESS.getKey()));
        assertEquals(net.ooder.sdk.context.ContextLayer.KNOWLEDGE, LegacyLayerBridge.mapLayer(ContextLayer.KNOWLEDGE.getKey()));
        assertEquals(net.ooder.sdk.context.ContextLayer.MEMORY, LegacyLayerBridge.mapLayer(ContextLayer.HISTORY.getKey()));
        assertEquals(net.ooder.sdk.context.ContextLayer.WORKING, LegacyLayerBridge.mapLayer(ContextLayer.WORKING.getKey()));
        assertEquals(net.ooder.sdk.context.ContextLayer.WORKING, LegacyLayerBridge.mapLayer(ContextLayer.EPHEMERAL.getKey()));
        assertNull(LegacyLayerBridge.mapLayer("unknown-layer"));
        assertNull(LegacyLayerBridge.mapLayer(null));
    }

    @Test
    @DisplayName("L3 WORKING：整层覆盖 ≡ REPLACE")
    void workingIsReplace() {
        Map<String, Object> data = map("intent", "grid");
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING, data);

        assertTrue(plan.expressible());
        assertEquals(net.ooder.sdk.context.ContextLayer.WORKING, plan.layer());
        assertEquals(MergeOp.REPLACE, plan.op());
        assertEquals("instctx/pi_1/act_1/working", plan.address().toRelativePath());
        assertEquals(data, plan.expectedValues());
        assertEquals(-1L, plan.seq());
    }

    @Test
    @DisplayName("L4 MEMORY：每次覆盖 = 一条新快照（新地址 + APPEND = 追加语义）")
    void historyIsAppendSnapshot() {
        Map<String, Object> data = map("summary", "第一轮摘要");
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_HISTORY, data,
                FIRST_SEQ, null);

        assertTrue(plan.expressible());
        assertEquals(net.ooder.sdk.context.ContextLayer.MEMORY, plan.layer());
        assertEquals(MergeOp.APPEND, plan.op());
        assertEquals("instctx/pi_1/act_1/memory/000000000001", plan.address().toRelativePath());
        assertEquals(1L, plan.seq());
        assertEquals("第一轮摘要", plan.expectedValues().get("summary"));
        assertEquals(1L, plan.expectedValues().get(ContextKey.Memory.SEQ));
        assertEquals(plan.expectedValues(), plan.payload());
    }

    @Test
    @DisplayName("L4 MEMORY：未装配序号分配器 → 记为缺口并给出原因")
    void historyWithoutSequenceIsUnsupported() {
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_HISTORY,
                map("summary", "x"));
        assertFalse(plan.expressible());
        assertTrue(plan.reason().contains("序号"), plan.reason());
    }

    @Test
    @DisplayName("L5 KNOWLEDGE：内容寻址 + 小值内联")
    void knowledgeIsContentAddressed() {
        Map<String, Object> data = map("scope", "form-review");
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE, data,
                null, null);

        assertTrue(plan.expressible());
        assertEquals(net.ooder.sdk.context.ContextLayer.KNOWLEDGE, plan.layer());
        assertEquals(MergeOp.APPEND, plan.op());
        assertTrue(plan.address().toRelativePath().startsWith("instctx/pi_1/act_1/knowledge/"),
                plan.address().toRelativePath());
        assertEquals(data, plan.expectedValues());
        assertTrue(plan.refs().isEmpty());

        // 内容寻址：同内容 → 同地址（幂等），异内容 → 异地址（不覆盖）
        LegacyWritePlan same = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE, data,
                null, null);
        LegacyWritePlan other = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE,
                map("scope", "tax-review"), null, null);
        assertEquals(plan.address(), same.address());
        assertNotEquals(plan.address(), other.address());
    }

    @Test
    @DisplayName("L5 KNOWLEDGE：超长正文无落盘端口 → 缺口；有落盘端口 → 转引用（I7）")
    void knowledgeLargeBodyNeedsBlobWriter() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < ContextInvariants.MAX_INLINE_CHARS + 1; i++) {
            big.append('k');
        }
        Map<String, Object> data = map("doc", big.toString());

        LegacyWritePlan without = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE,
                data, null, null);
        assertFalse(without.expressible());
        assertTrue(without.reason().contains("ContextBlobWriter"), without.reason());

        ContextBlobWriter blob = (target, content, mime) ->
                new ContextRef("ctx://instart/pi_1/" + MergeFunctions.sha256Hex(content),
                        MergeFunctions.sha256Hex(content), content.length(), mime);

        LegacyWritePlan with = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE,
                data, null, blob);
        assertTrue(with.expressible());
        assertEquals(1, with.refs().size());
        assertFalse(with.expectedValues().containsKey("doc"), "超长正文不应内联");
        assertEquals(1, with.expectedRefs().size());
    }

    @Test
    @DisplayName("L1 RULE：SYSTEM / PROCESS 写各自源分区，互不覆盖")
    void ruleLayersAreSourcePartitioned() {
        LegacyWritePlan system = LegacyLayerBridge.plan("pi_1", null, LegacyLayerBridge.KEY_SYSTEM,
                map("systemPrompt", "你是财务助手"));
        LegacyWritePlan process = LegacyLayerBridge.plan("pi_1", null, LegacyLayerBridge.KEY_PROCESS,
                map("flowDefinitionId", "human-interaction"));

        assertTrue(system.expressible());
        assertTrue(process.expressible());
        assertEquals("instctx/pi_1/_/rule/system", system.address().toRelativePath());
        assertEquals("instctx/pi_1/_/rule/process", process.address().toRelativePath());
        assertNotEquals(system.address(), process.address());
        assertEquals(MergeOp.REPLACE, system.op());
        assertEquals(MergeOp.REPLACE, process.op());
    }

    @Test
    @DisplayName("L1 RULE：源优先级显式声明（先者优先）")
    void ruleSourcePriorityIsExplicit() {
        assertEquals(2, LegacyLayerBridge.ruleSourcePriority().size());
        assertEquals(LegacyLayerBridge.SOURCE_SYSTEM, LegacyLayerBridge.ruleSourcePriority().get(0));
        assertEquals(LegacyLayerBridge.SOURCE_PROCESS, LegacyLayerBridge.ruleSourcePriority().get(1));
    }

    @Test
    @DisplayName("EPHEMERAL 保持缺口（不持久化，无落盘语义）")
    void ephemeralRemainsUnsupported() {
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", LegacyLayerBridge.KEY_EPHEMERAL,
                map("tmp", 1));
        assertFalse(plan.expressible());
        assertTrue(plan.reason().contains("不持久化"), plan.reason());
    }

    @Test
    @DisplayName("活动键缺省时用占位键；地址层与层枚举一致（不变式 I8）")
    void activityKeyFallbackAndLayerConsistency() {
        ContextAddress folder = LegacyLayerBridge.layerFolder("pi_1", null,
                net.ooder.sdk.context.ContextLayer.WORKING);
        assertEquals("instctx/pi_1/_/working", folder.toRelativePath());
        assertEquals(net.ooder.sdk.context.ContextLayer.WORKING.key(), folder.keys().get(2));

        ContextAddress ruleFolder = LegacyLayerBridge.layerFolder("pi_1", "  ",
                net.ooder.sdk.context.ContextLayer.RULE);
        assertEquals("instctx/pi_1/_/rule", ruleFolder.toRelativePath());
    }

    @Test
    @DisplayName("未登记的 legacy 层键 → 缺口")
    void unknownLegacyKey() {
        LegacyWritePlan plan = LegacyLayerBridge.plan("pi_1", "act_1", "phase", map("a", 1));
        assertFalse(plan.expressible());
        assertTrue(plan.reason().contains("未登记"), plan.reason());
    }
}
