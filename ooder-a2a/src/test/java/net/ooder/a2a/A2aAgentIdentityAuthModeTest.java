package net.ooder.a2a;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 身份档位单测（★ 2026-10-17 P3）：`audit` 档已删除，历史值按 loose 处理（错签名仍拒）。
 */
class A2aAgentIdentityAuthModeTest {

    private static final String PROP = "ooder.a2a.auth-mode";

    @AfterEach
    void restore() {
        System.clearProperty(PROP);
    }

    @Test
    void legacyAuditFallsBackToLooseAndStillRejectsBadSignature() {
        System.setProperty(PROP, "audit");
        assertEquals(A2aAgentIdentity.AuthMode.LOOSE, A2aAgentIdentity.authMode());
        assertFalse(A2aAgentIdentity.acceptByMode(A2aAgentIdentity.Verdict.BAD_SIG),
                "audit 档删除后，错签名必须拒绝");
        assertTrue(A2aAgentIdentity.acceptByMode(A2aAgentIdentity.Verdict.UNSIGNED),
                "loose 允许无签名（存量兼容）");
    }

    @Test
    void strictRejectsUnsigned() {
        System.setProperty(PROP, "strict");
        assertFalse(A2aAgentIdentity.acceptByMode(A2aAgentIdentity.Verdict.UNSIGNED));
        assertTrue(A2aAgentIdentity.acceptByMode(A2aAgentIdentity.Verdict.OK));
    }
}
