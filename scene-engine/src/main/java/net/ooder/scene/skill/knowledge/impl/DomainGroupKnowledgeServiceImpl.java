package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.flow.constant.SceneGroupId;
import net.ooder.scene.skill.knowledge.DomainGroupKnowledgeService;
import net.ooder.scene.skill.knowledge.JsonSceneGroupKnowledgeSource;
import net.ooder.scene.skill.knowledge.SceneGroupKnowledgeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 域组知识服务实现 - L4域组知识层。
 * <p>
 * 加载和管理3个域组(DG-UI/DG-BUSINESS/DG-INFRASTRUCTURE)的知识配置，
 * 支持按场景组查询所属域组。
 *
 * @since 3.0
 */
@Component
public class DomainGroupKnowledgeServiceImpl implements DomainGroupKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(DomainGroupKnowledgeServiceImpl.class);

    private static final String DG_UI = "DG-UI";
    private static final String DG_BUSINESS = "DG-BUSINESS";
    private static final String DG_INFRASTRUCTURE = "DG-INFRASTRUCTURE";
    private static final String DG_SKILLS = "DG-SKILLS";

    private final ConcurrentHashMap<String, SceneGroupKnowledgeSource> sources = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Map<String, Object>> configCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Object> sourceLocks = new ConcurrentHashMap<>();

    /** 场景组到域组的映射 */
    private final Map<String, List<String>> sceneGroupToDomainGroupMap = new HashMap<>();

    @PostConstruct
    public void init() {
        log.info("Initializing DomainGroupKnowledgeService with 4 domain groups");

        registerSource(DG_UI, new JsonSceneGroupKnowledgeSource("knowledge/domain-group/dg-ui/knowledge-config.json"));
        registerSource(DG_BUSINESS, new JsonSceneGroupKnowledgeSource("knowledge/domain-group/dg-business/knowledge-config.json"));
        registerSource(DG_INFRASTRUCTURE, new JsonSceneGroupKnowledgeSource("knowledge/domain-group/dg-infrastructure/knowledge-config.json"));
        registerSource(DG_SKILLS, new JsonSceneGroupKnowledgeSource("knowledge/domain-group/dg-skills/knowledge-config.json"));

        // 建立场景组→域组映射（DG-SKILLS对所有场景组可见）
        sceneGroupToDomainGroupMap.put(SceneGroupId.UNDERSTAND, Arrays.asList(DG_UI, DG_INFRASTRUCTURE, DG_SKILLS));
        sceneGroupToDomainGroupMap.put(SceneGroupId.DESIGN, Arrays.asList(DG_UI, DG_SKILLS));
        sceneGroupToDomainGroupMap.put(SceneGroupId.GENERATE, Arrays.asList(DG_UI, DG_INFRASTRUCTURE, DG_SKILLS));
        sceneGroupToDomainGroupMap.put(SceneGroupId.QUALITY, Arrays.asList(DG_UI, DG_SKILLS));
        sceneGroupToDomainGroupMap.put(SceneGroupId.INTEGRATE, Arrays.asList(DG_BUSINESS, DG_INFRASTRUCTURE, DG_SKILLS));
        sceneGroupToDomainGroupMap.put(SceneGroupId.WORK, Arrays.asList(DG_BUSINESS, DG_SKILLS));

        log.info("DomainGroupKnowledgeService initialized with {} groups: {}", sources.size(), sources.keySet());
    }

    @Override
    public Map<String, Object> getKnowledgeConfig(String domainGroupId) {
        ensureLoaded(domainGroupId);
        return Collections.unmodifiableMap(configCache.getOrDefault(domainGroupId, Collections.emptyMap()));
    }

    @Override
    public <T> T getKnowledgeItem(String domainGroupId, String key) {
        ensureLoaded(domainGroupId);
        Map<String, Object> config = configCache.get(domainGroupId);
        if (config == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        T value = (T) config.get(key);
        return value;
    }

    @Override
    public <T> T getKnowledgeItem(String domainGroupId, String key, T defaultValue) {
        T value = getKnowledgeItem(domainGroupId, key);
        return value != null ? value : defaultValue;
    }

    @Override
    public List<String> getDomainGroupsForSceneGroup(String sceneGroupId) {
        return sceneGroupToDomainGroupMap.getOrDefault(sceneGroupId, Collections.singletonList(DG_INFRASTRUCTURE));
    }

    @Override
    public List<String> getRegisteredGroupIds() {
        return new ArrayList<>(sources.keySet());
    }

    @Override
    public void refresh(String domainGroupId) {
        configCache.remove(domainGroupId);
        SceneGroupKnowledgeSource source = sources.get(domainGroupId);
        if (source instanceof JsonSceneGroupKnowledgeSource) {
            ((JsonSceneGroupKnowledgeSource) source).invalidateCache();
        }
        log.info("Refreshed domain group knowledge config for: {}", domainGroupId);
    }

    @Override
    public void refreshAll() {
        configCache.clear();
        for (SceneGroupKnowledgeSource source : sources.values()) {
            if (source instanceof JsonSceneGroupKnowledgeSource) {
                ((JsonSceneGroupKnowledgeSource) source).invalidateCache();
            }
        }
        log.info("Refreshed all domain group knowledge configs");
    }

    private void registerSource(String domainGroupId, SceneGroupKnowledgeSource source) {
        sources.put(domainGroupId, source);
        configCache.remove(domainGroupId);
        log.info("Registered domain group knowledge source: {}", domainGroupId);
    }

    private void ensureLoaded(String domainGroupId) {
        if (configCache.containsKey(domainGroupId)) {
            return;
        }
        Object lock = sourceLocks.computeIfAbsent(domainGroupId, k -> new Object());
        synchronized (lock) {
            if (configCache.containsKey(domainGroupId)) {
                return;
            }
            SceneGroupKnowledgeSource source = sources.get(domainGroupId);
            if (source == null) {
                log.warn("No knowledge source registered for domain group: {}, returning empty config", domainGroupId);
                configCache.put(domainGroupId, Collections.emptyMap());
                return;
            }
            try {
                Map<String, Object> config = source.load();
                configCache.put(domainGroupId, config != null ? config : Collections.emptyMap());
                log.debug("Loaded domain group knowledge config for: {}, keys={}", domainGroupId,
                        config != null ? config.keySet() : Collections.emptySet());
            } catch (Exception e) {
                log.warn("Failed to load domain group knowledge config for: {}, error: {}", domainGroupId, e.getMessage());
                configCache.put(domainGroupId, Collections.emptyMap());
            }
        }
    }
}
