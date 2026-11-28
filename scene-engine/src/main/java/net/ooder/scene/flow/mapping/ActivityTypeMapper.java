package net.ooder.scene.flow.mapping;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.constant.SceneGroupIds;
import net.ooder.scene.flow.definition.ActivityDefinition;

/**
 * ActivityType 显式映射层 — scene-engine 与 aiserver/BPM 平台之间的概念桥梁。
 *
 * <p><b>架构定位（ARCH-004）：</b></p>
 * <blockquote>
 * scene-engine 使用 8 值 {@link ActivityType}（执行语义）。<br>
 * aiserver/BPM 平台使用 {@code ActivityDefImpl}（9 值实现枚举）进行引擎分派：<br>
 * <pre>
 *   No      → rightEngine    (人工活动权限)
 *   Tool    → serviceEngine  (自动任务)
 *   Device  → deviceEngine   (设备节点)
 *   Service → agentEngine    (Agent调度)
 *   Event   → eventEngine    (设备事件)
 *   Block   → 阻塞服务       (场景服务)
 *   SubFlow → 子流程         (SUBPROCESS)
 *   OutFlow → 外部流程       (CALL_ACTIVITY)
 *   Process → 边界           (START/END)
 * </pre>
 * 本类提供显式映射表，消除原"隐式依赖 ActivityDef.implementation 配置"的断档。<br>
 * <b>禁止任何代码绕过本类直接硬编码 ActivityDefImpl 字符串。</b>
 * </blockquote>
 *
 * <p><b>v4 变更：</b>原 {@code TaskMode} 枚举(SKILLS/SCENE_GROUP/SERVICE/SCRIPT)已移除——
 * TASK 统一由 {@code skillId} 驱动技能绑定执行（映射为 {@code Tool}），场景组自驱动逻辑
 * 并入 SUBPROCESS+activitysSet（映射为 {@code Block}，与原 TASK(SCENE_GROUP) 语义一致）。
 * 故 TASK 不再需要二次分派。</p>
 *
 * <p><b>映射规则：</b></p>
 * <ul>
 *   <li>TASK → Tool（serviceEngine — 技能编排；原 SERVICE/SCRIPT 降级为 SKILLS）</li>
 *   <li>SUBPROCESS+activitysSet（场景组） → Block（场景服务）</li>
 *   <li>SUBPROCESS（普通子流程） → SubFlow</li>
 *   <li>LLM_AGENT → Service（agentEngine 调度）</li>
 *   <li>HUMAN → No（rightEngine 权限）</li>
 *   <li>AGENT_EVENT → Event（eventEngine 事件钩子）</li>
 *   <li>CALL_ACTIVITY → OutFlow（外部流程调用）</li>
 *   <li>START / END → Process（边界节点）</li>
 * </ul>
 */
public final class ActivityTypeMapper {

    private ActivityTypeMapper() {
        // 工具类禁止实例化
    }

    /**
     * 将 scene-engine {@link ActivityDefinition} 映射为 aiserver ActivityDefImpl 字符串。
     *
     * <p>v4：场景组(activitysSet) 统一映射为 {@code Block}（场景服务），
     * 普通子流程映射为 {@code SubFlow}。其他类型按 {@link #toActivityDefImpl(ActivityType)} 映射。</p>
     *
     * @param actDef 活动定义（可为 null）
     * @return ActivityDefImpl 字符串值（No/Tool/Device/Service/Event/Block/SubFlow/OutFlow/Process）
     */
    public static String toActivityDefImpl(ActivityDefinition actDef) {
        if (actDef == null || actDef.getType() == null) {
            return "Process";
        }
        // ★ v4: 场景组(SUBPROCESS+activitysSet) 仍映射为 Block，与原 TASK(SCENE_GROUP) 语义一致
        if (actDef.isActivitysSet()) {
            return "Block";
        }
        return toActivityDefImpl(actDef.getType());
    }

    /**
     * 将 scene-engine {@link ActivityType} 映射为 aiserver ActivityDefImpl 字符串。
     *
     * <p>v4：TASK 统一映射为 {@code Tool}（原 TaskMode 二次分派已移除）。
     * 场景组场景请使用 {@link #toActivityDefImpl(ActivityDefinition)} 以获得 Block 映射。</p>
     *
     * @param type scene-engine ActivityType（8 值之一，可为 null）
     * @return ActivityDefImpl 字符串值
     */
    public static String toActivityDefImpl(ActivityType type) {
        if (type == null) {
            return "Process";
        }
        // v4: TASK 统一 → Tool（技能绑定驱动，原 SERVICE/SCRIPT 降级为 SKILLS）
        if (type == ActivityType.TASK) {
            return "Tool";
        }
        switch (type) {
            case LLM_AGENT:      return "Service";   // agentEngine — LLM Agent 调度
            case HUMAN:          return "No";         // rightEngine — 人工权限
            case AGENT_EVENT:    return "Event";      // eventEngine — 事件钩子
            case SUBPROCESS:     return "SubFlow";    // 子流程（场景组请走 toActivityDefImpl(actDef) 重载）
            case CALL_ACTIVITY:  return "OutFlow";    // 外部流程调用
            case START:
            case END:            return "Process";    // 边界节点
            default:             return "Process";
        }
    }

