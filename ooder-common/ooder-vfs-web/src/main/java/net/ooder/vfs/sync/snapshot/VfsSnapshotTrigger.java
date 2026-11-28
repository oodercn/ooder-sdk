package net.ooder.vfs.sync.snapshot;

/**
 * VFS快照触发方式
 */
public enum VfsSnapshotTrigger {

    /** 同步Push前自动快照 */
    BEFORE_SYNC_PUSH,

    /** 同步Pull前自动快照（强制，保护本地文件） */
    BEFORE_SYNC_PULL,

    /** 单文件覆盖写入前快照 */
    BEFORE_FILE_OVERWRITE,

    /** forceSyncUpload前快照（强制，先删后建风险高） */
    BEFORE_FORCE_SYNC,

    /** 恢复前自动快照 */
    BEFORE_RESTORE,

    /** 手动创建 */
    MANUAL
}
