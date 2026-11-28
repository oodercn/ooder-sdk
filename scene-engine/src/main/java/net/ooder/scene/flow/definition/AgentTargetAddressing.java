package net.ooder.scene.flow.definition;

import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-11（S1/G1 定义层对齐）：**活动寻址声明 → resolve 寻址键** 的确定性映射。
 *
 * <p>对齐 {@code docs/workflow-concept-alignment.md} §8.5-G1 / §8.10：LLMAgent/TaskAgent 定义期可声明
 * {@code role} / {@code domain}，映射为执行体解析（{@code ExecutionTargetResolver}）所用的寻址键，
 * 替代此前"仅靠 skillId/capability mention 匹配名册"的隐式口径。</p>
 *
 * <h3>声明位置（兼容两种写法）</h3>
 * <ul>
 *   <li>首选 {@code config.agentTarget} 对象：{@code {capability?, role?, domain?}}（对齐 §8.10；本阶段
 *       <b>不含</b> {@code mode}，该字段属 S2/G2）；</li>
 *   <li>扁平 {@code config.role} / {@code config.domain}。</li>
 * </ul>
 *
 * <h3>映射规则（{@code domain}=命名空间，{@code role}=能力段）</h3>
 * <ol>
 *   <li>{@code capabilityId}（config）→ 显式优先（存量零回归）；</li>
 *   <li>{@code capabilityRefs[0]} → 显式；</li>
 *   <li>{@code agentTarget.capability} → 显式；</li>
 *   <li>{@code domain} + {@code role} ⇒ {@code "{domain}.{role}"}（agentId 形态，直接命中名册
 *       {@code SC_AGENT}/agents.yaml，如 {@code fin} + {@code bank-statement} ⇒ {@code fin.bank-statement}）；</li>
 *   <li>仅 {@code role} ⇒ {@code role}（能力段后缀匹配）；</li>
 *   <li>仅 {@code domain} ⇒ {@code domain}（弱寻址，见校验器告警）。</li>
 * </ol>
 *
 * <p>返回 {@code null} 表示未声明任何寻址键。</p>
 */
public final class AgentTargetAddressing {

    /** 嵌套寻址声明键（§8.10）。 */
    public static final String KEY_AGENT_TARGET = "agentTarget";
    public static final String KEY_CAPABILITY = "capability";
    public static final String KEY_ROLE = "role";
    public static final String KEY_DOMAIN = "domain";
    public static final String KEY_MODE = "mode";
    public static final String KEY_TASK_MODE = "taskMode";
    public static final String KEY_SCENE_REF = "sceneRef";
    /** ★ S4-b: legacy HARNESS 配置键（{@code config.harness{orchestration,agents,...}}）。 */
    public static final String KEY_HARNESS = "harness";

    private AgentTargetAddressing() {}

    /**
     * ★ S2/G2(2026-10-11): 寻址模式（§8.10②）—— 优先级 {@code FORCED > DYNAMIC > LOCAL}。
     * <ul>
     *   <li>{@code FORCED}：定义期显式指定 agentId/nodeId ⇒ 跳过动态解析，直接派发；目标缺失/不可达 **显式失败**；</li>
     *   <li>{@code DYNAMIC}：按 capability/role/domain 经中心/目录解析；未命中回落本地；</li>
     *   <li>{@code LOCAL}：强制本地执行器。</li>
     * </ul>
     */
    public enum Mode {
        FORCED, DYNAMIC, LOCAL;

        public static Mode fromCode(String code) {
            if (code == null) return null;
            for (Mode m : values()) {
                if (m.name().equalsIgnoreCase(code.trim())) return m;
            }
            return null;
        }
    }

    /**
     * 寻址决策（纯函数）—— 决定"本地 / 用静态目标 / 走中心解析 / 显式失败"。
     */
    public static final class ModeDecision {
        private final Mode mode;
        private final boolean localOnly;
        private final boolean centerResolve;
        private final String failureReason;

        ModeDecision(Mode mode, boolean localOnly, boolean centerResolve, String failureReason) {
            this.mode = mode;
            this.localOnly = localOnly;
            this.centerResolve = centerResolve;
            this.failureReason = failureReason;
        }

        public Mode getMode() { return mode; }
        /** true ⇒ 强制本地执行（不得走远端）。 */
        public boolean isLocalOnly() { return localOnly; }
        /** true ⇒ 允许经中心/目录解析执行体。 */
        public boolean isCenterResolve() { return centerResolve; }
        /** 非空 ⇒ 显式失败原因（不静默回退）。 */
        public String getFailureReason() { return failureReason; }
    }

