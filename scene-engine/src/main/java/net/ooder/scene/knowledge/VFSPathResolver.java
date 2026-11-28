package net.ooder.scene.knowledge;

import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.persistence.VfsFolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import net.ooder.scene.knowledge.VFSPathResolver;

/**
 * VFS路径解析器 - 从流程实例中解析VFS Folder对象。
 *
 * <p>★ 重构归一化：所有路径获取统一通过VfsFolder，消除硬编码路径拼接。</p>
 * <p>核心原则：所有动态知识存储在流程实例的VFS目录内，不使用流程外部地址。</p>
 *
 * <p>VFS目录结构（对齐VfsFolder）：</p>
 * <pre>
 * process-def/{flowDefId}/                         — 流程定义（只读）
 * process-def/{flowDefId}/activities/{actId}/      — 活动定义（只读）
 * process-inst/{instId}/                           — 流程实例（读写）
 * process-inst/{instId}/activities/{actId}/        — 活动实例（参与者读写）
 * process-inst/{instId}/.nlp-cache/                — NLP动态知识缓存
 * process-inst/{instId}/history/{historyId}/       — 历史快照（增量写）
 * process-inst/{instId}/archive/                   — 归档
 * process-inst/{instId}/.temp/                     — 临时文件
 * </pre>
 */
@Component
public class VFSPathResolver {

    private static final Logger log = LoggerFactory.getLogger(VFSPathResolver.class);

    /** NLP知识缓存目录名（唯一来源：VfsFolder） */
    private static final String NLP_CACHE_DIR = VfsFolder.DIR_KNOWLEDGE_CACHE;

    // ===== 扩展属性KEY =====
    public static final String EXT_VFS_BASE_PATH = "vfsBasePath";
    public static final String EXT_VFS_WORK_PATH = "vfsWorkPath";
    public static final String EXT_VFS_KNOWLEDGE_BASE_PATH = "vfsKnowledgeBasePath";
    public static final String EXT_VFS_CLS_BASE_PATH = "vfsClsBasePath";

    // ===== ★ VfsFolder接口：返回Folder对象，统一路径获取 =====

    /**
     * ★ 获取流程实例的VFS根Folder
     * 直接从ProcessInstance.getVfsRoot()获取，确保归一。
     */
    public VfsFolder resolveProcessFolder(ProcessInstance instance) {
        return instance.getVfsRoot();
    }

    /**
     * ★ 获取NLP知识缓存的VFS Folder
     * 路径: process-inst/{instanceId}/.nlp-cache
     */
    public VfsFolder resolveKnowledgeFolder(ProcessInstance instance) {
        return instance.getKnowledgeFolder();
    }

    /**
     * ★ 获取指定scope的知识文件VfsFolder + 文件名
     * 返回的VfsFolder对应知识缓存目录，文件名由调用方确定。
     */
    public VfsFolder resolveKnowledgeFolder(ProcessInstance instance, String scope, String scopeId) {
        VfsFolder knowledgeFolder = resolveKnowledgeFolder(instance);
        // 知识文件直接在.nlp-cache目录下，scope通过文件名区分
        return knowledgeFolder;
    }

    /**
     * ★ 获取指定scope的知识文件完整路径（VfsFolder + fileName）
     * 用于直接传给UnifiedVFSManager.readFile(folder, fileName)调用。
     */
    public String resolveKnowledgeFileName(String scope, String scopeId) {
        switch (scope) {
            case "flow":
                return "flow-knowledge.json";
            case "lane":
                return "lane-" + scopeId + "-knowledge.json";
            case "activity":
                return "activity-" + scopeId + "-knowledge.json";
            case "page":
                return "page-" + scopeId + ".json";
            case "conversation":
                return "conversation-" + scopeId + ".json";
            default:
                log.warn("[VFSPathResolver] Unknown scope: {}, using flow as default", scope);
                return "flow-knowledge.json";
        }
    }

    /**
     * ★ 获取活动实例的VFS Folder
     */
    public VfsFolder resolveActivityFolder(ProcessInstance instance, String activityId) {
        return instance.getActivityFolder(activityId);
    }

    /**
     * ★ 获取活动定义的VFS Folder
     */
    public VfsFolder resolveActivityDefFolder(String flowDefId, String activityId) {
        return VfsFolder.activityDef(flowDefId, activityId);
    }

    /**
     * ★ 获取历史快照VFS Folder
     */
    public VfsFolder resolveHistoryFolder(ProcessInstance instance, String historyId) {
        return instance.getHistoryFolder(historyId);
    }

    /**
     * ★ 获取归档VFS Folder
     */
    public VfsFolder resolveArchiveFolder(ProcessInstance instance) {
        return instance.getArchiveFolder();
    }

    /**
     * ★ 获取临时文件VFS Folder
     */
    public VfsFolder resolveTempFolder(ProcessInstance instance) {
        return instance.getTempFolder();
    }

    // ===== 旧String接口（@Deprecated，保留向后兼容） =====

