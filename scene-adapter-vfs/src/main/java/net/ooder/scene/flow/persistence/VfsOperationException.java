package net.ooder.scene.flow.persistence;

/**
 * VFS操作异常 — VfsClient操作失败时抛出。
 */
public class VfsOperationException extends RuntimeException {

    public VfsOperationException(String message) {
        super(message);
    }

    public VfsOperationException(String message, Throwable cause) {
        super(message, cause);
    }
}
