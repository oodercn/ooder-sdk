package net.ooder.vfs.sync.snapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * VFS快照与当前文件系统的差异
 */
public class VfsSnapshotDiff {

    private List<String> addedFiles = new ArrayList<>();
    private List<String> modifiedFiles = new ArrayList<>();
    private List<String> deletedFiles = new ArrayList<>();
    private List<String> unchangedFiles = new ArrayList<>();

    public List<String> getAddedFiles() { return addedFiles; }
    public void setAddedFiles(List<String> addedFiles) { this.addedFiles = addedFiles; }

    public List<String> getModifiedFiles() { return modifiedFiles; }
    public void setModifiedFiles(List<String> modifiedFiles) { this.modifiedFiles = modifiedFiles; }

    public List<String> getDeletedFiles() { return deletedFiles; }
    public void setDeletedFiles(List<String> deletedFiles) { this.deletedFiles = deletedFiles; }

    public List<String> getUnchangedFiles() { return unchangedFiles; }
    public void setUnchangedFiles(List<String> unchangedFiles) { this.unchangedFiles = unchangedFiles; }

    public int getTotalChanges() {
        return addedFiles.size() + modifiedFiles.size() + deletedFiles.size();
    }

    @Override
    public String toString() {
        return "VfsSnapshotDiff{" +
            "added=" + addedFiles.size() +
            ", modified=" + modifiedFiles.size() +
            ", deleted=" + deletedFiles.size() +
            ", unchanged=" + unchangedFiles.size() +
            '}';
    }
}
