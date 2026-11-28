package net.ooder.scene.knowledge;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.flow.persistence.VfsFolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import net.ooder.scene.knowledge.ProcessKnowledgeVfsService;
import net.ooder.scene.knowledge.VFSPathResolver;
// T24: illegal upward import removed

/**
 * 流程动态知识VFS服务 - 按scope+layer读写流程内知识文件。
 *
 * <p>★ 重构归一化：所有文件操作通过VfsFolder + UnifiedVFSManager，禁止直接使用VfsClient。</p>
 *
 * <p>核心原则：</p>
 * <ul>
 *   <li>所有知识文件存储在流程实例VFS目录内（process-inst/{instanceId}/.nlp-cache/）</li>
 *   <li>路径获取统一通过ProcessInstance.getKnowledgeFolder() → VfsFolder</li>
 *   <li>文件读写统一通过UnifiedVFSManager.readFile(folder, fileName) / writeFile(folder, fileName, data)</li>
 *   <li>知识随流程实例生命周期（创建、持久化、归档、删除）</li>
 * </ul>
 *
 * <p>读写权限矩阵：</p>
 * <pre>
 * scope\layer    INTENT  ENTITY  DESIGN  QUALITY  PROMPT
 * flow           R       R       R       R        R
 * lane           R       R       R       R        R
 * activity       RW      RW      R       R        R
 * page           RW      RW      R       R        R
 * conversation   RW      RW      R       R        R
 * </pre>
 */
@Component
public class ProcessKnowledgeVfsService {

    private static final Logger log = LoggerFactory.getLogger(ProcessKnowledgeVfsService.class);

    /** 可写的scope集合 */
    private static final Set<String> WRITABLE_SCOPES = new HashSet<>(Arrays.asList("activity", "page", "conversation"));

    /** 可写的layer集合 */
    private static final Set<String> WRITABLE_LAYERS = new HashSet<>(Arrays.asList("INTENT", "ENTITY"));

    /** 内存缓存（快速读取） */
    private final Map<String, Map<String, Object>> knowledgeCache = new ConcurrentHashMap<>();

    @Autowired
    private VFSPathResolver pathResolver;

    @Autowired
    private UnifiedVFSManager vfsManager;

    // ===== 读取接口 =====

    /**
     * 读取流程动态知识
     *
     * @param instance 流程实例
     * @param scope 知识范围: flow/lane/activity/page/conversation
     * @param layer 知识层: INTENT/ENTITY/DESIGN/QUALITY/PROMPT
     * @param key 知识项key（null=返回整个知识文件）
     * @param scopeId 范围标识（laneId/activityId/className/sessionId）
     * @return 知识值，不存在返回null
     */
    public Object readKnowledge(ProcessInstance instance, String scope, String layer,
                                 String key, String scopeId) {
        // ★ 通过VfsFolder获取路径
        VfsFolder knowledgeFolder = pathResolver.resolveKnowledgeFolder(instance);
        String fileName = pathResolver.resolveKnowledgeFileName(scope, scopeId);

        // 1. 内存缓存
        String cacheKey = knowledgeFolder.getPath() + "/" + fileName;
        Map<String, Object> cached = knowledgeCache.get(cacheKey);
        if (cached != null) {
            return extractFromKnowledgeMap(cached, layer, key);
        }

        // 2. ★ 通过UnifiedVFSManager + VfsFolder读取
        Map<String, Object> knowledgeMap = vfsManager.readFile(knowledgeFolder, fileName);
        if (knowledgeMap == null) {
            return null;
        }

        // 更新缓存
        knowledgeCache.put(cacheKey, knowledgeMap);

        return extractFromKnowledgeMap(knowledgeMap, layer, key);
    }

    /**
     * 读取整个知识文件
     */
    public Map<String, Object> readKnowledgeFile(ProcessInstance instance, String scope, String scopeId) {
        VfsFolder knowledgeFolder = pathResolver.resolveKnowledgeFolder(instance);
        String fileName = pathResolver.resolveKnowledgeFileName(scope, scopeId);

        String cacheKey = knowledgeFolder.getPath() + "/" + fileName;
        Map<String, Object> cached = knowledgeCache.get(cacheKey);
        if (cached != null) {
            return new HashMap<>(cached);
        }

        // ★ 通过UnifiedVFSManager + VfsFolder读取
        Map<String, Object> knowledgeMap = vfsManager.readFile(knowledgeFolder, fileName);
        if (knowledgeMap != null) {
            knowledgeCache.put(cacheKey, knowledgeMap);
            return new HashMap<>(knowledgeMap);
        }

        return null;
    }

    // ===== 写入接口 =====

