package net.ooder.vfs.ct;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.common.CommonConfig;
import net.ooder.common.FolderState;
import net.ooder.common.FolderType;
import net.ooder.common.JDSException;
import net.ooder.common.cache.Cache;
import net.ooder.common.cache.CacheManagerFactory;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import net.ooder.common.md5.MD5;
import net.ooder.common.md5.MD5InputStream;
import net.ooder.common.util.CnToSpell;
import net.ooder.common.util.IOUtility;
import net.ooder.common.util.StringUtility;
import net.ooder.config.JDSConfig;
import net.ooder.config.ResultModel;
import net.ooder.context.JDSActionContext;
import net.ooder.context.JDSContext;

import net.ooder.jds.core.esb.EsbUtil;
import net.ooder.org.conf.OrgConstants;
import net.ooder.server.context.MinServerActionContextImpl;
import net.ooder.vfs.*;
import net.ooder.vfs.bigfile.BigFileTools;
import net.ooder.vfs.bigfile.BigFileUtil;
import net.ooder.vfs.api.VFSClientServiceAPI;
import net.ooder.vfs.api.VFSDiskServiceAPI;
import net.ooder.vfs.service.VFSClientService;
import net.ooder.vfs.service.VFSDiskService;
import net.ooder.vfs.service.VFSStoreService;
import net.ooder.web.LocalMultipartFile;
import net.ooder.web.RemoteConnectionManager;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.http.concurrent.FutureCallback;

