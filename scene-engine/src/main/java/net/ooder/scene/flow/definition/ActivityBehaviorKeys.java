package net.ooder.scene.flow.definition;

/**
 * Activity behavior keys - per-type alignment for TASK/LLM_AGENT/AGENT_EVENT/SUBPROCESS
 * (2026-09-05, mirrors the HUMAN domain pattern: HumanBehaviorKeys/HumanBehaviorAssembler).
 * flow_step etc. now carry ACTIVITY_TYPE + type-specific payload; frontend dispatches via
 * a type registry instead of string sniffing. Display config goes through EventDisplayConfig.
 */
public final class ActivityBehaviorKeys {

    private ActivityBehaviorKeys() {
    }

    // ===== common (all types) =====

    /** ActivityType.name() - frontend type-registry dispatch key (flow_step lacked it historically) */
    public static final String ACTIVITY_TYPE = "activityType";
    /** server-driven type display label (frontend META registry falls back to this) */
    public static final String TYPE_LABEL = "typeLabel";
    /** server-driven type icon */
    public static final String TYPE_ICON = "typeIcon";
    /** subflow marker: SUBPROCESS instance or child task triggered by parent */
    public static final String IS_SUBTASK = "isSubTask";
    /** parent process instance id (present for subflows) */
    public static final String PARENT_INST_ID = "parentInstId";

    // ===== TASK (skill execution) =====

    /** skill executor id (ActivityDefinition.skillId, required for TASK) */
    public static final String SKILL_ID = "skillId";
    /** skill display name */
    public static final String SKILL_LABEL = "skillLabel";

    // ===== LLM_AGENT =====

    /** llm sub mode: SINGLE/HARNESS/PROGRESSIVE */
    public static final String LLM_MODE = "llmMode";
    /** llm sub mode display label */
    public static final String LLM_MODE_LABEL = "llmModeLabel";

    // ===== AGENT_EVENT (event hook / A2A) =====

    /** event config summary {eventType, audienceType, eventMergeMode} */
    public static final String EVENT_CONFIG_SUMMARY = "eventConfigSummary";
    /** self-live marker (does not block main flow; escalates to level-1 layer on trigger) */
    public static final String EVENT_SELF_LIVE = "eventSelfLive";
    /** hook lifecycle timeline onRegistered->onMatched->onEvent->onComplete */
    public static final String HOOK_LIFECYCLE = "hookLifecycle";
    /** A2A cross-process participation marker */
    public static final String A2A_ENABLED = "a2aEnabled";

    /** event branches (parent/child branch relations) */
    public static final String EVENT_BRANCHES = "eventBranches";
    /** active event branch instance id */
    public static final String ACTIVE_EVENT_INST_ID = "activeEventInstId";
    /** event branch execution result */
    public static final String EVENT_BRANCH_RESULT = "eventBranchResult";
    /** PARALLEL_TRIGGER marker (main flow advances, event branch activates independently) */
    public static final String PARALLEL_TRIGGER = "parallelTrigger";
    /** main flow is advancing (paired with PARALLEL_TRIGGER) */
    public static final String MAIN_FLOW_ADVANCING = "mainFlowAdvancing";
    /** event branch pending state */
    public static final String EVENT_BRANCH_PENDING = "eventBranchPending";
    /** blocking mode: PARALLEL_TRIGGER (self-live) vs EVENT_WAIT (blocking) */
    public static final String BLOCKING_MODE = "blockingMode";

    // ===== SUBPROCESS (subflow / scene group) =====

    /** subflow definition id (fallback: skillId) */
    public static final String SUB_FLOW_DEF_ID = "subFlowDefId";
    /** scene group id (activitysSetSceneGroupId) */
    public static final String SUB_SCENE_GROUP_ID = "subSceneGroupId";
    /** embedded activity count */
    public static final String EMBEDDED_COUNT = "embeddedCount";
    /** scene-group marker (isActivitysSet) */
    public static final String IS_ACTIVITYS_SET = "isActivitysSet";
    /** child process instance id (parent context._subProcessInstId, present when RUNNING) */
    public static final String CHILD_INST_ID = "childInstId";
}
