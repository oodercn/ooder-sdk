package net.ooder.scene.skill.knowledge;

import java.util.Map;

/**
 * 场景组知识配置源 - 从不同介质加载知识配置。
 * <p>
 * 实现类可从JSON文件、数据库、远程服务等多种源加载知识。
 */
@FunctionalInterface
public interface SceneGroupKnowledgeSource {

    /**
     * 加载知识配置
     *
     * @return 知识配置Map
     */
    Map<String, Object> load();
}
