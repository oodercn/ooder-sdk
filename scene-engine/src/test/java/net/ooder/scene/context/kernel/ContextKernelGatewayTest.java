package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextStore;
import net.ooder.sdk.context.DefaultContextStore;
import net.ooder.sdk.context.support.InMemoryContextStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批 3：内核权威网关的层读写语义（仅 {@code mode=kernel} 生效）。
 */
class ContextKernelGatewayTest {

    private InMemoryContextStorage storage;
    private ContextStore store;

    @BeforeEach
    void setUp() {
        storage = new InMemoryContextStorage();
        store = new DefaultContextStore(storage);
    }

    private ContextKernelGateway gateway(ContextKernelMode mode) {
        return new ContextKernelGateway(store, mode, null);
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    // ===== 模式闸门 =====

    @Test
    @DisplayName("非 kernel 模式：网关不权威，写入被拒（防止误用）")
    void nonKernelModeIsNotAuthoritative() {
        for (ContextKernelMode mode : new ContextKernelMode[]{ContextKernelMode.LEGACY, ContextKernelMode.SHADOW}) {
            ContextKernelGateway gateway = gateway(mode);
            assertFalse(gateway.isKernelAuthoritative(), mode.code() + " 不应为权威");

            ContextContractException ex = assertThrows(ContextContractException.class,
                    () -> gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING, map("a", 1)));
            assertEquals("gateway.not_authoritative", ex.code());
        }
        assertEquals(0, storage.size(), "非 kernel 模式不得产生任何内核写入");
    }

    @Test
    @DisplayName("kernel 模式：网关为权威")
    void kernelModeIsAuthoritative() {
        assertTrue(gateway(ContextKernelMode.KERNEL).isKernelAuthoritative());
    }

    @Test
    @DisplayName("构造约束：无 store 拒建")
    void guards() {
        assertThrows(IllegalArgumentException.class,
                () -> new ContextKernelGateway(null, ContextKernelMode.KERNEL, null));
    }

    // ===== 各层读写 =====

    @Test
    @DisplayName("L3 WORKING：写读一致，且不同活动互不可见")
    void workingRoundTrip() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);
        Map<String, Object> data = map("intent", "grid", "confidence", 0.8);

        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING, data);

        assertEquals(data, gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING));
        assertNull(gateway.read("pi_1", "act_2", LegacyLayerBridge.KEY_WORKING));
    }

    @Test
    @DisplayName("L4 HISTORY：多次写入读回最新快照，旧快照保留（追加语义）")
    void historyReadsLatest() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);

        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_HISTORY, map("summary", "第一轮"));
        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_HISTORY, map("summary", "第二轮"));

        Map<String, Object> latest = gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_HISTORY);
        assertNotNull(latest);
        assertEquals("第二轮", latest.get("summary"));
        assertEquals(2, new net.ooder.sdk.context.ContextTimeline(store)
                .history(LegacyLayerBridge.layerFolder("pi_1", "act_1",
                        net.ooder.sdk.context.ContextLayer.MEMORY)).size(), "旧快照应保留");
    }

    @Test
    @DisplayName("L5 KNOWLEDGE：内容寻址累积，读取为条目合并")
    void knowledgeReadsAggregated() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);

        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE, map("formRules", "A", "shared", "X"));
        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE, map("taxRules", "B", "shared", "X"));

        Map<String, Object> merged = gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE);
        assertNotNull(merged);
        assertEquals("A", merged.get("formRules"));
        assertEquals("B", merged.get("taxRules"));
        assertEquals("X", merged.get("shared"));
    }

    @Test
    @DisplayName("L1 RULE：SYSTEM / PROCESS 各读各的源分区，互不污染")
    void ruleSourcesReadIsolated() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);

        gateway.write("pi_1", null, LegacyLayerBridge.KEY_SYSTEM, map("systemPrompt", "S"));
        gateway.write("pi_1", null, LegacyLayerBridge.KEY_PROCESS, map("flowDefinitionId", "F"));

        Map<String, Object> system = gateway.read("pi_1", null, LegacyLayerBridge.KEY_SYSTEM);
        Map<String, Object> process = gateway.read("pi_1", null, LegacyLayerBridge.KEY_PROCESS);

        assertNotNull(system);
        assertNotNull(process);
        assertEquals("S", system.get("systemPrompt"));
        assertNull(system.get("flowDefinitionId"), "源之间不应互相污染");
        assertEquals("F", process.get("flowDefinitionId"));
    }

    @Test
    @DisplayName("EPHEMERAL：不落盘 —— 写被拒、读为 null（由调用方回退本地缓存）")
    void ephemeralIsNotPersisted() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);

        ContextContractException ex = assertThrows(ContextContractException.class,
                () -> gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_EPHEMERAL, map("tmp", 1)));
        assertEquals("gateway.not_expressible", ex.code());

        assertNull(gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_EPHEMERAL));
    }

    @Test
    @DisplayName("不存在的层读为 null；未知 legacy 层键读为 null")
    void absentAndUnknownReadAsNull() {
        ContextKernelGateway gateway = gateway(ContextKernelMode.KERNEL);

        assertNull(gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_WORKING));
        assertNull(gateway.read("pi_1", "act_1", "unknown-layer"));
    }

    @Test
    @DisplayName("L5 大正文：装配落盘端口后写读均可用（正文不内联）")
    void knowledgeWithBlobWriter() {
        ContextBlobWriter blob = (target, content, mime) ->
                new ContextRef("ctx://instart/pi_1/h" + content.length(),
                        "h" + content.length(), content.length(), mime);
        ContextKernelGateway gateway = new ContextKernelGateway(store, ContextKernelMode.KERNEL, blob);

        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 5000; i++) {
            big.append('k');
        }
        gateway.write("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE, map("meta", "m", "doc", big.toString()));

        Map<String, Object> read = gateway.read("pi_1", "act_1", LegacyLayerBridge.KEY_KNOWLEDGE);
        assertNotNull(read);
        assertEquals("m", read.get("meta"));
        assertFalse(read.containsKey("doc"), "超长正文应转为引用而不内联");
    }
}
