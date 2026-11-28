package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.definition.ActivityBehaviorKeys;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Activity behavior assembler - unified per-type payload for flow_step events.
 * HUMAN -> HumanBehaviorAssembler (deep, see HumanBehaviorKeys).
 * AGENT_EVENT config/branch payload stays inline in SseEventPushListener (legacy block);
 * this assembler adds ACTIVITY_TYPE for ALL types + payloads for TASK/LLM_AGENT/SUBPROCESS
 * + a2aEnabled marker for AGENT_EVENT (2026-09-05 type alignment).
 */
@Component
public class ActivityBehaviorAssembler {

    private static final Logger log = LoggerFactory.getLogger(ActivityBehaviorAssembler.class);

    @Autowired(required = false)
    private HumanBehaviorAssembler humanBehaviorAssembler = new HumanBehaviorAssembler();

    /** common: activityType dispatch key for every event */
    public void attachCommon(Map<String, Object> data, ActivityDefinition actDef) {
        if (actDef != null && actDef.getType() != null) {
            String tn = actDef.getType().name();
            data.put(ActivityBehaviorKeys.ACTIVITY_TYPE, tn);
            data.put(ActivityBehaviorKeys.TYPE_LABEL, typeLabel(tn));
            data.put(ActivityBehaviorKeys.TYPE_ICON, typeIcon(tn));
        }
    }

    /** type-specific payload for non-HUMAN types (HUMAN is delegated to HumanBehaviorAssembler) */
    public void attachTypePayload(Map<String, Object> data, ProcessInstance instance,
                                  ActivityDefinition actDef, ActivityInstance actInstance) {
        try {
            ActivityType type = actDef.getType();
            switch (type) {
                case TASK:
                    if (actDef.getSkillId() != null) {
                        data.put(ActivityBehaviorKeys.SKILL_ID, actDef.getSkillId());
                    }
                    break;
                case LLM_AGENT:
                    ActivityDefinition.LlmMode mode = actDef.getLlmMode() != null
                        ? actDef.getLlmMode() : ActivityDefinition.LlmMode.SINGLE;
                    data.put(ActivityBehaviorKeys.LLM_MODE, mode.name());
                    data.put(ActivityBehaviorKeys.LLM_MODE_LABEL, mode.getLabel());
                    break;
                case SUBPROCESS:
                case CALL_ACTIVITY:
                    String subFlowDefId = actDef.getConfig() != null && actDef.getConfig().get("subFlowDefId") != null
                        ? actDef.getConfig().get("subFlowDefId").toString() : actDef.getSkillId();
                    if (subFlowDefId != null) {
                        data.put(ActivityBehaviorKeys.SUB_FLOW_DEF_ID, subFlowDefId);
                    }
                    data.put(ActivityBehaviorKeys.IS_ACTIVITYS_SET, actDef.isActivitysSet());
                    if (actDef.isActivitysSet()) {
                        data.put(ActivityBehaviorKeys.SUB_SCENE_GROUP_ID, actDef.getActivitysSetSceneGroupId());
                        data.put(ActivityBehaviorKeys.EMBEDDED_COUNT,
                            actDef.getEmbeddedActivities() != null ? actDef.getEmbeddedActivities().size() : 0);
                    }
                    // batch-2 #3: child instance status realtime feedback
                    if (instance != null) {
                        Object childInstId = instance.getContext().get("_subProcessInstId");
                        if (childInstId != null && !childInstId.toString().isEmpty()) {
                            data.put(ActivityBehaviorKeys.CHILD_INST_ID, childInstId.toString());
                        }
                    }
                    break;
                case AGENT_EVENT:
                    attachAgentEvent(data, instance, actDef);
                    break;
                default:
                    break;
            }
        } catch (Exception e) {
            log.warn("[ActivityBehaviorAssembler] type payload failed: activity={}, error={}",
                actDef.getActivityId(), e.getMessage());
        }
    }