    /**
     * @deprecated 使用 {@link #resolveProcessFolder(ProcessInstance)} 替代
     */
    @Deprecated
    public String resolveProcessBasePath(String instanceId, java.util.Map<String, Object> extensions) {
        if (extensions != null && extensions.containsKey(EXT_VFS_BASE_PATH)) {
            return (String) extensions.get(EXT_VFS_BASE_PATH);
        }
        return VfsFolder.processInst(instanceId).getPath() + "/";
    }

    /**
     * @deprecated 使用 {@link #resolveKnowledgeFolder(ProcessInstance)} 替代
     */
    @Deprecated
    public String resolveKnowledgeBasePath(String instanceId, java.util.Map<String, Object> extensions) {
        if (extensions != null && extensions.containsKey(EXT_VFS_KNOWLEDGE_BASE_PATH)) {
            return (String) extensions.get(EXT_VFS_KNOWLEDGE_BASE_PATH);
        }
        return resolveProcessBasePath(instanceId, extensions) + NLP_CACHE_DIR + "/";
    }

    /**
     * @deprecated 使用 {@link #resolveKnowledgeFolder(ProcessInstance)} + {@link #resolveKnowledgeFileName(String, String)} 替代
     */
    @Deprecated
    public String resolveKnowledgePath(String instanceId, java.util.Map<String, Object> extensions,
                                        String scope, String scopeId) {
        String basePath = resolveKnowledgeBasePath(instanceId, extensions);
        switch (scope) {
            case "flow":
                return basePath + "flow-knowledge.json";
            case "lane":
                return basePath + "lane-" + scopeId + "-knowledge.json";
            case "activity":
                return basePath + "activity-" + scopeId + "-knowledge.json";
            case "page":
                return basePath + "page-" + scopeId + ".json";
            case "conversation":
                return basePath + "conversation-" + scopeId + ".json";
            default:
                log.warn("[VFSPathResolver] Unknown scope: {}, using flow as default", scope);
                return basePath + "flow-knowledge.json";
        }
    }

    /**
     * @deprecated 使用 ProcessInstance.getActivityFolder(activityId) 替代
     */
    @Deprecated
    public String resolveActivityContextPath(String instanceId, String activityId) {
        return VfsFolder.activityInstContextFile(instanceId, activityId);
    }

    /**
     * 解析工程版本空间VFS路径（用于读取.cls文件）
     * 此路径不在VfsFolder标准目录结构中，保留String接口。
     */
    public String resolveProjectWorkPath(java.util.Map<String, Object> extensions) {
        if (extensions != null && extensions.containsKey(EXT_VFS_WORK_PATH)) {
            return (String) extensions.get(EXT_VFS_WORK_PATH);
        }
        return null;
    }

    /**
     * 解析cls文件基础VFS路径
     * 此路径不在VfsFolder标准目录结构中，保留String接口。
     */
    public String resolveClsBasePath(java.util.Map<String, Object> extensions) {
        if (extensions != null && extensions.containsKey(EXT_VFS_CLS_BASE_PATH)) {
            return (String) extensions.get(EXT_VFS_CLS_BASE_PATH);
        }
        return null;
    }

    /**
     * 将VFS路径信息写入ProcessInstance.extensions
     *
     * <p>在流程实例创建时调用，建立VFS路径与流程实例的强绑定。</p>
     */
    public void bindVfsPaths(ProcessInstance instance, String projectName, String versionNumber) {
        String instanceId = instance.getInstanceId();
        // ★ 使用VfsFolder统一获取路径
        VfsFolder processFolder = instance.getVfsRoot();
        String processBasePath = processFolder.getPath() + "/";

        instance.setExtension(EXT_VFS_BASE_PATH, processBasePath);
        instance.setExtension(EXT_VFS_KNOWLEDGE_BASE_PATH, processBasePath + NLP_CACHE_DIR + "/");
        instance.setExtension("projectName", projectName);

        // 如果有工程版本空间信息，也绑定
        if (projectName != null && versionNumber != null) {
            String vfsWorkPath = "form/" + projectName + "/versionspace/"
                + projectName + "VVVERSION" + versionNumber + "/";
            instance.setExtension(EXT_VFS_WORK_PATH, vfsWorkPath);
            instance.setExtension(EXT_VFS_CLS_BASE_PATH,
                vfsWorkPath + "src/main/resources/");
        }

        log.info("[VFSPathResolver] Bound VFS paths: instanceId={}, basePath={}, knowledgePath={}",
            instanceId, processBasePath, processBasePath + NLP_CACHE_DIR + "/");
    }

    /**
     * 生成VFS路径索引JSON（用于LLM感知流程内的VFS结构）
     */
    public java.util.Map<String, String> buildVfsPathIndex(String instanceId, java.util.Map<String, Object> extensions) {
        java.util.Map<String, String> index = new java.util.LinkedHashMap<>();
        index.put("processBasePath", resolveProcessBasePath(instanceId, extensions));
        index.put("knowledgeBasePath", resolveKnowledgeBasePath(instanceId, extensions));
        index.put("activityContextPattern", VfsFolder.activityInstPattern(instanceId));

        String workPath = resolveProjectWorkPath(extensions);
        if (workPath != null) {
            index.put("projectWorkPath", workPath);
        }

        String clsBase = resolveClsBasePath(extensions);
        if (clsBase != null) {
            index.put("clsBasePath", clsBase);
        }

        return index;
    }
}
