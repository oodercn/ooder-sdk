package net.ooder.scene.skill.knowledge;

import net.ooder.scene.flow.constant.SceneGroupId;
import net.ooder.scene.flow.constant.SceneGroupIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 场景组知识服务实现 - 按SG分组加载和管理知识配置。
 * <p>
 * 使用 ConcurrentHashMap 存储已注册的知识源和配置缓存，
 * 支持线程安全的懒加载、刷新和动态注册。
 *
 * <p><b>★ P1-7:</b> 全量迁移到 VFS 托管 — 注入可选的 {@link VfsConfigReader}
 * (由 ooder-pro 提供 HTTP 实现), 传递给所有 {@link JsonSceneGroupKnowledgeSource}
 * 实例作为首选读取源。VFS 不可用时自动降级到 classpath/filesystem。</p>
 *
 * @since 2.5.0
 */
@Component
public class SceneGroupKnowledgeServiceImpl implements SceneGroupKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(SceneGroupKnowledgeServiceImpl.class);

    private static final String SG_UNDERSTAND = SceneGroupId.UNDERSTAND;
    private static final String SG_DESIGN = SceneGroupId.DESIGN;
    private static final String SG_GENERATE = SceneGroupId.GENERATE;
    private static final String SG_QUALITY = SceneGroupId.QUALITY;
    private static final String SG_INTEGRATE = SceneGroupId.INTEGRATE;

    private final ConcurrentHashMap<String, SceneGroupKnowledgeSource> sources = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Map<String, Object>> configCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> sourceLocks = new ConcurrentHashMap<>();

    /** ★ P1-7: 可选的 VFS 配置读取器 (由 ooder-pro 通过 Spring 注入, scene-engine 独立运行时为 null) */
    @Autowired(required = false)
    private VfsConfigReader vfsConfigReader;

    @PostConstruct
    public void init() {
        log.info("Initializing SceneGroupKnowledgeService with 5-layer architecture (L3 SceneGroup layer), VFS enabled={}",
            vfsConfigReader != null && vfsConfigReader.isEnabled());

        // ★ P1-7: 所有 JsonSceneGroupKnowledgeSource 注入 vfsConfigReader, 实现全量 VFS 托管
        // ★ L3场景组知识：从5层目录 knowledge/scene-group/sg-xxx/ 加载
        registerSource(SG_UNDERSTAND, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-understand/knowledge-config.json", vfsConfigReader));
        registerSource(SG_DESIGN, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-design/knowledge-config.json", vfsConfigReader));
        registerSource(SG_GENERATE, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-generate/knowledge-config.json", vfsConfigReader));
        registerSource(SG_QUALITY, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-quality/knowledge-config.json", vfsConfigReader));
        registerSource(SG_INTEGRATE, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-integrate/knowledge-config.json", vfsConfigReader));
        registerSource(SceneGroupId.WORK, new JsonSceneGroupKnowledgeSource("knowledge/scene-group/sg-work/knowledge-config.json", vfsConfigReader));

        // ★ Legacy独立知识库文件（仍被Java代码直接消费，暂保留为SG源）
        registerSource("SG-DICTIONARY", new JsonSceneGroupKnowledgeSource("knowledge/intent-dictionary.json", vfsConfigReader));
        registerSource("SG-ORCHESTRATION", new JsonSceneGroupKnowledgeSource("knowledge/orchestration-patterns.json", vfsConfigReader));
        registerSource("SG-VIEW-DEFAULTS", new JsonSceneGroupKnowledgeSource("knowledge/view-component-defaults.json", vfsConfigReader));
        registerSource("SG-INTERACTION", new JsonSceneGroupKnowledgeSource("knowledge/interaction-templates.json", vfsConfigReader));

        // ★ v2.1（2026-07-26）: 注册 10 大业务场景组知识源（Toolbox 主维度）
        // 知识文件路径: knowledge/business-scene-group/sg-xxx/knowledge-config.json
        // 与认知阶段 SG (knowledge/scene-group/sg-xxx/) 分目录存放，避免混淆
        for (String businessSgId : SceneGroupIds.businessOrderedArray()) {
            String dirName = businessSgId.toLowerCase();
            String path = "knowledge/business-scene-group/" + dirName + "/knowledge-config.json";
            registerSource(businessSgId, new JsonSceneGroupKnowledgeSource(path, vfsConfigReader));
        }

        log.debug("SceneGroupKnowledgeService initialized with {} groups: {}", sources.size(), sources.keySet());
    }

    @Override
    public Map<String, Object> getKnowledgeConfig(String groupId) {
        ensureLoaded(groupId);
        return Collections.unmodifiableMap(configCache.getOrDefault(groupId, Collections.emptyMap()));
    }

    @Override
    public <T> T getKnowledgeItem(String groupId, String key) {
        ensureLoaded(groupId);
        Map<String, Object> config = configCache.get(groupId);
        if (config == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        T value = (T) config.get(key);
        return value;
    }

    @Override
    public <T> T getKnowledgeItem(String groupId, String key, T defaultValue) {
        T value = getKnowledgeItem(groupId, key);
        return value != null ? value : defaultValue;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> getStringList(String groupId, String key) {
        Object value = getKnowledgeItem(groupId, key);
        if (value instanceof List) {
            return (List<String>) value;
        }
        return Collections.emptyList();
    }

    @Override
    @SuppressWarnings("unchecked")
    public Map<String, Object> getMap(String groupId, String key) {
        Object value = getKnowledgeItem(groupId, key);
        if (value instanceof Map) {
            return (Map<String, Object>) value;
        }
        return Collections.emptyMap();
    }

    @Override
    public void refresh(String groupId) {
        configCache.remove(groupId);
        SceneGroupKnowledgeSource source = sources.get(groupId);
        if (source instanceof JsonSceneGroupKnowledgeSource) {
            ((JsonSceneGroupKnowledgeSource) source).invalidateCache();
        }
        log.debug("Refreshed knowledge config for group: {}", groupId);
    }

    @Override
    public void refreshAll() {
        configCache.clear();
        for (SceneGroupKnowledgeSource source : sources.values()) {
            if (source instanceof JsonSceneGroupKnowledgeSource) {
                ((JsonSceneGroupKnowledgeSource) source).invalidateCache();
            }
        }
        log.info("Refreshed all knowledge configs");
    }

    @Override
    public List<String> getRegisteredGroupIds() {
        return new ArrayList<>(sources.keySet());
    }

    @Override
    public void registerSource(String groupId, SceneGroupKnowledgeSource source) {
        sources.put(groupId, source);
        configCache.remove(groupId);
        log.info("Registered knowledge source for group: {}", groupId);
    }

    @Override
    public void unregisterSource(String groupId) {
        sources.remove(groupId);
        configCache.remove(groupId);
        sourceLocks.remove(groupId);
    }

    private void ensureLoaded(String groupId) {
        if (configCache.containsKey(groupId)) {
            return;
        }

        Object lock = sourceLocks.computeIfAbsent(groupId, k -> new Object());
        synchronized (lock) {
            if (configCache.containsKey(groupId)) {
                return;
            }

            SceneGroupKnowledgeSource source = sources.get(groupId);
            if (source == null) {
                log.warn("No knowledge source registered for group: {}, returning empty config", groupId);
                configCache.put(groupId, Collections.emptyMap());
                return;
            }

            try {
                Map<String, Object> config = source.load();
                configCache.put(groupId, config != null ? config : Collections.emptyMap());
                log.debug("Loaded knowledge config for group: {}, keys={}", groupId,
                        config != null ? config.keySet() : Collections.emptySet());
            } catch (Exception e) {
                log.warn("Failed to load knowledge config for group: {}, error: {}", groupId, e.getMessage());
                configCache.put(groupId, Collections.emptyMap());
            }
        }
    }
}
