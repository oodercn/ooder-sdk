package net.ooder.scene.flow.display;

import net.ooder.scene.flow.definition.ActivityDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ★ 事件展现配置加载辅助类 — 从 ActivityDefinition.config 加载 EventDisplayConfig。
 *
 * <p>提供按 activityId + eventType 查询事件展现元数据的能力,
 * 供个性化监听器(如 DBFirstFlowListener)在 onCrudEvent 中使用。</p>
 *
 * <h3>使用场景:</h3>
 * <pre>{@code
 * // 在 DBFirstFlowListener.onCrudEvent 中
 * EventDisplayConfig meta = EventDisplayConfigHelper.findConfig(actDef, crudEventType);
 * if (meta != null) {
 *     eventData.put("meta", meta.toMap());
 *     eventData.put("detailText", EventDisplayConfigHelper.renderDetailText(meta, eventData));
 * }
 * }</pre>
 *
 * <h3>缓存策略:</h3>
 * <p>使用 ConcurrentHashMap 缓存 (activityId + eventType) → EventDisplayConfig,
 * 避免每次事件触发都从 ActivityDefinition.config 解析。</p>
 *
 * @author Flow Display Abstraction v2
 * @since 2026-07-18
 */
public final class EventDisplayConfigHelper {

    /** 缓存: activityId → (eventType → EventDisplayConfig) */
    private static final Map<String, Map<String, EventDisplayConfig>> CACHE = new ConcurrentHashMap<>();

    private EventDisplayConfigHelper() {
        // 工具类,禁止实例化
    }

    /**
     * ★ 从 ActivityDefinition 加载所有事件展现配置
     *
     * @param actDef 活动定义
     * @return 事件类型 → 配置 的映射(不可变),空列表表示无配置
     */
    public static Map<String, EventDisplayConfig> loadConfigs(ActivityDefinition actDef) {
        if (actDef == null) {
            return Collections.emptyMap();
        }
        String activityId = actDef.getActivityId();
        if (activityId == null) {
            return Collections.emptyMap();
        }

        // 双重检查锁
        Map<String, EventDisplayConfig> cached = CACHE.get(activityId);
        if (cached != null) {
            return cached;
        }

        synchronized (EventDisplayConfigHelper.class) {
            cached = CACHE.get(activityId);
            if (cached != null) {
                return cached;
            }
            cached = parseFromConfig(actDef);
            CACHE.put(activityId, cached);
            return cached;
        }
    }

    /**
     * ★ 查询单个事件的展现配置
     *
     * @param actDef    活动定义
     * @param eventType 事件类型(如 flow_dbfirst_connect_start)
     * @return 配置实例,未找到返回 null
     */
    public static EventDisplayConfig findConfig(ActivityDefinition actDef, String eventType) {
        if (eventType == null || eventType.isEmpty()) {
            return null;
        }
        Map<String, EventDisplayConfig> configs = loadConfigs(actDef);
        return configs.get(eventType);
    }

    /**
     * ★ 渲染详情文本 — 从 eventData 中按 detailKey 提取并格式化
     *
     * <p>渲染规则(对齐前端原硬编码逻辑):
     * <ul>
     *   <li>detailKey 为空 → 返回 defaultDetail</li>
     *   <li>detailVal 是 List → "{label} ({size}项)"</li>
     *   <li>detailVal 是 Map → "{label} ({size}字段)"</li>
     *   <li>detailVal 是其他 → String.valueOf(detailVal)</li>
     *   <li>detailVal 为 null → 返回 defaultDetail</li>
     * </ul>
     * </p>
     *
     * @param meta      事件展现配置
     * @param eventData 事件数据(可能含 detailKey 对应的字段)
     * @return 渲染后的详情文本
     */
    public static String renderDetailText(EventDisplayConfig meta, Map<String, Object> eventData) {
        if (meta == null) {
            return "";
        }
        String detailKey = meta.getDetailKey();
        if (detailKey == null || detailKey.isEmpty() || eventData == null) {
            return meta.getDefaultDetail() != null ? meta.getDefaultDetail() : "";
        }

        Object detailVal = eventData.get(detailKey);
        if (detailVal == null) {
            return meta.getDefaultDetail() != null ? meta.getDefaultDetail() : "";
        }

        String label = meta.getLabel() != null ? meta.getLabel() : "";

        if (detailVal instanceof List) {
            List<?> list = (List<?>) detailVal;
            if (list.isEmpty()) {
                return label + " (0项)";
            }
            // 字符串列表:展示前3项预览(对齐前端原逻辑)
            if (list.get(0) instanceof String) {
                StringBuilder sb = new StringBuilder(label).append(": ");
                int previewCount = Math.min(3, list.size());
                for (int i = 0; i < previewCount; i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(list.get(i));
                }
                if (list.size() > 3) {
                    sb.append("...");
                }
                return sb.toString();
            }
            return label + " (" + list.size() + "项)";
        }

        if (detailVal instanceof Map) {
            return label + " (" + ((Map<?, ?>) detailVal).size() + "字段)";
        }

        return String.valueOf(detailVal);
    }

    /**
     * ★ 清除指定活动的缓存(流程定义重载时调用)
     *
     * @param activityId 活动ID
     */
    public static void invalidate(String activityId) {
        if (activityId != null) {
            CACHE.remove(activityId);
        }
    }

    /**
     * ★ 清除所有缓存(全量重载时调用)
     */
    public static void invalidateAll() {
        CACHE.clear();
    }

    // ===== 私有方法 =====

    @SuppressWarnings("unchecked")
    private static Map<String, EventDisplayConfig> parseFromConfig(ActivityDefinition actDef) {
        Map<String, Object> config = actDef.getConfig();
        if (config == null || config.isEmpty()) {
            return Collections.emptyMap();
        }

        Object configsObj = config.get("eventDisplayConfigs");
        if (!(configsObj instanceof List)) {
            return Collections.emptyMap();
        }

        List<Object> list = (List<Object>) configsObj;
        List<EventDisplayConfig> parsed = EventDisplayConfig.fromList(list);

        Map<String, EventDisplayConfig> result = new LinkedHashMap<>();
        for (EventDisplayConfig c : parsed) {
            if (c.getEventType() != null) {
                result.put(c.getEventType(), c);
            }
        }
        return Collections.unmodifiableMap(result);
    }
}