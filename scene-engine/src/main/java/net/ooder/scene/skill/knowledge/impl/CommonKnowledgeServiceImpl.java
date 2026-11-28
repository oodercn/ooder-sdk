package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.skill.knowledge.CommonKnowledgeService;
import net.ooder.scene.skill.knowledge.JsonSceneGroupKnowledgeSource;
import net.ooder.scene.skill.knowledge.SceneGroupKnowledgeSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 通用知识服务实现 - L5通用知识层。
 * <p>
 * 加载和管理全局共享的通用知识配置，包括通用文本模式、
 * 基础校验规则、通用Prompt模板、全局降级策略等。
 *
 * @since 3.0
 */
@Component
public class CommonKnowledgeServiceImpl implements CommonKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(CommonKnowledgeServiceImpl.class);

    private static final String COMMON_CONFIG_PATH = "knowledge/common/knowledge-config.json";

    private SceneGroupKnowledgeSource source;
    private volatile Map<String, Object> configCache;
    private final Object lock = new Object();

    @PostConstruct
    public void init() {
        log.info("Initializing CommonKnowledgeService from {}", COMMON_CONFIG_PATH);
        this.source = new JsonSceneGroupKnowledgeSource(COMMON_CONFIG_PATH);
    }

    @Override
    public Map<String, Object> getKnowledgeConfig() {
        ensureLoaded();
        return Collections.unmodifiableMap(configCache);
    }

    @Override
    public <T> T getKnowledgeItem(String key) {
        ensureLoaded();
        if (configCache == null) {
            return null;
        }
        @SuppressWarnings("unchecked")
        T value = (T) configCache.get(key);
        return value;
    }

    @Override
    public <T> T getKnowledgeItem(String key, T defaultValue) {
        T value = getKnowledgeItem(key);
        return value != null ? value : defaultValue;
    }

    @Override
    public void refresh() {
        synchronized (lock) {
            if (source instanceof JsonSceneGroupKnowledgeSource) {
                ((JsonSceneGroupKnowledgeSource) source).invalidateCache();
            }
            configCache = null;
            log.info("Refreshed common knowledge config");
        }
    }

    private void ensureLoaded() {
        if (configCache != null) {
            return;
        }
        synchronized (lock) {
            if (configCache != null) {
                return;
            }
            try {
                Map<String, Object> config = source.load();
                configCache = config != null ? config : Collections.emptyMap();
                log.debug("Loaded common knowledge config, keys={}", configCache.keySet());
            } catch (Exception e) {
                log.warn("Failed to load common knowledge config: {}", e.getMessage());
                configCache = Collections.emptyMap();
            }
        }
    }
}
