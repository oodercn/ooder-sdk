package net.ooder.scene.flow.constant;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 场景组ID常量 — 统一管理所有SG-*场景组标识符，替代硬编码字符串。
 *
 * <p>场景组(SceneGroup)是管线中按功能划分的逻辑泳道，对应SkillFlow引擎的swimLaneId。
 * 重组后SG-*不再作为独立流程定义存在，而是作为子流程内部的逻辑分组标识。</p>
 *
 * <p>用法：直接使用常量字符串，如 SceneGroupId.UNDERSTAND = "SG-UNDERSTAND"。
 * 查询/校验/排序功能见 {@link SceneGroupIds}。</p>
 *
 * <p>与FlowDefId的关系：FlowDefId管理流程定义ID(如architect-pipeline)，
 * SceneGroupId管理流程内部的泳道/分组ID(如SG-UNDERSTAND)。两者层次不同。</p>
 *
 * @since 3.0 (从enum降级为interface String常量)
 */
public interface SceneGroupId {

    /** 理解阶段 — 意图分类+RAG路由+实体提取+附件解析 */
    String UNDERSTAND = "SG-UNDERSTAND";
    /** 设计阶段 — 架构设计与四分离 */
    String DESIGN = "SG-DESIGN";
    /** 生成阶段 — 组件类型降级+管线分发+场景路由+配置生成 */
    String GENERATE = "SG-GENERATE";
    /** 质量阶段 — LLM兜底+质量校验 */
    String QUALITY = "SG-QUALITY";
    /** 集成阶段 — 事件发布+编译验证 */
    String INTEGRATE = "SG-INTEGRATE";
    /** 工作阶段 — 配置管理+工作模式专用 */
    String WORK = "SG-WORK";
    /** ★ US-07: RAD 设计场景组 — 对齐 rad-scene 流程的 sceneId，用于 TASK(taskMode=SCENE_GROUP) 路由 */
    String RAD = "rad";

    /**
     * ★ 从sceneGroupId获取显示名称 — 后端驱动，前端无需硬编码。
     * 供SseEventPushListener推送sceneGroupTag字段。
     *
     * @param sceneGroupId 场景组ID（如 "SG-UNDERSTAND"）
     * @return 中文显示名称（如 "理解"），未知ID返回去前缀后的字符串
     */
    static String displayNameOf(String sceneGroupId) {
        if (sceneGroupId == null) return null;
        switch (sceneGroupId) {
            case UNDERSTAND: return "理解";
            case DESIGN:     return "设计";
            case GENERATE:   return "生成";
            case QUALITY:    return "质量";
            case INTEGRATE:  return "集成";
            case WORK:       return "工作";
            case RAD:        return "RAD设计";
            default: return sceneGroupId.replace("SG-", "");
        }
    }

    /**
     * ★★★ Phase D-2: 从sceneGroupId获取图标(ri-*图标体系，避免多色图标)
     *
     * @param sceneGroupId 场景组ID
     * @return Remix Icon图标类名(如 "ri-lightbulb-line")
     */
    static String displayIconOf(String sceneGroupId) {
        if (sceneGroupId == null) return "ri-folder-line";
        switch (sceneGroupId) {
            case UNDERSTAND: return "ri-lightbulb-line";
            case DESIGN:     return "ri-pencil-ruler-2-line";
            case GENERATE:   return "ri-code-s-slash-line";
            case QUALITY:    return "ri-shield-check-line";
            case INTEGRATE:  return "ri-git-merge-line";
            case WORK:       return "ri-settings-3-line";
            case RAD:        return "ri-radar-line";
            default: return "ri-folder-line";
        }
    }

    /**
     * ★★★ Phase D-2: 从sceneGroupId获取主题色(16进制色值)
     *
     * @param sceneGroupId 场景组ID
     * @return 颜色值(如 "#3b82f6")
     */
    static String displayColorOf(String sceneGroupId) {
        if (sceneGroupId == null) return "#64748b";
        switch (sceneGroupId) {
            case UNDERSTAND: return "#3b82f6";  // 蓝
            case DESIGN:     return "#8b5cf6";  // 紫
            case GENERATE:   return "#22c55e";  // 绿
            case QUALITY:    return "#f59e0b";  // 橙
            case INTEGRATE:  return "#06b6d4";  // 青
            case WORK:       return "#64748b";  // 灰
            case RAD:        return "#8b5cf6";  // 紫(RAD设计)
            default: return "#64748b";
        }
    }

    /**
     * ★★★ Phase D-2: 获取SG完整显示信息(后端驱动，前端无需硬编码)
     * 返回 displayName + color + icon 供SseEventPushListener统一推送
     *
     * @param sceneGroupId 场景组ID
     * @return Map包含 displayName/color/icon 三字段，未知ID返回默认值
     */
    static Map<String, String> displayInfoOf(String sceneGroupId) {
        Map<String, String> info = new LinkedHashMap<>();
        info.put("displayName", displayNameOf(sceneGroupId));
        info.put("color", displayColorOf(sceneGroupId));
        info.put("icon", displayIconOf(sceneGroupId));
        return info;
    }
}
