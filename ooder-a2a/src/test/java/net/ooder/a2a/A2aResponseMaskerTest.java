package net.ooder.a2a;

import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzDecision;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.AuthzRequest;
import net.ooder.domain.spi.authz.FieldMaskPort;
import net.ooder.domain.spi.authz.RuntimeDomain;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A2A 响应脱敏单测（★ 2026-10-17 P5 验收门）。
 */
class A2aResponseMaskerTest {

    private static final AgentDomainPort FIN = id ->
            id != null && id.startsWith("fin.") ? "finance" : null;

    @Test
    void responseIsMaskedWithResolvedTargetDomain() {
        StubAuthzPort authz = new StubAuthzPort(AuthzDecision.allow(null,
                List.of(new AuthzDecision.FieldMask("salary", 4)), List.of()));
        RecordingMaskPort maskPort = new RecordingMaskPort(false);
        A2aResponseMasker masker = new A2aResponseMasker(authz, FIN, maskPort);

        A2AMessage resp = response();
        masker.maskOutbound(resp);

        assertNotNull(authz.last.get());
        assertEquals(RuntimeDomain.DECISION, authz.last.get().domain());
        assertEquals("finance", authz.last.get().targetDomain());
        assertEquals("u1", authz.last.get().subject());
        assertEquals("query", authz.last.get().operation());
        assertTrue(maskPort.called, "有字段计划时必须调用脱敏出口");
    }

    @Test
    void requestMessagesAreIgnored() {
        StubAuthzPort authz = new StubAuthzPort(AuthzDecision.allow(null,
                List.of(new AuthzDecision.FieldMask("salary", 4)), List.of()));
        RecordingMaskPort maskPort = new RecordingMaskPort(false);
        A2aResponseMasker masker = new A2aResponseMasker(authz, FIN, maskPort);

        A2AMessage req = new A2AMessage("studio-8014-a2a", "fin.reimburse", A2AMessageType.TASK_REQUEST);
        req.setHeader(A2aAuthzGuard.HDR_DOMAIN, "decision");
        req.setHeader(A2aAuthzGuard.HDR_SUBJECT, "u1");
        req.setPayload(payload());

        masker.maskOutbound(req);

        assertFalse(maskPort.called);
        assertEquals(0, authz.calls);
    }

    @Test
    void missingSubjectSkipsMasking() {
        StubAuthzPort authz = new StubAuthzPort(AuthzDecision.allow());
        RecordingMaskPort maskPort = new RecordingMaskPort(false);
        A2aResponseMasker masker = new A2aResponseMasker(authz, FIN, maskPort);

        A2AMessage resp = response();
        resp.getHeaders().remove(A2aAuthzGuard.HDR_SUBJECT);
        masker.maskOutbound(resp);

        assertFalse(maskPort.called);
        assertEquals(0, authz.calls, "无可信主体时不做判定（不猜测身份）");
    }

    @Test
    void emptyPlanSkipsMasking() {
        StubAuthzPort authz = new StubAuthzPort(AuthzDecision.allow());
        RecordingMaskPort maskPort = new RecordingMaskPort(false);
        A2aResponseMasker masker = new A2aResponseMasker(authz, FIN, maskPort);

        masker.maskOutbound(response());

        assertFalse(maskPort.called);
    }

    @Test
    void maskFailureBlocksOutputWithErrorPayload() {
        StubAuthzPort authz = new StubAuthzPort(AuthzDecision.allow(null,
                List.of(new AuthzDecision.FieldMask("salary", 4)), List.of()));
        RecordingMaskPort maskPort = new RecordingMaskPort(true);
        A2aResponseMasker masker = new A2aResponseMasker(authz, FIN, maskPort);

        A2AMessage resp = response();
        masker.maskOutbound(resp);

        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) resp.getPayload();
        assertEquals(Boolean.FALSE, out.get("success"));
        @SuppressWarnings("unchecked")
        Map<String, Object> err = (Map<String, Object>) out.get("error");
        assertEquals("MASK_FAILED", err.get("code"));
        assertFalse(out.containsKey("salary"), "失败时必须阻断未脱敏数据");
    }

    // ==================== 夹具 ====================

    private static A2AMessage response() {
        A2AMessage m = new A2AMessage("fin.reimburse", "studio-8014-a2a", A2AMessageType.TASK_RESPONSE);
        m.setHeader(A2aAuthzGuard.HDR_DOMAIN, "decision");
        m.setHeader(A2aAuthzGuard.HDR_SUBJECT, "u1");
        m.setHeader(A2aAuthzGuard.HDR_OPERATION, "query");
        m.setPayload(payload());
        return m;
    }

    private static Map<String, Object> payload() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("success", true);
        p.put("salary", "12345678");
        return p;
    }

    private static final class StubAuthzPort implements AuthzPort {
        private final AuthzDecision decision;
        private final AtomicReference<AuthzRequest> last = new AtomicReference<>();
        private int calls;

        private StubAuthzPort(AuthzDecision decision) {
            this.decision = decision;
        }

        @Override
        public AuthzDecision decide(AuthzRequest request) {
            last.set(request);
            calls++;
            return decision;
        }
    }

    private static final class RecordingMaskPort implements FieldMaskPort {
        private final boolean fail;
        private boolean called;

        private RecordingMaskPort(boolean fail) {
            this.fail = fail;
        }

        @Override
        public Map<String, Object> maskInPlace(Map<String, Object> payload, AuthzDecision decision,
                                               String subject, String domain) {
            called = true;
            if (fail) {
                throw new IllegalStateException("boom");
            }
            payload.put("salary", "****5678");
            return payload;
        }
    }
}