    /**
     * 计算寻址决策。
     *
     * @param mode            声明的寻址模式（可空 ⇒ 存量口径 = DYNAMIC 语义）
     * @param declaredRemote  活动是否声明远端（taskExecutionMode=REMOTE / REMOTE_MACHINE performer）
     * @param hasStaticTarget 是否已有静态目标（remoteAgent 非空）
     */
    public static ModeDecision decide(Mode mode, boolean declaredRemote, boolean hasStaticTarget) {
        if (mode == Mode.LOCAL) {
            return new ModeDecision(mode, true, false, null);
        }
        if (mode == Mode.FORCED) {
            if (hasStaticTarget) {
                return new ModeDecision(mode, false, false, null);
            }
            return new ModeDecision(mode, false, false,
                    "FORCED 声明但未提供 agentId(remoteAgent)/nodeId —— 不静默回退");
        }
        // DYNAMIC 或未声明（存量口径）
        boolean center = declaredRemote && !hasStaticTarget;
        return new ModeDecision(mode, false, center, null);
    }

    /** 读取 {@code role}（agentTarget.role 优先，其次扁平 role）。 */
    public static String role(Map<String, Object> config) {
        return nested(config, KEY_ROLE);
    }

    /** 读取 {@code domain}（agentTarget.domain 优先，其次扁平 domain）。 */
    public static String domain(Map<String, Object> config) {
        return nested(config, KEY_DOMAIN);
    }

    /** 读取 {@code agentTarget.capability}（仅嵌套形态；扁平 capabilityId/capabilityRefs 由 {@link #resolveKey} 处理）。 */
    public static String explicitTargetCapability(Map<String, Object> config) {
        Object target = config == null ? null : config.get(KEY_AGENT_TARGET);
        if (target instanceof Map) {
            return str(((Map<?, ?>) target).get(KEY_CAPABILITY));
        }
        return null;
    }

    /**
     * 读取 {@code agentTarget.mode}（仅嵌套形态，避免与流程内其它扁平 {@code mode} 语义冲突）。
     *
     * @return 声明的模式；未声明/未知 → {@code null}（存量口径）
     */
    public static Mode mode(Map<String, Object> config) {
        return Mode.fromCode(nestedOnly(config, KEY_MODE));
    }

    /** 读取 {@code agentTarget.taskMode}（仅嵌套形态）：SINGLE / MULTI_SEQUENTIAL / MULTI_PARALLEL。 */
    public static String taskMode(Map<String, Object> config) {
        return nestedOnly(config, KEY_TASK_MODE);
    }

