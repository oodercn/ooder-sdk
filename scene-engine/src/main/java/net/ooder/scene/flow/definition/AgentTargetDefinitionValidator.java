package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.enums.ActivityType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-11（S1/G1 定义层对齐）：**活动寻址声明校验器**（纯函数，无副作用）。
 *
 * <p>校验 LLMAgent/TaskAgent 在 {@code config} 中声明的 {@code role}/{@code domain}（及
 * {@code agentTarget}）是否**结构良好、语义自洽**。对齐 {@code docs/workflow-concept-alignment.md}
 * §8.5-G1：本阶段只做"定义期可校验"（独立校验器 + 单测），**不接入生产保存/部署链路**（S2 再接入）。</p>
 *
 * <h3>规则</h3>
 * <ul>
 *   <li>{@code AT-TOKEN}: role/domain 非法 token（须小写，形如 {@code [a-z][a-z0-9._-]*}）→ ERROR；</li>
 *   <li>{@code AT-DOMAIN-ONLY}: 仅声明 domain 未声明 role → WARN（弱寻址，无法精确定位名册）；</li>
 *   <li>{@code AT-REDUNDANT}: 同时声明显式 capability（capabilityId/capabilityRefs/agentTarget.capability）
 *       与 role/domain → WARN（显式优先，role/domain 被忽略）；</li>
 *   <li>{@code AT-TYPE}: role/domain 出现在非 LLM_AGENT/TASK 活动上 → WARN（寻址声明仅对执行型活动有意义）。</li>
 * </ul>
 */
public final class AgentTargetDefinitionValidator {

    /** 严重级。 */
    public enum Severity { ERROR, WARN }

    /** 校验问题。 */
    public static final class Issue {
        private final Severity severity;
        private final String code;
        private final String activityId;
        private final String message;

        Issue(Severity severity, String code, String activityId, String message) {
            this.severity = severity;
            this.code = code;
            this.activityId = activityId;
            this.message = message;
        }

        public Severity getSeverity() { return severity; }
        public String getCode() { return code; }
        public String getActivityId() { return activityId; }
        public String getMessage() { return message; }

        @Override
        public String toString() {
            return "[" + severity + "/" + code + "] " + activityId + ": " + message;
        }
    }

    private static final String TOKEN_PATTERN = "^[a-z][a-z0-9._-]*$";

    private AgentTargetDefinitionValidator() {}