import java.io.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class CtCacheManager implements Serializable {
    private static CtCacheManager instance;
    private static final Object INSTANCE_LOCK = new Object();
    private static final ConcurrentHashMap<String, Object> pathLocks = new ConcurrentHashMap<>();
    public static final String THREAD_LOCK = "Thread Lock";
    private static final Log log = LogFactory.getLog(OrgConstants.CONFIG_KEY.getType(), CtCacheManager.class);
    private static final String localDiskPath = StringUtility.replace(new File("").getAbsolutePath(), "\\", "/");

    private static final java.util.concurrent.atomic.AtomicLong getFileByPathCount = new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong getFileByIdCount = new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong getFolderByPathCount = new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong mkDirCount = new java.util.concurrent.atomic.AtomicLong(0);
    private static final java.util.concurrent.atomic.AtomicLong remoteCallCount = new java.util.concurrent.atomic.AtomicLong(0);
    private static volatile long lastStatsTime = System.currentTimeMillis();

    private static void recordCall(String method) {
        long total = getFileByPathCount.get() + getFileByIdCount.get() + getFolderByPathCount.get() + mkDirCount.get();
        if (total % 100 == 0) {
            long now = System.currentTimeMillis();
            long elapsed = now - lastStatsTime;
            if (elapsed > 5000) {
                lastStatsTime = now;
                log.warn("[VFS-STATS] getFileByPath=" + getFileByPathCount.get()
                    + " getFileById=" + getFileByIdCount.get()
                    + " getFolderByPath=" + getFolderByPathCount.get()
                    + " mkDir=" + mkDirCount.get()
                    + " remoteCalls=" + remoteCallCount.get()
                    + " (total=" + total + ", " + elapsed + "ms)");
            }
        }
    }

    public static CtCacheManager getInstance() {
        if (instance == null) {
            synchronized (INSTANCE_LOCK) {
                if (instance == null) {
                    instance = new CtCacheManager();
                }
            }
        }
        return instance;
    }


    private boolean cacheEnabled = true;
    public Cache<String, FileInfo> fileCache;
    


    public Cache<String, Folder> folderCache;
    
    public Cache<String, String> filePathCache;
    
    public Cache<String, FileVersion> fileVersionCache;
    


    public Cache<String, FileLink> fileLinkCache;
    public Cache<String, FileView> fileViewCache;
    public Cache<String, FileObject> fileObjectCache;
    

    public Cache<String, String> fileHashObjectCache;
    

    public int pageSize = 200;

    public int oncetasksize = 10;

    /**
     * Creates a new cache manager.
     */
    protected CtCacheManager() {
        initCache();
    }

    /**
     * Initializes all caches with the correct size and expiration time.
     */
    private void initCache() {


        if (cacheEnabled) {

            // ★ D2(2026-09-15) 缓存容量/TTL 参数化 —— 口径：字节上限 + LRU 驱逐（DefaultCache，达到 97% 即回收至 90%）+ TTL。
            //   原实现把容量写死为 10MB/30MB、TTL 24h：不可调、不可观测；海量 Folder/FileInfo 下很快打满 → LRU 抖动 →
            //   每次目录枚举仍要远程反序列化（启动 DESER 风暴的放大器）。
            //   现改为可配置：-Dvfs.cache.folder.size-mb / -Dvfs.cache.file.size-mb / -Dvfs.cache.ttl-ms
            int folderSizeMb = cfgInt("vfs.cache.folder.size-mb", 10);
            int fileSizeMb = cfgInt("vfs.cache.file.size-mb", 10);
            int versionSizeMb = cfgInt("vfs.cache.version.size-mb", 30);
            long ttlMs = cfgLong("vfs.cache.ttl-ms", 1000L * 60 * 60 * 24);
            log.info("[CtCacheManager] 缓存配置: folder=" + folderSizeMb + "MB, file=" + fileSizeMb
                + "MB, version=" + versionSizeMb + "MB, ttl=" + ttlMs + "ms, skipPrefixes=" + cacheSkipPrefixes());

            fileCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileCache", fileSizeMb * 1024 * 1024, ttlMs);

            

            folderCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "folderCache", folderSizeMb * 1024 * 1024, ttlMs);

            

            filePathCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "filePathCache", folderSizeMb * 1024 * 1024, ttlMs);

            

            fileVersionCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileVersionCache", versionSizeMb * 1024 * 1024, ttlMs);

            


            fileLinkCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileLinkCache", fileSizeMb * 1024 * 1024, ttlMs);

            fileViewCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileViewCache", fileSizeMb * 1024 * 1024, ttlMs);

            fileObjectCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileObjectCache", fileSizeMb * 1024 * 1024, ttlMs);

            

            fileHashObjectCache = CacheManagerFactory.createCache(VFSConstants.CONFIG_CTVFS_KEY, "fileHashObjectCache", fileSizeMb * 1024 * 1024, ttlMs);

            
        }

    }

    // ==================== ★ D2/D3(2026-09-15): 目录级缓存策略 ====================

    /** 默认不缓存路径前缀：个人私有 / 历史流程实例镜像 / 附件 / 运行实例 / 归档（冷数据，不应挤占热数据缓存预算） */
    private static final String DEFAULT_CACHE_SKIP_PREFIXES =
        "form/myspace/Private,form/myspace/BPM,attachments/,process-inst/,archive/";

    private volatile String cacheSkipPrefixesCache;

    /** 不缓存路径前缀（逗号分隔，-Dvfs.cache.skip-prefixes 覆盖；留空字符串=不跳过任何目录） */
    private String cacheSkipPrefixes() {
        if (cacheSkipPrefixesCache == null) {
            cacheSkipPrefixesCache = cfgStr("vfs.cache.skip-prefixes", DEFAULT_CACHE_SKIP_PREFIXES);
        }
        return cacheSkipPrefixesCache;
    }

    /** 该路径是否允许进入长期缓存（Tier-3 目录返回 false → 只回传对象，不驻留） */
    private boolean isCacheablePath(String path) {
        if (path == null || path.isEmpty()) {
            return true;
        }
        String prefixes = cacheSkipPrefixes();
        if (prefixes == null || prefixes.isEmpty()) {
            return true;
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        for (String prefix : prefixes.split(",")) {
            String p = prefix.trim();
            if (!p.isEmpty() && normalized.startsWith(p)) {
                return false;
            }
        }
        return true;
    }

    /** 配置读取：System 属性优先 → CommonConfig → 默认值（JDS 双端可用） */
    private static String cfgStr(String key, String def) {
        try {
            String v = System.getProperty(key);
            if (v == null || v.trim().isEmpty()) {
                v = net.ooder.common.CommonConfig.getValue(key);
            }
            return (v == null || v.trim().isEmpty()) ? def : v.trim();
        } catch (Throwable t) {
            return def;
        }
    }

    private static int cfgInt(String key, int def) {
        try {
            return Integer.parseInt(cfgStr(key, String.valueOf(def)));
        } catch (Exception e) {
            return def;
        }
    }

    private static long cfgLong(String key, long def) {
        try {
            return Long.parseLong(cfgStr(key, String.valueOf(def)));
        } catch (Exception e) {
            return def;
        }
    }

    public void clearFileVersionCache(String path) throws JDSException {
        FileVersion version = this.getFileVersionByPath(path);
        if (version != null) {
            fileVersionCache.remove(version.getVersionID());
            

        }
    }

    public void clearFileObjectCache(String hash) throws JDSException {
        FileObject obj = this.getFileObjectByHash(hash);
        if (obj != null) {
            this.fileHashObjectCache.remove(hash);
            this.fileObjectCache.remove(obj.getID());
            

        }


    }


    public void clearFileCache(String path) throws JDSException {
        if (filePathCache.containsKey(path)) {
            FileInfo cfile = this.getFileByPath(path);
            if (cfile != null) {
                Set<String> versionIds = cfile.getVersionIds();
                for (String versionId : versionIds) {
                    fileVersionCache.remove(versionId);
                    
                }
                fileCache.remove(cfile.getID());
                filePathCache.remove(cfile.getPath());
                
            }
        }
    }

    /**
     * ★ 2026-09-29（方案 B：惰性失效）按 {@code fileId} 失效单个文件条目 —— <b>纯本地，无远程调用</b>。
     *
     * <p>与 {@link #clearFileCache(String)} 的差别：后者以 path 为入口，命中后仍需
     * {@code getFileByPath(path)} 再做 id→对象解析；而目录枚举场景手上只有 id
     * （{@code Folder.getFileIdList()}），直接按 id 摘除可完全避免 path↔对象 的回源。</p>
     *
     * <p>失效范围与 {@code clearFileCache} 一致：filePathCache / fileCache / fileVersionCache。</p>
     */
    private void clearFileCacheById(String fileInfoId) {
        if (fileInfoId == null || fileInfoId.isEmpty() || fileCache == null) {
            return;
        }
        try {
            FileInfo fileInfo = fileCache.get(fileInfoId);
            if (fileInfo == null) {
                return;   // 未缓存 → 无需失效
            }
            java.util.Set<String> versionIds = fileInfo.getVersionIds();
            if (versionIds != null) {
                for (String versionId : versionIds) {
                    fileVersionCache.remove(versionId);
                }
            }
            fileCache.remove(fileInfo.getID());
            if (fileInfo.getPath() != null) {
                filePathCache.remove(fileInfo.getPath());
            }
        } catch (Exception ignore) {
            // 失效失败不影响调用方
        }
    }

    public void removeCache(String path) throws JDSException {
        if (filePathCache.containsKey(path)) {
            Folder folder = this.getFolderByPath(path);
            if (folder != null) {
                folderCache.remove(folder.getID());
                filePathCache.remove(folder.getPath());
                
            }
        }
    }

    /**
     * ★ 2026-09-29（方案 B：惰性失效）失效指定路径的缓存条目，可选递归子树。
     *
     * <p><b>改造背景（线程栈实证）</b>：原实现是「枚举式失效」——为删除缓存条目，
     * 会先 {@code getFolderByPath(path)}，再遍历 {@code folder.getChildrenList()} 与
     * {@code folder.getFileList()}，而这两个方法都会<b>远程装载</b>：
     * <pre>
     * clearCache → CtFolder.getFileList → CtAdminVfsServiceImpl.loadFiles
     *            → CtCacheManager.loadFiles（分页并发远程装载）
     * </pre>
     * 调用点 {@code ChatMessageVfsPersonStoreService.writeVfs} 的 delete-then-upload 中，
     * {@code deleteFile} 内部会对父目录执行本方法，于是<b>每次写都付一次整目录枚举</b>；
     * 对 {@code registry/}（700+ 文件）、{@code user/{uid}/conversations/messages/}（数百文件）
     * 这类扁平大目录，单次枚举 ~270ms，写路径 7 个线程全部阻塞在此。</p>
     *
     * <p><b>现口径</b>：{@code Folder.getChildrenIdList()} 与 {@code Folder.getFileIdList()}
     * 都是 Folder 对象的<b>本地字段</b>（原实现取远程列表只是为了拿到 id 集合），因此改用
     * 本地 id 集合即可，递归仅下探「本地已缓存」的子目录，整个过程 <b>0 次远端调用</b>。</p>
     *
     * <p>语义保持：目标目录及其（已缓存的）子目录、文件的 path/file/version 缓存条目全部失效；
     * 未缓存的对象本就无需失效，跳过它们不影响正确性（后续访问一律回源）。</p>
     */
    public void clearCache(String path) throws JDSException {
        clearCache(path, true);
    }

    /**
     * @param path       目录或文件路径
     * @param clearChild 是否递归失效子目录（true=失效整棵子树）
     * @see #clearCache(String)
     */
    public void clearCache(String path, boolean clearChild) throws JDSException {
        if (filePathCache.containsKey(path)) {
            Folder folder = this.getFolderByPath(path);
            if (folder != null) {
                // ① 子目录：走本地 id 集合，不再远程 getChildrenList()
                Set<String> childIdList = folder.getChildrenIdList();
                if (childIdList != null) {
                    for (String childId : childIdList) {
                        if (childId == null) {
                            continue;
                        }
                        Folder cfolder = folderCache.get(childId);   // 本地：未缓存则无需失效
                        if (cfolder != null) {
                            if (clearChild) {
                                this.clearCache(cfolder.getPath(), clearChild);
                            }
                            folderCache.remove(cfolder.getID());
                            filePathCache.remove(cfolder.getPath());
                        }
                    }
                }
                // ② 文件：走本地 id 集合，不再远程 getFileList()
                Set<String> fileIdList = folder.getFileIdList();
                if (fileIdList != null) {
                    for (String fileId : fileIdList) {
                        if (fileId != null) {
                            clearFileCacheById(fileId);              // 本地：无远程
                        }
                    }
                }
                filePathCache.remove(path);
                folderCache.remove(folder.getID());

                
            }
        }
        filePathCache.remove(path);
    }


    /**
     * @param folderId
     * @return
     * @throws JDSException
     */
    public Folder getFolderById(String folderId) throws JDSException {

        if (folderId == null) {
            return null;
        }

        Folder folder = null;

        if (!cacheEnabled) {
            folder = getVfsService().getFolderByID(folderId).getData();
        } else { // cache enabled
            synchronized (pathLocks.computeIfAbsent(folderId, k -> new Object())) {
                folder = folderCache.get(folderId);
                if (folder == null) {
                    folder = getVfsService().getFolderByID(folderId).getData();
                    if (folder != null) {
                        folder = new CtFolder(folder);
                        // ★ D3(2026-09-15): Tier-3 目录不入长期缓存（与 loadFolers 同策略）
                        if (isCacheablePath(folder.getPath())) {
                            folderCache.put(folder.getID(), folder);
                            filePathCache.put(folder.getPath(), folder.getID());
                        }
                    }
                    //判断是否存在脏读问题
                } else {
                    String cacheFolderId = filePathCache.get(folder.getPath());
                    if (cacheFolderId != null && !cacheFolderId.equals(folderId)) {
                        folderCache.remove(folderId);
                        folder = (Folder) folderCache.get(cacheFolderId);
                    }

                }
            }
        }

        return folder;
    }

    /**
     * @param fileLinkId
     * @return
     * @throws JDSException
     */
    public FileLink getFileLinkById(String fileLinkId) throws JDSException {
        FileLink fileLink = null;
        if (!cacheEnabled) {
            fileLink = getVfsService().getFileLinkByID(fileLinkId).getData();
        } else { // cache enabled
            fileLink = (FileLink) fileLinkCache.get(fileLinkId);
            if (fileLink == null) {
                fileLink = getVfsService().getFileLinkByID(fileLinkId).getData();
                fileLink = new CtFileLink(fileLink);
                fileLinkCache.put(fileLink.getID(), fileLink);
            }
        }

        return fileLink;
    }

    /**
     * @param fileObjectId
     * @return
     * @throws JDSException
     */
    public FileObject getFileObjectById(String fileObjectId) throws JDSException {
        FileObject fileObject = null;
        if (fileObjectId != null && !fileObjectId.equals("")) {
            synchronized (fileObjectId) {
                if (!cacheEnabled) {
                    fileObject = getVFSStoreService().getFileObjectByID(fileObjectId).getData();
                } else { // cache enabled
                    fileObject = fileObjectCache.get(fileObjectId);
                    if (fileObject == null) {
                        String objId = fileHashObjectCache.get(fileObjectId);
                        if (objId == null) {
                            fileObject = fileObjectCache.get(objId);
                        }
                    }
                    if (fileObject == null) {
                        fileObject = getVFSStoreService().getFileObjectByID(fileObjectId).getData();
                        if (fileObject == null) {
                            fileObject = getVFSStoreService().getFileObjectByHash(fileObjectId).getData();
                        }
                        if (fileObject != null) {
                            fileObject = new CtFileObject(fileObject);
                        } else {
                            fileObject = new CtFileObject();
                            fileObject.setHash(MD5.getHashString(""));
                            fileObject.setID(fileObjectId);
                            fileObject.setName("NULL");
                            fileObject.setCreateTime(System.currentTimeMillis());
                            fileObject.setLength(0L);
                        }

                        fileObjectCache.put(fileObject.getID(), fileObject);
                        fileHashObjectCache.put(fileObject.getHash(), fileObject.getID());
                    }
                }
            }

        }

        return fileObject;
    }

    /**
     * @param hash
     * @return
     * @throws JDSException
     */
    public FileObject getFileObjectByHash(String hash) throws JDSException {
        synchronized (hash) {
            FileObject fileObject = null;
            if (!cacheEnabled) {
                fileObject = getVFSStoreService().getFileObjectByHash(hash).getData();
            } else { // cache enabled
                String fileObjectId = (String) fileHashObjectCache.get(hash);
                if (fileObjectId == null) {
                    fileObject = getVFSStoreService().getFileObjectByHash(hash).getData();
                    if (fileObject != null) {
                        fileObject = new CtFileObject(fileObject);
                        fileHashObjectCache.put(fileObject.getHash(), fileObject.getID());
                        fileObjectCache.put(fileObject.getID(), fileObject);
                    }
                } else {
                    fileObject = this.getFileObjectById(fileObjectId);
                }
            }
            return fileObject;
        }
    }

    /**
     * @param fileViewId
     * @return
     * @throws JDSException
     */
    public FileView getFileViewById(String fileViewId) throws JDSException {
        FileView fileView = null;

        if (!cacheEnabled) {

            fileView = getVfsService().getFileViewByID(fileViewId).getData();

        } else { // cache enabled
            fileView = (FileView) fileViewCache.get(fileViewId);
            if (fileView == null) {
                fileView = getVfsService().getFileViewByID(fileViewId).getData();
                fileView = new CtFileView(fileView);
                fileViewCache.put(fileView.getID(), fileView);
            }
        }

        return fileView;
    }

    /**
     * @param versionId
     * @return
     * @throws JDSException
     */
    public FileVersion getFileVersionById(String versionId) {
        FileVersion version = null;

        if (!cacheEnabled) {
            version = getVfsService().getVersionById(versionId).getData();

        } else { // cache enabled
            synchronized (versionId) {
                version = fileVersionCache.get(versionId);
                if (version == null) {
                    version = getVfsService().getVersionById(versionId).getData();
                    if (version != null) {
                        version = new CtFileVersion(version);
                        fileVersionCache.put(version.getVersionID(), version);
                        filePathCache.put(version.getPath(), version.getVersionID());
                    }

                }
            }
        }

        return version;
    }

    /**
     * @param fileInfoId
     * @return
     * @throws JDSException
     */
    public FileInfo getFileById(String fileInfoId) throws JDSException {
        getFileByIdCount.incrementAndGet();
        FileInfo fileInfo = null;
        if (!cacheEnabled) {
            fileInfo = getVfsService().getFileInfoByID(fileInfoId).getData();
        } else { // cache enabled
            synchronized (fileInfoId) {
                fileInfo = (FileInfo) fileCache.get(fileInfoId);
                if (fileInfo == null) {

                    fileInfo = getVfsService().getFileInfoByID(fileInfoId).getData();
                    if (fileInfo != null) {
                        fileInfo = new CtFile(fileInfo);
                        fileCache.put(fileInfoId, fileInfo);
                    }
                } else {
                    String cacheId = filePathCache.get(fileInfo.getPath());
                    if (cacheId != null && !cacheId.equals(fileInfoId)) {
                        fileCache.remove(fileInfoId);
                        fileInfo = (FileInfo) fileCache.get(cacheId);
                    }
                }
            }
        }
        return fileInfo;
    }

//    static FileInfo getFileInfoByPath(String path) {
//        synchronized (path) {
//            ExecutorService service = RemoteConnectionManager.getStaticConntction(path);
//            FileInfo fileInfo = null;
//            try {
//                GetFileByPathTask task = new GetFileByPathTask(path);
//                fileInfo = service.submit(task).get();
//            } catch (InterruptedException e) {
//                e.printStackTrace();
//            } catch (ExecutionException e) {
//                e.printStackTrace();
//            }
//            return fileInfo;
//        }
//
//    }


    /**
     * @return Returns the cacheEnabled.
     */
    public boolean isCacheEnabled() {
        return cacheEnabled;
    }


    /**
     * @param path
     * @return
     * @throws JDSException
     */
    public FileInfo getFileByPath(String path) throws JDSException {
        getFileByPathCount.incrementAndGet();
        FileInfo fileInfo = null;

        if (path.indexOf(VFSConstants.URLVERSION) > -1) {
            String[] filePaths = path.split(VFSConstants.URLVERSION);
            path = filePaths[0];
        }

        Object pathLock = pathLocks.computeIfAbsent(path, k -> new Object());
        synchronized (pathLock) {
            if (!cacheEnabled) {
                VFSDiskService diskService = getVFSDiskService();
                if (diskService != null) {
                    remoteCallCount.incrementAndGet();
                    fileInfo = diskService.getFileInfoByPath(path).getData();
                } else {
                    log.warn("[getFileByPath] VFSDiskService is NULL for path: " + path);
                }
            } else { // cache enabled
                String fileId = filePathCache.get(path);
                if (fileId != null && !fileId.equals("")) {
                    try {
                        fileInfo = this.getFileById(fileId);
                    } catch (JDSException e) {
                        e.printStackTrace();
                    }
                }

                if (fileId == null
                        || fileInfo == null
                        ) {
                    filePathCache.remove(path);
                    VFSDiskService diskService = getVFSDiskService();
                    if (diskService != null) {
                        remoteCallCount.incrementAndGet();
                        fileInfo = diskService.getFileInfoByPath(path).getData();
                        if (fileInfo != null) {
                            filePathCache.put(path, fileInfo.getID());
                            fileInfo = new CtFile(fileInfo);
                            this.fileCache.put(fileInfo.getID(), fileInfo);
                        } else {
                            log.debug("[getFileByPath] diskService.getFileInfoByPath returned NULL for path: " + path);
                        }
                    } else {
                        log.warn("[getFileByPath] VFSDiskService is NULL (cache miss) for path: " + path);
                    }
                }
            }
            return fileInfo;
        }
    }


    /**
     * @param path
     * @return
     * @throws JDSException
     */
    public Folder getFolderByPath(String path) throws JDSException {
        getFolderByPathCount.incrementAndGet();
        Folder folder = null;
        if (!path.endsWith("/")) {
            path = path + "/";
        }
        if (!cacheEnabled) {
            VFSDiskService diskService = getVFSDiskService();
            if (diskService != null) {
                ResultModel<Folder> result = diskService.getFolderByPath(path);
                folder = result != null ? result.getData() : null;
            } else {
                log.warn("[getFolderByPath] VFSDiskService is NULL for path: " + path);
            }

        } else { // cache enabled
            Object pathLock = pathLocks.computeIfAbsent(path, k -> new Object());
            synchronized (pathLock) {
                String fileId = filePathCache.get(path);
                if (fileId != null && !fileId.equals("")) {
                    try {
                        folder = this.getFolderById(fileId);
                    } catch (JDSException e) {
                        // e.printStackTrace();
                    }
                }

                // ★ 2026-09-27 缓存命中校验修复：前导斜杠规范化比较。
                //   服务端返回的 folder.getPath() 带前导斜杠（如 /process-inst/<pid>/），
                //   而调用方传入的 path 无前导斜杠（VfsFolder.processInst → "process-inst/<pid>"），
                //   原 equals 恒 false → 每次都 remove 刚 put 的缓存并远程回源，
                //   filePathCache/folderCache 对所有路径形同虚设（Tier-3 与否均受影响）。
                //   线程栈实证：newProcess/writeProcessLayerInvariants 每键写入均触发
                //   getFolderByPath 远程往返 + 递归 mkDir 每级一次远程（~550-720ms/次启动）。
                String cachedPath = folder != null ? folder.getPath() : null;
                String normalizedCached = cachedPath != null ? cachedPath.replaceFirst("^/+", "") : null;
                if (folder == null || (normalizedCached != null && !normalizedCached.equals(path))) {

                    filePathCache.remove(path);
                    VFSDiskService diskService = getVFSDiskService();
                    if (diskService != null) {
                        ResultModel<Folder> result = diskService.getFolderByPath(path);
                        folder = result != null ? result.getData() : null;
                    }
                    if (folder != null) {
                        log.debug("[getFolderByPath] VFS返回: path=" + path + " folderClass=" + folder.getClass().getSimpleName() + " id=" + folder.getID() + " folderPath=" + folder.getPath() + " folderType=" + folder.getFolderType());
                        filePathCache.put(path, folder.getID());
                        folder = new CtFolder(folder);
                        log.debug("[getFolderByPath] CtFolder包装后: id=" + folder.getID() + " folderPath=" + folder.getPath());
                        this.folderCache.put(folder.getID(), folder);
                    }
                }
            }

        }

        return folder;
    }

    public Integer writeLine(String objectId, String json) throws JDSException {
        return getVFSStoreService().writeLine(objectId, json).getData();
    }

    public List<String> readLine(String objectId, List<Integer> lineNums) throws JDSException {
        return getVFSStoreService().readLine(objectId, lineNums).getData();
    }

    public FileView createView(String fileVersionId, String fileObjectId, Integer fileIndex) throws JDSException {
        return getVfsService().createViewByVersionId(fileVersionId, fileObjectId, fileIndex).getData();

    }


    public void copyFolder(String spath, String tPath) throws VFSException, JDSException {
        if (tPath.startsWith(spath)) {
            throw new VFSException("不能拷贝到自己目录内！");
        }
        Folder sfolder = getFolderByPath(spath);
        if (sfolder == null) {
            throw new VFSException("源目录不存在！");
        }
        Folder tFolder = mkDir(tPath);

        List<Folder> childs = tFolder.getChildrenList();

        for (Folder folder : childs) {
            if (folder.getName().equals(sfolder.getName())) {
                throw new VFSException("该目录下已存在相同目录，不能覆盖！");
            }
        }

        Boolean isSuccess = getVFSDiskService().copyFolder(spath, tPath).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("执行错误！");
        }
        if (cacheEnabled) {
            Folder folder = this.getFolderByPath(tPath);
            folderCache.remove(folder.getID());
            filePathCache.remove(tPath);
        }

    }

    public void deleteFolder(String folderId) throws JDSException {
        Folder folder = this.getFolderById(folderId);
        if (folder != null) {
            Boolean isSuccess = getVfsService().deleteFolder(folderId).getData();
            if (isSuccess == null || !isSuccess) {
                this.log.warn("remove folder:[" + folder.getPath() + "] is faile");
                //throw new JDSException("folderId not found error");
            }
            filePathCache.remove(folder.getPath());

            if (cacheEnabled && folder != null && folder.getParent() != null) {
                this.clearCache(folder.getParent().getPath());

            }
        }

    }

    public void deleteFile(String fileInfoId) throws VFSException {
        FileInfo fileInfo = null;
        try {
            fileInfo = this.getFileById(fileInfoId);
            if (fileInfo == null) {
                this.log.warn("fileInfo  is null");
            } else {
                Boolean isSuccess = getVfsService().deleteFile(new String[]{fileInfoId}).getData();
                filePathCache.remove(fileInfo.getPath());

                if (cacheEnabled && fileInfo != null) {
                    if (isSuccess == null || !isSuccess) {
                        this.log.warn("remove file:[" + fileInfo.getPath() + "] is faile");
                        //throw new JDSException("fileInfoId not found error");
                    }

                    if (fileInfo.getFolder() != null) {
                        this.clearCache(fileInfo.getFolder().getPath());
                    }
                    this.clearFileCache(fileInfo.getPath());
                }
                fileCache.remove(fileInfo.getID());
            }

        } catch (JDSException e) {
            throw new VFSException(e);
        }

    }

    public void deleteFileVersionByPath(String path) throws VFSException {
        try {
            FileVersion version = this.getFileVersionByPath(path);
            Boolean isSuccess = getVFSDiskService().delete(path).getData();
            if (isSuccess == null || !isSuccess) {
                throw new JDSException("deleteFileVersionById error path:[" + path + "]");
            }
            FileInfo fileInfo = this.getFileById(version.getFileId());
            if (cacheEnabled) {
                this.clearFileCache(fileInfo.getPath());
            }
        } catch (JDSException e) {
            throw new VFSException(e);
        }

    }

    public void deleteFileVersionById(String id) throws VFSException {
        try {
            FileVersion version = this.getFileVersionById(id);
            Boolean isSuccess = getVFSDiskService().delete(version.getPath()).getData();
            if (isSuccess == null || !isSuccess) {
                throw new JDSException("fileVersionId not found error");
            }
            FileInfo fileInfo = this.getFileById(version.getFileId());
            if (cacheEnabled) {
                this.clearFileCache(fileInfo.getPath());
            }
        } catch (JDSException e) {
            throw new VFSException(e);
        }

    }

    public FileInfo createFile(String path) throws JDSException {
        String folderPath = path.substring(0, path.lastIndexOf("/") + 1);
        String name = path.substring(path.lastIndexOf("/") + 1, path.length());
        return CtCacheManager.getInstance().createFile(folderPath, name);

    }

    public FileInfo createFile(String path, String name) throws JDSException {

        return createFile(path, CnToSpell.getFullSpell(name), name);

    }

    public FileInfo updateFileInfo(String path, String name, String description) throws JDSException {
        FileInfo fileInfo = this.getFileByPath(path);
        Boolean isSuccess = getVFSDiskService().updateFileInfo(path, CnToSpell.getFullSpell(name), description).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("updateFileInfo error");
        }
        if (cacheEnabled) {
            clearCache(fileInfo.getFolder().getPath());
        }
        return this.getFileById(fileInfo.getID());
    }

    public Folder updateFolderInfo(String path, String name, String description, FolderType type) throws JDSException {
        Folder folder = this.getFolderByPath(path);
        String parentPath = folder.getParent().getPath();
        Boolean isSuccess = getVFSDiskService().updateFolderInfo(path, name, description, type).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("uplaod error");
        }
        if (cacheEnabled) {
            clearCache(parentPath);
        }
        folder = this.getFolderById(folder.getID());
        return folder;
    }

    public Folder updateFolderState(String path, FolderState state) throws JDSException {
        Folder folder = this.getFolderByPath(path);
        folder.setState(state);
        String parentPath = folder.getParent().getPath();
        Boolean isSuccess = getVFSDiskService().updateFolderState(path, state).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("uplaod error");
        }
        if (cacheEnabled) {
            clearCache(parentPath);
        }
        folder = this.getFolderById(folder.getID());
        return folder;
    }


    public void updateFileVersionInfo(String fileVersionId, String hash) throws JDSException {
        FileVersion fileVersion = this.getFileVersionById(fileVersionId);
        if (fileVersion == null) {
            log.warn("[CtCacheManager] updateFileVersionInfo: fileVersion is null for id=" + fileVersionId + ", skipping");
            return;
        }
        FileInfo fileInfo = this.getFileById(fileVersion.getFileId());
        Boolean isUpload = getVfsService().updateFileVersionInfo(fileVersionId, hash).getData();

        if (fileInfo != null) {
            this.clearFileCache(fileInfo.getPath());
        }

    }


    public void updateFileViewInfo(FileView view) throws JDSException {
        Boolean isSuccess = getVfsService().updateFileViewInfo(view).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("updateFileViewInfo error");
        }

    }

    class LoadFoldersTask<T extends List<Folder>> implements Callable<T> {
        private final String[] loadIds;

        private MinServerActionContextImpl autoruncontext;

        LoadFoldersTask(String[] loadIds) {
            JDSContext context = JDSActionContext.getActionContext();
            this.autoruncontext = new MinServerActionContextImpl(context.getHttpRequest(), context.getOgnlContext());
            autoruncontext.setParamMap(context.getContext());
            if (context.getSessionId() != null) {
                autoruncontext.setSessionId(context.getSessionId());
                autoruncontext.getSession().put("sessionHandle", context.getSession().get("sessionHandle"));
            }
            autoruncontext.setSessionMap(context.getSession());

            Set<String> idSet = new LinkedHashSet<>();
            for (String id : loadIds) {
                if (id != null) {
                    idSet.add(id);
                }
            }
            this.loadIds = idSet.toArray(new String[idSet.size()]);
        }

        @Override
        public T call() throws Exception {
            JDSActionContext.setContext(autoruncontext);

            List<Folder> loadFolers = getVfsService().loadFolderList(loadIds).getData();
            if (loadFolers != null && loadFolers.size() > 0) {
                for (Folder folder : loadFolers) {
                    if (folder != null) {
                        folder = new CtFolder(folder);
                        // ★ D3(2026-09-15): Tier-3 目录（个人私有 form/myspace/Private、历史流程实例镜像
                        //   form/myspace/BPM、attachments/、process-inst/、archive/）**不入长期缓存** ——
                        //   这类目录随运行无限增长且是冷数据，进入缓存只会把有限预算挤掉热数据、加剧 LRU 抖动。
                        //   语义：对象照常回传给调用方，仅不驻留；下次访问重新远程装载（冷路径可接受）。
                        if (isCacheablePath(folder.getPath())) {
                            folderCache.put(folder.getID(), folder);
                            filePathCache.put(folder.getPath(), folder.getID());
                        }
                    }
                }
            }
            return (T) loadFolers;
        }
    }


    public List<Folder> loadFolers(Set<String> folderIds) throws JDSException {
        List<Folder> folders = new ArrayList<Folder>();
        if (folderIds == null || folderIds.isEmpty()) {
            return folders;
        }
        Set<String> loadIds = new LinkedHashSet<String>();
        for (String folderId : folderIds) {
            Folder folder = null;
            if (loadIds != null) {
                if (!cacheEnabled) {
                    loadIds.add(folderId);
                } else { // cache enabled
                    folder = (Folder) folderCache.get(folderId);
                    if (folder == null) {
                        loadIds.add(folderId);
                    }

                }
            }
        }

        if (loadIds.size() > 0) {
            //批量装载数据
            if (loadIds.size() > 0) {
                Integer start = 0;

                int size = loadIds.size();
                String[] delfileInfoIds = loadIds.toArray(new String[loadIds.size()]);
                int page = 0;
                while (page * pageSize < size) {
                    page++;
                }
                List<LoadFoldersTask<List<Folder>>> tasks = new ArrayList<LoadFoldersTask<List<Folder>>>();
                for (int k = 0; k < page; k++) {
                    int end = start + pageSize;
                    if (end >= size) {
                        end = size;
                    }
                    String[] loadFileIds = Arrays.copyOfRange(delfileInfoIds, start, start + pageSize);
                    tasks.add(new LoadFoldersTask(loadFileIds));
                    start = end;
                }

                try {
                    // ★ 修复(2026-09-13): 共享命名池 + 调用方 shutdownNow 存在跨线程任务丢失竞态——
                    //   JDK shutdownNow 排空队列但不取消已入队 FutureTask，并发调用方的 invokeAll 将永久挂起
                    //   （实测导致 expense-approval-flow 启动卡死于 createChildFolder）。
                    //   改为每次调用独立线程池 + 带超时 invokeAll，杜绝共享池竞态与无限等待。
                    ExecutorService executorService = Executors.newFixedThreadPool(
                            Math.max(2, Math.min(tasks.size(), this.oncetasksize)));
                    try {
                        List<Future<List<Folder>>> futures = executorService.invokeAll(tasks, 120, TimeUnit.SECONDS);
                        for (Future<List<Folder>> resultFuture : futures) {
                            try {
                                List<Folder> result = resultFuture.get();
                            } catch (CancellationException e) {
                                e.printStackTrace();
                            } catch (ExecutionException e) {
                                e.printStackTrace();
                            }
                        }
                    } finally {
                        executorService.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    e.printStackTrace();
                }
            }
        }


        for (String id : folderIds) {
            Folder folder = this.getFolderById(id);
            if (folder != null && id.equals(folder.getID())) {
                folders.add(folder);
            }
        }

        return folders;
    }

    public List<FileVersion> loadVersionByIds(Set<String> versionIds) throws JDSException {
        List<FileVersion> versions = new ArrayList<FileVersion>();
        Set<String> loadIds = new LinkedHashSet<>();
        for (String versionid : versionIds) {
            if (versionid != null) {
                FileVersion fileversion = null;
                if (!cacheEnabled) {
                    loadIds.add(versionid);
                } else { // cache enabled
                    fileversion = fileVersionCache.get(versionid);
                    if (fileversion == null) {
                        loadIds.add(versionid);
                    }

                }
            }

        }

        //批量装载数据
        if (loadIds.size() > 0) {
            List<FileVersion> loadversions = getVfsService().loadVersionList(loadIds.toArray(new String[loadIds.size()])).getData();
            if (loadversions != null) {
                for (FileVersion version : loadversions) {
                    if (version != null) {
                        version = new CtFileVersion(version);
                        fileVersionCache.put(version.getVersionID(), version);
                        filePathCache.put(version.getPath(), version.getVersionID());
                    }

                }
            }

        }


        for (String id : versionIds) {
            versions.add(this.getFileVersionById(id));
        }
        return versions;
    }


    class LoadFileObjectTask<T extends List<FileObject>> implements Callable<T> {
        private final String[] loadIds;
        private MinServerActionContextImpl autoruncontext;

        LoadFileObjectTask(String[] loadIds) {
            JDSContext context = JDSActionContext.getActionContext();
            this.autoruncontext = new MinServerActionContextImpl(context.getHttpRequest(), context.getOgnlContext());
            autoruncontext.setParamMap(context.getContext());
            if (context.getSessionId() != null) {
                autoruncontext.setSessionId(context.getSessionId());
                autoruncontext.getSession().put("sessionHandle", context.getSession().get("sessionHandle"));
            }
            autoruncontext.setSessionMap(context.getSession());
            Set<String> idSet = new LinkedHashSet<>();
            for (String id : loadIds) {
                if (id != null) {
                    idSet.add(id);
                }
            }
            this.loadIds = idSet.toArray(new String[idSet.size()]);
        }

        @Override
        public T call() throws Exception {
            JDSActionContext.setContext(autoruncontext);
            List<FileObject> loadFiles = getVFSStoreService().loadFileObjectList(loadIds).getData();


            if (loadFiles != null && loadFiles.size() > 0) {
                for (FileObject fileObject : loadFiles) {
                    if (fileObject != null) {
                        fileObject = new CtFileObject(fileObject);
                        fileObjectCache.put(fileObject.getID(), fileObject);
                        fileHashObjectCache.put(fileObject.getHash(), fileObject.getID());
                    }

                }
            }

            for (String fileObjectId : loadIds) {
                if (!fileObjectCache.containsKey(fileObjectId)) {

                    FileObject fileObject = new CtFileObject();
                    fileObject.setHash(MD5.getHashString(""));
                    fileObject.setID(fileObjectId);
                    fileObject.setName("NULL");
                    fileObject.setCreateTime(System.currentTimeMillis());
                    fileObject.setLength(0L);

                    fileObjectCache.put(fileObject.getID(), fileObject);
                    //fileHashObjectCache.put(fileObject.getHash(), fileObject.getID());
                }
            }


            return (T) loadFiles;
        }
    }


    public synchronized List<FileObject> loadObjects(Set<String> objectIds) throws JDSException {

        List<FileObject> fileObjects = new ArrayList<FileObject>();
        Set<String> loadIds = new LinkedHashSet<String>();
        if (objectIds != null) {
            for (String objectId : objectIds) {
                FileObject view = null;
                if (objectId != null) {
                    if (!cacheEnabled) {
                        loadIds.add(objectId);
                    } else { // cache enabled
                        view = fileObjectCache.get(objectId);
                        if (view == null) {
                            loadIds.add(objectId);
                        }
                    }
                }
            }

            //批量装载数据
            if (loadIds.size() > 0) {
                Integer start = 0;
                int size = loadIds.size();
                String[] delfileInfoIds = loadIds.toArray(new String[loadIds.size()]);
                int page = 0;
                while (page * pageSize < size) {
                    page++;
                }
                List<LoadFileObjectTask<List<FileObject>>> tasks = new ArrayList<LoadFileObjectTask<List<FileObject>>>();
                for (int k = 0; k < page; k++) {
                    int end = start + pageSize;
                    if (end >= size) {
                        end = size;
                    }
                    String[] loadFileIds = Arrays.copyOfRange(delfileInfoIds, start, start + pageSize);
                    tasks.add(new LoadFileObjectTask(loadFileIds));
                    start = end;
                }

                try {
                    // ★ 修复(2026-09-13): 同 loadFolers — 改为独立线程池 + 带超时 invokeAll，消除共享池任务丢失竞态
                    ExecutorService executorService = Executors.newFixedThreadPool(
                            Math.max(2, Math.min(tasks.size(), oncetasksize)));
                    try {
                        List<Future<List<FileObject>>> futures = executorService.invokeAll(tasks, 120, TimeUnit.SECONDS);
                        for (Future<List<FileObject>> resultFuture : futures) {
                            try {
                                List<FileObject> result = resultFuture.get();
                            } catch (CancellationException e) {
                                e.printStackTrace();
                            } catch (ExecutionException e) {
                                e.printStackTrace();
                            }
                        }
                    } finally {
                        executorService.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    e.printStackTrace();
                }
            }
        }

        for (String id : objectIds) {

            if (id != null) {
                FileObject object = this.getFileObjectById(id);
                if (object != null) {
                    fileObjects.add(object);
                }

            }

        }

        return fileObjects;

    }


    public List<FileView> loadViews(Set<String> viewIds) throws JDSException {
        HashSet<String> fileObjectIds = new HashSet<String>();
        List<FileView> fileViews = new ArrayList<FileView>();
        Set<String> loadIds = new LinkedHashSet<String>();
        if (viewIds != null) {
            for (String viewId : viewIds) {
                FileView view = null;
                if (viewId != null) {
                    if (!cacheEnabled) {
                        loadIds.add(viewId);
                    } else { // cache enabled
                        view = (FileView) fileViewCache.get(viewId);
                        if (view == null) {
                            loadIds.add(viewId);
                        }

                    }
                }
            }

            //批量装载数据
            if (loadIds.size() > 0) {
                List<FileView> loadViews = getVfsService().loadFileViewList(loadIds.toArray(new String[loadIds.size()])).getData();
                if (loadViews != null && loadViews.size() > 0) {
                    for (FileView fileView : loadViews) {
                        fileView = new CtFileView(fileView);
                        fileViewCache.put(fileView.getID(), fileView);
                    }
                }

            }
        }

        for (String id : viewIds) {
            fileViews.add(this.getFileViewById(id));
        }

        for (FileView fileView : fileViews) {
            if (fileView.getFileObjectId() != null) {
                fileObjectIds.add(fileView.getFileObjectId());
            }
        }
        if (fileObjectIds.size() > 0) {
            //预装OBJ数据
            this.loadObjects(fileObjectIds);

        }


        return fileViews;

    }

    class LoadFileInfosTask<T extends List<FileInfo>> implements Callable<T> {
        private final String[] loadIds;
        private MinServerActionContextImpl autoruncontext;

        LoadFileInfosTask(String[] loadIds) {

            JDSContext context = JDSActionContext.getActionContext();
            this.autoruncontext = new MinServerActionContextImpl(context.getHttpRequest(), context.getOgnlContext());
            autoruncontext.setParamMap(context.getContext());
            if (context.getSessionId() != null) {
                autoruncontext.setSessionId(context.getSessionId());
                autoruncontext.getSession().put("sessionHandle", context.getSession().get("sessionHandle"));
            }
            autoruncontext.setSessionMap(context.getSession());

            Set<String> idSet = new LinkedHashSet<>();
            for (String id : loadIds) {
                if (id != null) {
                    idSet.add(id);
                }
            }
            this.loadIds = idSet.toArray(new String[idSet.size()]);
        }

        @Override
        public T call() throws Exception {
            JDSActionContext.setContext(autoruncontext);

            List<FileInfo> loadFiles = getVfsService().loadFileList(loadIds).getData();
            if (loadFiles != null && loadFiles.size() > 0) {

                for (FileInfo fileInfo : loadFiles) {
                    if (fileInfo != null) {
                        fileInfo = new CtFile(fileInfo);
                        fileCache.put(fileInfo.getID(), fileInfo);
                        filePathCache.put(fileInfo.getPath(), fileInfo.getID());
                    }

                }
            }
            return (T) loadFiles;
        }
    }


    public List<FileInfo> loadFiles(Set<String> fileIds) throws JDSException {
        List<FileInfo> fileInfos = new ArrayList<FileInfo>();
        Set<String> loadIds = new LinkedHashSet<String>();
        if (fileIds != null) {
            for (String fileId : fileIds) {

                if (fileId != null) {
                    FileInfo fileInfo = null;
                    if (!cacheEnabled) {
                        loadIds.add(fileId);
                    } else { // cache enabled
                        fileInfo = (FileInfo) fileCache.get(fileId);
                        if (fileInfo == null) {
                            loadIds.add(fileId);
                        }

                    }
                }

            }

            //批量装载数据
            if (loadIds.size() > 0) {
                Integer start = 0;

                int size = loadIds.size();
                String[] delfileInfoIds = loadIds.toArray(new String[loadIds.size()]);
                int page = 0;
                while (page * pageSize < size) {
                    page++;
                }
                List<LoadFileInfosTask<List<FileInfo>>> tasks = new ArrayList<LoadFileInfosTask<List<FileInfo>>>();
                for (int k = 0; k < page; k++) {
                    int end = start + pageSize;
                    if (end >= size) {
                        end = size;
                    }
                    String[] loadFileIds = Arrays.copyOfRange(delfileInfoIds, start, start + pageSize);
                    tasks.add(new LoadFileInfosTask(loadFileIds));
                    start = end;
                }

                try {
                    // ★ 修复(2026-09-13): 同 loadFolers — 改为独立线程池 + 带超时 invokeAll，消除共享池任务丢失竞态
                    ExecutorService executorService = Executors.newFixedThreadPool(
                            Math.max(2, Math.min(tasks.size(), oncetasksize)));
                    try {
                        List<Future<List<FileInfo>>> futures = executorService.invokeAll(tasks, 120, TimeUnit.SECONDS);
                        for (Future<List<FileInfo>> resultFuture : futures) {
                            try {
                                List<FileInfo> result = resultFuture.get();
                            } catch (CancellationException e) {
                                e.printStackTrace();
                            } catch (ExecutionException e) {
                                e.printStackTrace();
                            }
                        }
                    } finally {
                        executorService.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    e.printStackTrace();
                }
            }
        }


        for (String id : fileIds) {
            FileInfo fileInfo = this.getFileById(id);
            if (fileInfo != null) {
                fileInfos.add(fileInfo);
            }

        }
        return fileInfos;

    }

    public FileVersion createFileVersion(String path, String filehash) throws JDSException {
        // ★ 2026-09-01 修复: path 为空时跳过版本创建（saveFileAsContent 直写后 fileInfo.getPath() 可能为 null，
        //   导致 path.indexOf 抛 NullPointerException → 被上层 catch 吞成 WARN，版本记录缺失 → downLoad 取不到内容）
        if (path == null || path.isEmpty()) {
            log.warn("[createFileVersion] path is null/empty, skip version creation, filehash=" + filehash);
            return null;
        }
        if (path.indexOf(VFSConstants.URLVERSION) > -1) {
            String[] filePaths = path.split(VFSConstants.URLVERSION);
            path = filePaths[0];
        }

        FileVersion fileVersion = getVFSDiskService().createFileVersion(path, filehash).get();
        if (fileVersion != null) {
            fileVersion = new CtFileVersion(fileVersion);
            fileVersionCache.put(fileVersion.getVersionID(), fileVersion);
            this.clearFileCache(path);
        }

        return fileVersion;
    }


    public FileVersion getFileVersionByPath(String path) throws JDSException {
        FileVersion fileVersion = null;
        String versionId = null;
        if (path.indexOf(VFSConstants.URLVERSION) > -1) {
            versionId = filePathCache.get(path);
            if (versionId != null) {
                fileVersion = this.getFileVersionById(versionId);
            } else {
                String[] filePaths = path.split(VFSConstants.URLVERSION);
                FileInfo fileInfo = this.getFileByPath(filePaths[0]);
                if (fileInfo != null) {
                    List<FileVersion> versions = fileInfo.getVersionList();
                    for (FileVersion version : versions) {
                        if (version.getIndex().equals(Integer.valueOf(filePaths[1]))) {
                            fileVersion = version;
                            filePathCache.put(path, fileVersion.getVersionID());
                        }
                    }
                    this.clearCache(fileInfo.getPath());
                }
            }
        } else {
            FileInfo info = this.getFileByPath(path);
            if (info != null) {
                fileVersion = info.getCurrentVersion();
            }
        }


//        if (versionId == null) {
//            if (path.indexOf(VFSConstants.URLVERSION) > -1) {
//                String[] filePaths = path.split(VFSConstants.URLVERSION);
//                FileInfo fileInfo = this.getFileByPath(filePaths[0]);
//                if (fileInfo != null) {
//                    List<FileVersion> versions = fileInfo.getVersionList();
//                    for (FileVersion version : versions) {
//                        if (version.getIndex().equals(Integer.valueOf(filePaths[1]))) {
//                            return version;
//                        }
//                    }
//                    this.clearCache(fileInfo.getPath());
//                }
//            } else {
//                FileInfo info = this.getFileByPath(path);
//                if (info != null) {
//                    fileVersion = info.getCurrentVersion();
//                }
//            }
//        } else {
//            fileVersion = this.getFileVersionById(versionId);
//        }


        return fileVersion;
    }

    public List<FileVersion> getFileVersionsByHash(String hash) throws JDSException {
        Set<String> versionIds = this.getVfsService().getVersionByHash(hash).get();
        return this.loadVersionByIds(versionIds);
    }

    public MD5InputStream downLoadByHash(String hash) throws JDSException {
        FileObject object = this.getFileObjectByHash(hash);
        if (object == null) {
            throw new JDSException("hash error! not frond file!");
        }
        return this.downLoadByObjectId(object.getID());

    }

    public MD5InputStream downLoadByObjectId(String objectId) throws JDSException {
        FileObject object = this.getFileObjectById(objectId);
        if (object == null) {
            throw new JDSException("hash error! not frond file!");
        }
        String localPath = CtVfsFactory.getLocalCachePath();// JDSConfig.Config.tempPath().getPath() + File.separator + "md5hash" + File.separator;
        //本地不保存版本
        File localFile = new File(localPath + object.getHash());
        MD5InputStream md5input = null;
        try {
            if (!localFile.exists() || localFile.length() == 0) {
                InputStream input = getVFSStoreService().downLoadByHash(object.getHash()).getData();
                copyStreamToFile(input, localFile);
            } else {
                String md5 = MD5.getHashString(localFile);
                if (!md5.equals(object.getHash()) && object.getLength() > 0) {
                    InputStream input = getVFSStoreService().downLoadByHash(object.getHash()).getData();
                    copyStreamToFile(input, localFile);
                }
            }
            if (localFile.exists()) {
                md5input = new MD5InputStream(new FileInputStream(localFile));
            }

        } catch (IOException e) {
            throw new JDSException(e);
        }

        return md5input;

    }

    public void updateFileObject(FileObject fileObject) {
        fileHashObjectCache.put(fileObject.getHash(), fileObject.getID());
        this.fileObjectCache.put(fileObject.getID(), fileObject);
        this.getVFSStoreService().updateFileObject(fileObject);

    }

    public void deleteFileObject(String id) {
        FileObject fileObject = null;
        try {
            fileObject = this.getFileObjectById(id);
        } catch (JDSException e) {
            e.printStackTrace();
        }
        if (fileObject != null) {
            this.getVFSStoreService().deleteFileObject(id);
            fileHashObjectCache.remove(fileObject.getHash());
            this.fileObjectCache.remove(fileObject.getID());

        }

    }


    class SyncUpload implements Runnable {
        private final FutureCallback<String> callback;
        private String personId;
        private String path;
        private MD5InputStream inputstream;
        private MinServerActionContextImpl autoruncontext;

        SyncUpload(String path, MD5InputStream inputstream, String personId, FutureCallback<String> callback) {
            this.path = path;
            this.inputstream = inputstream;
            this.personId = personId;
            this.callback = callback;
            JDSContext context = JDSActionContext.getActionContext();
            this.autoruncontext = new MinServerActionContextImpl(context.getHttpRequest(), context.getOgnlContext());

            autoruncontext.setParamMap(context.getContext());
            if (context.getSessionId() != null) {
                autoruncontext.setSessionId(context.getSessionId());
                autoruncontext.getSession().put("sessionHandle", context.getSession().get("sessionHandle"));
            }
            autoruncontext.setSessionMap(context.getSession());
        }

        @Override
        public void run() {
            JDSActionContext.setContext(autoruncontext);
            FileInfo fileInfo = null;
            try {
                fileInfo = CtCacheManager.this.getFileByPath(path);
                if (fileInfo == null) {
                    fileInfo = CtCacheManager.this.createFile(path);
                }
                path = CnToSpell.getFullSpell(path);
                FileObject fileObject = createFileObject(inputstream);
                FileVersion fileVersion = getFileVersionByPath(path);

                if (fileVersion != null) {
                    //FileInfo fileInfo = getFileById(fileVersion.getFileId());
                    Long updateTime = System.currentTimeMillis() - fileVersion.getCreateTime();
                    if (fileVersion == null ||
                            personId == null ||
                            fileVersion.getPersonId() == null ||
                            !fileVersion.getPersonId().equals(personId)
                            ) {
                        fileVersion = createFileVersion(fileInfo.getPath(), fileObject.getHash());
                    } else {
                        updateFileVersionInfo(fileVersion.getVersionID(), fileObject.getHash());
                    }

                }


            } catch (JDSException e) {
                e.printStackTrace();
                if (callback != null) {
                    callback.failed(e);
                }
            }

            if (cacheEnabled) {
                filePathCache.remove(fileInfo.getFolder().getPath());
                folderCache.remove(fileInfo.getFolder().getID());
            }
            if (callback != null) {
                callback.completed(path);
            }


        }

    }

    public void syncUpload(final String path, MD5InputStream inputstream, String personId, FutureCallback<String> callback) {

        ExecutorService service = RemoteConnectionManager.getConntctionService("CtCacheManager().syncUpload");
        service.execute(new SyncUpload(path, inputstream, personId, callback));

    }

    public FileObject uploadFileObject(MD5InputStream md5in) {
        FileObject fileObject = getVFSStoreService().createFileObject(new LocalMultipartFile(md5in)).getData();
        if (fileObject != null) {
            fileObject = new CtFileObject(fileObject);
            fileObjectCache.put(fileObject.getID(), fileObject);
        }
        return fileObject;
    }

    public FileObject createFileObject() {
        FileObject fileObject = new CtFileObject();
        fileObjectCache.put(fileObject.getID(), fileObject);
        return fileObject;
    }


    public boolean bigFileUpload(String path, String vfsPath, String personId) throws JDSException {
        boolean isSussece = false;
        try {
            isSussece = BigFileTools.syncUpload(path, vfsPath, personId, null);
        } catch (Exception e) {
            e.printStackTrace();
            throw new JDSException(e);

        }
        return isSussece;

    }

    public FileVersion upload(String path, MD5InputStream md5in, String personId) throws JDSException {
        path = CnToSpell.getFullSpell(path);
        FileVersion fileVersion = this.getFileVersionByPath(path);
        FileObject fileObject = createFileObject(md5in);
        try {

            if (fileVersion == null) {
                FileInfo fileInfo = this.createFile(path);
                fileVersion = this.createFileVersion(fileInfo.getPath(), fileObject.getHash());
            } else if (fileVersion.getFileObject() == null || fileVersion.getFileObject().getLength() == 0 || fileVersion.getFileObject().getHash() == null) {
                this.updateFileVersionInfo(fileVersion.getVersionID(), fileObject.getHash());
            } else if (!fileVersion.getFileObject().getHash().equals(fileObject.getHash())) {
                FileInfo fileInfo = this.getFileById(fileVersion.getFileId());
                Long updateTime = System.currentTimeMillis() - fileVersion.getCreateTime();
                //导入导出时不计算 HASH
                if ((JDSActionContext.getActionContext() instanceof MinServerActionContextImpl) && System.getProperty("NoVersion") != null) {
                    this.updateFileVersionInfo(fileVersion.getVersionID(), fileObject.getHash());
                } else if (personId == null ||
                        fileVersion.getPersonId() == null ||
                        !fileVersion.getPersonId().equals(personId) ||
                        updateTime > 60 * 60 * 1000
                        ) {
                    fileVersion = this.createFileVersion(fileInfo.getPath(), fileObject.getHash());
                } else {
                    this.updateFileVersionInfo(fileVersion.getVersionID(), fileObject.getHash());
                }
            }

        } catch (Exception e) {
            // ★ 2026-09-02 修复: 不再吞异常——upload 静默失败会造成"假成功"
            //   （调用方收到 null 返回值但无异常，数据实际未落 VFS）。
            //   改为抛出 JDSException，让上层（ChatMessageVfsPersonStoreService 等）可靠感知失败并降级。
            e.printStackTrace();
            throw new JDSException("VFS upload 失败: path=" + path + ", personId=" + personId + ", err=" + e.getMessage(), e);
        } finally {

        }

        return fileVersion;
    }

    public Folder mkDir(String path) throws JDSException {
        mkDirCount.incrementAndGet();
        return mkDir(path, null, null);
    }

    public FileInfo copyFile(String sfile, String tpaht) throws JDSException {
        FileInfo tempFile = getFileByPath(sfile);
        String fileName = tempFile.getName();
        FileInfo newFile = null;
        if (sfile == null || tempFile == null) {
            throw new JDSException("sfile  is null!");

        }
        Folder tfolder = null;

        if (tpaht == null && tempFile != null) {
            tfolder = tempFile.getFolder();
        } else {
            tfolder = mkDir(tpaht);
        }

        List<FileInfo> files = tfolder.getFileList();
        for (FileInfo fileInfo : files) {
            if (fileInfo.getName().equals(tempFile.getName())) {
                newFile = fileInfo;
            }
        }

        if (newFile == null) {
            newFile = tfolder.createFile(fileName, tempFile.getDescription(), tfolder.getPersonId());
        } else {
            if (fileName.indexOf(".") > -1) {
                String[] fileNames = StringUtility.split(tempFile.getName(), ".");
                String[] descriptions = StringUtility.split(tempFile.getDescription(), ".");
                newFile = tfolder.createFile(fileNames[0] + "1." + fileNames[1], descriptions[0] + "1." + descriptions[1], tfolder.getPersonId());
            } else {
                newFile = tfolder.createFile(fileName + "1", tempFile.getDescription() + "1", tfolder.getPersonId());
            }
        }
        upload(newFile.getPath(), tempFile.getCurrentVersonInputStream(), tfolder.getPersonId());

        if (cacheEnabled) {
            Folder folder = this.getFolderByPath(tpaht);
            folderCache.remove(folder.getID());
            filePathCache.remove(tpaht);
        }

        return newFile;
    }


    private void copyStreamToFile(InputStream input, File file) throws IOException {


        if (file.getParentFile() != null && !file.getParentFile().exists()) {
            file.getParentFile().mkdirs();
        }
        if (file.exists() && !file.canWrite()) {
            final String message = "Unable to open file " + file + " for writing.";
            throw new IOException(message);
        }
        if (input != null) {
            final FileOutputStream output = new FileOutputStream(file);
            IOUtility.copy(input, output);
            IOUtility.shutdownStream(input);
            IOUtility.shutdownStream(output);
        }

    }


    public MD5InputStream downLoad(String paths) throws JDSException {
        MD5InputStream md5input = null;
        synchronized (paths) {
            String physicalPath = getPhysicalPath(paths);
            
            if (physicalPath != null) {
                File tempFile = new File(physicalPath);
                if (tempFile.exists() && tempFile.isFile() && tempFile.length() > 0) {
                    try {
                        return new MD5InputStream(new FileInputStream(tempFile));
                    } catch (FileNotFoundException e) {
                        e.printStackTrace();
                    }
                }
            }
            
            if (paths.startsWith(StringUtility.replace(new File("").getAbsolutePath(), "\\", "/"))) {
                File tempFile = new File(paths);
                if (tempFile.exists() && tempFile.isFile() && tempFile.length() > 0) {
                    try {
                        return new MD5InputStream(new FileInputStream(tempFile));
                    } catch (FileNotFoundException e) {
                        e.printStackTrace();
                    }
                }
            }

            FileVersion version = this.getFileVersionByPath(paths);
            if (version == null) {
                // 尝试从 FileInfo 获取当前版本
                FileInfo fileInfo = this.getFileByPath(paths);
                if (fileInfo != null) {
                    version = fileInfo.getCurrentVersion();
                }
                // 如果仍然没有版本，返回 null 让调用方处理
                if (version == null) {
                    return null;
                }
            }
            FileInfo fileInfo = this.getFileById(version.getFileId());
            String localPath = JDSConfig.Config.tempPath().getPath() + File.separator;
            File localFile = new File(localPath + fileInfo.getPath());
            //分块文件处理
            if (version.getViews().size() > 1) {
                try {
                    File md5localFile = new File(localPath + fileInfo.getPath() + "##MD5");
                    FileObject object = version.getFileObject();
                    List<FileView> viewList = version.getViews();
                    String json = JSONObject.toJSONString(viewList);


                    if (!md5localFile.exists() || md5localFile.length() == 0) {
                        List<String> localPaths = new ArrayList<>();

                        for (FileView view : viewList) {
                            String blockPath = view.getFileObject().getPath();
                            File file = new File(blockPath);
                            view.getFileObject().downLoad();
                            int waitCount = 0;
                            while (file.exists() && waitCount < 100) {
                                localPaths.add(view.getFileObject().getPath());
                                waitCount++;
                            }
                            if (waitCount >= 100) {
                                log.warn("[CtCacheManager.downLoad] wait exceeded maxWait for: " + blockPath);
                            }
                        }
                        BigFileUtil.mergeFiles(localPaths, localPath);
                    } else {
                        String md5 = MD5.getHashString(md5localFile);
                        if (!md5.equals(object.getHash()) && object.getLength() > 0) {
                            List<String> localPaths = new ArrayList<>();
                            for (FileView view : viewList) {
                                String blockPath = view.getFileObject().getPath();
                                File file = new File(blockPath);
                                view.getFileObject().downLoad();
                                int waitCount = 0;
                                while (file.exists() && waitCount < 100) {
                                    localPaths.add(view.getFileObject().getPath());
                                    waitCount++;
                                }
                                if (waitCount >= 100) {
                                    log.warn("[CtCacheManager.downLoad] wait exceeded maxWait for: " + blockPath);
                                }
                            }
                            BigFileUtil.mergeFiles(localPaths, localPath);
                        }
                    }

                    InputStream input = new ByteArrayInputStream(json.getBytes("utf-8"));
                    if (!md5localFile.exists()) {
                        md5localFile.createNewFile();
                    }
                    FileOutputStream output = new FileOutputStream(md5localFile);
                    IOUtility.copy(input, output);
                    IOUtility.shutdownStream(input);
                    IOUtility.shutdownStream(output);

                    if (localFile.exists()) {
                        md5input = new MD5InputStream(new FileInputStream(localFile));
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            } else if (version.getFileObject() != null && version.getLength() > 0) {
                md5input = downLoadByHash(version.getFileObject().getHash());
            } else {
                List<FileVersion> versions = fileInfo.getVersionList();
                for (FileVersion childVersion : versions) {
                    if (childVersion.getFileObject() != null && childVersion.getLength() > 0 && paths.equals(childVersion.getPath())) {
                        return downLoad(childVersion.getPath());
                    }
                }
            }
        }

        return md5input;
    }

    public MD5InputStream downLoadVersion(String versionId) throws JDSException {
        FileVersion version = this.getFileVersionById(versionId);
        return this.downLoad(version.getPath());
    }


    public void cloneFolder(String spath, String tPath) throws JDSException {

        Boolean isSuccess = getVFSDiskService().cloneFolder(spath, tPath).getData();
        if (isSuccess == null || !isSuccess) {
            throw new JDSException("cloneFolder error");
        }
        if (cacheEnabled) {
            Folder folder = this.getFolderByPath(tPath);
            if (folder != null && folder.getParent() != null) {
                clearCache(folder.getParent().getPath());
            }
        }
    }


    public StringBuffer readFileAsString(String path, String encoding) throws JDSException {


        StringBuffer buffer = new StringBuffer();
        InputStream stream = null;
        try {
            stream = this.downLoad(path);
            if (stream != null) {
                if (encoding == null) {
                    encoding = VFSConstants.Default_Encoding;
                }
                String str = IOUtility.toString(stream, encoding);
                buffer.append(str);
            }

        } catch (IOException e) {
            throw new JDSException(e);
        } finally {
            IOUtility.shutdownStream(stream);
        }
        return buffer;


    }

    public FileObject createFileObject(File file) throws VFSException {
        String hash = "";
        FileObject fileObject = null;
        FileInputStream inputStream = null;
        try {
            inputStream = new FileInputStream(file);
            hash = DigestUtils.md5Hex(inputStream);
            fileObject = getFileObjectByHash(hash);
            if (fileObject != null) {
                log.debug("fileObject hash found: " + fileObject.getHash());
            } else {
                fileObject = uploadFileObject(new MD5InputStream(new FileInputStream(file)));
                // ★ 2026-09-01 修复: uploadFileObject 返回对象 hash 可能为 null（上游 NPE 根因），显式回填 MD5
                if (fileObject != null && (fileObject.getHash() == null || fileObject.getHash().isEmpty())) {
                    fileObject.setHash(hash);
                    log.debug("[createFileObject] backfilled null hash with computed md5: " + hash);
                }
                if (fileObject != null) {
                    fileObject.setID(fileObject.getHash());
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
            throw new VFSException(e);
        } finally {
            IOUtility.shutdownStream(inputStream);
        }
        if (fileObject == null) {
            throw new VFSException("upload file faile, place check VFSServer");
        }
        return fileObject;
    }


    public FileObject createFileObject(MD5InputStream md5in) throws VFSException {
        String hash = "";
        File temp = null;
        FileOutputStream out = null;
        FileInputStream in = null;
        FileObject fileObject = null;

        try {
            temp = File.createTempFile("" + System.currentTimeMillis(), ".temp");
            out = new FileOutputStream(temp);
            IOUtility.copy(md5in, out);
            IOUtility.shutdownStream(out);
            out = null;
            in = new FileInputStream(temp);
            hash = DigestUtils.md5Hex(in);
            IOUtility.shutdownStream(in);
            in = null;
            fileObject = getFileObjectByHash(hash);

            if (fileObject != null) {
                log.debug("fileObject hash found: " + fileObject.getHash());
            } else {
                fileObject = uploadFileObject(new MD5InputStream(new FileInputStream(temp)));
                if (fileObject != null) {
                    fileObject.setID(fileObject.getHash());
                }

            }

        } catch (Exception e) {
            e.printStackTrace();
            throw new VFSException(e);
        } finally {
            IOUtility.shutdownStream(in);
            IOUtility.shutdownStream(out);
            if (temp != null) {
                temp.deleteOnExit();
            }

        }
        if (fileObject == null) {
            throw new VFSException("upload file faile, place check VFSServer");
        }
        return fileObject;
    }

//
//    public FileObject createFileObject(MD5InputStream md5in) throws VFSException {
//        String hash = "";
//
//        FileObject fileObject = null;
//        try {
//            hash = MD5.getHashString(md5in);
//            temp = File.createTempFile("" + System.currentTimeMillis(), ".temp");
//            out = new FileOutputStream(temp);
//            in = new FileInputStream(temp);
//            IOUtility.copy(md5in, out);
//            hash = DigestUtils.md5Hex(in);
//            fileObject = getFileObjectByHash(hash);
//
//            if (fileObject != null) {
//                log.info("fileObject =:  " + JSON.toJSONString(fileObject));
//            } else {
//                fileObject = uploadFileObject(md5in);
//                if (fileObject != null) {
//                    fileObject.setID(fileObject.getHash());
//                } else {
//                    throw new VFSException("upload fail!");
//                }
//
//            }
//
//        } catch (Exception e) {
//
//            e.printStackTrace();
//            throw new VFSException(e);
//        } finally {
//
//        }
//        if (fileObject == null) {
//            throw new VFSException("upload file faile, place check VFSServer");
//        }
//
//        return fileObject;
//    }

    public FileObject createFileObjectAsContent(String content, String encoding) {
        String hash = "";
        File temp = null;
        FileOutputStream out = null;
        FileInputStream in = null;
        FileObject fileObject = null;
        try {
            temp = File.createTempFile("" + System.currentTimeMillis(), ".temp");
            InputStream input = new ByteArrayInputStream(content.getBytes(encoding));
            FileOutputStream output = new FileOutputStream(temp);
            IOUtility.copy(input, output);
            IOUtility.shutdownStream(input);
            IOUtility.shutdownStream(output);
            fileObject = this.createFileObject(temp);

        } catch (Exception e) {
            e.printStackTrace();

        } finally {
            temp.deleteOnExit();
            try {
                if (out != null) {
                    out.close();
                }
                if (in != null) {
                    in.close();
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        return fileObject;
    }


    public FileInfo saveFileAsContent(String versionpath, String content, String encoding, String personId) throws JDSException {
        log.debug("[saveFileAsContent] versionpath=" + versionpath);

        String filePath = versionpath;
        if (versionpath.indexOf(VFSConstants.URLVERSION) > -1) {
            String[] filePaths = versionpath.split(VFSConstants.URLVERSION);
            filePath = filePaths[0];
        }

        FileInfo fileInfo = this.getFileByPath(versionpath);
        log.debug("[saveFileAsContent] getFileByPath result: fileInfo=" + (fileInfo != null ? fileInfo.getPath() : "null"));
        if (fileInfo == null && filePath.contains("javatempbean") && content != null && content.length() > 10) {
            fileInfo = findExistingByBusinessKey(filePath, content);
            if (fileInfo != null) {
                log.debug("[saveFileAsContent] javatempbean dedup: reusing existing file=" + fileInfo.getPath());
            }
        }
        if (fileInfo == null) {
            log.debug("[saveFileAsContent] File not found, creating new file: filePath=" + filePath);
            fileInfo = this.createFile(filePath);
            log.debug("[saveFileAsContent] createFile result: fileInfo=" + (fileInfo != null ? fileInfo.getPath() : "null"));
        }


        if (fileInfo != null) {
            if (encoding == null) {
                encoding = VFSConstants.Default_Encoding;
            }
            try {
                String physicalPath = getPhysicalPath(filePath);
                String workingDir = StringUtility.replace(new File("").getAbsolutePath(), "\\", "/");
                log.debug("[saveFileAsContent] physicalPath=" + physicalPath + ", workingDir=" + workingDir);
                if (physicalPath != null && physicalPath.startsWith(workingDir)) {
                    log.debug("[saveFileAsContent] Writing directly to physical path: " + physicalPath);
                    IOUtility.writeBytesToNewFile(content.getBytes(encoding), new File(physicalPath));
                    // ★ 直接写入后必须创建文件版本，确保 downLoad 能找到内容
                    try {
                        FileObject fileObject = createFileObject(new File(physicalPath));
                        if (fileObject != null) {
                            // ★ 2026-09-01 修复: fileObject.getHash() 可能为 null（uploadFileObject 返回对象 hash 未填充），
                            //   传 null 给 createFileVersion 触发 NPE。此处用文件 MD5 兜底重算，保证版本记录可创建。
                            String fileHash = fileObject.getHash();
                            if (fileHash == null || fileHash.isEmpty()) {
                                try {
                                    fileHash = DigestUtils.md5Hex(new java.io.FileInputStream(new File(physicalPath)));
                                    log.debug("[saveFileAsContent] recomputed file hash (was null): " + fileHash);
                                } catch (Exception hashEx) {
                                    log.warn("[saveFileAsContent] recompute hash failed, skip version: " + hashEx.getMessage());
                                }
                            }
                            if (fileHash != null && !fileHash.isEmpty()) {
                                createFileVersion(fileInfo.getPath(), fileHash);
                                log.debug("[saveFileAsContent] Created file version after direct write: hash=" + fileHash);
                            }
                        }
                    } catch (Exception ve) {
                        log.warn("[saveFileAsContent] Failed to create version after direct write: " + ve.getMessage());
                    }
                } else {
                    log.debug("[saveFileAsContent] Physical path not in working dir, using upload method");
                    File temp = File.createTempFile("" + System.currentTimeMillis(), ".temp");
                    InputStream input = new ByteArrayInputStream(content.getBytes(encoding));
                    FileOutputStream output = new FileOutputStream(temp);
                    IOUtility.copy(input, output);
                    IOUtility.shutdownStream(input);
                    IOUtility.shutdownStream(output);
                    upload(versionpath, new MD5InputStream(new FileInputStream(temp)), personId);
                }
            } catch (Exception e) {
                log.error("[saveFileAsContent] Error: " + e.getMessage());
                e.printStackTrace();
                throw new JDSException(e);
            }
        } else {
            log.error("[saveFileAsContent] Failed to create file: filePath=" + filePath);
            throw new JDSException("Failed to create file: " + filePath);
        }
        return fileInfo;

    }

    public FileInfo createFile(String path, String name, String description) throws JDSException {

//        FileInfo file = this.getFileByPath(path);
//        //已存在则返回
//        if (file != null && file.getDescrition().equals(descrition)) {
//            return file;
//        }
        log.debug("[createFile] path=" + path + ", name=" + name + ", description=" + description);
        Folder folder = this.getFolderByPath(path);
        log.debug("[createFile] getFolderByPath result: folder=" + (folder != null ? folder.getPath() : "null"));
        if (folder == null) {
            log.debug("[createFile] Folder not found, creating: path=" + path);
            folder = this.mkDir(path);
            log.debug("[createFile] mkDir result: folder=" + (folder != null ? folder.getPath() : "null"));
        }

        if (folder == null) {
            log.error("[createFile] Failed to get or create folder: path=" + path);
            throw new JDSException("Failed to create folder: " + path);
        }

        List<FileInfo> childlist = folder.getFileList();
        if (description == null) {
            description = name;
        }

        for (FileInfo cfileInfo : childlist) {
            if (cfileInfo.getName().equals(name) && cfileInfo.getDescription().equals(description)) {
                log.debug("[createFile] File already exists: " + cfileInfo.getPath());
                return cfileInfo;
            }
        }


        FileInfo fileInfo = getVFSDiskService().createFile2(path, name, description).getData();
        log.debug("[createFile] createFile2 result: fileInfo=" + (fileInfo != null ? fileInfo.getPath() : "null"));

        int k = 0;

        while (fileInfo == null && k < 5) {
            k = k + 1;
            fileInfo = getVFSDiskService().createFile2(path, name, description).getData();
        }

        if (cacheEnabled) {
            String folderId = filePathCache.get(path);
            if (folderId != null) {
                folderCache.remove(folderId);
                filePathCache.remove(path);
            }
        }
        if (fileInfo == null) {
            log.error(path + " create error tryTimes " + k + "次");
            throw new JDSException("server error or path is not valid!");

        }
        return new CtFile(fileInfo);
    }

    public Folder mkDir(String path, String description, FolderType type) throws JDSException {
        // ★ 2026-08-28 修复(VFS合并回归): 写入嵌套路径时自动补全缺失的父目录。
        //   合并前 createFile/saveFileAsContent 对深层路径(如 process-inst/{id}/artifacts/stage5/X.java)
        //   会自动创建中间目录; 合并后不再补全, 父目录缺失导致报 "server error path is not valid!"。
        //   这里在创建目标目录前, 递归确保每一级父目录存在(幂等, 已存在则直接复用)。
        if (path != null && path.length() > 1 && path.contains("/")) {
            String parent = path.substring(0, path.lastIndexOf('/'));
            if (!parent.isEmpty()) {
                try {
                    mkDir(parent, null, null);
                } catch (JDSException ignore) {
                    // 父目录创建失败不阻断(可能并发/类型约束), 交由下方 getFolderByPath 判定
                }
            }
        }
        Folder folder = null;
        String folderId = null;
        if (!path.endsWith("/")) {
            path = path + "/";
        }
        if (cacheEnabled) {
            folderId = filePathCache.get(path);
        }

        if (folderId == null || this.getFolderById(folderId) == null) {
            VFSDiskService diskService = getVFSDiskService();
            if (diskService == null) {
                throw new JDSException("VFS disk service unavailable for path: " + path);
            }
            ResultModel<Folder> folderResult = diskService.getFolderByPath(path);
            Folder rfolder = folderResult != null ? folderResult.getData() : null;
            if (rfolder == null
                    || (type != null && !type.equals(rfolder.getFolderType()))
                    || (description != null && rfolder.getDescription() != null && !rfolder.getDescription().equals(description))
            ) {
                ResultModel<Folder> mkDirResult = diskService.mkDir2(path, description, type);
                rfolder = mkDirResult != null ? mkDirResult.getData() : null;
            }

            if (rfolder != null) {
                log.info("[mkDir] VFS返回: path=" + path + " folderClass=" + rfolder.getClass().getSimpleName() + " id=" + rfolder.getID() + " folderPath=" + rfolder.getPath() + " folderType=" + rfolder.getFolderType());
                folder = new CtFolder(rfolder);
                log.info("[mkDir] CtFolder包装后: id=" + folder.getID() + " folderPath=" + folder.getPath());
                folderCache.put(folder.getID(), folder);
                filePathCache.put(path, folder.getID());
            } else {
                throw new JDSException("server error path is not valid! [" + path + "]");
            }

            if (cacheEnabled && folder != null) {
                Folder parent = folder.getParent();
                if (parent != null) {
                    while (parent.getParent() != null && folderCache.get(parent.getID()) == null) {
                        parent = parent.getParent();
                    }
                    if (folderCache.get(parent.getID()) == null) {
                        filePathCache.remove(folder.getParent().getPath());
                        folderCache.remove(parent.getID());
                    }
                }
            }
        } else {
            folder = this.getFolderById(folderId);
            //修改显示名称
            if (folder.getPath().equals(path) && description != null && !folder.getDescription().equals(description)) {
                this.updateFolderInfo(path, folder.getName(), description, type);
            }
        }
        return folder;
    }


    public VFSClientService getVfsService() {
        // 按 vfs.remote.enabled 分流（2026-08-30 归一）：
        //   true（aiserver 等消费方）→ VFSClientServiceAPI Server bean → 远程 HTTP 动态代理
        //       （serverUrl 由消费方配置指向 vfs-namenode:5342 /api/vfs/clientservice/）；
        //   false/未设（vfs-namenode 磁盘节点）→ 本地 VFSClientServiceImpl，避免自调用 REST 404。
        boolean remote = isVfsRemoteEnabled();
        VFSClientService service = remote
                ? EsbUtil.parExpression(VFSClientServiceAPI.class)
                : EsbUtil.parExpression(VFSClientService.class);
        if (service == null) {
            service = remote
                    ? EsbUtil.parExpression(VFSClientService.class)
                    : EsbUtil.parExpression(VFSClientServiceAPI.class);
        }
        return service;
    }

    /** 读取 vfs.remote.enabled（未设置视为本地模式）。 */
    private static boolean isVfsRemoteEnabled() {
        try {
            String v = CommonConfig.getValue("vfs.remote.enabled");
            return v != null && Boolean.parseBoolean(v.trim());
        } catch (Exception e) {
            return false;
        }
    }

    public VFSStoreService getVFSStoreService() {
        VFSStoreService service = EsbUtil.parExpression(VFSStoreService.class);
        return service;
    }

    private FileInfo findExistingByBusinessKey(String filePath, String content) {
        try {
            // 对于 javatempbean 路径，直接按文件名（MD5）查找
            int lastSlash = filePath.lastIndexOf('/');
            String folderPath = lastSlash > 0 ? filePath.substring(0, lastSlash) : filePath;
            String fileName = lastSlash >= 0 && lastSlash < filePath.length() ? filePath.substring(lastSlash + 1) : filePath;
            Folder folder = this.getFolderByPath(folderPath);
            if (folder == null) return null;

            // 文件名即 MD5，直接查找同名文件
            List<FileInfo> children = folder.getFileList();
            if (children == null) return null;

            for (FileInfo fi : children) {
                if (fi.getName().equals(fileName)) {
                    return fi;
                }
            }
        } catch (Exception e) {
            log.warn("[findExistingByBusinessKey] error: " + e.getMessage());
        }
        return null;
    }

    public String getPhysicalPath(String vfsPath) {
        if (vfsPath == null) {
            return null;
        }
        vfsPath = StringUtility.replace(vfsPath, "\\", "/");
        File file = new File(vfsPath);
        if (file.isAbsolute()) {
            return vfsPath;
        }
        String rootPath = JDSConfig.Config.rootServerHome().getAbsolutePath();
        rootPath = StringUtility.replace(rootPath, "\\", "/");
        if (!rootPath.endsWith("/")) {
            rootPath = rootPath + "/";
        }
        // 去掉末尾的/，以便正确获取文件夹名称
        String rootPathForName = rootPath;
        if (rootPathForName.endsWith("/")) {
            rootPathForName = rootPathForName.substring(0, rootPathForName.length() - 1);
        }
        String rootFolderName = new File(rootPathForName).getName();
        if (vfsPath.startsWith(rootFolderName + "/")) {
            vfsPath = vfsPath.substring(rootFolderName.length() + 1);
        }
        return rootPath + vfsPath;
    }


    public VFSDiskService getVFSDiskService() {
        // 按 vfs.remote.enabled 分流（2026-08-30 归一）：
        //   true（aiserver 等消费方）→ VFSDiskServiceAPI Server bean → 远程 HTTP 动态代理
        //       （serverUrl 由消费方配置指向 vfs-namenode:5342 /api/vfs/disk/）；
        //   false/未设（vfs-namenode 磁盘节点）→ 本地 VFSDiskServiceImpl，避免自调用 REST 404。
        boolean remote = isVfsRemoteEnabled();
        VFSDiskService service = remote
                ? EsbUtil.parExpression(VFSDiskServiceAPI.class)
                : EsbUtil.parExpression(VFSDiskService.class);
        if (service == null) {
            service = remote
                    ? EsbUtil.parExpression(VFSDiskService.class)
                    : EsbUtil.parExpression(VFSDiskServiceAPI.class);
        }
        return service;
    }
}
