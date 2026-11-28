package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ★ 2026-11-10（阶段门 options 透传）：**技能级阶段门选项注册表**。
 *
 * <p><b>为什么需要</b>：{@code humanConfirmRequired} 的 TASK 阶段门由引擎在**执行前**下发，
 * 但选项（建模路径 / 用途方向 / 设计强度 …）是 C 层编排器的业务知识，且运行期流程定义来自 L2 缓存
 * （{@code flow-def-cache.db}，按 regVersion 命中），改 definition.json **不会**即时生效。
 * 因此由业务层（如 {@code DBFirstStageExecutor}）在启动时注册，引擎下发门时读取。</p>
 *
 * <p><b>多步门</b>：同一活动需要连续问多个问题（如 Stage0：建模路径 → 设计强度）时，用
 * {@link #registerSteps(String, List)} 注册有序步骤；引擎逐道下发，最后一步确认后才执行技能。
 * 每步的选择写入实例 ctx：{@code _gateChoice_<skillId>_<stepKey>}，供编排器读取。</p>
 *
 * <p>约定：{@code options} 为 {@code [{value,label,recommended?}]}；
 * 未注册的 skillId 回落定义 {@code config.options} → 再回落前端默认"确认/取消"。</p>
 */
public final class GateOptionsRegistry {

    /** 单个门步骤：key 用于把选择写回 ctx，message/options 用于渲染。 */
    public static final class Step {
        private final String key;
        private final String message;
        private final List<Map<String, Object>> options;

        public Step(String key, String message, List<Map<String, Object>> options) {
            this.key = key == null || key.isEmpty() ? "default" : key;
            this.message = message;
            this.options = options;
        }

        public String getKey() { return key; }

        public String getMessage() { return message; }

        public List<Map<String, Object>> getOptions() { return options; }
    }

    /** skillId → 有序步骤 */
    private static final Map<String, List<Step>> REGISTRY = new ConcurrentHashMap<>();

    private GateOptionsRegistry() {}

    /** 单步门（兼容旧调用）。 */
    public static void register(String skillId, String message, List<Map<String, Object>> options) {
        List<Step> steps = new ArrayList<>();
        steps.add(new Step("default", message, options));
        registerSteps(skillId, steps);
    }

    /** 多步门（如 Stage0：path → intensity）。 */
    public static void registerSteps(String skillId, List<Step> steps) {
        if (skillId == null || skillId.isEmpty() || steps == null || steps.isEmpty()) {
            return;
        }
        REGISTRY.put(skillId, new ArrayList<>(steps));
    }

    /** 取该技能的门步骤（无注册返回空列表）。 */
    public static List<Step> stepsOf(String skillId) {
        List<Step> steps = skillId == null ? null : REGISTRY.get(skillId);
        return steps == null ? new ArrayList<>() : new ArrayList<>(steps);
    }

    /** 取注册的 message（首步，兼容旧调用）。 */
    public static String messageOf(String skillId) {
        List<Step> steps = stepsOf(skillId);
        return steps.isEmpty() ? null : steps.get(0).getMessage();
    }

    /** 取注册的 options（首步，兼容旧调用）。 */
    public static List<Map<String, Object>> optionsOf(String skillId) {
        List<Step> steps = stepsOf(skillId);
        return steps.isEmpty() ? null : steps.get(0).getOptions();
    }

    /** 便于诊断：当前已注册的 skillId 列表。 */
    public static List<String> registeredSkillIds() {
        return new ArrayList<>(REGISTRY.keySet());
    }

    /** 便于诊断：skillId → 步骤 key 列表。 */
    public static Map<String, List<String>> stepKeys() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<Step>> e : REGISTRY.entrySet()) {
            List<String> keys = new ArrayList<>();
            for (Step s : e.getValue()) {
                keys.add(s.getKey());
            }
            out.put(e.getKey(), keys);
        }
        return out;
    }
}
