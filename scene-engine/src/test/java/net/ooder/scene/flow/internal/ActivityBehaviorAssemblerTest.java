package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityBehaviorKeys;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Per-type behavior payload tests (TASK/LLM_AGENT/AGENT_EVENT/SUBPROCESS), 2026-09-05 type alignment. */
@DisplayName("Per-type behavior payload alignment")
class ActivityBehaviorAssemblerTest {

    private final ActivityBehaviorAssembler assembler = new ActivityBehaviorAssembler();

    private ActivityDefinition newDef(ActivityType type, Map<String, Object> config) {
        ActivityDefinition actDef = new ActivityDefinition();
        actDef.setActivityId("act_t1");
        actDef.setDisplayName("test node");
        actDef.setType(type);
        actDef.setConfig(config);
        return actDef;
    }

    private ProcessInstance newInstance() {
        ProcessInstance instance = new ProcessInstance();
        instance.setInstanceId("inst-type-001");
        instance.setContext(new LinkedHashMap<>());
        return instance;
    }

    @Test
    @DisplayName("TASK: skillId payload")
    void task_payload() {
        Map<String, Object> config = new LinkedHashMap<>();
        
        Map<String, Object> data = new LinkedHashMap<>();
        ActivityDefinition actDef = newDef(ActivityType.TASK, config); actDef.setSkillId("sf_understand"); assembler.attachCommon(data, actDef); assembler.attachTypePayload(data, newInstance(), actDef, null);
        assertEquals("sf_understand", data.get(ActivityBehaviorKeys.SKILL_ID));
        assertEquals("TASK", data.get(ActivityBehaviorKeys.ACTIVITY_TYPE));
    }

    @Test
    @DisplayName("LLM_AGENT: llmMode + label (default SINGLE)")
    void llm_agent_payload() {
        Map<String, Object> data = new LinkedHashMap<>();
        ActivityDefinition llmDef = newDef(ActivityType.LLM_AGENT, null); assembler.attachCommon(data, llmDef); assembler.attachTypePayload(data, newInstance(), llmDef, null);
        assertEquals("SINGLE", data.get(ActivityBehaviorKeys.LLM_MODE));
        assertNotNull(data.get(ActivityBehaviorKeys.LLM_MODE_LABEL));
    }

    @Test
    @DisplayName("AGENT_EVENT: a2aEnabled marker")
    void agent_event_payload() {
        Map<String, Object> data = new LinkedHashMap<>();
        ActivityDefinition evtDef = newDef(ActivityType.AGENT_EVENT, null); assembler.attachCommon(data, evtDef); assembler.attachTypePayload(data, newInstance(), evtDef, null);
        assertEquals(Boolean.TRUE, data.get(ActivityBehaviorKeys.A2A_ENABLED));
    }

    @Test
    @DisplayName("SUBPROCESS: subFlowDefId + activitysSet flag")
    void subprocess_payload() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("subFlowDefId", "understand-subflow");
        Map<String, Object> data = new LinkedHashMap<>();
        ActivityDefinition subDef = newDef(ActivityType.SUBPROCESS, config); assembler.attachCommon(data, subDef); assembler.attachTypePayload(data, newInstance(), subDef, null);
        assertEquals("understand-subflow", data.get(ActivityBehaviorKeys.SUB_FLOW_DEF_ID));
        assertNotNull(data.get(ActivityBehaviorKeys.IS_ACTIVITYS_SET));
    }


    @Test
    @DisplayName("AGENT_EVENT: full payload via assembler (config summary + selfLive + hookLifecycle + blockingMode)")
    void agent_event_full_payload() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("eventType", "design_started");
        config.put("audienceType", "SAME_PROCESS");
        ActivityDefinition actDef = newDef(ActivityType.AGENT_EVENT, config);
        ProcessInstance instance = newInstance();
        Map<String, Long> hookLifecycle = new LinkedHashMap<>();
        hookLifecycle.put("onRegistered", 1000L);
        hookLifecycle.put("onMatched", 1200L);
        instance.getContext().put("_hookLifecycle_act_t1", hookLifecycle);
        instance.getContext().put("_lastRouteAction", "PARALLEL_TRIGGER");
        Map<String, Object> data = new LinkedHashMap<>();
        assembler.attachCommon(data, actDef);
        assembler.attachTypePayload(data, instance, actDef, null);

        assertEquals("AGENT_EVENT", data.get(ActivityBehaviorKeys.ACTIVITY_TYPE));
        assertNotNull(data.get(ActivityBehaviorKeys.EVENT_CONFIG_SUMMARY));
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) data.get(ActivityBehaviorKeys.EVENT_CONFIG_SUMMARY);
        assertEquals("design_started", summary.get("eventType"));
        assertEquals(Boolean.TRUE, data.get(ActivityBehaviorKeys.EVENT_SELF_LIVE));
        assertNotNull(data.get(ActivityBehaviorKeys.HOOK_LIFECYCLE));
        assertEquals("PARALLEL_TRIGGER", data.get(ActivityBehaviorKeys.BLOCKING_MODE));
        assertEquals(Boolean.TRUE, data.get(ActivityBehaviorKeys.A2A_ENABLED));
    }
}
