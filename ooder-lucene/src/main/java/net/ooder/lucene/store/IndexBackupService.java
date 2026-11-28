package net.ooder.lucene.store;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 索引备份/恢复服务。
 */
public class IndexBackupService {

    private static final Logger log = LoggerFactory.getLogger(IndexBackupService.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final LuceneIndexDirectoryManager directoryManager;

    public IndexBackupService(LuceneIndexDirectoryManager directoryManager) {
        this.directoryManager = directoryManager;
    }

    /**
     * 备份指定kbId的索引到 {indexBasePath}/.backup/{kbId}_{timestamp}/
     */
    public Path backup(String kbId) throws IOException {
        Path sourceDir = directoryManager.getIndexDir(kbId);
        if (!Files.exists(sourceDir)) {
            throw new IOException("索引目录不存在: " + sourceDir);
        }
        String timestamp = LocalDateTime.now().format(FMT);
        Path backupDir = directoryManager.getIndexBasePath()
            .resolve(".backup")
            .resolve(kbId + "_" + timestamp);
        Files.createDirectories(backupDir);
        copyRecursively(sourceDir, backupDir);
        log.info("[IndexBackupService] 备份索引: kbId={}, backup={}", kbId, backupDir);
        return backupDir;
    }

    /**
     * 从备份恢复索引。
     */
    public void restore(String kbId, Path backupDir) throws IOException {
        Path targetDir = directoryManager.getIndexDir(kbId);
        directoryManager.closeDirectory(kbId);
        if (Files.exists(targetDir)) {
            deleteRecursively(targetDir);
        }
        Files.createDirectories(targetDir);
        copyRecursively(backupDir, targetDir);
        log.info("[IndexBackupService] 恢复索引: kbId={}, from={}", kbId, backupDir);
    }

    private void copyRecursively(Path source, Path target) throws IOException {
        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path relative = source.relativize(file);
                Path dest = target.resolve(relative);
                Files.createDirectories(dest.getParent());
                Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Path relative = source.relativize(dir);
                Path dest = target.resolve(relative);
                Files.createDirectories(dest);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void deleteRecursively(Path path) throws IOException {
        Files.walkFileTree(path, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }
            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