    /**
     * AGENT_EVENT full payload (batch-2, 2026-09-05): consolidated verbatim from the
     * SseEventPushListener inline block - config summary, self-live marker, hook lifecycle,
     * event branches, branch activation and PARALLEL_TRIGGER vs EVENT_WAIT blocking mode.
     */
    private void attachAgentEvent(Map<String, Object> data, ProcessInstance instance,
                                  ActivityDefinition actDef) {
        Map<String, Object> activityConfig = actDef.getConfig();
        if (activityConfig != null && !activityConfig.isEmpty()) {
            Map<String, Object> eventSummary = new LinkedHashMap<>();
            eventSummary.put("eventType", activityConfig.getOrDefault("eventType", "any"));
            eventSummary.put("audienceType", activityConfig.getOrDefault("audienceType", "SAME_PROCESS"));
            eventSummary.put("eventMergeMode", actDef.getEventMergeMode() != null
                ? actDef.getEventMergeMode().name() : "AUTO_ADVANCE");
            data.put(ActivityBehaviorKeys.EVENT_CONFIG_SUMMARY, eventSummary);
        }
        data.put(ActivityBehaviorKeys.EVENT_SELF_LIVE, true);

        if (instance == null) {
            return;
        }
        Object hookLifecycleObj = instance.getContext().get("_hookLifecycle_" + actDef.getActivityId());
        if (hookLifecycleObj instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Long> hookLifecycle = (Map<String, Long>) hookLifecycleObj;
            data.put(ActivityBehaviorKeys.HOOK_LIFECYCLE, new LinkedHashMap<>(hookLifecycle));
        }
        List<Map<String, String>> eventBranches = instance.getEventBranches(actDef.getActivityId());
        if (eventBranches != null && !eventBranches.isEmpty()) {
            data.put(ActivityBehaviorKeys.EVENT_BRANCHES, eventBranches);
        }
        Object activeInstId = instance.getContext().get("_activeEventInstId_" + actDef.getActivityId());
        if (activeInstId != null) {
            data.put(ActivityBehaviorKeys.ACTIVE_EVENT_INST_ID, activeInstId);
        }
        Object branchResult = instance.getContext().get("_eventBranchResult_" + actDef.getActivityId());
        if (branchResult != null) {
            data.put(ActivityBehaviorKeys.EVENT_BRANCH_RESULT, branchResult);
        }
        boolean isParallelTrigger = "PARALLEL_TRIGGER".equals(instance.getContext().get("_lastRouteAction"));
        if (isParallelTrigger) {
            data.put(ActivityBehaviorKeys.PARALLEL_TRIGGER, true);
            data.put(ActivityBehaviorKeys.MAIN_FLOW_ADVANCING, true);
            Object eventBranchPending = instance.getContext().get("_eventBranchPending_" + actDef.getActivityId());
            if (eventBranchPending != null) {
                data.put(ActivityBehaviorKeys.EVENT_BRANCH_PENDING, eventBranchPending);
            }
            data.put(ActivityBehaviorKeys.BLOCKING_MODE, "PARALLEL_TRIGGER");
        } else {
            data.put(ActivityBehaviorKeys.BLOCKING_MODE, "EVENT_WAIT");
        }
        data.put(ActivityBehaviorKeys.A2A_ENABLED, true);
    }
    /** HUMAN delegation entry (used by SseEventPushListener HUMAN block) */
    public void attachHuman(Map<String, Object> data, ProcessInstance instance, ActivityDefinition actDef,
                            ActivityInstance actInstance, ActivityDefinition.HumanMode humanMode) {
        humanBehaviorAssembler.attach(data, instance, actDef, actInstance, humanMode);
    }
    private String typeLabel(String tn) {
        switch (tn) {
            case "TASK": return "TASK"; case "LLM_AGENT": return "LLM_AGENT";
            case "AGENT_EVENT": return "AGENT_EVENT"; case "HUMAN": return "HUMAN";
            case "SUBPROCESS": return "SUBPROCESS"; case "CALL_ACTIVITY": return "CALL_ACTIVITY";
            case "START": return "START"; case "END": return "END";
            default: return tn;
        }
    }
    private String typeIcon(String tn) {
        switch (tn) {
            case "TASK": return "ri-tools-line"; case "LLM_AGENT": return "ri-robot-2-line";
            case "AGENT_EVENT": return "ri-broadcast-line"; case "HUMAN": return "ri-user-heart-line";
            case "SUBPROCESS": return "ri-node-tree"; case "CALL_ACTIVITY": return "ri-link";
            case "START": return "ri-play-circle-line"; case "END": return "ri-stop-circle-line";
            default: return "ri-pulse-line";
        }
    }
}