    /**
     * ★ S4-a(2026-10-11): Scene 引用（{@code agentTarget.sceneRef}）—— 对齐北向 §2.1.1
     * {@code scenes[]{sceneGroupId, sceneId}} 与 §8.13（Scene 仅 LLM_AGENT 承载，实例化 → SCENE-GROUP）。
     *
     * @return SceneRef（字段可空，供校验器判定完整性）；未声明 → {@code null}
     */
    public static SceneRef sceneRef(Map<String, Object> config) {
        if (config == null) {
            return null;
        }
        Object target = config.get(KEY_AGENT_TARGET);
        if (!(target instanceof Map)) {
            return null;
        }
        Object sr = ((Map<?, ?>) target).get(KEY_SCENE_REF);
        if (sr instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) sr;
            return new SceneRef(str(m.get("sceneGroupId")), str(m.get("sceneId")));
        }
        return null;
    }

    /** Scene 引用（北向 §2.1.1：{@code sceneGroupId} + {@code sceneId} 均必填）。 */
    public static final class SceneRef {
        private final String sceneGroupId;
        private final String sceneId;

        public SceneRef(String sceneGroupId, String sceneId) {
            this.sceneGroupId = sceneGroupId == null ? null : sceneGroupId.trim();
            this.sceneId = sceneId == null ? null : sceneId.trim();
        }

        public String getSceneGroupId() { return sceneGroupId; }
        public String getSceneId() { return sceneId; }

        /** 结构完整（两字段均非空）。 */
        public boolean isComplete() {
            return !isBlank(sceneGroupId) && !isBlank(sceneId);
        }

        @Override
        public String toString() {
            return sceneGroupId + "/" + sceneId;
        }
    }

    /**
     * ★ S4-b(2026-10-11): HARNESS SE 绑定来源（归一）。
     * <ul>
     *   <li>{@code EXPLICIT} — 规范表达：{@code agentTarget.sceneRef}；</li>
     *   <li>{@code LEGACY_HARNESS} — 旧式 {@code config.harness}（待归一为 sceneRef）；</li>
     *   <li>{@code NONE} — 未绑定。</li>
     * </ul>
     */
    public enum BindingSource { EXPLICIT, LEGACY_HARNESS, NONE }

    /** HARNESS 归一结果：SE 绑定（{@code sceneRef}）及其来源。 */
    public static final class HarnessBinding {
        private final SceneRef sceneRef;
        private final BindingSource source;

        HarnessBinding(SceneRef sceneRef, BindingSource source) {
            this.sceneRef = sceneRef;
            this.source = source;
        }

        public SceneRef getSceneRef() { return sceneRef; }
        public BindingSource getSource() { return source; }
    }

    /**
     * ★ S4-b(2026-10-11): **HARNESS 归一** —— 把 {@code llmMode=HARNESS} 的 SE 绑定统一到
     * {@code agentTarget.sceneRef} 表达（与 RAD 同构）：显式 sceneRef 优先；否则读旧式
     * {@code config.harness.sceneGroupId/sceneId}（若声明）。SE id **由声明提供，不硬编码**（分层约束：
     * 业务 SE 常量属 B 侧，运行层不持有）。
     */
    public static HarnessBinding harnessBinding(Map<String, Object> config) {
        SceneRef explicit = sceneRef(config);
        if (explicit != null) {
            return new HarnessBinding(explicit, BindingSource.EXPLICIT);
        }
        Object h = config == null ? null : config.get(KEY_HARNESS);
        if (h instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) h;
            SceneRef legacy = new SceneRef(str(m.get("sceneGroupId")), str(m.get("sceneId")));
            return new HarnessBinding(legacy, BindingSource.LEGACY_HARNESS);
        }
        return new HarnessBinding(null, BindingSource.NONE);
    }

    /**
     * 计算 resolve 寻址键（见类注释优先级）。
     *
     * @param config         活动 config
     * @param capabilityRefs 活动能力引用列表（可为空）
     * @return 寻址键；未声明任何键 → {@code null}
     */
    public static String resolveKey(Map<String, Object> config, List<String> capabilityRefs) {
        String explicit = str(config == null ? null : config.get("capabilityId"));
        if (isBlank(explicit) && capabilityRefs != null) {
            for (String ref : capabilityRefs) {
                if (!isBlank(ref)) {
                    explicit = ref;
                    break;
                }
            }
        }
        if (isBlank(explicit)) {
            explicit = explicitTargetCapability(config);
        }
        if (!isBlank(explicit)) {
            return explicit.trim();
        }

        String role = role(config);
        String domain = domain(config);
        boolean hasRole = !isBlank(role);
        boolean hasDomain = !isBlank(domain);
        if (hasRole && hasDomain) {
            return domain.trim() + "." + role.trim();
        }
        if (hasRole) {
            return role.trim();
        }
        if (hasDomain) {
            return domain.trim();
        }
        return null;
    }

    /**
     * agentId 形态判定 —— 形如 {@code namespace.segment}（小写命名空间 + 段，允许 {@code . _ -}）。
     *
     * <p>用于解析侧决定将该键作 agentId（mention 精确命中）还是 sceneId 匹配。</p>
     */
    public static boolean isAgentIdKey(String key) {
        if (isBlank(key)) {
            return false;
        }
        return key.trim().matches("^[a-z][a-z0-9]*\\.[a-z0-9][a-z0-9._-]*$");
    }

    private static String nested(Map<String, Object> config, String key) {
        if (config == null) {
            return null;
        }
        Object target = config.get(KEY_AGENT_TARGET);
        if (target instanceof Map) {
            String v = str(((Map<?, ?>) target).get(key));
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        return str(config.get(key));
    }

    /** 仅从 {@code agentTarget} 嵌套对象读取（不回退扁平键，避免语义冲突）。 */
    private static String nestedOnly(Map<String, Object> config, String key) {
        if (config == null) {
            return null;
        }
        Object target = config.get(KEY_AGENT_TARGET);
        if (target instanceof Map) {
            String v = str(((Map<?, ?>) target).get(key));
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
