package net.ooder.scene.flow.persistence;

import net.ooder.scene.flow.constant.ContextLayer;
import net.ooder.scene.flow.constant.ProcessInstAttr;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 上下文读写门面 — 强制通过流程接口获取VFS地址后读写。
 * <p>
 * 所有上下文读写必须经过本类，禁止直接使用java.nio.file.Files或自行构造VFS路径。
 * VFS根路径优先从ProcessInst扩展属性(vfsRootPath)获取，降级到UnifiedVFSManager标准路径。
 * <p>
 * ★ 重构: 使用 ContextLayer / ProcessInstAttr 枚举替代硬编码字符串常量
 */
@Component
public class ContextAccessor {

    private static final Logger log = LoggerFactory.getLogger(ContextAccessor.class);

    /** 上下文层级常量 — 已迁移至 ContextLayer 枚举 */
    /** @deprecated 使用 ContextLayer.SYSTEM.layerName() 替代 */
    @Deprecated public static final String LAYER_SYSTEM = ContextLayer.SYSTEM.layerName();
    /** @deprecated 使用 ContextLayer.PROCESS.layerName() 替代 */
    @Deprecated public static final String LAYER_PROCESS = ContextLayer.PROCESS.layerName();
    /** @deprecated 使用 ContextLayer.KNOWLEDGE.layerName() 替代 */
    @Deprecated public static final String LAYER_KNOWLEDGE = ContextLayer.KNOWLEDGE.layerName();
    /** @deprecated 使用 ContextLayer.HISTORY.layerName() 替代 */
    @Deprecated public static final String LAYER_HISTORY = ContextLayer.HISTORY.layerName();
    /** @deprecated 使用 ContextLayer.WORKING.layerName() 替代 */
    @Deprecated public static final String LAYER_WORKING = ContextLayer.WORKING.layerName();
    /** @deprecated 使用 ContextLayer.EPHEMERAL.layerName() 替代 */
    @Deprecated public static final String LAYER_EPHEMERAL = ContextLayer.EPHEMERAL.layerName();

    /** 扩展属性Key常量 — 已迁移至 ProcessInstAttr 枚举 */
    /** @deprecated 使用 ProcessInstAttr.VFS_ROOT_PATH.key() 替代 */
    @Deprecated public static final String ATTR_VFS_ROOT_PATH = ProcessInstAttr.VFS_ROOT_PATH.key();
    /** @deprecated 使用 ProcessInstAttr.CONVERSATION_ID.key() 替代 */
    @Deprecated public static final String ATTR_CONVERSATION_ID = ProcessInstAttr.CONVERSATION_ID.key();
    /** @deprecated 使用 ProcessInstAttr.SESSION_ID.key() 替代 */
    @Deprecated public static final String ATTR_SESSION_ID = ProcessInstAttr.SESSION_ID.key();
    /** @deprecated 使用 ProcessInstAttr.SCENE_ID.key() 替代 */
    @Deprecated public static final String ATTR_SCENE_ID = ProcessInstAttr.SCENE_ID.key();
    /** @deprecated 使用 ProcessInstAttr.PAGE_ID.key() 替代 */
    @Deprecated public static final String ATTR_PAGE_ID = ProcessInstAttr.PAGE_ID.key();
    /** @deprecated 使用 ProcessInstAttr.WORK_MODE.key() 替代 */
    @Deprecated public static final String ATTR_WORK_MODE = ProcessInstAttr.WORK_MODE.key();
    /** @deprecated 使用 ProcessInstAttr.LAST_MESSAGE_AT.key() 替代 */
    @Deprecated public static final String ATTR_LAST_MESSAGE_AT = ProcessInstAttr.LAST_MESSAGE_AT.key();
    /** @deprecated 使用 ProcessInstAttr.MESSAGE_COUNT.key() 替代 */
    @Deprecated public static final String ATTR_MESSAGE_COUNT = ProcessInstAttr.MESSAGE_COUNT.key();

    @Autowired
    private UnifiedVFSManager vfsManager;

    @Autowired(required = false)
    private ProcessInstAttributeAccessor processInstAttributeAccessor;

    /**
     * 读取上下文层。
     * <p>
     * ★ 通过VfsFolder.processInst()获取读写Folder，再读取context子目录。
     *
     * @param processInstId 流程实例ID
     * @param layer         上下文层级 (system/process/knowledge/history/working/ephemeral)
     * @return 上下文数据，不存在则返回null
     */
    public Map<String, Object> readContext(String processInstId, String layer) {
        if (processInstId == null || layer == null) {
            log.warn("[ContextAccessor] readContext参数为空: processInstId={}, layer={}", processInstId, layer);
            return null;
        }
        VfsFolder instFolder = VfsFolder.processInst(processInstId);
        return vfsManager.readFile(instFolder, "context/" + layer + ".json");
    }

