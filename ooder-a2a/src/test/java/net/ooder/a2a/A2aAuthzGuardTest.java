package net.ooder.a2a;

import net.ooder.a2a.spi.A2aAuthzAuditEvent;
import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzCodes;
import net.ooder.domain.spi.authz.AuthzDecision;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.AuthzRequest;
import net.ooder.domain.spi.authz.RuntimeDomain;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A2A 域门阀单测（★ 2026-10-17 P3 验收门）。
 *
 * <p>覆盖：enforce 拒绝带码、observe 放行、非请求类旁路、目标域由接收方解析、
 * 单头/双头维度解释、头大小写、依赖缺失降级。</p>
 */
class A2aAuthzGuardTest {

    private static final AgentDomainPort FIN = agentId ->
            agentId != null && agentId.startsWith("fin.") ? "finance" : null;

    @Test
    void enforceDeniesWithCodeAndResolvesTargetDomain() {
        StubPort port = new StubPort(AuthzDecision.deny(AuthzCodes.OPERATION_DENIED, "决策域不可写"));
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        A2aAuthzGuard.Result result = guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "write")));

        assertFalse(result.allowed());
        assertEquals(AuthzCodes.OPERATION_DENIED, result.code());
        AuthzRequest req = port.last.get();
        assertEquals(RuntimeDomain.DECISION, req.domain());
        assertNull(req.callerDomain());
        assertEquals("finance", req.targetDomain(), "目标域必须由接收方按 toAgentId 解析");
        assertEquals("write", req.operation());
        assertEquals("u1", req.subject());
        assertEquals(1, port.calls);
    }

    @Test
    void denyEmitsAuditEvent() {
        // ★ 2026-10-18（P0 越权审计）：拒绝必须产出可聚合事件（字段完整）。
        StubPort port = new StubPort(AuthzDecision.deny(AuthzCodes.OPERATION_DENIED, "no-write"));
        AtomicReference<A2aAuthzAuditEvent> captured = new AtomicReference<>();
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN, captured::set);

        guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "write",
                A2aAuthzGuard.HDR_TRACE, "trace-1")));

        A2aAuthzAuditEvent e = captured.get();
        assertNotNull(e, "拒绝必须触发审计端口");
        assertEquals(AuthzCodes.OPERATION_DENIED, e.getCode());
        assertEquals("fin.reimburse", e.getToAgentId());
        assertEquals("finance", e.getTargetDomain());
        assertEquals("decision", e.getCallerDomain());
        assertEquals("u1", e.getSubject());
        assertEquals("write", e.getOperation());
        assertEquals("trace-1", e.getTraceId());
        assertTrue(e.getAt() > 0);
    }

    @Test
    void observeIsGoneSoDenyAlwaysBlocks() {
        // P6：observe 分支删除 —— 即使调用方是"历史宽松"场景，也必须拒绝
        StubPort port = new StubPort(AuthzDecision.deny(AuthzCodes.OPERATION_DENIED, "x"));
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        A2aAuthzGuard.Result result = guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "write")));

        assertFalse(result.allowed());
        assertEquals(AuthzCodes.OPERATION_DENIED, result.code());
    }

    @Test
    void responsesAndStatusesBypassGuard() {
        StubPort port = new StubPort(AuthzDecision.deny(AuthzCodes.DOMAIN_FORBIDDEN, "x"));
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        A2AMessage resp = new A2AMessage("fin.reimburse", "studio-8014-a2a", A2AMessageType.TASK_RESPONSE);
        assertTrue(guard.check(resp).allowed());
        assertEquals(0, port.calls);
    }

    @Test
    void professionalDomainInSingleHeaderIsInterpretedAsCaller() {
        StubPort port = new StubPort(AuthzDecision.allow());
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "query")));

        AuthzRequest req = port.last.get();
        assertNull(req.domain(), "finance 不是运行域");
        assertEquals("finance", req.callerDomain());
    }

    @Test
    void explicitCallerHeaderWinsOverDomainHeader() {
        StubPort port = new StubPort(AuthzDecision.allow());
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_CALLER, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "write")));

        AuthzRequest req = port.last.get();
        assertEquals(RuntimeDomain.DECISION, req.domain());
        assertEquals("finance", req.callerDomain());
    }

    @Test
    void headerLookupIsCaseInsensitive() {
        StubPort port = new StubPort(AuthzDecision.allow());
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        guard.check(request("fin.reimburse", map(
                "X-Ooder-Domain", "maintain",
                "X-Ooder-Subject", "u1",
                "X-Ooder-Operation", "query")));

        AuthzRequest req = port.last.get();
        assertEquals(RuntimeDomain.MAINTAIN, req.domain());
        assertEquals("u1", req.subject());
    }

    @Test
    void unknownNamespaceYieldsNullTargetDomain() {
        StubPort port = new StubPort(AuthzDecision.allow());
        A2aAuthzGuard guard = new A2aAuthzGuard(port, FIN);

        guard.check(request("unknown.agent", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "query")));

        assertNull(port.last.get().targetDomain());
    }

    @Test
    void missingPortsDegradeToAllow() {
        A2aAuthzGuard guard = new A2aAuthzGuard(null, null);
        assertTrue(guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "decision",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "query"))).allowed());
    }

    // ==================== 夹具 ====================

    private static A2AMessage request(String to, Map<String, Object> headers) {
        A2AMessage message = new A2AMessage("studio-8014-a2a", to, A2AMessageType.TASK_REQUEST);
        headers.forEach(message::setHeader);
        return message;
    }

    private static Map<String, Object> map(String... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static final class StubPort implements AuthzPort {
        private final AuthzDecision decision;
        private final AtomicReference<AuthzRequest> last = new AtomicReference<>();
        private int calls;

        private StubPort(AuthzDecision decision) {
            this.decision = decision;
        }

        @Override
        public AuthzDecision decide(AuthzRequest request) {
            last.set(request);
            calls++;
            return decision;
        }
    }
}
