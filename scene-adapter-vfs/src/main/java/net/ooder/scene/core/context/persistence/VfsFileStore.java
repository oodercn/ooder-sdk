package net.ooder.scene.core.context.persistence;

import net.ooder.vfs.ct.CtVfsFactory;
import net.ooder.vfs.ct.CtVfsService;
import net.ooder.common.JDSException;
import net.ooder.vfs.FileInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * 通用 VFS 文件存储工具 — 让 Json*Storage 统一走 VFS 接口。
 *
 * <p><b>归一模式（对齐多用户私有盘）：</b></p>
 * <ul>
 *   <li>启用时（enabled=true）全部读写经 {@link CtVfsService}（由 {@link CtVfsFactory#getCtVfsService()}
 *       获取，框架底层统一驱动：远程 VFS 连接 + 本地缓存 + 库表降级），
 *       在持有 JDS 上下文的进程内直接调用，无需外部 HTTP 连接。</li>
 *   <li><b>已移除本地文件兜底</b>：VFS 归一后，本地文件降级会造成数据分叉，
 *       故统一走 VFS。VFS 不可用 / 未启用时明确失败（save=false / load=null），不静默落盘。</li>
 * </ul>
 */
public class VfsFileStore {

    private static final Logger log = LoggerFactory.getLogger(VfsFileStore.class);

    private final String vfsPrefix;
    private final String vfsUserId;
    private final boolean vfsEnabled;

    /**
     * @param storageRoot 保留参数（兼容），归一后不再用于本地兜底
     * @param vfsPrefix   VFS 私有盘前缀（如 sessions/messages/keys/todos）
     * @param vfsUserId   VFS 用户 ID（私有盘隔离，驱动在 JDS 上下文内自动带 userId）
     * @param vfsEnabled  是否启用 VFS
     */
    public VfsFileStore(String storageRoot, String vfsPrefix,
                        String vfsUserId, boolean vfsEnabled) {
        this.vfsPrefix = vfsPrefix;
        this.vfsUserId = vfsUserId == null ? "local" : vfsUserId;
        this.vfsEnabled = vfsEnabled;
    }

    private CtVfsService vfs() {
        return CtVfsFactory.getCtVfsService();
    }

    /** 保存数据：仅走 VFS；VFS 不可用/写入失败返回 false（不降级本地）。 */
    public boolean save(String key, String data) {
        if (!isVfsActive()) {
            log.warn("[VfsFileStore] VFS 未启用/不可用，写入失败 key={}（归一模式不落本地）", key);
            return false;
        }
        try {
            CtVfsService ct = vfs();
            ct.saveFileAsContent(vfsPath(key), data, "UTF-8");
            return true;
        } catch (JDSException e) {
            log.warn("[VfsFileStore] VFS 写入失败 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    /** 读取数据：仅走 VFS；VFS 不可用/读取失败返回 null（不降级本地）。 */
    public String load(String key) {
        if (!isVfsActive()) {
            log.warn("[VfsFileStore] VFS 未启用/不可用，读取失败 key={}（归一模式不读本地）", key);
            return null;
        }
        try {
            CtVfsService ct = vfs();
            StringBuffer sb = ct.readFileAsString(vfsPath(key), "UTF-8");
            if (sb != null && sb.length() > 0) {
                return sb.toString();
            }
            return null;
        } catch (JDSException e) {
            log.debug("[VfsFileStore] VFS 读取失败 key={}: {}", key, e.getMessage());
            return null;
        }
    }

    /** 删除：仅走 VFS。 */
    public boolean delete(String key) {
        if (!isVfsActive()) {
            return false;
        }
        try {
            CtVfsService ct = vfs();
            net.ooder.vfs.FileInfo fileInfo = ct.getFileByPath(vfsPath(key));
            if (fileInfo != null && fileInfo.getID() != null) {
                ct.deleteFile(fileInfo.getID());
            }
            return true;
        } catch (JDSException e) {
            log.debug("[VfsFileStore] VFS 删除失败 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    /** 是否存在：仅走 VFS。 */
    public boolean exists(String key) {
        if (!isVfsActive()) {
            return false;
        }
        try {
            return vfs().getFileByPath(vfsPath(key)) != null;
        } catch (JDSException e) {
            log.debug("[VfsFileStore] VFS 存在检查失败 key={}: {}", key, e.getMessage());
            return false;
        }
    }

    /** 是否走 VFS */
    public boolean isVfsActive() {
        return vfsEnabled && vfs() != null;
    }

    private String vfsPath(String key) {
        String k = key == null ? "" : key;
        if (k.endsWith(".json")) k = k.substring(0, k.length() - 5);
        return vfsPrefix + "/" + k + ".json";
    }
}
