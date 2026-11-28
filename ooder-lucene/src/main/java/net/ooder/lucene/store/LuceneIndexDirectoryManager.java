package net.ooder.lucene.store;

import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多kbId多索引目录管理器。
 * 每个知识库(kbId)对应一个独立的Lucene索引目录，位于 {indexBasePath}/{kbId}/ 下。
 */
public class LuceneIndexDirectoryManager {

    private static final Logger log = LoggerFactory.getLogger(LuceneIndexDirectoryManager.class);

    private final Path indexBasePath;
    private final Map<String, Directory> directoryCache = new ConcurrentHashMap<>();
    private final Map<String, Path> indexPathCache = new ConcurrentHashMap<>();

    public LuceneIndexDirectoryManager(Path indexBasePath) {
        this.indexBasePath = indexBasePath;
    }

    /**
     * 获取指定kbId的Lucene Directory，不存在则创建。
     */
    public Directory getDirectory(String kbId) throws IOException {
        return directoryCache.computeIfAbsent(kbId, k -> {
            try {
                Path indexPath = getIndexDir(kbId);
                if (!Files.exists(indexPath)) {
                    Files.createDirectories(indexPath);
                }
                FSDirectory dir = FSDirectory.open(indexPath);
                log.info("[LuceneIndexDirectoryManager] 打开索引目录: kbId={}, path={}", kbId, indexPath);
                return dir;
            } catch (IOException e) {
                throw new RuntimeException("打开Lucene索引目录失败: kbId=" + kbId, e);
            }
        });
    }

    /**
     * 获取指定kbId的索引目录Path。
     */
    public Path getIndexDir(String kbId) {
        return indexPathCache.computeIfAbsent(kbId, k -> indexBasePath.resolve(k));
    }

    /**
     * 关闭指定kbId的Directory。
     */
    public void closeDirectory(String kbId) throws IOException {
        Directory dir = directoryCache.remove(kbId);
        if (dir != null) {
            dir.close();
            log.info("[LuceneIndexDirectoryManager] 关闭索引目录: kbId={}", kbId);
        }
        indexPathCache.remove(kbId);
    }

    /**
     * 关闭所有Directory。
     */
    public void closeAll() throws IOException {
        for (Map.Entry<String, Directory> entry : directoryCache.entrySet()) {
            try {
                entry.getValue().close();
            } catch (IOException e) {
                log.warn("[LuceneIndexDirectoryManager] 关闭目录失败: kbId={}", entry.getKey());
            }
        }
        directoryCache.clear();
        indexPathCache.clear();
        log.info("[LuceneIndexDirectoryManager] 所有索引目录已关闭");
    }

    /**
     * 判断指定kbId的索引是否已存在。
     */
    public boolean indexExists(String kbId) {
        Path indexPath = getIndexDir(kbId);
        return Files.exists(indexPath) && Files.isDirectory(indexPath);
    }

    /**
     * 删除指定kbId的索引目录(需先关闭Directory)。
     */
    public void deleteIndexDir(String kbId) throws IOException {
        closeDirectory(kbId);
        Path indexPath = getIndexDir(kbId);
        if (Files.exists(indexPath)) {
            deleteRecursively(indexPath);
            log.info("[LuceneIndexDirectoryManager] 删除索引目录: kbId={}, path={}", kbId, indexPath);
        }
    }

    private void deleteRecursively(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (java.util.stream.Stream<Path> entries = Files.list(path)) {
                for (Path entry : entries.collect(java.util.stream.Collectors.toList())) {
                    deleteRecursively(entry);
                }
            }
        }
        Files.deleteIfExists(path);
    }

    public Path getIndexBasePath() {
        return indexBasePath;
    }
}
