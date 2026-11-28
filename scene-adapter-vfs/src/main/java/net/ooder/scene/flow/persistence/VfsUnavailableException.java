package net.ooder.scene.flow.persistence;

/**
 * VFS服务不可用异常 — 当VfsClient未注入或未连接时抛出。
 * 禁止降级到本地直读，必须通过VFS通道完成文件操作。
 */
public class VfsUnavailableException extends RuntimeException {

    public VfsUnavailableException(String message) {
        super(message);
    }

    public VfsUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
