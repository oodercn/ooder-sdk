package net.ooder.vfs.ct;

import  net.ooder.common.JDSException;
import  net.ooder.config.JDSConfig;
import  net.ooder.context.JDSActionContext;
import  net.ooder.server.JDSClientService;
import  net.ooder.vfs.VFSConstants;
import  net.ooder.vfs.ct.admin.CtAdminVfsServiceImpl;

import java.io.File;
import java.util.Map;

/**
 * CtVfsFactory 用于创建和获取 VFS 服务实例。
 */
public class CtVfsFactory {

    /** 按 JDSClientService 缓存的 VFS 服务实例（多线程共享，用并发容器） */
    static Map<JDSClientService, CtVfsService> clientMap = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 获取 CtVfsService 实例。
     * @return CtVfsService 实例
     */
    public static CtVfsService getCtVfsService() {
        CtVfsService vfsService = (CtVfsService) JDSActionContext.getActionContext().getContext().get(VFSConstants.VFSContextKey);
        if (vfsService == null) {
            vfsService = new CtAdminVfsServiceImpl();
            JDSActionContext.getActionContext().getContext().put(VFSConstants.VFSContextKey, vfsService);
        }
        return vfsService;
    }

    /**
     * 获取本地缓存路径。
     * @return 本地缓存路径
     */
    public static String getLocalCachePath() {
        String localPath = JDSConfig.Config.tempPath().getPath() + File.separator + "md5hash" + File.separator;
        return localPath;
    }

    /**
     * 获取指定客户端的 VFS 服务实例。
     *
     * <p><b>2026-08-30 修复：</b>原实现判空条件写反——
     * {@code if (client == null)} 应为 {@code if (vfsService == null)}。
     * 后果有二：
     * <ol>
     *   <li>传入<b>非空</b> client 时：首次调用缓存未命中，{@code vfsService} 为 null，
     *       但因 {@code client != null} 不进入创建分支，<b>永远返回 null</b>，
     *       调用方随后 NPE；</li>
     *   <li>传入 null 时：反而 {@code new CtVfsServiceImpl(null)} 并
     *       {@code clientMap.put(null, ...)}，产生无意义的 null 键缓存。</li>
     * </ol>
     * 现改为：null 入参直接抛异常（快速失败），否则按 client 缓存实例。</p>
     *
     * @param client JDS客户端服务（不可为 null）
     * @return CtVfsService 实例
     * @throws JDSException 入参为 null 或构造失败时抛出
     */
    public static CtVfsService getMyVfsClient(JDSClientService client) throws JDSException {
        if (client == null) {
            throw new JDSException("[CtVfsFactory] getMyVfsClient: JDSClientService must not be null");
        }
        CtVfsService vfsService = clientMap.get(client);
        if (vfsService == null) {
            vfsService = new CtVfsServiceImpl(client);
            clientMap.put(client, vfsService);
        }
        return vfsService;
    }
}
