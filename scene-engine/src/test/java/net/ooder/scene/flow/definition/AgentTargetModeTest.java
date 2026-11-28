package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S2/G2: {@link AgentTargetAddressing} 寻址模式（FORCED/DYNAMIC/LOCAL）+ 校验回归用件。
 */
class AgentTargetModeTest {

    private static Map<String, Object> agentTarget(String mode) {
        Map<String, Object> t = new HashMap<>();
        if (mode != null) t.put("mode", mode);
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("agentTarget", t);
        return cfg;
    }

    @Test
    @DisplayName("G2-1 mode 仅取 agentTarget 嵌套；非法/缺省 ⇒ null")
    void modeParsing() {
        assertEquals(AgentTargetAddressing.Mode.FORCED, AgentTargetAddressing.mode(agentTarget("FORCED")));
        assertEquals(AgentTargetAddressing.Mode.DYNAMIC, AgentTargetAddressing.mode(agentTarget("dynamic")));
        assertEquals(AgentTargetAddressing.Mode.LOCAL, AgentTargetAddressing.mode(agentTarget("LOCAL")));
        assertNull(AgentTargetAddressing.mode(agentTarget("bogus")));
        assertNull(AgentTargetAddressing.mode(new HashMap<>()));

        // 扁平 mode 不参与（避免语义冲突）
        Map<String, Object> flat = new HashMap<>();
        flat.put("mode", "FORCED");
        assertNull(AgentTargetAddressing.mode(flat));
    }

    @Test
    @DisplayName("G2-2 decide: LOCAL ⇒ 强制本地")
    void decideLocal() {
        AgentTargetAddressing.ModeDecision d =
                AgentTargetAddressing.decide(AgentTargetAddressing.Mode.LOCAL, true, false);
        assertTrue(d.isLocalOnly());
        assertFalse(d.isCenterResolve());
        assertNull(d.getFailureReason());
    }

    @Test
    @DisplayName("G2-3 decide: FORCED 有静态目标 ⇒ 直用、不走中心、不失败")
    void decideForcedWithTarget() {
        AgentTargetAddressing.ModeDecision d =
                AgentTargetAddressing.decide(AgentTargetAddressing.Mode.FORCED, false, true);
        assertFalse(d.isLocalOnly());
        assertFalse(d.isCenterResolve());
        assertNull(d.getFailureReason());
    }

    @Test
    @DisplayName("G2-4 decide: FORCED 无目标 ⇒ 显式失败（不静默回退）")
    void decideForcedNoTarget() {
        AgentTargetAddressing.ModeDecision d =
                AgentTargetAddressing.decide(AgentTargetAddressing.Mode.FORCED, true, false);
        assertFalse(d.isLocalOnly());
        assertFalse(d.isCenterResolve());
        assertTrue(d.getFailureReason() != null && d.getFailureReason().contains("FORCED"));
    }

    @Test
    @DisplayName("G2-5 decide: DYNAMIC/未声明 ⇒ 已声明远端且无静态目标才走中心（存量口径）")
    void decideDynamicOrNull() {
        assertTrue(AgentTargetAddressing.decide(AgentTargetAddressing.Mode.DYNAMIC, true, false).isCenterResolve());
        assertTrue(AgentTargetAddressing.decide(null, true, false).isCenterResolve());
        assertFalse(AgentTargetAddressing.decide(AgentTargetAddressing.Mode.DYNAMIC, false, false).isCenterResolve());
        assertFalse(AgentTargetAddressing.decide(AgentTargetAddressing.Mode.DYNAMIC, true, true).isCenterResolve());
    }

    @Test
    @DisplayName("G2-6 taskMode 读取（仅嵌套）")
    void taskModeParsing() {
        Map<String, Object> t = new HashMap<>();
        t.put("taskMode", "MULTI_PARALLEL");
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("agentTarget", t);
        assertEquals("MULTI_PARALLEL", AgentTargetAddressing.taskMode(cfg));
        assertNull(AgentTargetAddressing.taskMode(new HashMap<>()));
    }

    // ===== 校验器：mode/taskMode/FORCED =====

    private static ActivityDefinition act(Map<String, Object> cfg) {
        return ActivityDefinition.builder().activityId("a").type(ActivityType.LLM_AGENT).config(cfg).build();
    }

    private static boolean has(List<AgentTargetDefinitionValidator.Issue> issues, String code) {
        return issues.stream().anyMatch(i -> code.equals(i.getCode()));
    }

    @Test
    @DisplayName("G2-7 校验：非法 mode ⇒ AT-MODE(ERROR)")
    void validatorBadMode() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(agentTarget("bogus")));
        assertTrue(has(issues, "AT-MODE"));
        assertTrue(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("G2-8 校验：FORCED 无目标 ⇒ AT-FORCED-NO-TARGET(ERROR)")
    void validatorForcedNoTarget() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(agentTarget("FORCED")));
        assertTrue(has(issues, "AT-FORCED-NO-TARGET"));
    }

    @Test
    @DisplayName("G2-9 校验：FORCED + remoteAgent ⇒ 合法")
    void validatorForcedWithTarget() {
        Map<String, Object> cfg = agentTarget("FORCED");
        cfg.put("remoteAgent", "fin.bank-statement");
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(cfg));
        assertTrue(issues.isEmpty(), "应无问题: " + issues);
    }

    @Test
    @DisplayName("G2-10 校验：非法 taskMode ⇒ AT-TASKMODE(ERROR)")
    void validatorBadTaskMode() {
        Map<String, Object> t = new HashMap<>();
        t.put("taskMode", "MANY");
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("agentTarget", t);
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(cfg));
        assertTrue(has(issues, "AT-TASKMODE"));
    }
}
