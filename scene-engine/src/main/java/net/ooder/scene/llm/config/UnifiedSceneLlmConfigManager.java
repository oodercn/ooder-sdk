package net.ooder.scene.llm.config;

import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.group.SceneGroupManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;
// T30: illegal upward import removed
// T30: illegal upward import removed

/**
 * 统一 LLM 配置管理器 — 通过 SceneGroup + SceneLlmConfigManager 提供统一配置访问
 *
 * <p>职责：</p>
 * <ul>
 *   <li>按 sceneGroupId 获取 UnifiedSceneLlmConfig</li>
 *   <li>当 SceneGroup 无自定义配置时，降级到 SceneLlmConfigManager 的默认配置</li>
 *   <li>保存配置时同时写入 SceneGroup.llmConfig 和 SceneLlmConfigManager</li>
 * </ul>
 *
 * @author Ooder Team
 * @since 2.5.0
 */
@Component
public class UnifiedSceneLlmConfigManager {

    private static final Logger log = LoggerFactory.getLogger(UnifiedSceneLlmConfigManager.class);

    private final SceneGroupManager sceneGroupManager;
    private final SceneLlmConfigManager llmConfigManager;

    public UnifiedSceneLlmConfigManager(@Autowired(required = false) SceneGroupManager sceneGroupManager,
                                        @Autowired(required = false) SceneLlmConfigManager llmConfigManager) {
        this.sceneGroupManager = sceneGroupManager;
        this.llmConfigManager = llmConfigManager;
    }

    /**
     * 获取指定场景组的统一 LLM 配置
     *
     * <p>查找优先级：</p>
     * <ol>
     *   <li>SceneGroup.llmConfig Map → 转换为 UnifiedSceneLlmConfig</li>
     *   <li>SceneLlmConfigManager.getLlmConfig(sceneGroupId) → 转换为 UnifiedSceneLlmConfig</li>
     *   <li>SceneLlmConfigManager.getDefaultConfig() → 转换为 UnifiedSceneLlmConfig</li>
     * </ol>
     *
     * @param sceneGroupId 场景组ID
     * @return 统一配置，如果所有来源均不可用则返回 null
     */
    public UnifiedSceneLlmConfig getUnifiedConfig(String sceneGroupId) {
        if (sceneGroupId == null) return null;

        // 优先从 SceneGroup 的 llmConfig Map 获取
        if (sceneGroupManager != null) {
            SceneGroup group = sceneGroupManager.getSceneGroup(sceneGroupId);
            if (group != null) {
                Map<String, Object> llmConfigMap = group.getAllLlmConfig();
                if (llmConfigMap != null && !llmConfigMap.isEmpty()) {
                    UnifiedSceneLlmConfig config = UnifiedSceneLlmConfig.fromMap(llmConfigMap);
                    if (config != null) {
                        log.debug("[UnifiedSceneLlmConfigManager] 从 SceneGroup.llmConfig 获取配置: sceneGroupId={}", sceneGroupId);
                        return config;
                    }
                }
            }
        }

        // 降级到 SceneLlmConfigManager
        if (llmConfigManager != null) {
            SceneLlmConfigInfo info = llmConfigManager.getLlmConfig(sceneGroupId);
            if (info != null) {
                log.debug("[UnifiedSceneLlmConfigManager] 从 SceneLlmConfigManager 获取配置: sceneGroupId={}", sceneGroupId);
                return UnifiedSceneLlmConfig.fromSceneLlmConfigInfo(info);
            }
        }

        // 最终降级到全局默认
        return getDefaultConfig();
    }

    /**
     * 获取全局默认 LLM 配置
     *
     * @return 默认配置，如果 SceneLlmConfigManager 不可用则返回 null
     */
    public UnifiedSceneLlmConfig getDefaultConfig() {
        if (llmConfigManager == null) return null;
        SceneLlmConfigInfo defaultConfig = llmConfigManager.getDefaultConfig();
        if (defaultConfig == null) return null;
        return UnifiedSceneLlmConfig.fromSceneLlmConfigInfo(defaultConfig);
    }

    /**
     * 保存统一配置到指定场景组
     *
     * <p>同时写入 SceneGroup.llmConfig Map 和 SceneLlmConfigManager</p>
     *
     * @param sceneGroupId 场景组ID
     * @param config 统一配置
     */
    public void saveConfig(String sceneGroupId, UnifiedSceneLlmConfig config) {
        if (sceneGroupId == null || config == null) return;

        // 写入 SceneGroup.llmConfig Map
        if (sceneGroupManager != null) {
            SceneGroup group = sceneGroupManager.getSceneGroup(sceneGroupId);
            if (group != null) {
                Map<String, Object> configMap = config.toMap();
                for (Map.Entry<String, Object> entry : configMap.entrySet()) {
                    group.setLlmConfig(entry.getKey(), entry.getValue());
                }
                log.info("[UnifiedSceneLlmConfigManager] 配置已写入 SceneGroup.llmConfig: sceneGroupId={}", sceneGroupId);
            }
        }

        // 写入 SceneLlmConfigManager
        if (llmConfigManager != null) {
            SceneLlmConfigInfo info = config.toSceneLlmConfigInfo();
            info.setSceneGroupId(sceneGroupId);
            llmConfigManager.setLlmConfig(sceneGroupId, info);
            log.info("[UnifiedSceneLlmConfigManager] 配置已写入 SceneLlmConfigManager: sceneGroupId={}", sceneGroupId);
        }
    }
}
