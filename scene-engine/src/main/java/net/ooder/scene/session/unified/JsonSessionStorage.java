package net.ooder.scene.session.unified;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import net.ooder.vfs.ct.CtVfsFactory;
import net.ooder.vfs.ct.CtVfsService;
import net.ooder.common.JDSException;
import net.ooder.vfs.FileInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * JSON 文件会话存储
 *
 * <p>默认的会话存储实现，使用 JSON 文件持久化。</p>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class JsonSessionStorage implements SessionStorage {

    private static final Logger log = LoggerFactory.getLogger(JsonSessionStorage.class);

    private final Map<String, UnifiedSession> memoryCache = new ConcurrentHashMap<>();
    private final Map<String, ReentrantReadWriteLock> locks = new ConcurrentHashMap<>();
    
    private String storageRoot = "data/sessions";
    private boolean enabled = true;
    /** VFS 会话存储驱动：CtVfsService（框架底层统一驱动，进程内直接调用，无需外部 HTTP） */
    private boolean vfsPreferred = false;
    /** VFS 会话存储 userId（私有盘隔离，驱动在 JDS 上下文内自动带 userId），默认 local */
    private String vfsUserId = "local";

    private CtVfsService vfs() {
        return CtVfsFactory.getCtVfsService();
    }

    public JsonSessionStorage() {
    }

    public JsonSessionStorage(String storageRoot) {
        this.storageRoot = storageRoot;
    }

    @PostConstruct
    public void init() {
        try {
            Files.createDirectories(Paths.get(storageRoot));
            loadAllToCache();
            log.info("JsonSessionStorage initialized: root={}, sessions={}", storageRoot, memoryCache.size());
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize session storage", e);
        }
    }

    private void loadAllToCache() {
        Path root = Paths.get(storageRoot);
        if (!Files.exists(root)) {
            return;
        }
        
        try (Stream<Path> paths = Files.walk(root)) {
            paths.filter(path -> path.toString().endsWith(".json"))
                    .map(this::readFromFile)
                    .filter(Objects::nonNull)
                    .forEach(session -> memoryCache.put(session.getSessionId(), session));
        } catch (IOException e) {
            log.error("Failed to load sessions from storage", e);
        }
    }

    @Override
    public String save(UnifiedSession session) {
        if (!enabled || session == null || session.getSessionId() == null) {
            return null;
        }

        String sessionId = session.getSessionId();
        ReentrantReadWriteLock lock = locks.computeIfAbsent(sessionId, k -> new ReentrantReadWriteLock());
        lock.writeLock().lock();
        try {
            writeToFile(session);
            memoryCache.put(sessionId, session);
            log.debug("Session saved: sessionId={}, type={}", sessionId, session.getType());
            return sessionId;
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public Optional<UnifiedSession> load(String sessionId) {
        if (sessionId == null) {
            return Optional.empty();
        }

        UnifiedSession cached = memoryCache.get(sessionId);
        if (cached != null) {
            return Optional.of(cached);
        }

        ReentrantReadWriteLock lock = locks.computeIfAbsent(sessionId, k -> new ReentrantReadWriteLock());
        lock.readLock().lock();
        try {
            Path filePath = Paths.get(storageRoot, sessionId + ".json");
            if (Files.exists(filePath)) {
                UnifiedSession session = readFromFile(filePath);
                if (session != null) {
                    memoryCache.put(sessionId, session);
                    return Optional.of(session);
                }
            }
            return Optional.empty();
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public void update(UnifiedSession session) {
        save(session);
    }

    @Override
    public void delete(String sessionId) {
        if (sessionId == null) {
            return;
        }

        ReentrantReadWriteLock lock = locks.computeIfAbsent(sessionId, k -> new ReentrantReadWriteLock());
        lock.writeLock().lock();
        try {
            // ★ VFS 归一：删除 sessions 私有盘会话（不再降级本地，避免数据分叉）
            if (vfsPreferred && vfs() != null) {
                try {
                    CtVfsService ct = vfs();
                    net.ooder.vfs.FileInfo fileInfo = ct.getFileByPath(vfsSessionPath(sessionId));
                    if (fileInfo != null && fileInfo.getID() != null) {
                        ct.deleteFile(fileInfo.getID());
                        memoryCache.remove(sessionId);
                        locks.remove(sessionId);
                        log.debug("Session deleted via VFS: sessionId={}", sessionId);
                        return;
                    }
                    log.warn("[JsonSessionStorage] VFS 会话删除未成功: {}", sessionId);
                } catch (Exception vfsErr) {
                    log.warn("[JsonSessionStorage] VFS 会话删除异常: {}", vfsErr.getMessage());
                }
            }
            memoryCache.remove(sessionId);
            locks.remove(sessionId);
            log.debug("Session deleted (memory): sessionId={}", sessionId);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public List<UnifiedSession> findByOwner(String ownerId) {
        if (ownerId == null) {
            return new ArrayList<>();
        }
        
        return memoryCache.values().stream()
                .filter(s -> ownerId.equals(s.getOwnerId()))
                .filter(s -> !s.isExpired())
                .collect(Collectors.toList());
    }

    @Override
    public List<UnifiedSession> findBySceneGroup(String sceneGroupId) {
        if (sceneGroupId == null) {
            return new ArrayList<>();
        }
        
        return memoryCache.values().stream()
                .filter(s -> sceneGroupId.equals(s.getSceneGroupId()))
                .filter(s -> !s.isExpired())
                .collect(Collectors.toList());
    }

    @Override
    public List<UnifiedSession> findByType(SessionType type) {
        if (type == null) {
            return new ArrayList<>();
        }
        
        return memoryCache.values().stream()
                .filter(s -> type == s.getType())
                .filter(s -> !s.isExpired())
                .collect(Collectors.toList());
    }

    @Override
    public List<UnifiedSession> findActiveSessions() {
        return memoryCache.values().stream()
                .filter(UnifiedSession::isValid)
                .collect(Collectors.toList());
    }

    @Override
    public long count() {
        return memoryCache.size();
    }

    @Override
    public void cleanupExpired() {
        List<String> expiredIds = memoryCache.values().stream()
                .filter(UnifiedSession::isExpired)
                .map(UnifiedSession::getSessionId)
                .collect(Collectors.toList());
        
        for (String sessionId : expiredIds) {
            delete(sessionId);
        }
        
        if (!expiredIds.isEmpty()) {
            log.info("Cleaned up {} expired sessions", expiredIds.size());
        }
    }

    @Override
    public void clear() {
        memoryCache.clear();
        try {
            Files.createDirectories(Paths.get(storageRoot));
            try (Stream<Path> paths = Files.list(Paths.get(storageRoot))) {
                paths.filter(path -> path.toString().endsWith(".json"))
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (IOException e) {
                                log.error("Failed to delete session file: {}", path, e);
                            }
                        });
            }
        } catch (IOException e) {
            log.error("Failed to clear session storage", e);
        }
        log.info("Session storage cleared");
    }

    private void writeToFile(UnifiedSession session) {
        String json = JSON.toJSONString(session, JSONWriter.Feature.PrettyFormat);
        // ★ VFS 归一：会话持久化走 sessions 私有盘（经 CtVfsService 统一驱动，按 userId 隔离），不再降级本地
        if (!(vfsPreferred && vfs() != null)) {
            throw new RuntimeException("[JsonSessionStorage] VFS 不可用，无法持久化会话: " + session.getSessionId());
        }
        if (!writeToVfs(session.getSessionId(), json)) {
            throw new RuntimeException("[JsonSessionStorage] VFS 会话写入失败: " + session.getSessionId());
        }
    }

    private UnifiedSession readFromFile(Path filePath) {
        // ★ VFS 归一：从 sessions 私有盘读取，不再读本地文件（避免数据分叉）
        if (!(vfsPreferred && vfs() != null)) {
            return null;
        }
        String json = readFromVfs(filePath.getFileName().toString().replace(".json", ""));
        if (json == null) {
            return null;
        }
        try {
            return JSON.parseObject(json, UnifiedSession.class);
        } catch (Exception e) {
            log.warn("[JsonSessionStorage] VFS 会话解析失败: {}", filePath, e.getMessage());
            return null;
        }
    }

    // ===== VFS 会话存储辅助（经 CtVfsService 统一驱动，私有盘按 JDS 上下文 userId 隔离） =====

    private String vfsSessionPath(String sessionId) {
        return "sessions/" + sessionId + ".json";
    }

    private boolean writeToVfs(String sessionId, String json) {
        try {
            CtVfsService ct = vfs();
            ct.saveFileAsContent(vfsSessionPath(sessionId), json, "UTF-8");
            log.debug("[JsonSessionStorage] 会话已写入 VFS: {}", sessionId);
            return true;
        } catch (JDSException e) {
            log.warn("[JsonSessionStorage] VFS 会话写入异常: {}", e.getMessage());
            return false;
        }
    }

    private String readFromVfs(String sessionId) {
        try {
            CtVfsService ct = vfs();
            StringBuffer sb = ct.readFileAsString(vfsSessionPath(sessionId), "UTF-8");
            if (sb != null && sb.length() > 0) {
                return sb.toString();
            }
            return null;
        } catch (JDSException e) {
            log.debug("[JsonSessionStorage] VFS 会话读取异常: {}", e.getMessage());
            return null;
        }
    }

    public void setStorageRoot(String storageRoot) {
        this.storageRoot = storageRoot;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** 设置 VFS 会话存储 userId（私有盘隔离，驱动在 JDS 上下文内自动带 userId） */
    public void setVfsUserId(String vfsUserId) {
        this.vfsUserId = vfsUserId;
    }

    /** 是否优先使用 VFS 存储会话（true=走 VFS，失败降级本地；false=本地文件） */
    public void setVfsPreferred(boolean vfsPreferred) {
        this.vfsPreferred = vfsPreferred;
    }

    public boolean isVfsPreferred() {
        return vfsPreferred;
    }
}
