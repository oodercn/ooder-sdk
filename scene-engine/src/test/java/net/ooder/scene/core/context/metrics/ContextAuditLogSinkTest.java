package net.ooder.scene.core.context.metrics;

import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextScope;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.MergeOp;
import net.ooder.sdk.context.VfsSegment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T1-3：{@code ContextAuditLog} 作为 context-spi {@code ContextAuditSink} 唯一实现的行为。
 */
class ContextAuditLogSinkTest {

    @Test
    @DisplayName("内核写入回执落为 CONTEXT 类别条目；结构化条目即 ContextDelta")
    void onAppliedRecordsContextCategoryEntry() {
        ContextAuditLog audit = ContextAuditLog.getInstance();
        String correlationId = "t13-" + System.nanoTime();

        ContextAddress address = ContextAddress.of(VfsSegment.INST_CTX, "pi_1", "_", "working");
        ContextDelta delta = ContextDelta.builder()
                .address(address).layer(ContextLayer.WORKING).op(MergeOp.MERGE_FILL_NULL)
                .scope(ContextScope.builder().correlationId(correlationId).processInstId("pi_1").build())
                .owner("tester").reason("t1-3 验证").put("intent", "grid").deriveId().build();
        ContextView view = new ContextView(address, ContextLayer.WORKING,
                Collections.<String, Object>emptyMap(), Collections.<ContextRef>emptyList(), 7L, "fp", true);

        audit.onApplied(delta, view);

        List<ContextAuditLog.AuditEntry> entries = audit.getEntries(correlationId);
        assertFalse(entries.isEmpty(), "应产生一条 CONTEXT 审计条目");
        ContextAuditLog.AuditEntry entry = entries.get(entries.size() - 1);
        assertEquals(ContextAuditLog.CATEGORY_CONTEXT, entry.category);
        assertEquals(MergeOp.MERGE_FILL_NULL.name(), entry.action);
        assertTrue(entry.detail.contains("ctx://instctx/pi_1/_/working"), entry.detail);
        assertTrue(entry.detail.contains("→ v=7"), entry.detail);

        audit.clearContext(correlationId);
    }

    @Test
    @DisplayName("null 增量被忽略，不产生条目")
    void nullDeltaIgnored() {
        ContextAuditLog audit = ContextAuditLog.getInstance();
        int before = audit.getEntryCount();

        audit.onApplied(null, null);

        assertEquals(before, audit.getEntryCount());
    }
}
