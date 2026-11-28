package net.ooder.sdk.service.storage.vfs;

import net.ooder.vfs.ct.CtVfsFactory;
import net.ooder.vfs.ct.CtVfsService;
import net.ooder.common.JDSException;
import net.ooder.vfs.FileInfo;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * VFS 管理器 — agent-sdk 对 {@link CtVfsService} 的统一适配层。
 *
 * <p><b>VFS 驱动归一（A 方案）：</b></p>
 * <ul>
 *   <li>底层统一驱动为 {@link CtVfsService}（由 {@link CtVfsFactory#getCtVfsService()} 获取，
 *       框架底层统一驱动：远程 VFS 连接 + 本地缓存 + 库表降级），<b>不再经任何外部 HTTP 连接</b>。</li>
 *   <li>方法及返回类型（CompletableFuture）保持向后兼容，调用方（scene-engine discovery 包）无需改动。</li>
 *   <li>权限类操作（grantAccess/revokeAccess/checkAccess）由 {@link VfsPermission} 在端口侧维护；
 *       CtVfsService 本身在 JDS 上下文内执行，权限在端口（持有 JDS 上下文的进程）进行，不丢语义。</li>
 * </ul>
 */
public class VfsManager {

    private static final Logger log = LoggerFactory.getLogger(VfsManager.class);
    private final VfsPermission permission;

    /**
     * @param vfsUrl 保留参数（兼容历史调用），归一后不再用于建立 HTTP 连接（直接走 CtVfsService）
     */
    public VfsManager(String vfsUrl) {
        this.permission = new VfsPermission();
    }

    public VfsManager() {
        this.permission = new VfsPermission();
    }

    private CtVfsService vfs() {
        return CtVfsFactory.getCtVfsService();
    }

    public CompletableFuture<Boolean> createDirectory(String path) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            if (ct == null) return false;
            ct.mkDir(path);
            return true;
        }, false));
    }

    public CompletableFuture<Boolean> writeFile(String path, byte[] content) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            if (ct == null) return false;
            ct.saveFileAsContent(path, new String(content, StandardCharsets.UTF_8), "UTF-8");
            return true;
        }, false));
    }

    public CompletableFuture<byte[]> readFile(String path) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            if (ct == null) return null;
            StringBuffer sb = ct.readFileAsString(path, "UTF-8");
            if (sb == null || sb.length() == 0) return null;
            return sb.toString().getBytes(StandardCharsets.UTF_8);
        }, null));
    }

    public CompletableFuture<Boolean> delete(String path) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            if (ct == null) return false;
            FileInfo fileInfo = ct.getFileByPath(path);
            if (fileInfo != null && fileInfo.getID() != null) {
                ct.deleteFile(fileInfo.getID());
            }
            return true;
        }, false));
    }

    public CompletableFuture<Boolean> exists(String path) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            if (ct == null) return false;
            return ct.getFileByPath(path) != null;
        }, false));
    }

    public CompletableFuture<List<String>> listFiles(String path) {
        return CompletableFuture.completedFuture(safe(() -> {
            CtVfsService ct = vfs();
            List<String> names = new ArrayList<>();
            if (ct == null) return names;
            net.ooder.vfs.Folder folder = ct.getFolderByPath(path);
            if (folder == null) return names;
            if (folder.getChildrenList() != null) {
                for (net.ooder.vfs.Folder f : folder.getChildrenList()) names.add(f.getName());
            }
            if (folder.getFileList() != null) {
                for (FileInfo f : folder.getFileList()) names.add(f.getName());
            }
            return names;
        }, new ArrayList<>()));
    }

    // ===== 权限操作（端口侧维护，不丢语义） =====

    public boolean checkAccess(String path, String agentId, String op) {
        return permission.checkAccess(path, agentId, op);
    }

    public void grantAccess(String path, String agentId, String perms) {
        permission.grantAccess(path, agentId, perms);
    }

    public void revokeAccess(String path, String agentId) {
        permission.revokeAccess(path, agentId);
    }

    /**
     * 允许抛出受检异常的供给函数式接口（CtVfsService 各操作抛出 {@link JDSException}）。
     */
    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    private <T> T safe(ThrowingSupplier<T> supplier, T fallback) {
        try {
            return supplier.get();
        } catch (JDSException e) {
            log.warn("[VfsManager] VFS 操作失败: {}", e.getMessage());
            return fallback;
        } catch (Exception e) {
            log.warn("[VfsManager] VFS 操作异常: {}", e.getMessage());
            return fallback;
        }
    }
}