    /**
     * 反向映射：aiserver ActivityDefImpl 字符串 → scene-engine ActivityType。
     *
     * <p>注意：反向映射是"多对一"的，某些 ActivityDefImpl 无法精确还原 ActivityType。
     * 例如 "Tool" 统一映射为 TASK；"Service" 优先映射为 LLM_AGENT（语义更明确）；
     * "Block" 映射为 SUBPROCESS（v4：场景组改由 SUBPROCESS 承载）。</p>
     *
     * @param impl ActivityDefImpl 字符串值
     * @return ActivityType（默认 TASK）
     */
    public static ActivityType fromActivityDefImpl(String impl) {
        if (impl == null || impl.isEmpty()) {
            return ActivityType.TASK;
        }
        switch (impl) {
            case "No":        return ActivityType.HUMAN;
            case "Tool":      return ActivityType.TASK;
            case "Device":    return ActivityType.TASK;       // 设备节点归并到 TASK
            case "Service":   return ActivityType.LLM_AGENT;   // 优先 LLM_AGENT
            case "Event":     return ActivityType.AGENT_EVENT;
            case "Block":     return ActivityType.SUBPROCESS;  // v4: 场景组归并到 SUBPROCESS（activitysSet 承载）
            case "SubFlow":   return ActivityType.SUBPROCESS;
            case "OutFlow":   return ActivityType.CALL_ACTIVITY;
            case "Process":   return ActivityType.START;       // 边界默认 START
            default:          return ActivityType.TASK;
        }
    }

    /**
     * 判断给定 ActivityType 是否为边界节点（START/END）。
     */
    public static boolean isBoundary(ActivityType type) {
        return type == ActivityType.START || type == ActivityType.END;
    }

    /**
     * 判断给定 ActivityType 是否会触发人工引擎（rightEngine）。
     */
    public static boolean triggersRightEngine(ActivityType type) {
        return type == ActivityType.HUMAN;
    }

    /**
     * 判断给定 ActivityType 是否会触发事件引擎（eventEngine）。
     */
    public static boolean triggersEventEngine(ActivityType type) {
        return type == ActivityType.AGENT_EVENT;
    }

    /**
     * ★ v2.1（2026-07-25）: 判断给定活动定义是否绑定了 10 大业务场景组之一。
     *
     * <p>判断逻辑：
     * <ol>
     *   <li>活动为 SUBPROCESS + activitysSet（场景组子流程）</li>
     *   <li>其 {@code activitysSetSceneGroupId} 字段值属于 {@link SceneGroupIds#BUSINESS_IDS}</li>
     * </ol></p>
     *
     * <p>用途：SceneToProcessConverter 转换分派、BPM 引擎 Block 映射确认、
     * Capability 发现逻辑按业务 SG 路由等。</p>
     *
     * @param actDef 活动定义（可为 null）
     * @return true 表示该活动绑定了业务场景组（非认知阶段场景组）
     */
    public static boolean isBusinessSceneGroupActivity(ActivityDefinition actDef) {
        if (actDef == null) return false;
        if (!actDef.isActivitysSet()) return false;
        String sgId = actDef.getActivitysSetSceneGroupId();
        return SceneGroupIds.isBusinessSceneGroup(sgId);
    }

    /**
     * ★ v2.1: 判断给定活动定义是否绑定了 5 大认知阶段场景组之一。
     *
     * @param actDef 活动定义（可为 null）
     * @return true 表示该活动绑定了认知阶段场景组
     */
    public static boolean isCognitiveSceneGroupActivity(ActivityDefinition actDef) {
        if (actDef == null) return false;
        if (!actDef.isActivitysSet()) return false;
        String sgId = actDef.getActivitysSetSceneGroupId();
        return SceneGroupIds.isCognitiveSceneGroup(sgId);
    }

    /**
     * ★ v2.1: 判断给定活动定义是否为任意场景组活动（业务或认知）。
     *
     * @param actDef 活动定义（可为 null）
     * @return true 表示该活动绑定了任意有效场景组
     */
    public static boolean isAnySceneGroupActivity(ActivityDefinition actDef) {
        if (actDef == null) return false;
        if (!actDef.isActivitysSet()) return false;
        String sgId = actDef.getActivitysSetSceneGroupId();
        return SceneGroupIds.isAnySceneGroup(sgId);
    }
}
