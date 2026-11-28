package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ S4-a: {@code agentTarget.sceneRef} 契约与校验回归用例（Scene 仅 LLM_AGENT 承载）。
 */
class AgentTargetSceneRefTest {

    private static Map<String, Object> withSceneRef(String sceneGroupId, String sceneId) {
        Map<String, Object> sr = new HashMap<>();
        sr.put("sceneGroupId", sceneGroupId);
        sr.put("sceneId", sceneId);
        Map<String, Object> target = new HashMap<>();
        target.put("sceneRef", sr);
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("agentTarget", target);
        return cfg;
    }

    private static ActivityDefinition act(ActivityType type, Map<String, Object> cfg) {
        return ActivityDefinition.builder().activityId("a").type(type).config(cfg).build();
    }

    private static boolean has(List<AgentTargetDefinitionValidator.Issue> issues, String code) {
        return issues.stream().anyMatch(i -> code.equals(i.getCode()));
    }

    @Test
    @DisplayName("S4a-1 sceneRef 读取：完整/缺失")
    void sceneRefParsing() {
        AgentTargetAddressing.SceneRef ok = AgentTargetAddressing.sceneRef(withSceneRef("sg-rad", "rad-scene"));
        assertNotNull(ok);
        assertTrue(ok.isComplete());
        assertEquals("sg-rad", ok.getSceneGroupId());
        assertEquals("rad-scene", ok.getSceneId());

        AgentTargetAddressing.SceneRef partial = AgentTargetAddressing.sceneRef(withSceneRef("sg-rad", ""));
        assertNotNull(partial);
        assertFalse(partial.isComplete());

        assertNull(AgentTargetAddressing.sceneRef(new HashMap<>()));
    }

    @Test
    @DisplayName("S4a-2 LLM_AGENT + 完整 sceneRef ⇒ 无问题")
    void validSceneRef() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(ActivityType.LLM_AGENT, withSceneRef("sg-rad", "rad-scene")));
        assertTrue(issues.isEmpty(), "应无问题: " + issues);
    }

    @Test
    @DisplayName("S4a-3 sceneRef 不完整 ⇒ AT-SCENE-INCOMPLETE(ERROR)")
    void incompleteSceneRef() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(ActivityType.LLM_AGENT, withSceneRef("sg-rad", "")));
        assertTrue(has(issues, "AT-SCENE-INCOMPLETE"));
        assertTrue(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("S4a-4 TASK 上声明 sceneRef ⇒ AT-SCENE-TYPE(ERROR)（TASK 无 Scene）")
    void sceneRefOnTask() {
        List<AgentTargetDefinitionValidator.Issue> issues =
                AgentTargetDefinitionValidator.validate(act(ActivityType.TASK, withSceneRef("sg-rad", "rad-scene")));
        assertTrue(has(issues, "AT-SCENE-TYPE"));
        assertTrue(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("S4a-5 HARNESS 未绑 SE ⇒ AT-HARNESS-NO-SE(WARN，非 ERROR)")
    void harnessWithoutSe() {
        ActivityDefinition harness = ActivityDefinition.builder()
                .activityId("a").type(ActivityType.LLM_AGENT)
                .llmMode(ActivityDefinition.LlmMode.HARNESS)
                .config(new HashMap<>())
                .build();
        List<AgentTargetDefinitionValidator.Issue> issues = AgentTargetDefinitionValidator.validate(harness);
        assertTrue(has(issues, "AT-HARNESS-NO-SE"));
        assertFalse(AgentTargetDefinitionValidator.hasErrors(issues));
    }

    @Test
    @DisplayName("S4a-6 HARNESS 已绑 SE ⇒ 无 AT-HARNESS-NO-SE")
    void harnessWithSe() {
        ActivityDefinition harness = ActivityDefinition.builder()
                .activityId("a").type(ActivityType.LLM_AGENT)
                .llmMode(ActivityDefinition.LlmMode.HARNESS)
                .config(withSceneRef("sg-rad", "rad-scene"))
                .build();
        List<AgentTargetDefinitionValidator.Issue> issues = AgentTargetDefinitionValidator.validate(harness);
        assertFalse(has(issues, "AT-HARNESS-NO-SE"));
        assertTrue(issues.isEmpty(), "应无问题: " + issues);
    }

    // ===== S4-b: HARNESS 归一 =====

    private static Map<String, Object> legacyHarness(String sceneGroupId, String sceneId) {
        Map<String, Object> h = new HashMap<>();
        h.put("orchestration", "ALTERNATE");
        h.put("agents", new java.util.ArrayList<>());
        if (sceneGroupId != null) h.put("sceneGroupId", sceneGroupId);
        if (sceneId != null) h.put("sceneId", sceneId);
        Map<String, Object> cfg = new HashMap<>();
        cfg.put("harness", h);
        return cfg;
    }

    @Test
    @DisplayName("S4b-1 harnessBinding：显式 sceneRef 优先 ⇒ EXPLICIT")
    void bindingExplicit() {
        AgentTargetAddressing.HarnessBinding b =
                AgentTargetAddressing.harnessBinding(withSceneRef("sg-rad", "rad-scene"));
        assertEquals(AgentTargetAddressing.BindingSource.EXPLICIT, b.getSource());
        assertEquals("sg-rad", b.getSceneRef().getSceneGroupId());
    }

    @Test
    @DisplayName("S4b-2 harnessBinding：旧式 config.harness ⇒ LEGACY_HARNESS，并取其中 SE id")
    void bindingLegacy() {
        AgentTargetAddressing.HarnessBinding b =
                AgentTargetAddressing.harnessBinding(legacyHarness("SG-QUALITY-VALIDATION", "harness-deep-designer"));
        assertEquals(AgentTargetAddressing.BindingSource.LEGACY_HARNESS, b.getSource());
        assertEquals("SG-QUALITY-VALIDATION", b.getSceneRef().getSceneGroupId());
        assertEquals("harness-deep-designer", b.getSceneRef().getSceneId());
    }

    @Test
    @DisplayName("S4b-3 harnessBinding：无任何声明 ⇒ NONE")
    void bindingNone() {
        assertEquals(AgentTargetAddressing.BindingSource.NONE,
                AgentTargetAddressing.harnessBinding(new HashMap<>()).getSource());
    }

    @Test
    @DisplayName("S4b-4 校验：HARNESS + 旧式 config.harness ⇒ AT-HARNESS-LEGACY(WARN，非 NO-SE)")
    void validatorLegacyHarness() {
        ActivityDefinition h = ActivityDefinition.builder()
                .activityId("a").type(ActivityType.LLM_AGENT)
                .llmMode(ActivityDefinition.LlmMode.HARNESS)
                .config(legacyHarness("SG-QUALITY-VALIDATION", "harness-deep-designer"))
                .build();
        List<AgentTargetDefinitionValidator.Issue> issues = AgentTargetDefinitionValidator.validate(h);
        assertTrue(has(issues, "AT-HARNESS-LEGACY"));
        assertFalse(has(issues, "AT-HARNESS-NO-SE"));
        assertFalse(AgentTargetDefinitionValidator.hasErrors(issues));
    }
}