    /**
     * 写入流程动态知识
     *
     * <p>权限校验：仅activity/page/conversation scope + INTENT/ENTITY layer可写。</p>
     * <p>★ 通过VfsFolder + UnifiedVFSManager写入，自动权限校验。</p>
     */
    public boolean writeKnowledge(ProcessInstance instance, String scope, String layer,
                                   String key, Object value, String scopeId) {
        // 权限校验
        if (!WRITABLE_SCOPES.contains(scope)) {
            log.warn("[KnowledgeVfs] Write denied: scope={} is read-only", scope);
            return false;
        }
        if (!WRITABLE_LAYERS.contains(layer)) {
            log.warn("[KnowledgeVfs] Write denied: layer={} is read-only", layer);
            return false;
        }

        VfsFolder knowledgeFolder = pathResolver.resolveKnowledgeFolder(instance);
        String fileName = pathResolver.resolveKnowledgeFileName(scope, scopeId);

        // 读取现有知识文件
        Map<String, Object> knowledgeMap = vfsManager.readFile(knowledgeFolder, fileName);
        if (knowledgeMap == null) {
            knowledgeMap = new LinkedHashMap<>();
        }

        // 按layer+key写入
        @SuppressWarnings("unchecked")
        Map<String, Object> layerMap = (Map<String, Object>) knowledgeMap.computeIfAbsent(
            layer, k -> new LinkedHashMap<>());
        layerMap.put(key, value);

        // 添加元数据
        knowledgeMap.put("_lastModified", System.currentTimeMillis());
        knowledgeMap.put("_lastModifiedBy", "nlp-pipeline");

        // ★ 通过UnifiedVFSManager + VfsFolder持久化（自动权限校验）
        try {
            vfsManager.writeFile(knowledgeFolder, fileName, knowledgeMap);
            // 更新缓存
            String cacheKey = knowledgeFolder.getPath() + "/" + fileName;
            knowledgeCache.put(cacheKey, knowledgeMap);
            log.debug("[KnowledgeVfs] Written: scope={}, layer={}, key={}, folder={}",
                scope, layer, key, knowledgeFolder);
            return true;
        } catch (Exception e) {
            log.error("[KnowledgeVfs] Write failed: scope={}, layer={}, key={}, error={}",
                scope, layer, key, e.getMessage());
            return false;
        }
    }

    /**
     * 批量写入知识项（同一scope+layer下多个key-value）
     */
    public boolean writeKnowledgeBatch(ProcessInstance instance, String scope, String layer,
                                        Map<String, Object> entries, String scopeId) {
        if (!WRITABLE_SCOPES.contains(scope) || !WRITABLE_LAYERS.contains(layer)) {
            return false;
        }

        VfsFolder knowledgeFolder = pathResolver.resolveKnowledgeFolder(instance);
        String fileName = pathResolver.resolveKnowledgeFileName(scope, scopeId);

        Map<String, Object> knowledgeMap = vfsManager.readFile(knowledgeFolder, fileName);
        if (knowledgeMap == null) {
            knowledgeMap = new LinkedHashMap<>();
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> layerMap = (Map<String, Object>) knowledgeMap.computeIfAbsent(
            layer, k -> new LinkedHashMap<>());
        layerMap.putAll(entries);

        knowledgeMap.put("_lastModified", System.currentTimeMillis());
        knowledgeMap.put("_lastModifiedBy", "nlp-pipeline");

        try {
            vfsManager.writeFile(knowledgeFolder, fileName, knowledgeMap);
            String cacheKey = knowledgeFolder.getPath() + "/" + fileName;
            knowledgeCache.put(cacheKey, knowledgeMap);
            return true;
        } catch (Exception e) {
            log.error("[KnowledgeVfs] Batch write failed: scope={}, layer={}, error={}",
                scope, layer, e.getMessage());
            return false;
        }
    }

    // ===== 页面级知识便捷方法 =====

    /**
     * 保存当前页面ClsEntityResult到页面级知识
     */
    public boolean savePageKnowledge(ProcessInstance instance, String className,
                                      Map<String, Object> clsEntityResult) {
        return writeKnowledgeBatch(instance, "page", "ENTITY", clsEntityResult, className);
    }

    /**
     * 保存意图分类结果到活动级知识
     */
    public boolean saveIntentResult(ProcessInstance instance, String activityId,
                                     String intent, double confidence, String reasoning) {
        Map<String, Object> entries = new LinkedHashMap<>();
        entries.put("classifiedIntent", intent);
        entries.put("confidence", confidence);
        entries.put("reasoning", reasoning);
        entries.put("classifiedAt", System.currentTimeMillis());
        return writeKnowledgeBatch(instance, "activity", "INTENT", entries, activityId);
    }

    // ===== 内部方法 =====

    private Object extractFromKnowledgeMap(Map<String, Object> knowledgeMap, String layer, String key) {
        Object layerObj = knowledgeMap.get(layer);
        if (layerObj == null) return null;

        if (key == null) {
            return layerObj;
        }

        if (layerObj instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> layerMap = (Map<String, Object>) layerObj;
            return layerMap.get(key);
        }

        return null;
    }

    /**
     * 清理指定流程实例的知识缓存
     * ★ 通过VfsFolder获取路径前缀
     */
    public void clearCache(String instanceId) {
        String prefix = VfsFolder.knowledgeCache(instanceId).getPath() + "/";
        knowledgeCache.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
