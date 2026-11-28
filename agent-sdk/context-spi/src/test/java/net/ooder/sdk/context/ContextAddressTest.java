package net.ooder.sdk.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 地址唯一性（U1 段封闭 / U2 键归一 / U3 映射单点）。
 */
class ContextAddressTest {

    @Test
    @DisplayName("U2 归一：大小写、首尾斜杠、反斜杠均归一到同一地址")
    void normalizeToSameAddress() {
        ContextAddress a = ContextAddress.of(VfsSegment.CONV_MSG, "conv_X", "Msg_1.Json");
        ContextAddress b = ContextAddress.of(VfsSegment.CONV_MSG, "/conv_x/", "\\msg_1.json");

        assertEquals(Arrays.asList("conv_x", "msg_1.json"), a.keys());
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals("ctx://convmsg/conv_x/msg_1.json", a.toUri());
    }

    @Test
    @DisplayName("U2 归一：非 ASCII 百分号编码（确定性且可逆）")
    void percentEncodeNonAscii() {
        ContextAddress address = ContextAddress.of(VfsSegment.CONV, "员工表");
        assertEquals(Arrays.asList("%E5%91%98%E5%B7%A5%E8%A1%A8"), address.keys());
    }

    @Test
    @DisplayName("U2 归一：拒绝路径穿越与嵌套路径（全局扁平）")
    void rejectTraversalAndNested() {
        assertEquals("address.key_traversal",
                assertThrows(ContextContractException.class,
                        () -> ContextAddress.of(VfsSegment.CONV, "..")).code());
        assertEquals("address.key_nested",
                assertThrows(ContextContractException.class,
                        () -> ContextAddress.of(VfsSegment.CONV, "a/b")).code());
        assertEquals("address.key_blank",
                assertThrows(ContextContractException.class,
                        () -> ContextAddress.of(VfsSegment.CONV, "   ")).code());
        assertEquals("address.key_null",
                assertThrows(ContextContractException.class,
                        () -> ContextAddress.of(VfsSegment.CONV, (String) null)).code());
    }

    @Test
    @DisplayName("U1 段封闭：未知段无法构造")
    void rejectUnknownSegment() {
        assertEquals("segment.unknown",
                assertThrows(ContextContractException.class, () -> VfsSegment.fromCode("process-instances")).code());
    }

    @Test
    @DisplayName("段级键数约束：不满足即拒绝")
    void enforceRequiredKeys() {
        assertEquals("address.key_count",
                assertThrows(ContextContractException.class,
                        () -> ContextAddress.of(VfsSegment.DEF, "flow_a")).code());
        ContextAddress def = ContextAddress.of(VfsSegment.DEF, Arrays.asList("flow_a", "1.0.0"), "definition.json");
        assertEquals("def/flow_a/1.0.0/definition.json", def.toRelativePath());

        ContextAddress ctx = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        assertEquals("instctx/pi_1/_/working", ctx.toRelativePath());
    }

    @Test
    @DisplayName("U3 映射单点：toPath 归一化根（含尾部斜杠与 Windows 分隔符）")
    void toPathNormalizesRoot() {
        ContextAddress address = ContextAddress.of(VfsSegment.CONV, "conv_1");
        assertEquals("data/vfs/conv/conv_1", address.toPath("data/vfs"));
        assertEquals("data/vfs/conv/conv_1", address.toPath("data/vfs/"));
        assertEquals("data/vfs/conv/conv_1", address.toPath("data\\vfs\\"));
        assertEquals("conv/conv_1", address.toPath(""));
        assertEquals("conv/conv_1", address.toPath(null));
    }

    @Test
    @DisplayName("唯一性：不同段/不同键产出不同地址，不产生路径冲突")
    void distinctSegmentsDoNotCollide() {
        ContextAddress instCtx = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextAddress working = ContextAddress.of(VfsSegment.INST, "working");

        assertNotEquals(instCtx, working);
        assertFalse(instCtx.toRelativePath().equals(working.toRelativePath()));
        assertTrue(instCtx.toRelativePath().startsWith("instctx/"));
        assertTrue(working.toRelativePath().startsWith("inst/"));
    }
}
