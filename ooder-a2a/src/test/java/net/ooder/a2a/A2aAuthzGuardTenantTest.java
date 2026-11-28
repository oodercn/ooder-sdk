package net.ooder.a2a;

import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzCodes;
import net.ooder.domain.spi.authz.AuthzDecision;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.AuthzRequest;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P0-7：A2A 入站租户头校验。 */
class A2aAuthzGuardTenantTest {

    private static final AuthzPort ALLOW = request -> AuthzDecision.allow();
    private static final AgentDomainPort FIN = agentId ->
            agentId != null && agentId.startsWith("fin.") ? "finance" : null;

    @Test
    void allowsMatchingTenant() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN, null, "extp0", true);

        A2aAuthzGuard.Result result = guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read",
                A2aAuthzGuard.HDR_TENANT, "extp0")));

        assertTrue(result.allowed());
    }

    @Test
    void deniesOtherTenant() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN, null, "extp0", true);

        A2aAuthzGuard.Result result = guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read",
                A2aAuthzGuard.HDR_TENANT, "extp1")));

        assertFalse(result.allowed());
        assertEquals("TENANT_MISMATCH", result.code());
    }

    @Test
    void strictModeRequiresTenantHeader() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN, null, "extp0", true);

        A2aAuthzGuard.Result result = guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read")));

        assertFalse(result.allowed());
        assertEquals("TENANT_MISSING", result.code());
    }

    @Test
    void relaxedModeAllowsMissingTenantHeaderButStillDeniesMismatch() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN, null, "extp0", false);

        assertTrue(guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read"))).allowed());

        assertFalse(guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read",
                A2aAuthzGuard.HDR_TENANT, "extp1"))).allowed());
    }

    @Test
    void unconfiguredLocalTenantKeepsLegacyBehavior() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN);

        assertTrue(guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read",
                A2aAuthzGuard.HDR_TENANT, "anything"))).allowed());
        assertTrue(guard.check(request("fin.reimburse", map(
                A2aAuthzGuard.HDR_DOMAIN, "finance",
                A2aAuthzGuard.HDR_SUBJECT, "u1",
                A2aAuthzGuard.HDR_OPERATION, "read"))).allowed());
    }

    @Test
    void nonGatedMessageTypeIsUnaffected() {
        A2aAuthzGuard guard = new A2aAuthzGuard(ALLOW, FIN, null, "extp0", true);

        A2AMessage heartbeat = new A2AMessage("studio-8200", "fin.reimburse", A2AMessageType.HEARTBEAT);
        heartbeat.setHeader(A2aAuthzGuard.HDR_TENANT, "extp1");

        assertTrue(guard.check(heartbeat).allowed());
    }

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
}
