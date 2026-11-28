package net.ooder.a2a;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 出站身份传播单测（★ 2026-10-17 P3）。
 */
class A2aAuthzContextTest {

    @AfterEach
    void cleanup() {
        A2aAuthzContext.clear();
    }

    @Test
    void fromExtractsIdentityFromHeaders() {
        A2AMessage inbound = new A2AMessage("fin.reimburse", "studio-8014-a2a", A2AMessageType.TASK_REQUEST);
        inbound.setHeader(A2aAuthzGuard.HDR_DOMAIN, "decision");
        inbound.setHeader(A2aAuthzGuard.HDR_SUBJECT, "u1");
        inbound.setHeader(A2aAuthzGuard.HDR_OPERATION, "query");
        inbound.setHeader(A2aAuthzGuard.HDR_TRACE, "t-1");

        A2aAuthzContext.Identity id = A2aAuthzContext.from(inbound);

        assertNotNull(id);
        assertEquals("decision", id.domain());
        assertEquals("u1", id.subject());
        assertEquals("query", id.operation());
        assertEquals("t-1", id.trace());
    }

    @Test
    void fromReturnsNullWhenNoIdentityHeaders() {
        assertNull(A2aAuthzContext.from(
                new A2AMessage("a", "b", A2AMessageType.TASK_REQUEST)));
    }

    @Test
    void stampFillsMissingHeadersAndKeepsExisting() {
        A2aAuthzContext.set(new A2aAuthzContext.Identity(
                "decision", "finance", "u1", "query", "hr", "t-2"));
        A2AMessage out = new A2AMessage("studio-8014-a2a", "fin.reimburse", A2AMessageType.TASK_REQUEST);
        out.setHeader(A2aAuthzGuard.HDR_OPERATION, "write"); // 消息自带优先

        A2aAuthzContext.stamp(out);

        assertEquals("decision", out.getHeader(A2aAuthzGuard.HDR_DOMAIN));
        assertEquals("finance", out.getHeader(A2aAuthzGuard.HDR_CALLER));
        assertEquals("u1", out.getHeader(A2aAuthzGuard.HDR_SUBJECT));
        assertEquals("write", out.getHeader(A2aAuthzGuard.HDR_OPERATION));
        assertEquals("hr", out.getHeader(A2aAuthzGuard.HDR_DATA_DOMAIN));
        assertEquals("t-2", out.getHeader(A2aAuthzGuard.HDR_TRACE));
    }

    @Test
    void stampIsNoopWithoutContext() {
        A2AMessage out = new A2AMessage("a", "b", A2AMessageType.TASK_REQUEST);
        A2aAuthzContext.stamp(out);
        assertNull(out.getHeader(A2aAuthzGuard.HDR_DOMAIN));
    }
}
