package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VFS 路径属性索引 — 管理流程实例的 VFS 路径属性。
 *
 * <p>索引文件存储在 VFS 路径: {@code process-inst/{processInstId}/.vfs-attribute-index.json}</p>
 *
 * <p>索引 JSON 格式为扁平 key-value 结构，key 为属性名常量，value 为 VFS 路径。</p>
 *
 * <p>读写策略：</p>
 * <ul>
 *   <li>读取时优先命中内存缓存，缓存未命中再从 VFS 读取并填充缓存</li>
 *   <li>写入时同步更新内存缓存和 VFS 文件</li>
 * </ul>
 */
@Component
public class VfsAttributeIndex {

    private static final Logger log = LoggerFactory.getLogger(VfsAttributeIndex.class);

    /** 索引文件名（隐藏文件，以点开头） */
    private static final String INDEX_FILE_NAME = ".vfs-attribute-index.json";

    // ===== 属性名常量 =====

    /** 活动历史摘要路径 */
    public static final String ATTR_VFS_HISTORY_PATH = "vfsHistoryPath";
    /** 活动工作区路径 */
    public static final String ATTR_VFS_WORKING_PATH = "vfsWorkingPath";
    /** 对话上下文路径 */
    public static final String ATTR_VFS_CONVERSATION_PATH = "vfsConversationPath";
    /** 上下文层路径前缀（拼接层名使用，如 vfsContext_system） */
    public static final String ATTR_VFS_CONTEXT_PREFIX = "vfsContext_";
    /** 前驱流程实例引用路径 */
    public static final String ATTR_VFS_PREDECESSOR_REF = "vfsPredecessorRef";
    /** 对话结果路径 */
    public static final String ATTR_VFS_CONVERSATION_RESULT = "vfsConversationResult";
    /** 流程定义路径 */
    public static final String ATTR_VFS_DEF_PATH = "vfsDefPath";

    @Autowired
    private UnifiedVFSManager unifiedVFSManager;

    /** 内存缓存：processInstId -> { attrName -> vfsPath } */
    private final ConcurrentHashMap<String, Map<String, String>> cache = new ConcurrentHashMap<>();

    // ===== 索引文件路径 =====

    /**
     * 获取索引文件的 VFS 路径
     *
     * @param processInstId 流程实例 ID
     * @return VFS 路径字符串
     */
    private String getIndexFilePath(String processInstId) {
        return VfsFolder.processInst(processInstId).file(INDEX_FILE_NAME);
    }

    // ===== 内部读写方法 =====

    /**
     * 从 VFS 加载索引文件
     *
     * @param processInstId 流程实例 ID
     * @return 属性 Map，不存在时返回空 Map
     */
    private Map<String, String> loadFromVfs(String processInstId) {
        String indexFilePath = getIndexFilePath(processInstId);
        try {
            String content = unifiedVFSManager.readFileString(indexFilePath);
            if (content != null && !content.isEmpty()) {
                Map<String, String> attrs = JSON.parseObject(content, new TypeReference<Map<String, String>>() {});
                if (attrs != null) {
                    return attrs;
                }
            }
        } catch (Exception e) {
            log.warn("[VfsAttributeIndex] 从 VFS 加载索引失败: processInstId={}, error={}", processInstId, e.getMessage());
        }
        return new HashMap<>();
    }

    /**
     * 将索引写入 VFS
     *
     * @param processInstId 流程实例 ID
     * @param attrs         属性 Map
     */
    private void saveToVfs(String processInstId, Map<String, String> attrs) {
        String indexFilePath = getIndexFilePath(processInstId);
        try {
            String json = JSON.toJSONString(attrs);
            unifiedVFSManager.writeFileString(indexFilePath, json);
        } catch (Exception e) {
            log.error("[VfsAttributeIndex] 写入 VFS 索引失败: processInstId={}, error={}", processInstId, e.getMessage());
            throw new VfsOperationException("VFS 属性索引写入失败: processInstId=" + processInstId, e);
        }
    }

    /**
     * 获取或初始化内存缓存
     *
     * @param processInstId 流程实例 ID
     * @return 属性 Map（可修改）
     */
    private Map<String, String> getOrLoadCache(String processInstId) {
        return cache.computeIfAbsent(processInstId, k -> loadFromVfs(k));
    }

    // ===== 公开 API =====

    /**
     * 写入单条属性索引
     *
     * @param processInstId 流程实例 ID
     * @param attrName      属性名
     * @param vfsPath       VFS 路径值
     */
    public void saveAttribute(String processInstId, String attrName, String vfsPath) {
        Map<String, String> attrs = getOrLoadCache(processInstId);
        synchronized (attrs) {
            attrs.put(attrName, vfsPath);
            saveToVfs(processInstId, attrs);
        }
        log.debug("[VfsAttributeIndex] 保存属性: processInstId={}, attrName={}, vfsPath={}", processInstId, attrName, vfsPath);
    }

    /**
     * 批量写入属性索引
     *
     * @param processInstId 流程实例 ID
     * @param attrs         属性名 -> VFS 路径 Map
     */
    public void saveAttributeBatch(String processInstId, Map<String, String> attrs) {
        if (attrs == null || attrs.isEmpty()) {
            return;
        }
        Map<String, String> existing = getOrLoadCache(processInstId);
        synchronized (existing) {
            existing.putAll(attrs);
            saveToVfs(processInstId, existing);
        }
        log.debug("[VfsAttributeIndex] 批量保存属性: processInstId={}, count={}", processInstId, attrs.size());
    }

    /**
     * 读取单条属性索引
     *
     * @param processInstId 流程实例 ID
     * @param attrName      属性名
     * @return VFS 路径值，不存在时返回 null
     */
    public String getAttribute(String processInstId, String attrName) {
        Map<String, String> attrs = getOrLoadCache(processInstId);
        return attrs.get(attrName);
    }

    /**
     * 读取流程实例的所有属性索引
     *
     * @param processInstId 流程实例 ID
     * @return 不可修改的属性 Map，不存在时返回空 Map
     */
    public Map<String, String> getAllAttributes(String processInstId) {
        Map<String, String> attrs = getOrLoadCache(processInstId);
        return Collections.unmodifiableMap(new HashMap<>(attrs));
    }

    /**
     * 删除单条属性索引
     *
     * @param processInstId 流程实例 ID
     * @param attrName      属性名
     */
    public void deleteAttribute(String processInstId, String attrName) {
        Map<String, String> attrs = cache.get(processInstId);
        if (attrs == null) {
            return;
        }
        synchronized (attrs) {
            String removed = attrs.remove(attrName);
            if (removed != null) {
                saveToVfs(processInstId, attrs);
                log.debug("[VfsAttributeIndex] 删除属性: processInstId={}, attrName={}", processInstId, attrName);
            }
        }
    }

    /**
     * 删除流程实例的所有属性索引
     *
     * @param processInstId 流程实例 ID
     */
    public void deleteAllAttributes(String processInstId) {
        cache.remove(processInstId);
        try {
            unifiedVFSManager.delete(getIndexFilePath(processInstId));
            log.debug("[VfsAttributeIndex] 删除所有属性: processInstId={}", processInstId);
        } catch (Exception e) {
            log.warn("[VfsAttributeIndex] 删除索引文件失败: processInstId={}, error={}", processInstId, e.getMessage());
        }
    }
}