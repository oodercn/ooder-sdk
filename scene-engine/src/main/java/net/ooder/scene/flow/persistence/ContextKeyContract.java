package net.ooder.scene.flow.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ★ 2026-10-11（S2/G4）：**执行体扁平上下文键契约**（先契约化，纯函数）。
 *
 * <p>对齐 {@code docs/workflow-concept-alignment.md} §8.4/§8.5-G4：执行派发/事件/状态子系统此前
 * 由执行体**直接 {@code instance.getContext().putAll(...)}** 写入一批 {@code _x} 键（见 §8.8-G4 清单），
 * 属"越权直写"。本类先固化为**键白名单 + 命名规范 + 影子比对**，供观测/告警；
 * **不改变任何写入行为**（收口替换属后续渐进项）。</p>
 *
 * <h3>契约范围</h3>
 * <p>仅覆盖"派发元数据 / 远端任务 / 远端结果 / 事件生命周期 / 状态 / 运行时句柄"六类**保留键**；
 * 业务键（无保留前缀）不受约束。</p>
 */
public final class ContextKeyContract {

    /** 键分类。 */
    public enum Category {
        /** 派发寻址元数据。 */
        DISPATCH,
        /** 远端任务标识（提交侧）。 */
        REMOTE_TASK,
        /** 远端结果/错误（回填侧）。 */
        REMOTE_RESULT,
        /** AGENT_EVENT 生命周期。 */
        EVENT,
        /** 执行状态。 */
        STATUS,
        /** 运行时句柄（快照层按类型剔除）。 */
        RUNTIME_HANDLE,
        /** 保留前缀但不在白名单 —— 疑似越权/拼写漂移。 */
        UNKNOWN_RESERVED,
        /** 业务/其它键（不受契约约束）。 */
        BUSINESS
    }

    /** 越权/漂移问题。 */
    public static final class Violation {
        private final String key;
        private final Category category;
        private final String code;
        private final String message;

        Violation(String key, Category category, String code, String message) {
            this.key = key;
            this.category = category;
            this.code = code;
            this.message = message;
        }

        public String getKey() { return key; }
        public Category getCategory() { return category; }
        public String getCode() { return code; }
        public String getMessage() { return message; }

        @Override
        public String toString() { return "[" + code + "] " + key + ": " + message; }
    }

    /** 白名单：精确键 → 分类。 */
    private static final Map<String, Category> WHITELIST = new LinkedHashMap<>();
    static {
        WHITELIST.put("_executionTargetSource", Category.DISPATCH);
        WHITELIST.put("_executionTargetNodeId", Category.DISPATCH);
        WHITELIST.put("_dispatchBaseUrl", Category.DISPATCH);
        WHITELIST.put("_remoteAgentTaskId", Category.REMOTE_TASK);
        WHITELIST.put("_remoteAgentSubmittedAt", Category.REMOTE_TASK);
        WHITELIST.put("_remoteAgentResult", Category.REMOTE_RESULT);
        WHITELIST.put("_remoteAgentError", Category.REMOTE_RESULT);
        WHITELIST.put("_eventSelfLive", Category.EVENT);
        WHITELIST.put("_eventPauseMode", Category.EVENT);
        WHITELIST.put("_eventMode", Category.EVENT);
        WHITELIST.put("_eventMergeMode", Category.EVENT);
        WHITELIST.put("_expectedEventType", Category.EVENT);
        WHITELIST.put("_routeToActivityId", Category.EVENT);
        WHITELIST.put("eventReceived", Category.EVENT);   // 遗留无前缀（AgentEventBridge 契约）
        WHITELIST.put("eventSkipped", Category.EVENT);    // 遗留无前缀
        WHITELIST.put("executionStatus", Category.STATUS);
        WHITELIST.put("_llmDelegate", Category.RUNTIME_HANDLE);
    }

    /** 保留键前缀（命中即必须属白名单）。 */
    private static final String[] RESERVED_PREFIXES = {
            "_executionTarget", "_dispatch", "_remoteAgent", "_event"
    };

    private ContextKeyContract() {}

    /** 键分类：白名单命中 → 其分类；否则命中保留前缀 → {@link Category#UNKNOWN_RESERVED}；否则业务键。 */
    public static Category categoryOf(String key) {
        if (key == null || key.isEmpty()) {
            return Category.BUSINESS;
        }
        Category known = WHITELIST.get(key);
        if (known != null) {
            return known;
        }
        for (String p : RESERVED_PREFIXES) {
            if (key.startsWith(p)) {
                return Category.UNKNOWN_RESERVED;
            }
        }
        return Category.BUSINESS;
    }

    /** 是否属契约白名单。 */
    public static boolean isContracted(String key) {
        return WHITELIST.containsKey(key);
    }

    /** 是否为保留前缀的键（含未登记）。 */
    public static boolean isReserved(String key) {
        return categoryOf(key) == Category.UNKNOWN_RESERVED || WHITELIST.containsKey(key);
    }

    /** 校验一批键：登记"保留前缀但未登记"的漂移键。 */
    public static List<Violation> validate(Collection<String> keys) {
        List<Violation> out = new ArrayList<>();
        if (keys == null) {
            return out;
        }
        for (String k : keys) {
            if (categoryOf(k) == Category.UNKNOWN_RESERVED) {
                out.add(new Violation(k, Category.UNKNOWN_RESERVED, "CTX-UNKNOWN-RESERVED",
                        "保留前缀键未在契约白名单登记（疑似越权直写或命名漂移）"));
            }
        }
        return out;
    }

    /**
     * 影子比对（只观测，不改写）：在 {@code before} → {@code after} 之间**新增/变更**的保留键，
     * 按分类归集并登记漂移键。
     */
    public static ShadowReport shadowCompare(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> b = before == null ? java.util.Collections.emptyMap() : before;
        Map<String, Object> a = after == null ? java.util.Collections.emptyMap() : after;
        Set<String> touched = new LinkedHashSet<>();
        for (Map.Entry<String, Object> e : a.entrySet()) {
            String k = e.getKey();
            if (!b.containsKey(k) || !java.util.Objects.equals(b.get(k), e.getValue())) {
                if (isReserved(k)) {
                    touched.add(k);
                }
            }
        }
        Map<Category, List<String>> byCategory = new LinkedHashMap<>();
        for (String k : touched) {
            byCategory.computeIfAbsent(categoryOf(k), x -> new ArrayList<>()).add(k);
        }
        return new ShadowReport(byCategory, validate(touched));
    }

    /** 影子比对结果（按分类的触碰键 + 漂移问题）。 */
    public static final class ShadowReport {
        private final Map<Category, List<String>> touchedByCategory;
        private final List<Violation> violations;

        ShadowReport(Map<Category, List<String>> touchedByCategory, List<Violation> violations) {
            this.touchedByCategory = touchedByCategory;
            this.violations = violations;
        }

        public Map<Category, List<String>> getTouchedByCategory() { return touchedByCategory; }
        public List<Violation> getViolations() { return violations; }
        public boolean hasViolations() { return !violations.isEmpty(); }

        /** 单行摘要（日志用）。 */
        public String summary() {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Category, List<String>> e : touchedByCategory.entrySet()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(e.getKey()).append('=').append(e.getValue().size());
            }
            if (hasViolations()) {
                sb.append(" | violations=").append(violations);
            }
            return sb.length() == 0 ? "(no reserved-key change)" : sb.toString();
        }
    }
}
