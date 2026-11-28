package net.ooder.scene.flow.display;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ★ 2026-07-30: 事件标签全局注册表 — 聚合所有流程定义中的 EventDisplayConfig,
 * 提供按 eventType 检索标签/图标/状态的快速查找能力。
 *
 * <p>替代前端 _getEventLabelMap(97项硬编码), 实现后端驱动下发。</p>
 *
 * <h3>数据流:</h3>
 * <pre>
 * ProcessDefinition[] → 每个ActivityDefinition.config.eventDisplayConfigs
 *   → 按 eventType 索引到全局 Map
 *   → 通过 /api/bpm/event-label-registry 下发前端
 * </pre>
 *
 * @author Phase1-1.1 硬编码升级
 * @since 2026-07-30
 */
public final class EventLabelRegistry {

    /** 全局索引: eventType → EventDisplayConfig */
    private static final Map<String, EventDisplayConfig> REGISTRY = new ConcurrentHashMap<>();

    /** 工具显示名索引: toolId → displayName */
    private static final Map<String, String> TOOL_DISPLAY_NAMES = new ConcurrentHashMap<>();

    private EventLabelRegistry() {}

    // ===== 事件标签注册 =====

    /**
     * 从流程定义加载所有事件展现配置到全局注册表
     */
    public static void registerFrom(ProcessDefinition procDef) {
        if (procDef == null || procDef.getActivities() == null) return;
        for (ActivityDefinition actDef : procDef.getActivities()) {
            Map<String, EventDisplayConfig> configs = EventDisplayConfigHelper.loadConfigs(actDef);
            if (configs != null) {
                REGISTRY.putAll(configs);
            }
        }
    }

    /**
     * 批量注册
     */
    public static void registerAll(List<ProcessDefinition> procDefs) {
        if (procDefs == null) return;
        for (ProcessDefinition pd : procDefs) {
            registerFrom(pd);
        }
    }

    /**
     * 按事件类型查询配置
     */
    public static EventDisplayConfig getConfig(String eventType) {
        return eventType != null ? REGISTRY.get(eventType) : null;
    }

    /**
     * 获取全部事件标签映射(eventType → label)
     */
    public static Map<String, String> getLabelMap() {
        Map<String, String> map = new LinkedHashMap<>();
        for (Map.Entry<String, EventDisplayConfig> e : REGISTRY.entrySet()) {
            if (e.getValue() != null && e.getValue().getLabel() != null) {
                map.put(e.getKey(), e.getValue().getLabel());
            }
        }
        return map;
    }

    /**
     * 获取全部事件完整配置(eventType → toMap())
     * 供API端点序列化下发前端
     */
    public static List<Map<String, Object>> getAllConfigs() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (EventDisplayConfig c : REGISTRY.values()) {
            if (c != null) list.add(c.toMap());
        }
        return list;
    }

    /**
     * 清除指定流程定义的事件注册(流程重载时)
     */
    public static void invalidate(String definitionId) {
        // 简化实现: 全量清除(后续可按定义ID精确清除)
        REGISTRY.clear();
    }

    public static void invalidateAll() {
        REGISTRY.clear();
    }

    // ===== 工具显示名注册 =====

    /**
     * 注册工具显示名
     */
    public static void registerToolDisplayName(String toolId, String displayName) {
        if (toolId != null && displayName != null) {
            TOOL_DISPLAY_NAMES.put(toolId, displayName);
        }
    }

    /**
     * 批量注册工具显示名
     */
    public static void registerToolDisplayNames(Map<String, String> names) {
        if (names != null) TOOL_DISPLAY_NAMES.putAll(names);
    }

    /**
     * 获取工具显示名
     */
    public static String getToolDisplayName(String toolId) {
        return toolId != null ? TOOL_DISPLAY_NAMES.get(toolId) : null;
    }

    /**
     * 获取全部工具显示名映射
     */
    public static Map<String, String> getToolDisplayNameMap() {
        return new LinkedHashMap<>(TOOL_DISPLAY_NAMES);
    }

    /**
     * 获取注册表统计信息
     */
    public static Map<String, Object> getStats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("eventConfigCount", REGISTRY.size());
        stats.put("toolDisplayNameCount", TOOL_DISPLAY_NAMES.size());
        return stats;
    }
}
