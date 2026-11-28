package net.ooder.lucene.index;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 增量索引追踪器 — 记录文件指纹和修改时间，用于判断是否需要更新索引。
 * 持久化到 {indexBasePath}/.index-tracker.json
 */
public class IncrementalIndexTracker {

    private static final Logger log = LoggerFactory.getLogger(IncrementalIndexTracker.class);

    /** docId → FileTrackerEntry */
    private final Map<String, FileTrackerEntry> entries = new ConcurrentHashMap<>();
    private final Path trackerFile;

    public IncrementalIndexTracker(Path indexBasePath) {
        this.trackerFile = indexBasePath.resolve(".index-tracker.dat");
        load();
    }

    /**
     * ★ P0-B修复: 按 kbId 隔离 tracker 文件，避免多 kbId 串数据。
     */
    public IncrementalIndexTracker(Path indexBasePath, String kbId) {
        String safeKbId = (kbId == null || kbId.isEmpty()) ? "default" : kbId.replaceAll("[^a-zA-Z0-9_-]", "_");
        this.trackerFile = indexBasePath.resolve(".index-tracker-" + safeKbId + ".dat");
        load();
    }

    public boolean needsUpdate(String docId, String fingerprint, long modifiedTime) {
        FileTrackerEntry entry = entries.get(docId);
        if (entry == null) return true;
        return !entry.fingerprint.equals(fingerprint) || entry.modifiedTime != modifiedTime;
    }

    public void record(String docId, String fingerprint, long modifiedTime) {
        entries.put(docId, new FileTrackerEntry(fingerprint, modifiedTime));
    }

    public void remove(String docId) {
        entries.remove(docId);
    }

    public boolean contains(String docId) {
        return entries.containsKey(docId);
    }

    public int size() {
        return entries.size();
    }

    public void save() {
        try (DataOutputStream dos = new DataOutputStream(
                new BufferedOutputStream(Files.newOutputStream(trackerFile)))) {
            dos.writeInt(entries.size());
            for (Map.Entry<String, FileTrackerEntry> e : entries.entrySet()) {
                dos.writeUTF(e.getKey());
                dos.writeUTF(e.getValue().fingerprint);
                dos.writeLong(e.getValue().modifiedTime);
            }
            log.debug("[IncrementalIndexTracker] 保存追踪记录: {} 条", entries.size());
        } catch (IOException e) {
            log.warn("[IncrementalIndexTracker] 保存失败: {}", e.getMessage());
        }
    }

    private void load() {
        if (!Files.exists(trackerFile)) return;
        try (DataInputStream dis = new DataInputStream(
                new BufferedInputStream(Files.newInputStream(trackerFile)))) {
            int count = dis.readInt();
            for (int i = 0; i < count; i++) {
                String docId = dis.readUTF();
                String fingerprint = dis.readUTF();
                long modifiedTime = dis.readLong();
                entries.put(docId, new FileTrackerEntry(fingerprint, modifiedTime));
            }
            log.info("[IncrementalIndexTracker] 加载追踪记录: {} 条", entries.size());
        } catch (IOException e) {
            log.warn("[IncrementalIndexTracker] 加载失败，将重新构建: {}", e.getMessage());
            entries.clear();
        }
    }

    private static class FileTrackerEntry {
        final String fingerprint;
        final long modifiedTime;
        FileTrackerEntry(String fingerprint, long modifiedTime) {
            this.fingerprint = fingerprint;
            this.modifiedTime = modifiedTime;
        }
    }
}
