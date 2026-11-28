package net.ooder.vfs.sync.snapshot;

import java.util.List;

/**
 * VFS快照元数据
 */
public class VfsSnapshotInfo {

    private String snapshotId;
    private String basePath;
    private VfsSnapshotTrigger trigger;
    private String description;
    private long createdAt;
    private int fileCount;
    private long totalSize;
    private List<String> filePaths;

    public VfsSnapshotInfo() {
    }

    public VfsSnapshotInfo(String snapshotId, String basePath, VfsSnapshotTrigger trigger,
                           String description, long createdAt, int fileCount, long totalSize) {
        this.snapshotId = snapshotId;
        this.basePath = basePath;
        this.trigger = trigger;
        this.description = description;
        this.createdAt = createdAt;
        this.fileCount = fileCount;
        this.totalSize = totalSize;
    }

    public String getSnapshotId() { return snapshotId; }
    public void setSnapshotId(String snapshotId) { this.snapshotId = snapshotId; }

    public String getBasePath() { return basePath; }
    public void setBasePath(String basePath) { this.basePath = basePath; }

    public VfsSnapshotTrigger getTrigger() { return trigger; }
    public void setTrigger(VfsSnapshotTrigger trigger) { this.trigger = trigger; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public int getFileCount() { return fileCount; }
    public void setFileCount(int fileCount) { this.fileCount = fileCount; }

    public long getTotalSize() { return totalSize; }
    public void setTotalSize(long totalSize) { this.totalSize = totalSize; }

    public List<String> getFilePaths() { return filePaths; }
    public void setFilePaths(List<String> filePaths) { this.filePaths = filePaths; }

    @Override
    public String toString() {
        return "VfsSnapshotInfo{" +
            "snapshotId='" + snapshotId + '\'' +
            ", basePath='" + basePath + '\'' +
            ", trigger=" + trigger +
            ", fileCount=" + fileCount +
            ", totalSize=" + totalSize +
            ", createdAt=" + createdAt +
            '}';
    }
}
