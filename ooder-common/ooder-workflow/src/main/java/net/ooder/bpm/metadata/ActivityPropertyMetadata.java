package net.ooder.bpm.metadata;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 活动属性元数据加载器 — 从classpath加载 activity-property-metadata.json
 * 放置在 ooder-common-client 模块中，确保 aiserver / studio(ooder-pro) / ooder-test 三工程共享同一份元数据。
 *
 * 元数据内容包括:
 * - activityTypes: 9种核心活动类型定义
 * - activityCategories: 4种活动分类
 * - propertyDefinitions: 29个属性定义
 * - propertyGroups: 8个属性分组
 * - routeProperties: 路由属性
 * - swimLaneProperties: 泳道属性
 * - pluginMappings: 插件(impl)→Java类映射(24项)
 * - typeMappings: 旧类型→核心类型映射(83项)
 */
public class ActivityPropertyMetadata {

    private static final Logger log = LoggerFactory.getLogger(ActivityPropertyMetadata.class);
    private static final String METADATA_PATH = "knowledge/activity-property-metadata.json";

    private static volatile JSONObject cachedMetadata;
    private static volatile long lastLoadTime = 0;
    private static final long CACHE_TTL_MS = 300_000; // 5分钟缓存

    /** 加载元数据JSON (带缓存) */
    public static JSONObject load() {
        long now = System.currentTimeMillis();
        if (cachedMetadata != null && (now - lastLoadTime) < CACHE_TTL_MS) {
            return cachedMetadata;
        }
        synchronized (ActivityPropertyMetadata.class) {
            if (cachedMetadata != null && (now - lastLoadTime) < CACHE_TTL_MS) {
                return cachedMetadata;
            }
            try {
                InputStream is = ActivityPropertyMetadata.class.getClassLoader()
                        .getResourceAsStream(METADATA_PATH);
                if (is == null) {
                    log.warn("[ActivityPropertyMetadata] 元数据文件未找到: {}", METADATA_PATH);
                    return new JSONObject();
                }
                String content;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                    content = reader.lines().collect(Collectors.joining("\n"));
                }
                cachedMetadata = JSON.parseObject(content);
                lastLoadTime = now;
                log.info("[ActivityPropertyMetadata] 元数据加载成功: activityTypes={}, pluginMappings={}",
                        cachedMetadata.getJSONObject("activityTypes") != null ? cachedMetadata.getJSONObject("activityTypes").size() : 0,
                        cachedMetadata.getJSONObject("pluginMappings") != null ? cachedMetadata.getJSONObject("pluginMappings").size() : 0);
                return cachedMetadata;
            } catch (Exception e) {
                log.error("[ActivityPropertyMetadata] 加载元数据失败: {}", e.getMessage());
                return cachedMetadata != null ? cachedMetadata : new JSONObject();
            }
        }
    }

    /** 清除缓存，强制下次重新加载 */
    public static void clearCache() {
        cachedMetadata = null;
        lastLoadTime = 0;
    }

    /** 获取所有活动类型定义 */
    public static JSONObject getActivityTypes() {
        JSONObject meta = load();
        return meta.getJSONObject("activityTypes");
    }

    /** 获取指定活动类型的定义 */
    public static JSONObject getActivityType(String activityType) {
        JSONObject types = getActivityTypes();
        return types != null ? types.getJSONObject(activityType) : null;
    }

    /** 获取所有活动分类 */
    public static JSONObject getActivityCategories() {
        JSONObject meta = load();
        return meta.getJSONObject("activityCategories");
    }

    /** 获取所有属性定义 */
    public static JSONObject getPropertyDefinitions() {
        JSONObject meta = load();
        return meta.getJSONObject("propertyDefinitions");
    }

    /** 获取属性分组 */
    public static JSONObject getPropertyGroups() {
        JSONObject meta = load();
        return meta.getJSONObject("propertyGroups");
    }

    /** 获取指定活动类型的属性列表 */
    public static List<String> getPropertiesForType(String activityType) {
        JSONObject typeDef = getActivityType(activityType);
        if (typeDef == null) return Collections.emptyList();
        JSONArray props = typeDef.getJSONArray("properties");
        if (props == null) return Collections.emptyList();
        return props.stream().map(Object::toString).collect(Collectors.toList());
    }

    /** 获取插件映射(execClass → 映射信息) */
    public static JSONObject getPluginMappings() {
        JSONObject meta = load();
        return meta.getJSONObject("pluginMappings");
    }

    /** 获取指定插件(execClass)的映射信息 */
    public static JSONObject getPluginMapping(String execClass) {
        JSONObject mappings = getPluginMappings();
        return mappings != null ? mappings.getJSONObject(execClass) : null;
    }

    /** 获取类型映射表 */
    public static JSONObject getTypeMappings() {
        JSONObject meta = load();
        return meta.getJSONObject("typeMappings");
    }

    /** 将旧活动类型映射到9核心类型 */
    public static String mapToCoreActivityType(String oldType) {
        if (oldType == null) return "TASK";
        JSONObject typeMappings = getTypeMappings();
        if (typeMappings == null) return oldType;
        JSONObject typeMap = typeMappings.getJSONObject("activityTypeMap");
        if (typeMap == null) return oldType;
        String mapped = typeMap.getString(oldType);
        return mapped != null ? mapped : oldType;
    }

    /** 将旧活动分类映射到4核心分类 */
    public static String mapToCoreCategory(String activityType) {
        if (activityType == null) return "SYSTEM";
        JSONObject typeMappings = getTypeMappings();
        if (typeMappings == null) return "SYSTEM";
        JSONObject catMap = typeMappings.getJSONObject("activityCategoryMap");
        if (catMap == null) return "SYSTEM";
        String mapped = catMap.getString(activityType);
        return mapped != null ? mapped : "SYSTEM";
    }

    /** 获取路由属性定义 */
    public static JSONObject getRouteProperties() {
        JSONObject meta = load();
        return meta.getJSONObject("routeProperties");
    }

    /** 获取泳道属性定义 */
    public static JSONObject getSwimLaneProperties() {
        JSONObject meta = load();
        return meta.getJSONObject("swimLaneProperties");
    }

    /** 获取完整的元数据摘要(用于API返回) */
    public static Map<String, Object> getSummary() {
        JSONObject meta = load();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("version", meta.getString("version"));
        summary.put("activityTypeCount", meta.getJSONObject("activityTypes") != null ? meta.getJSONObject("activityTypes").size() : 0);
        summary.put("activityCategoryCount", meta.getJSONObject("activityCategories") != null ? meta.getJSONObject("activityCategories").size() : 0);
        summary.put("propertyDefinitionCount", meta.getJSONObject("propertyDefinitions") != null ? meta.getJSONObject("propertyDefinitions").size() : 0);
        summary.put("propertyGroupCount", meta.getJSONObject("propertyGroups") != null ? meta.getJSONObject("propertyGroups").size() : 0);
        summary.put("pluginMappingCount", meta.getJSONObject("pluginMappings") != null ? meta.getJSONObject("pluginMappings").size() : 0);
        summary.put("typeMappingCount", meta.getJSONObject("typeMappings") != null && meta.getJSONObject("typeMappings").getJSONObject("activityTypeMap") != null ? meta.getJSONObject("typeMappings").getJSONObject("activityTypeMap").size() : 0);
        return summary;
    }
}
