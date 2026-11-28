package net.ooder.domain.spi.flow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程定义只读视图（JDK-only，B/C 层契约）。
 *
 * <p>为什么需要它：{@code ooder-domain-spi} 不能依赖 {@code ooder-domain-form}（否则 B↔SPI 循环），
 * 也不能依赖 {@code scene-engine}（A 层实现）。本类把 v1 定义的核心字段与 {@code extensions}
 * 扁平化为 JDK 类型，供 C 层消费者（设计器、生成器、只读验证面）使用。</p>
 *
 * <p>与 {@link FlowArtifactContext} 同范式：契约留 JDK 类型，A/B 实现通过适配器接入。</p>
 */
public final class ProcessDefinitionView {

    private final String apiVersion;
    private final String processId;
    /** 定义所属工程；表单引用（{@code formRef}）在该工程作用域内解析。 */
    private final String projectId;
    private final String name;
    private final String description;
    private final String version;
    private final String classification;
    private final String workMode;
    private final String formRef;
    private final String formVersion;
    private final String startActivityId;
    private final List<ActivityView> activities;
    private final List<TransitionView> transitions;
    private final Map<String, Object> extensions;

    public ProcessDefinitionView(String apiVersion, String processId, String projectId,
                                 String name, String description,
                                 String version, String classification, String workMode,
                                 String formRef, String formVersion, String startActivityId,
                                 List<ActivityView> activities, List<TransitionView> transitions,
                                 Map<String, Object> extensions) {
        this.apiVersion = apiVersion;
        this.processId = processId;
        this.projectId = projectId;
        this.name = name;
        this.description = description;
        this.version = version;
        this.classification = classification;
        this.workMode = workMode;
        this.formRef = formRef;
        this.formVersion = formVersion;
        this.startActivityId = startActivityId;
        this.activities = activities == null
                ? Collections.<ActivityView>emptyList()
                : Collections.unmodifiableList(new ArrayList<ActivityView>(activities));
        this.transitions = transitions == null
                ? Collections.<TransitionView>emptyList()
                : Collections.unmodifiableList(new ArrayList<TransitionView>(transitions));
        this.extensions = extensions == null
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(extensions));
    }

    public String getApiVersion() { return apiVersion; }
    public String getProcessId() { return processId; }
    public String getProjectId() { return projectId; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getVersion() { return version; }
    public String getClassification() { return classification; }
    public String getWorkMode() { return workMode; }
    public String getFormRef() { return formRef; }
    public String getFormVersion() { return formVersion; }
    public String getStartActivityId() { return startActivityId; }
    public List<ActivityView> getActivities() { return activities; }
    public List<TransitionView> getTransitions() { return transitions; }
    public Map<String, Object> getExtensions() { return extensions; }

    public ActivityView findActivity(String activityId) {
        if (activityId == null) {
            return null;
        }
        for (ActivityView a : activities) {
            if (activityId.equals(a.getActivityId())) {
                return a;
            }
        }
        return null;
    }

    public TransitionView findTransition(String transitionId) {
        if (transitionId == null) {
            return null;
        }
        for (TransitionView t : transitions) {
            if (transitionId.equals(t.getTransitionId())) {
                return t;
            }
        }
        return null;
    }

    /** 活动只读视图。 */
    public static final class ActivityView {
        private final String activityId;
        private final String activityDefId;
        private final String displayName;
        private final String description;
        private final String type;
        private final Integer order;
        private final String humanMode;
        private final String skillId;
        private final String formRef;
        private final String formVersion;
        private final String performerExpr;
        private final List<String> requiredInputs;
        private final List<String> producedOutputs;
        private final String noMatchPolicy;
        private final String splitMode;
        private final String joinMode;
        private final Map<String, Object> extensions;

        public ActivityView(String activityId, String activityDefId, String displayName, String description,
                            String type, Integer order, String humanMode, String skillId,
                            String formRef, String formVersion, String performerExpr,
                            List<String> requiredInputs, List<String> producedOutputs,
                            String noMatchPolicy, String splitMode, String joinMode,
                            Map<String, Object> extensions) {
            this.activityId = activityId;
            this.activityDefId = activityDefId;
            this.displayName = displayName;
            this.description = description;
            this.type = type;
            this.order = order;
            this.humanMode = humanMode;
            this.skillId = skillId;
            this.formRef = formRef;
            this.formVersion = formVersion;
            this.performerExpr = performerExpr;
            this.requiredInputs = requiredInputs == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(requiredInputs));
            this.producedOutputs = producedOutputs == null
                    ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(producedOutputs));
            this.noMatchPolicy = noMatchPolicy;
            this.splitMode = splitMode;
            this.joinMode = joinMode;
            this.extensions = extensions == null
                    ? Collections.<String, Object>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(extensions));
        }

        public String getActivityId() { return activityId; }
        public String getActivityDefId() { return activityDefId; }
        public String getDisplayName() { return displayName; }
        public String getDescription() { return description; }
        public String getType() { return type; }
        public Integer getOrder() { return order; }
        public String getHumanMode() { return humanMode; }
        public String getSkillId() { return skillId; }
        public String getFormRef() { return formRef; }
        public String getFormVersion() { return formVersion; }
        public String getPerformerExpr() { return performerExpr; }
        public List<String> getRequiredInputs() { return requiredInputs; }
        public List<String> getProducedOutputs() { return producedOutputs; }
        public String getNoMatchPolicy() { return noMatchPolicy; }
        public String getSplitMode() { return splitMode; }
        public String getJoinMode() { return joinMode; }
        public Map<String, Object> getExtensions() { return extensions; }
    }

    /** 路由只读视图。 */
    public static final class TransitionView {
        private final String transitionId;
        private final String sourceId;
        private final String targetId;
        private final String condition;
        private final String direction;
        private final Integer priority;
        private final String label;
        private final Map<String, Object> extensions;

        public TransitionView(String transitionId, String sourceId, String targetId, String condition,
                              String direction, Integer priority, String label,
                              Map<String, Object> extensions) {
            this.transitionId = transitionId;
            this.sourceId = sourceId;
            this.targetId = targetId;
            this.condition = condition;
            this.direction = direction;
            this.priority = priority;
            this.label = label;
            this.extensions = extensions == null
                    ? Collections.<String, Object>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(extensions));
        }

        public String getTransitionId() { return transitionId; }
        public String getSourceId() { return sourceId; }
        public String getTargetId() { return targetId; }
        public String getCondition() { return condition; }
        public String getDirection() { return direction; }
        public Integer getPriority() { return priority; }
        public String getLabel() { return label; }
        public Map<String, Object> getExtensions() { return extensions; }
    }
}