    /** 校验单个活动定义。 */
    public static List<Issue> validate(ActivityDefinition actDef) {
        if (actDef == null) {
            return Collections.emptyList();
        }
        List<Issue> issues = new ArrayList<>();
        Map<String, Object> config = actDef.getConfig();
        String activityId = actDef.getActivityId();

        // ===== S1/G1: role/domain 寻址声明 =====
        String role = AgentTargetAddressing.role(config);
        String domain = AgentTargetAddressing.domain(config);
        boolean hasRole = notBlank(role);
        boolean hasDomain = notBlank(domain);
        if (hasRole || hasDomain) {
            // AT-TYPE：寻址声明仅对执行型活动有意义
            ActivityType type = actDef.getType();
            if (type != ActivityType.LLM_AGENT && type != ActivityType.TASK) {
                issues.add(new Issue(Severity.WARN, "AT-TYPE", activityId,
                        "role/domain 声明于非 LLM_AGENT/TASK 活动（type=" + type + "），不参与执行体寻址"));
            }
            // AT-TOKEN：token 合法性
            if (hasRole && !role.trim().matches(TOKEN_PATTERN)) {
                issues.add(new Issue(Severity.ERROR, "AT-TOKEN", activityId,
                        "role 非法 token（须小写 [a-z][a-z0-9._-]*）: " + role));
            }
            if (hasDomain && !domain.trim().matches(TOKEN_PATTERN)) {
                issues.add(new Issue(Severity.ERROR, "AT-TOKEN", activityId,
                        "domain 非法 token（须小写 [a-z][a-z0-9._-]*）: " + domain));
            }
            // AT-DOMAIN-ONLY：仅 domain ⇒ 弱寻址
            if (hasDomain && !hasRole) {
                issues.add(new Issue(Severity.WARN, "AT-DOMAIN-ONLY", activityId,
                        "仅声明 domain 未声明 role：无法形成 {domain}.{role} 精确 agentId，解析易未命中"));
            }
            // AT-REDUNDANT：显式 capability 与 role/domain 并存 ⇒ 显式优先
            if (hasExplicitCapability(config, actDef.getCapabilityRefs())) {
                issues.add(new Issue(Severity.WARN, "AT-REDUNDANT", activityId,
                        "同时声明显式 capability 与 role/domain：寻址按显式 capability 优先，role/domain 被忽略"));
            }
        }

        // ===== S2/G2: agentTarget.mode / taskMode 选择契约 =====
        Map<String, Object> target = asMap(config == null ? null : config.get(AgentTargetAddressing.KEY_AGENT_TARGET));
        String modeRaw = str(target.get(AgentTargetAddressing.KEY_MODE));
        AgentTargetAddressing.Mode mode = AgentTargetAddressing.Mode.fromCode(modeRaw);
        if (notBlank(modeRaw) && mode == null) {
            issues.add(new Issue(Severity.ERROR, "AT-MODE", activityId,
                    "agentTarget.mode 非法（须 FORCED/DYNAMIC/LOCAL）: " + modeRaw));
        }
        String taskModeRaw = str(target.get(AgentTargetAddressing.KEY_TASK_MODE));
        if (notBlank(taskModeRaw) && !TASK_MODES.contains(taskModeRaw.trim().toUpperCase())) {
            issues.add(new Issue(Severity.ERROR, "AT-TASKMODE", activityId,
                    "agentTarget.taskMode 非法（须 SINGLE/MULTI_SEQUENTIAL/MULTI_PARALLEL）: " + taskModeRaw));
        }
        // AT-FORCED-NO-TARGET：FORCED 要求显式目标（扁平 remoteAgent 或 agentTarget.agentId/nodeId）
        if (mode == AgentTargetAddressing.Mode.FORCED && !hasExplicitTarget(config, target)) {
            issues.add(new Issue(Severity.ERROR, "AT-FORCED-NO-TARGET", activityId,
                    "agentTarget.mode=FORCED 但未提供 agentId（remoteAgent/agentTarget.agentId）—— 运行期将显式失败"));
        }

        // ===== S4-a: Scene 引用（Scene 仅 LLM_AGENT 承载，实例化 → SCENE-GROUP；对齐 §8.13） =====
        AgentTargetAddressing.SceneRef sceneRef = AgentTargetAddressing.sceneRef(config);
        if (sceneRef != null) {
            if (!sceneRef.isComplete()) {
                issues.add(new Issue(Severity.ERROR, "AT-SCENE-INCOMPLETE", activityId,
                        "sceneRef 不完整：sceneGroupId/sceneId 均必填（北向 §2.1.1）: " + sceneRef));
            }
            if (actDef.getType() != ActivityType.LLM_AGENT) {
                issues.add(new Issue(Severity.ERROR, "AT-SCENE-TYPE", activityId,
                        "sceneRef 仅 LLM_AGENT 承载（Scene 属 LLM 调度型活动）: type=" + actDef.getType()));
            }
        }
        // S4-b: HARNESS 归一为"绑定特定 SE"（与 RAD 同构）—— 来源 NONE/LEGACY 分别提示
        if (actDef.getLlmMode() == ActivityDefinition.LlmMode.HARNESS) {
            AgentTargetAddressing.HarnessBinding hb = AgentTargetAddressing.harnessBinding(config);
            if (hb.getSource() == AgentTargetAddressing.BindingSource.NONE) {
                issues.add(new Issue(Severity.WARN, "AT-HARNESS-NO-SE", activityId,
                        "llmMode=HARNESS 未绑定 SE：建议声明 agentTarget.sceneRef（HARNESS 归一为 SE 绑定）"));
            } else if (hb.getSource() == AgentTargetAddressing.BindingSource.LEGACY_HARNESS) {
                issues.add(new Issue(Severity.WARN, "AT-HARNESS-LEGACY", activityId,
                        "HARNESS 使用旧式 config.harness，需归一为 agentTarget.sceneRef（agents/orchestration 应转为 SE 配置）"));
            }
        }

        return issues;
    }

    private static final java.util.Set<String> TASK_MODES =
            new java.util.HashSet<>(java.util.Arrays.asList("SINGLE", "MULTI_SEQUENTIAL", "MULTI_PARALLEL"));

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return (o instanceof Map) ? (Map<String, Object>) o : Collections.emptyMap();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** 是否声明了显式寻址目标（扁平 remoteAgent 或 agentTarget.agentId/nodeId）。 */
    private static boolean hasExplicitTarget(Map<String, Object> config, Map<String, Object> target) {
        if (notBlank(str(config == null ? null : config.get("remoteAgent")))) {
            return true;
        }
        return notBlank(str(target.get("agentId"))) || notBlank(str(target.get("nodeId")));
    }

    /** 校验流程定义下的全部活动（含内嵌活动）。 */
    public static List<Issue> validate(ProcessDefinition def) {
        List<Issue> all = new ArrayList<>();
        if (def == null || def.getAllActivities() == null) {
            return all;
        }
        for (ActivityDefinition actDef : def.getAllActivities()) {
            all.addAll(validate(actDef));
        }
        return all;
    }

    /** 是否含 ERROR 级问题。 */
    public static boolean hasErrors(List<Issue> issues) {
        if (issues == null) {
            return false;
        }
        for (Issue i : issues) {
            if (i.getSeverity() == Severity.ERROR) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasExplicitCapability(Map<String, Object> config, List<String> capabilityRefs) {
        if (config != null && notBlank(String.valueOf(config.getOrDefault("capabilityId", "")))) {
            return true;
        }
        if (capabilityRefs != null) {
            for (String ref : capabilityRefs) {
                if (notBlank(ref)) {
                    return true;
                }
            }
        }
        return notBlank(AgentTargetAddressing.explicitTargetCapability(config));
    }

    private static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
