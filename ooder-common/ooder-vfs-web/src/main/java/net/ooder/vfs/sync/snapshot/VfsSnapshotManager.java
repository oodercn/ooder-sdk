package net.ooder.vfs.sync.snapshot;

import java.util.List;

/**
 * VFS快照管理器接口
 *
 * <p>管理VFS文件快照的生命周期，嵌入同步流程确保数据安全。</p>
 * <p>快照存储在 .vfs-snapshots/ 目录下，包含 manifest.json 和 files/ 物理备份。</p>
 */
public interface VfsSnapshotManager {

    /**
     * 创建全量快照
     *
     * @param basePath     快照根路径 (如 "form/myspace/")
     * @param trigger      触发方式
     * @param description  描述
     * @return 快照ID，创建失败返回null
     */
    String createSnapshot(String basePath, VfsSnapshotTrigger trigger, String description);

    /**
     * 创建增量快照（仅备份指定文件）
     *
     * @param basePath     快照根路径
     * @param changedFiles 需要备份的文件相对路径列表
     * @param trigger      触发方式
     * @param description  描述
     * @return 快照ID，创建失败返回null
     */
    String createIncrementalSnapshot(String basePath, List<String> changedFiles,
                                      VfsSnapshotTrigger trigger, String description);

    /**
     * 备份单个文件（用于覆盖写入前保护）
     *
     * @param filePath 文件绝对路径
     * @param trigger  触发方式
     * @return 快照ID，创建失败返回null
     */
    String backupSingleFile(String filePath, VfsSnapshotTrigger trigger);

    /**
     * 恢复快照（全量恢复）
     *
     * @param snapshotId 快照ID
     * @return 恢复的文件数量，失败返回-1
     */
    int restoreSnapshot(String snapshotId);

    /**
     * 恢复快照中指定文件
     *
     * @param snapshotId 快照ID
     * @param filePaths  需恢复的文件相对路径列表
     * @return 恢复的文件数量，失败返回-1
     */
    int restorePartial(String snapshotId, List<String> filePaths);

    /**
     * 列出快照
     *
     * @param basePath 快照根路径
     * @return 快照信息列表
     */
    List<VfsSnapshotInfo> listSnapshots(String basePath);

    /**
     * 获取快照信息
     *
     * @param snapshotId 快照ID
     * @return 快照信息，不存在返回null
     */
    VfsSnapshotInfo getSnapshot(String snapshotId);

    /**
     * 删除快照
     *
     * @param snapshotId 快照ID
     * @return 是否成功
     */
    boolean deleteSnapshot(String snapshotId);

    /**
     * 对比快照与当前文件系统差异
     *
     * @param snapshotId 快照ID
     * @return 差异信息
     */
    VfsSnapshotDiff compareWithCurrent(String snapshotId);

    /**
     * 设置保留策略
     *
     * @param maxSnapshots  最大快照数
     * @param retentionDays 保留天数
     */
    void setRetentionPolicy(int maxSnapshots, int retentionDays);

    /**
     * 清理超出保留策略的快照
     *
     * @return 清理的快照数量
     */
    int cleanupExpiredSnapshots();
}
