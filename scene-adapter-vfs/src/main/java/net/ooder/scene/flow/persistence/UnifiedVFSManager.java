package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.vfs.ct.CtVfsFactory;
import net.ooder.vfs.ct.CtVfsService;
import net.ooder.common.JDSException;
import net.ooder.common.md5.MD5InputStream;
import net.ooder.vfs.Folder;
import net.ooder.vfs.FileInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 统一VFS管理器 — 所有文件操作必须通过VFS通道。
 *
 * <p>核心原则：禁止直接读取本地文件。VFS 归一化驱动为 {@link CtVfsService}
 * （由 {@link CtVfsFactory#getCtVfsService()} 获取），它是框架底层核心依赖，
 * 内部自带远程 VFS 连接、本地缓存与库表降级，在持有 JDS 上下文的进程内直接调用，
 * 无需经外部 HTTP 连接。</p>
 *
 * <ul>
 *   <li>写入：内存缓存 + CtVfsService.saveFileAsContent（落 JDS VFS 库表）</li>
 *   <li>读取：内存缓存 → CtVfsService.readFileAsString / downLoad</li>
 *   <li>VFS不可用时（当前线程无 JDS 上下文）：抛出 VfsUnavailableException，而非降级到本地直读</li>
 * </ul>
 */
@Component
public class UnifiedVFSManager {

    private static final Logger log = LoggerFactory.getLogger(UnifiedVFSManager.class);

    /** 内存缓存 */
    private final Map<String, Map<String, Object>> fileCache = new ConcurrentHashMap<>();
    private final Map<String, String> stringCache = new ConcurrentHashMap<>();

    /**
     * ★ 入口闭环 C5-b(2026-09-24)：**纯缓存失效**（只清本地内存副本，**绝不动远端文件**）。
     *
     * <p>与 {@link #delete(String)} 的本质区别：{@code delete} 在清缓存之后会真的调用
     * {@code vfs().deleteFile(vfsPath)} 删除远端 VFS 文件（:689-698）——
     * 绝不可用于"让缓存重新读一次"的场景，否则等于删档。</p>
     *
     * <p>用途：流程定义/配置文件被外部修改后，由变更通知链路按路径失效，下次读取自然回源。</p>
     *
     * @param vfsPath VFS 路径
     * @return 实际清除的缓存条目数（0/1/2：fileCache 与 stringCache 各计一条）
     */
    public int evict(String vfsPath) {
        if (vfsPath == null || vfsPath.trim().isEmpty()) return 0;
        String path = vfsPath.trim();
        int n = 0;
        if (fileCache.remove(path) != null) n++;
        if (stringCache.remove(path) != null) n++;
        if (n > 0) {
            log.info("[UnifiedVFS] 缓存已失效(仅本地): path={}, cleared={}", path, n);
        }
        return n;
    }

    /**
     * 获取 CtVfsService（框架底层统一 VFS 驱动）。
     * 要求在持有 JDS 上下文的线程内调用（scene-engine 作为引擎运行于 JDS 宿主进程内）。
     */
    private CtVfsService vfs() {
        CtVfsService s = CtVfsFactory.getCtVfsService();
        if (s == null) {
            throw new VfsUnavailableException("CtVfsService 不可用 — 当前线程无 JDS 上下文，请确保 scene-engine 运行于 JDS 宿主进程内");
        }
        return s;
    }

    /**
     * 确保VFS驱动可用 — 不可用时抛出异常
     */
    private void ensureVfsAvailable() {
        if (CtVfsFactory.getCtVfsService() == null) {
            throw new VfsUnavailableException("CtVfsService 未注入 — 请确保 scene-engine 运行于 JDS 宿主进程（具备 JDS 上下文）");
        }
    }

    /** 写入文本内容 */
    private void writeRaw(String path, String content) {
        try {
            vfs().saveFileAsContent(path, content, "UTF-8");
        } catch (JDSException e) {
            throw new VfsOperationException("VFS写入失败: " + path, e);
        }
    }

    /** 读取文本内容（不存在返回 null） */
    private String readRaw(String path) {
        try {
            StringBuffer sb = vfs().readFileAsString(path, "UTF-8");
            return sb != null ? sb.toString() : null;
        } catch (JDSException e) {
            return null;
        }
    }

    /** 读取二进制内容（不存在返回 null） */
    private byte[] readBytesRaw(String path) {
        try {
            MD5InputStream is = vfs().downLoad(path);
            if (is == null) return null;
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            is.close();
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    /** 文件是否存在 */
    private boolean existsRaw(String path) {
        try {
            return vfs().getFileByPath(path) != null;
        } catch (JDSException e) {
            return false;
        }
    }

    // ===== 路径构建方法 =====

    /** 流程实例根路径 */
    public String getProcessInstPath(String processInstId) {
        return VfsFolder.processInst(processInstId).getPath();
    }

    /** Layer路径: context/system.json, context/process.json, etc */
    public String getLayerPath(String processInstId, String layer) {
        return getProcessInstPath(processInstId) + "/context/" + layer + ".json";
    }

    /** 活动上下文路径 */
    public String getActivityPath(String processInstId, String activityId) {
        return getProcessInstPath(processInstId) + "/activities/" + activityId;
    }

    /** 活动WORKING层路径 */
    public String getActivityWorkingPath(String processInstId, String activityId) {
        return getActivityPath(processInstId, activityId) + "/working.json";
    }

    /** 活动HISTORY层路径(压缩摘要) */
    public String getActivityHistoryPath(String processInstId, String activityId) {
        return getActivityPath(processInstId, activityId) + "/history.json";
    }

    /** 活动输出路径 */
    public String getActivityOutputPath(String processInstId, String activityId) {
        return getActivityPath(processInstId, activityId) + "/output.json";
    }

    /** 历史快照路径 */
    public String getHistorySnapshotPath(String processInstId, String historyId) {
        return getProcessInstPath(processInstId) + "/history/" + historyId;
    }

    /** 知识路径: knowledge/flow/, knowledge/lane/{laneId}/, knowledge/activity/{actId}/ */
    public String getKnowledgePath(String processInstId, String scope, String scopeId) {
        String base = getProcessInstPath(processInstId) + "/knowledge";
        if ("flow".equals(scope)) return base + "/flow";
        if ("lane".equals(scope)) return base + "/lane/" + scopeId;
        if ("activity".equals(scope)) return base + "/activity/" + scopeId;
        if ("page".equals(scope)) return base + "/page/" + scopeId;
        if ("conversation".equals(scope)) return base + "/conversation";
        return base + "/" + scope + "/" + scopeId;
    }

    /** 归档路径 */
    public String getArchivePath(String processInstId) {
        return getProcessInstPath(processInstId) + "/archive";
    }

    // ===== VfsFolder接口：统一路径获取和权限校验 =====

    /**
     * ★ 从VfsFolder读取文件 — 带权限校验
     * 所有VFS消费端应通过此方法读取，确保路径归一和权限合规。
     */
    public Map<String, Object> readFile(VfsFolder folder, String fileName) {
        if (folder.isReadOnly()) {
            log.debug("[UnifiedVFS] 读取只读Folder: {}", folder);
        }
        return readFile(folder.file(fileName));
    }

    /**
     * ★ 向VfsFolder写入文件 — 带权限校验
     * 只读Folder会抛出VfsOperationException。
     */
    public void writeFile(VfsFolder folder, String fileName, Map<String, Object> data) {
        if (!folder.isWritable()) {
            throw new VfsOperationException("VFS写入被拒绝: Folder[" + folder.getFolderType() + "]是只读的 — " + folder.getPath());
        }
        if (folder.isAppendOnly()) {
            log.info("[UnifiedVFS] 追加写入到历史Folder: {}/{}", folder, fileName);
        }
        // ★ 确保目录存在
        ensureFolderExists(folder);
        writeFile(folder.file(fileName), data);
    }

    /**
     * ★ 从VfsFolder读取字符串文件 — 带权限校验
     */
    public String readFileString(VfsFolder folder, String fileName) {
        if (folder.isReadOnly()) {
            log.debug("[UnifiedVFS] 读取只读Folder: {}", folder);
        }
        return readFileString(folder.file(fileName));
    }

    /**
     * ★ 向VfsFolder写入字符串文件 — 带权限校验
     */
    public void writeFileString(VfsFolder folder, String fileName, String content) {
        if (!folder.isWritable()) {
            throw new VfsOperationException("VFS写入被拒绝: Folder[" + folder.getFolderType() + "]是只读的 — " + folder.getPath());
        }
        // ★ 确保目录存在
        ensureFolderExists(folder);
        writeFileString(folder.file(fileName), content);
    }

    /**
     * ★ 在VfsFolder下创建子目录 — 带权限校验
     * 用于Skills执行过程中申请临时VFS地址。
     */
    public VfsFolder createSubFolder(VfsFolder parent, String subFolderName, VfsFolder.FolderType type) {
        if (!parent.isWritable()) {
            throw new VfsOperationException("VFS创建子目录被拒绝: Folder[" + parent.getFolderType() + "]是只读的 — " + parent.getPath());
        }
        VfsFolder subFolder = parent.subFolder(subFolderName, type);
        // 通过 CtVfsService 创建目录
        try {
            vfs().mkDir(subFolder.getPath());
        } catch (JDSException e) {
            log.warn("[UnifiedVFS] 创建子Folder失败: {}, msg={}", subFolder, e.getMessage());
        }
        log.info("[UnifiedVFS] 创建子Folder: {} (type={})", subFolder, type);
        return subFolder;
    }

    /**
     * ★ 确保VfsFolder对应的目录存在 — 不存在则创建
     * 幂等：目录已存在时直接返回。
     */
    public void ensureFolderExists(VfsFolder folder) {
        if (folder == null) {
            return;
        }
        try {
            String path = folder.getPath();
            if (path == null || path.isEmpty()) return;
            // 幂等检查：目录已存在则跳过
            if (existsRaw(path)) {
                return;
            }
            vfs().mkDir(path);
            log.info("[UnifiedVFS] ensureFolderExists: 已创建目录 {}", path);
        } catch (Exception e) {
            // 目录可能已存在（并发创建），或VFS自动创建父目录 — 记录日志不抛出
            log.debug("[UnifiedVFS] ensureFolderExists: path={}, msg={}", folder.getPath(), e.getMessage());
        }
    }

    /**
     * ★ 检查VfsFolder下文件是否存在
     */
    public boolean exists(VfsFolder folder, String fileName) {
        return exists(folder.file(fileName));
    }

    /**
     * ★ 列出VfsFolder下的文件
     */
    public java.util.List<String> listFiles(VfsFolder folder) {
        return listFiles(folder.getPath());
    }

    // ===== 读写方法 =====

    /**
     * 写入VFS — 通过 CtVfsService（统一驱动，落 JDS VFS 库表）
     */
    public void writeFile(String vfsPath, Map<String, Object> data) {
        String json = JSON.toJSONString(data, JSONWriter.Feature.PrettyFormat);
        fileCache.put(vfsPath, data);
        stringCache.remove(vfsPath);

        try {
            ensureVfsAvailable();
            writeRaw(vfsPath, json);
        } catch (VfsUnavailableException e) {
            // ★ 移除本地VFS fallback — 直接抛出异常，确保数据一致性
            throw new VfsOperationException("VFS不可用，无法写入: " + vfsPath + " — 请确保运行于 JDS 宿主进程", e);
        }
    }

    /**
     * 读取VFS — 优先内存缓存，否则通过 CtVfsService
     */
    public Map<String, Object> readFile(String vfsPath) {
        // 1. 内存缓存
        Map<String, Object> cached = fileCache.get(vfsPath);
        if (cached != null) return new HashMap<>(cached);

        // 2. CtVfsService
        try {
            ensureVfsAvailable();
            String content = readRaw(vfsPath);
            if (content != null && !content.isEmpty()) {
                Map<String, Object> data = JSON.parseObject(content, Map.class);
                fileCache.put(vfsPath, data);
                return new HashMap<>(data);
            }
        } catch (VfsUnavailableException e) {
            // ★ 移除本地VFS fallback — 直接抛出异常
            throw new VfsOperationException("VFS不可用，无法读取: " + vfsPath + " — 请确保运行于 JDS 宿主进程", e);
        } catch (Exception e) {
            log.warn("[UnifiedVFS] CtVfsService读取失败: path={}, error={}", vfsPath, e.getMessage());
        }
        return null;
    }

    // ===== ★ VfsFolder接口的文件夹操作（split/combine/archive/routeBack） =====

    /**
     * ★ 克隆活动目录(split/restore场景) — 基于VfsFolder
     */
    public void cloneActivityFolder(VfsFolder sourceFolder, VfsFolder targetFolder) {
        Map<String, Object> working = readFile(sourceFolder, "working.json");
        Map<String, Object> history = readFile(sourceFolder, "history.json");
        Map<String, Object> output = readFile(sourceFolder, "output.json");

        if (working != null) {
            Map<String, Object> clonedWorking = new HashMap<>(working);
            clonedWorking.put("_clonedFrom", sourceFolder.getActivityInstId());
            clonedWorking.put("_clonedAt", System.currentTimeMillis());
            writeFile(targetFolder, "working.json", clonedWorking);
        }
        if (history != null) {
            writeFile(targetFolder, "history.json", new HashMap<>(history));
        }
        if (output != null) {
            writeFile(targetFolder, "output.json", new HashMap<>(output));
        }

        log.info("[UnifiedVFS] Cloned activity folder: {} -> {}", sourceFolder, targetFolder);
    }

    /**
     * ★ 合并多个活动目录到目标活动(combine场景) — 基于VfsFolder
     */
    public void mergeActivityFolders(java.util.List<VfsFolder> sourceFolders, VfsFolder targetFolder) {
        Map<String, Object> mergedWorking = new HashMap<>();
        java.util.List<Map<String, Object>> branchOutputs = new java.util.ArrayList<>();

        for (VfsFolder sourceFolder : sourceFolders) {
            Map<String, Object> working = readFile(sourceFolder, "working.json");
            if (working != null) {
                mergedWorking.putAll(working);
                branchOutputs.add(working);
            }
        }

        mergedWorking.put("_mergedFrom", sourceFolders.stream().map(VfsFolder::getActivityInstId).toArray());
        mergedWorking.put("_mergedOutputs", branchOutputs);
        writeFile(targetFolder, "working.json", mergedWorking);

        log.info("[UnifiedVFS] Merged {} activity folders into {}", sourceFolders.size(), targetFolder);
    }

    /**
     * ★ 从历史快照恢复(restore场景) — 基于VfsFolder
     */
    public void restoreFromHistory(VfsFolder historyFolder, VfsFolder targetActivityFolder, VfsFolder processInstFolder) {
        Map<String, Object> snapshot = readFile(historyFolder, "context.json");
        if (snapshot != null) {
            Map<String, Object> restored = new HashMap<>(snapshot);
            restored.put("_restoredFrom", historyFolder.getActivityInstId());
            restored.put("_restoredAt", System.currentTimeMillis());
            writeFile(targetActivityFolder, "working.json", restored);
        }

        Map<String, Object> knowledgeSnapshot = readFile(historyFolder, "knowledge.json");
        if (knowledgeSnapshot != null && processInstFolder != null) {
            writeFile(processInstFolder, "context/knowledge.json", knowledgeSnapshot);
        }

        log.info("[UnifiedVFS] Restored from history {} to activity {}", historyFolder, targetActivityFolder);
    }

    /**
     * ★ 保存历史快照(routeTo时保存当前活动状态) — 基于VfsFolder
     */
    public void saveHistorySnapshot(VfsFolder historyFolder, Map<String, Object> context, Map<String, Object> knowledgeSnapshot) {
        writeFile(historyFolder, "context.json", context);
        if (knowledgeSnapshot != null) {
            writeFile(historyFolder, "knowledge.json", knowledgeSnapshot);
        }
        log.debug("[UnifiedVFS] Saved history snapshot: {}", historyFolder);
    }

    /**
     * ★ 归档流程(完成时) — 基于VfsFolder
     */
    public void archiveProcess(VfsFolder archiveFolder, Map<String, Object> archiveContext, Map<String, Object> summary) {
        writeFile(archiveFolder, "context.json", archiveContext);
        if (summary != null) {
            writeFile(archiveFolder, "summary.json", summary);
        }
        log.info("[UnifiedVFS] Archived process: {}", archiveFolder);
    }

    // ===== 回收站 / 属性索引 / 版本元数据 增强方法（对齐 CtVfsService 归一能力） =====

    /**
     * 从回收站恢复文件 — 经 CtVfsService.restore
     * @param vfsPath 原始 VFS 相对路径
     * @return 是否恢复成功
     */
    public boolean restoreFile(String vfsPath) {
        if (CtVfsFactory.getCtVfsService() == null) return false;
        try {
            return "true".equals(vfs().restore(vfsPath));
        } catch (Exception e) {
            log.error("[UnifiedVFS] restoreFile failed: {}", vfsPath, e);
            return false;
        }
    }

    /**
     * 写入流程实例的 VFS 属性索引（对齐旧模型 VFS_FILE_VIEW / VFS_FILE_RIGHT 可写能力）
     * @param processInstId 流程实例 ID
     * @param attributes 属性键值
     * @return 是否写入成功
     */
    public boolean writeAttributeIndex(String processInstId, java.util.Map<String, String> attributes) {
        if (CtVfsFactory.getCtVfsService() == null) return false;
        try {
            return "true".equals(vfs().writeAttributeIndex(processInstId, attributes));
        } catch (Exception e) {
            log.error("[UnifiedVFS] writeAttributeIndex failed: {}", processInstId, e);
            return false;
        }
    }

    /**
     * 读取流程实例的 VFS 属性索引（含版本元数据，对齐旧模型 VFS_FILE_VERSION）
     * @param processInstId 流程实例 ID
     * @param attr 可选属性名，null 返回全部
     * @return 索引 JSON 字符串，或 null
     */
    public String readAttributeIndex(String processInstId, String attr) {
        if (CtVfsFactory.getCtVfsService() == null) return null;
        try {
            return vfs().readAttributeIndex(processInstId, attr);
        } catch (Exception e) {
            log.error("[UnifiedVFS] readAttributeIndex failed: {}", processInstId, e);
            return null;
        }
    }

    /**
     * 列出回收站内容（对齐旧模型 IS_RECYCLED 视图）
     * @return 回收站条目 JSON 数组字符串
     */
    public String listTrash() {
        if (CtVfsFactory.getCtVfsService() == null) return "[]";
        try {
            return vfs().listTrash();
        } catch (Exception e) {
            log.error("[UnifiedVFS] listTrash failed", e);
            return "[]";
        }
    }

    /**
     * 读取文件版本元数据（对齐旧模型 VFS_FILE_VERSION.INDEX_NUM / HASH / PERSON_ID）。
     * 元数据由 CtVfsService 在每次写入时维护于 .vfs-meta.json。
     * @param vfsPath 文件 VFS 相对路径
     * @return 元数据 Map，或空 Map（文件不存在时）
     */
    public java.util.Map<String, Object> getFileMeta(String vfsPath) {
        if (vfsPath == null || vfsPath.isEmpty()) return new java.util.LinkedHashMap<>();
        // 元数据 sidecar 与文件同目录，文件名 .vfs-meta.json
        String metaPath = vfsPath.contains("/")
            ? vfsPath.substring(0, vfsPath.lastIndexOf('/') + 1) + ".vfs-meta.json"
            : ".vfs-meta.json";
        byte[] content = readBytesRaw(metaPath);
        if (content == null || content.length == 0) return new java.util.LinkedHashMap<>();
        try {
            return com.alibaba.fastjson2.JSON.parseObject(
                new String(content, java.nio.charset.StandardCharsets.UTF_8), java.util.Map.class);
        } catch (Exception e) {
            return new java.util.LinkedHashMap<>();
        }
    }

    // ===== 旧String接口方法（@Deprecated，保留向后兼容） =====

    /** @deprecated 使用 {@link #cloneActivityFolder(VfsFolder, VfsFolder)} 替代 */
    @Deprecated
    public void cloneActivityFolder(String processInstId, String sourceActivityId, String targetActivityId) {
        cloneActivityFolder(
            VfsFolder.activityInst(processInstId, sourceActivityId),
            VfsFolder.activityInst(processInstId, targetActivityId));
    }

    /** @deprecated 使用 {@link #mergeActivityFolders(List, VfsFolder)} 替代 */
    @Deprecated
    public void mergeActivityFolders(String processInstId, String[] sourceActivityIds, String targetActivityId) {
        java.util.List<VfsFolder> sourceFolders = new java.util.ArrayList<>();
        for (String sourceId : sourceActivityIds) {
            sourceFolders.add(VfsFolder.activityInst(processInstId, sourceId));
        }
        mergeActivityFolders(sourceFolders, VfsFolder.activityInst(processInstId, targetActivityId));
    }

    /** @deprecated 使用 {@link #restoreFromHistory(VfsFolder, VfsFolder, VfsFolder)} 替代 */
    @Deprecated
    public void restoreFromHistory(String processInstId, String historyId, String targetActivityId) {
        restoreFromHistory(
            VfsFolder.activityHistory(processInstId, historyId),
            VfsFolder.activityInst(processInstId, targetActivityId),
            VfsFolder.processInst(processInstId));
    }

    /** @deprecated 使用 {@link #saveHistorySnapshot(VfsFolder, Map, Map)} 替代 */
    @Deprecated
    public void saveHistorySnapshot(String processInstId, String activityId, String historyId,
                                     Map<String, Object> context, Map<String, Object> knowledgeSnapshot) {
        saveHistorySnapshot(VfsFolder.activityHistory(processInstId, historyId), context, knowledgeSnapshot);
    }

    /** @deprecated 使用 {@link #archiveProcess(VfsFolder, Map, Map)} 替代 */
    @Deprecated
    public void archiveProcess(String processInstId, Map<String, Object> archiveContext, Map<String, Object> summary) {
        archiveProcess(VfsFolder.archive(processInstId), archiveContext, summary);
    }

    // ===== 分层上下文方法 =====

    /** 写入指定层 */
    public void writeLayer(String processInstId, String layer, Map<String, Object> data) {
        writeFile(getLayerPath(processInstId, layer), data);
    }

    /** 读取指定层 */
    public Map<String, Object> readLayer(String processInstId, String layer) {
        return readFile(getLayerPath(processInstId, layer));
    }

    /** 写入知识 */
    public void writeKnowledge(String processInstId, String scope, String scopeId, String layer, Map<String, Object> data) {
        String path = getKnowledgePath(processInstId, scope, scopeId) + "/" + layer + ".json";
        writeFile(path, data);
    }

    /** 读取知识 */
    public Map<String, Object> readKnowledge(String processInstId, String scope, String scopeId, String layer) {
        String path = getKnowledgePath(processInstId, scope, scopeId) + "/" + layer + ".json";
        return readFile(path);
    }

    // ===== VFS接口增强方法 =====

    /**
     * 检查VFS路径是否存在 — 通过 CtVfsService
     */
    public boolean exists(String vfsPath) {
        if (vfsPath == null || vfsPath.isEmpty()) return false;
        if (fileCache.containsKey(vfsPath) || stringCache.containsKey(vfsPath)) return true;
        return existsRaw(vfsPath);
    }

    /**
     * 列出VFS目录下的文件 — 通过 CtVfsService
     */
    public java.util.List<String> listFiles(String dirPath) {
        try {
            if (CtVfsFactory.getCtVfsService() == null) return new java.util.ArrayList<>();
            Folder folder = vfs().getFolderByPath(dirPath);
            if (folder == null) return new java.util.ArrayList<>();
            java.util.List<String> names = new java.util.ArrayList<>();
            List<Folder> subFolders = folder.getChildrenList();
            if (subFolders != null) {
                for (Folder f : subFolders) names.add(f.getName());
            }
            List<FileInfo> files = folder.getFileList();
            if (files != null) {
                for (FileInfo f : files) names.add(f.getName());
            }
            return names;
        } catch (Exception e) {
            log.warn("[UnifiedVFS] listFiles失败: {}", e.getMessage());
            return new java.util.ArrayList<>();
        }
    }

    /**
     * 写入字符串内容到VFS — 通过 CtVfsService
     */
    public void writeFileString(String vfsPath, String content) {
        stringCache.put(vfsPath, content);
        fileCache.remove(vfsPath);

        try {
            ensureVfsAvailable();
            writeRaw(vfsPath, content);
        } catch (VfsUnavailableException e) {
            // ★ 移除本地VFS fallback — 直接抛出异常，确保数据一致性
            throw new VfsOperationException("VFS不可用，无法写入: " + vfsPath + " — 请确保运行于 JDS 宿主进程", e);
        }
    }

    /**
     * ★★★ 2026-09-22：写入**二进制**内容到 VFS —— 与 {@link #readFileBytes} 对称。
     *
     * <p><b>为什么必须存在</b>：调用方若用 {@code writeFileString(path, new String(bytes, UTF_8))}
     * 落盘二进制（.xls/.xlsx/.docx/.pdf…），会在「字节→String→再编码」往返中**永久失真**
     * （非法 UTF-8 序列被替换为 U+FFFD）。实测后果：渠道② 上传的业务流水经此写入 VFS 后，
     * 回读物化再解析恒失败（{@code parsed=false}），进而"回读命中却不干活"。</p>
     */
    public void writeFileBytes(String vfsPath, byte[] bytes) {
        if (vfsPath == null || bytes == null) {
            return;
        }
        stringCache.remove(vfsPath);
        fileCache.remove(vfsPath);
        try {
            ensureVfsAvailable();
            writeBytesRaw(vfsPath, bytes);
        } catch (VfsUnavailableException e) {
            throw new VfsOperationException("VFS不可用，无法写入二进制: " + vfsPath
                + " — 请确保运行于 JDS 宿主进程", e);
        }
    }

    /** 写入二进制内容（走 CtVfsService.upload，字节原样上送，不做编码转换） */
    private void writeBytesRaw(String path, byte[] bytes) {
        try {
            vfs().upload(path, new MD5InputStream(new java.io.ByteArrayInputStream(bytes)), null);
        } catch (JDSException e) {
            throw new VfsOperationException("VFS二进制写入失败: " + path, e);
        }
    }

    /**
     * 从VFS读取字符串内容 — 优先内存缓存，否则通过 CtVfsService
     */
    public String readFileString(String vfsPath) {
        // 1. 内存缓存
        String cached = stringCache.get(vfsPath);
        if (cached != null) return cached;

        // 2. CtVfsService
        try {
            ensureVfsAvailable();
            String content = readRaw(vfsPath);
            if (content != null && !content.isEmpty()) {
                stringCache.put(vfsPath, content);
                return content;
            }
        } catch (VfsUnavailableException e) {
            // ★ 移除本地VFS fallback — 直接抛出异常
            throw new VfsOperationException("VFS不可用，无法读取: " + vfsPath + " — 请确保运行于 JDS 宿主进程", e);
        } catch (Exception e) {
            log.warn("[UnifiedVFS] CtVfsService读取失败: path={}, error={}", vfsPath, e.getMessage());
        }
        return null;
    }

    /**
     * ★ 从VFS读取二进制内容 — 供DocView前端PDF.js/mammoth.js渲染使用。
     */
    public byte[] readFileBytes(String vfsPath) {
        try {
            ensureVfsAvailable();
            byte[] bytes = readBytesRaw(vfsPath);
            if (bytes != null && bytes.length > 0) {
                return bytes;
            }
        } catch (VfsUnavailableException e) {
            // ★ 移除本地VFS fallback
            throw new VfsOperationException("VFS不可用，无法读取二进制: " + vfsPath + " — 请确保运行于 JDS 宿主进程", e);
        } catch (Exception e) {
            log.warn("[UnifiedVFS] readFileBytes失败: path={}, error={}", vfsPath, e.getMessage());
        }
        return null;
    }

    /**
     * 删除VFS路径 — 通过 CtVfsService
     */
    public void delete(String vfsPath) {
        fileCache.remove(vfsPath);
        stringCache.remove(vfsPath);

        try {
            if (CtVfsFactory.getCtVfsService() != null) {
                FileInfo fileInfo = vfs().getFileByPath(vfsPath);
                if (fileInfo != null && fileInfo.getID() != null) {
                    vfs().deleteFile(fileInfo.getID());
                }
            }
        } catch (Exception e) {
            log.warn("[UnifiedVFS] CtVfsService删除失败: path={}, error={}", vfsPath, e.getMessage());
        }
    }

    /**
     * ★ VFS原生文件复制 — 委托给 CtVfsService（downLoad + saveFileAsContent），禁止自行实现read+write逻辑。
     * <p>使用场景：ProcessInstCloner克隆对话文件时，应调用此方法而非手动read+write。</p>
     *
     * @param sourcePath 源VFS路径
     * @param targetPath 目标VFS路径
     * @return true=复制成功, false=源文件不存在或复制失败
     */
    public boolean copyFile(String sourcePath, String targetPath) {
        if (sourcePath == null || targetPath == null) return false;
        try {
            // 1. 内存缓存同步
            Map<String, Object> cachedMap = fileCache.get(sourcePath);
            if (cachedMap != null) {
                fileCache.put(targetPath, new HashMap<>(cachedMap));
            }
            String cachedStr = stringCache.get(sourcePath);
            if (cachedStr != null) {
                stringCache.put(targetPath, cachedStr);
            }

            // 2. 委托 CtVfsService 原生 copy（downLoad 源 → saveFileAsContent 目标）
            if (CtVfsFactory.getCtVfsService() != null) {
                byte[] src = readBytesRaw(sourcePath);
                if (src == null) {
                    log.warn("[UnifiedVFS] VFS copy失败: 源文件不存在: source={}", sourcePath);
                    return false;
                }
                writeRaw(targetPath, new String(src, StandardCharsets.UTF_8));
                log.info("[UnifiedVFS] VFS copy完成: source={}, target={}", sourcePath, targetPath);
                return true;
            }

            log.warn("[UnifiedVFS] VFS copy失败: CtVfsService不可用: source={}", sourcePath);
            return false;
        } catch (Exception e) {
            log.warn("[UnifiedVFS] VFS copy失败: source={}, target={}, error={}", sourcePath, targetPath, e.getMessage());
            return false;
        }
    }

    /**
     * ★ VFS原生文件复制（基于VfsFolder） — 委托给 CtVfsService
     */
    public boolean copyFile(VfsFolder sourceFolder, String sourceFileName, VfsFolder targetFolder, String targetFileName) {
        return copyFile(sourceFolder.file(sourceFileName), targetFolder.file(targetFileName));
    }

    /**
     * 检查 CtVfsService 是否可用（当前线程有 JDS 上下文）
     */
    public boolean isVfsAvailable() {
        return CtVfsFactory.getCtVfsService() != null;
    }
}
