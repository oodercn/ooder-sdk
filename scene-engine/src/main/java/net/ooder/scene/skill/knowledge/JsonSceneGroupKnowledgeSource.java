package net.ooder.scene.skill.knowledge;

import com.alibaba.fastjson2.JSON;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;

/**
 * JSON文件场景组知识配置源 - 从 VFS / classpath / 文件系统加载JSON知识配置。
 *
 * <p><b>★ P1-7 加载优先级:</b></p>
 * <ol>
 *   <li>VFS 托管 (若注入了 {@link VfsConfigReader} 且启用) — 含首次迁移</li>
 *   <li>Context ClassLoader (classpath)</li>
 *   <li>Class ClassLoader (classpath)</li>
 *   <li>文件系统降级 (new File)</li>
 * </ol>
 *
 * @since 2.5.0
 */
public class JsonSceneGroupKnowledgeSource implements SceneGroupKnowledgeSource {

    private static final Logger log = LoggerFactory.getLogger(JsonSceneGroupKnowledgeSource.class);

    private final String resourcePath;
    /** ★ P1-7: VFS 路径 — resourcePath 自动转换为 VFS 约定路径 (前缀 /) */
    private final String vfsPath;
    private volatile Map<String, Object> cached;

    /** ★ P1-7: 可选的 VFS 读取器 (由 SceneGroupKnowledgeServiceImpl 注入, 可为 null) */
    private final VfsConfigReader vfsConfigReader;

    /** VFS 首次迁移标记 — 避免重复尝试写入 */
    private volatile boolean vfsMigrationAttempted = false;

    public JsonSceneGroupKnowledgeSource(String resourcePath) {
        this(resourcePath, null);
    }

    /** ★ P1-7: 支持注入 VfsConfigReader 的构造函数 */
    public JsonSceneGroupKnowledgeSource(String resourcePath, VfsConfigReader vfsConfigReader) {
        this.resourcePath = resourcePath;
        this.vfsConfigReader = vfsConfigReader;
        // VFS 路径规范化: 确保以 / 开头
        this.vfsPath = resourcePath.startsWith("/") ? resourcePath : "/" + resourcePath;
    }

    @Override
    public Map<String, Object> load() {
        if (cached != null) {
            return cached;
        }

        synchronized (this) {
            if (cached != null) {
                return cached;
            }

            Map<String, Object> result = doLoad();
            cached = result;
            return result;
        }
    }

    /**
     * 清除缓存，使下次load()重新从文件加载。
     * 由SceneGroupKnowledgeServiceImpl.refresh()调用。
     */
    public void invalidateCache() {
        cached = null;
        // ★ P1-7: 不重置 vfsMigrationAttempted — 迁移已完成的不重复
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> doLoad() {
        // ★ P1-7 主路径: VFS 托管读取 (含首次迁移)
        if (vfsConfigReader != null && vfsConfigReader.isEnabled()) {
            try {
                String vfsContent = vfsConfigReader.readConfigFile(vfsPath);
                if (vfsContent != null && !vfsContent.isEmpty()) {
                    Map<String, Object> parsed = JSON.parseObject(vfsContent, Map.class);
                    if (parsed != null && !parsed.isEmpty()) {
                        log.info("★ Loaded knowledge config from VFS: path={}, keys={}", vfsPath, parsed.keySet());
                        return parsed;
                    }
                }
                // VFS 中不存在 → 触发首次迁移 (从 classpath 读取种子并写入 VFS)
                if (!vfsMigrationAttempted) {
                    vfsMigrationAttempted = true;
                    Map<String, Object> seedConfig = loadFromClasspath();
                    if (seedConfig != null && !seedConfig.isEmpty()) {
                        try {
                            vfsConfigReader.writeConfigFile(vfsPath, JSON.toJSONString(seedConfig));
                            log.info("★ First-time migration: knowledge config written to VFS: {}", vfsPath);
                        } catch (Exception migrateEx) {
                            log.debug("VFS migration write failed: path={}, error={}", vfsPath, migrateEx.getMessage());
                        }
                        return seedConfig;
                    }
                }
            } catch (Exception vfsEx) {
                log.debug("VFS read failed, falling back to classpath: path={}, error={}", vfsPath, vfsEx.getMessage());
            }
        }

        // ★ P1-7 降级路径: classpath / filesystem
        return loadFromClasspath();
    }

    /**
     * ★ P1-7 辅助: 从 classpath / filesystem 加载 (降级兜底 + 首次迁移种子源)
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> loadFromClasspath() {
        // 1. Try context classloader
        try (InputStream is = Thread.currentThread().getContextClassLoader().getResourceAsStream(resourcePath)) {
            if (is != null) {
                return parseStream(is);
            }
        } catch (Exception e) {
            log.debug("Failed to load resource via context classloader: {}", resourcePath, e);
        }

        // 2. Try this class's classloader
        try (InputStream is = this.getClass().getClassLoader().getResourceAsStream(resourcePath)) {
            if (is != null) {
                return parseStream(is);
            }
        } catch (Exception e) {
            log.debug("Failed to load resource via class classloader: {}", resourcePath, e);
        }

        // 3. Try filesystem fallback
        try {
            File file = new File(resourcePath);
            if (file.exists() && file.canRead()) {
                java.nio.file.Path path = file.toPath();
                String content = new String(java.nio.file.Files.readAllBytes(path), StandardCharsets.UTF_8);
                Map<String, Object> parsed = JSON.parseObject(content, Map.class);
                log.info("Loaded knowledge config from filesystem: path={}, keys={}", resourcePath, parsed != null ? parsed.keySet() : Collections.emptySet());
                return parsed != null ? parsed : Collections.emptyMap();
            }
        } catch (IOException e) {
            log.debug("Failed to load resource from filesystem: {}", resourcePath, e);
        }

        log.warn("Knowledge resource not found: {}, returning empty config", resourcePath);
        return Collections.emptyMap();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseStream(InputStream is) throws IOException {
        byte[] bytes = is.readAllBytes();
        String content = new String(bytes, StandardCharsets.UTF_8);
        Map<String, Object> parsed = JSON.parseObject(content, Map.class);
        log.info("Loaded knowledge config from classpath: path={}, keys={}", resourcePath, parsed != null ? parsed.keySet() : Collections.emptySet());
        return parsed != null ? parsed : Collections.emptyMap();
    }
}
