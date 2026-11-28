package net.ooder.domain.spi.flow;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址 + 去 A 类型）：**流程产物生成的载体快照** —— 供
 * {@link net.ooder.domain.spi.finance.FinanceArtifactPort} 之类"按产出声明生成产物"的端口使用。
 *
 * <h3>为什么需要它</h3>
 * <p>原 {@code FinanceArtifactPort.writeIfDeclared(ProcessInstance, ProcessDefinition, String, String)}
 * 直接引用 A 基线类型（{@code net.ooder.scene.flow.instance.ProcessInstance} /
 * {@code ...definition.ProcessDefinition}）⇒ 契约无法迁出 scene-engine。
 * 本类把实现方真正消费的那几个维度**扁平化成 JDK 类型**，使契约零依赖成立。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li>{@link #context()} 是**活引用**（直接指向流程实例上下文 Map），实现方可写回判定键；</li>
 *   <li>{@link #declaredOutputs()} 为**当前活动**声明的产出名列表，实现方据此判定适用性；</li>
 *   <li>其余字段为纯快照，实现方不再需要触碰 A 类型。</li>
 * </ul>
 */
public final class FlowArtifactContext {

    private final String definitionId;
    private final String instanceId;
    private final String currentActivityId;
    private final List<String> declaredOutputs;
    private final List<ActivityStatusEntry> activities;
    private final Map<String, Object> context;
    private final Map<String, Object> businessData;

    private FlowArtifactContext(String definitionId, String instanceId, String currentActivityId,
                                List<String> declaredOutputs, List<ActivityStatusEntry> activities,
                                Map<String, Object> context, Map<String, Object> businessData) {
        this.definitionId = definitionId;
        this.instanceId = instanceId;
        this.currentActivityId = currentActivityId;
        this.declaredOutputs = declaredOutputs == null
                ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(declaredOutputs));
        this.activities = activities == null
                ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(activities));
        this.context = context == null ? new LinkedHashMap<>() : context;
        this.businessData = businessData == null ? Collections.emptyMap() : businessData;
    }

    /** 流程定义 id（可空）。 */
    public String definitionId() {
        return definitionId;
    }

    /** 流程实例 id（可空）。 */
    public String instanceId() {
        return instanceId;
    }

    /** 当前（暂停）活动 id（可空）。 */
    public String currentActivityId() {
        return currentActivityId;
    }

    /** **当前活动**声明的产出名列表（判定"本端口是否适用"的依据）。 */
    public List<String> declaredOutputs() {
        return declaredOutputs;
    }

    /** 是否声明了某产出（便捷判定，等价 {@code declaredOutputs().contains(name)}）。 */
    public boolean declares(String outputName) {
        return outputName != null && declaredOutputs.contains(outputName);
    }

    /** 全部活动的 {@code {activityId, status}} 快照（生成"活动执行清单"用）。 */
    public List<ActivityStatusEntry> activities() {
        return activities;
    }

    /** 流程实例上下文**活引用**（实现方可写回判定键，如回填产物路径）。 */
    public Map<String, Object> context() {
        return context;
    }

    /**
     * ★ 2026-10-09：**会话侧业务数据快照**（活引用，可为空 Map）。
     *
     * <p>由宿主从会话上下文（{@code ChatContext.getVariables()}）**原样透传**，宿主不解释任何业务键；
     * 具体读哪些键、如何呈现，完全由产物端口实现方（业务侧）决定。用于让「审计报告」等产物能够
     * **针对当前业务数据（当前报告）**出具内容，而非仅罗列流程活动。</p>
     */
    public Map<String, Object> businessData() {
        return businessData;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** {@code {activityId, status}} 快照条目。 */
    public static final class ActivityStatusEntry {
        private final String activityId;
        private final String status;

        public ActivityStatusEntry(String activityId, String status) {
            this.activityId = activityId;
            this.status = status;
        }

        public String activityId() {
            return activityId;
        }

        public String status() {
            return status;
        }
    }

    /** 流式构造器（调用方在宿主侧把 A 类型拍平）。 */
    public static final class Builder {
        private String definitionId;
        private String instanceId;
        private String currentActivityId;
        private List<String> declaredOutputs;
        private List<ActivityStatusEntry> activities;
        private Map<String, Object> context;
        private Map<String, Object> businessData;

        public Builder definitionId(String v) {
            this.definitionId = v;
            return this;
        }

        public Builder instanceId(String v) {
            this.instanceId = v;
            return this;
        }

        public Builder currentActivityId(String v) {
            this.currentActivityId = v;
            return this;
        }

        public Builder declaredOutputs(List<String> v) {
            this.declaredOutputs = v;
            return this;
        }

        public Builder activities(List<ActivityStatusEntry> v) {
            this.activities = v;
            return this;
        }

        /** 传入流程实例上下文的**活引用**（允许实现方写回）。 */
        public Builder context(Map<String, Object> v) {
            this.context = v;
            return this;
        }

        /** ★ 2026-10-09：传入会话侧业务数据快照（原样透传，宿主不解释业务键）。 */
        public Builder businessData(Map<String, Object> v) {
            this.businessData = v;
            return this;
        }

        public FlowArtifactContext build() {
            return new FlowArtifactContext(definitionId, instanceId, currentActivityId,
                    declaredOutputs, activities, context, businessData);
        }
    }
}