    /**
     * 写入上下文层。
     * ★ 通过VfsFolder.processInst()获取读写Folder，再写入context子目录。
     */
    public void writeContext(String processInstId, String layer, Map<String, Object> data) {
        if (processInstId == null || layer == null) {
            log.warn("[ContextAccessor] writeContext参数为空: processInstId={}, layer={}", processInstId, layer);
            return;
        }
        VfsFolder instFolder = VfsFolder.processInst(processInstId);
        vfsManager.writeFile(instFolder, "context/" + layer + ".json", data != null ? data : new HashMap<>());
    }

    /**
     * 读取上下文层（字符串内容，如prompt.md）
     * ★ 通过VfsFolder.processInst()获取Folder
     */
    public String readContextString(String processInstId, String layer, String fileName) {
        VfsFolder instFolder = VfsFolder.processInst(processInstId);
        return vfsManager.readFileString(instFolder, "context/" + layer + "/" + fileName);
    }

    /**
     * 写入上下文层（字符串内容）
     * ★ 通过VfsFolder.processInst()获取Folder
     */
    public void writeContextString(String processInstId, String layer, String fileName, String content) {
        VfsFolder instFolder = VfsFolder.processInst(processInstId);
        vfsManager.writeFileString(instFolder, "context/" + layer + "/" + fileName, content);
    }

    /**
     * 读取流程定义级文件（如prompt.md、tools.json）
     * 路径: process-def/{flowDefId}/{fileName}
     * ★ 通过VfsFolder.processDef()获取只读Folder
     */
    public String readFlowDefFile(String flowDefId, String fileName) {
        VfsFolder folder = VfsFolder.processDef(flowDefId);
        return vfsManager.readFileString(folder, fileName);
    }

    /**
     * 读取活动定义级文件（如prompt.md）
     * 路径: process-def/{flowDefId}/activities/{activityId}/{fileName}
     * ★ 通过VfsFolder.activityDef()获取只读Folder
     */
    public String readActivityDefFile(String flowDefId, String activityId, String fileName) {
        VfsFolder folder = VfsFolder.activityDef(flowDefId, activityId);
        return vfsManager.readFileString(folder, fileName);
    }

    /**
     * 读取活动实例工作上下文
     * ★ 通过VfsFolder.activityInst()获取Folder
     */
    public Map<String, Object> readActivityWorking(String processInstId, String activityId) {
        VfsFolder folder = VfsFolder.activityInst(processInstId, activityId);
        return vfsManager.readFile(folder, "working.json");
    }

    /**
     * 写入活动实例工作上下文
     * ★ 通过VfsFolder.activityInst()获取Folder
     */
    public void writeActivityWorking(String processInstId, String activityId, Map<String, Object> data) {
        VfsFolder folder = VfsFolder.activityInst(processInstId, activityId);
        vfsManager.writeFile(folder, "working.json", data);
    }

    /**
     * 读取活动实例历史摘要
     * ★ 通过VfsFolder.activityInst()获取Folder
     */
    public Map<String, Object> readActivityHistory(String processInstId, String activityId) {
        VfsFolder folder = VfsFolder.activityInst(processInstId, activityId);
        return vfsManager.readFile(folder, "history.json");
    }

    /**
     * 写入活动实例历史摘要
     * ★ 通过VfsFolder.activityInst()获取Folder
     */
    public void writeActivityHistory(String processInstId, String activityId, Map<String, Object> data) {
        VfsFolder folder = VfsFolder.activityInst(processInstId, activityId);
        vfsManager.writeFile(folder, "history.json", data);
    }

    /**
     * 检查上下文层是否存在
     */
    public boolean contextExists(String processInstId, String layer) {
        String vfsPath = resolveContextPath(processInstId, layer);
        return vfsManager.exists(vfsPath);
    }

    /**
     * 解析上下文VFS路径。
     * 优先从ProcessInst扩展属性获取vfsRootPath，降级到标准路径。
     */
    private String resolveContextPath(String processInstId, String layer) {
        // 1. 尝试从流程实例扩展属性获取VFS根路径
        if (processInstAttributeAccessor != null) {
            try {
                String vfsRoot = processInstAttributeAccessor.getAttribute(processInstId, ATTR_VFS_ROOT_PATH);
                if (vfsRoot != null && !vfsRoot.isEmpty()) {
                    return vfsRoot + "/context/" + layer + ".json";
                }
            } catch (Exception e) {
                log.debug("[ContextAccessor] 从流程实例获取vfsRootPath失败: {}", e.getMessage());
            }
        }
        // 2. 降级到UnifiedVFSManager标准路径
        return vfsManager.getLayerPath(processInstId, layer);
    }
}
