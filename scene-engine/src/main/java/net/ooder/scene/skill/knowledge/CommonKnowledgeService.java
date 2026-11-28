package net.ooder.scene.skill.knowledge;

import java.util.Map;

/**
 * 通用知识服务接口 - L5通用知识层的读取服务。
 * <p>
 * 通用知识层存放全局共享的通用知识，不依赖任何业务域或场景组。
 * 包括通用文本模式、基础校验规则、通用Prompt模板、全局降级策略等。
 *
 * @since 3.0
 */
public interface CommonKnowledgeService {

    /**
     * 获取通用知识配置
     */
    Map<String, Object> getKnowledgeConfig();

    /**
     * 获取通用知识中指定key的知识项
     */
    <T> T getKnowledgeItem(String key);

    /**
     * 获取通用知识中指定key的知识项，带默认值
     */
    <T> T getKnowledgeItem(String key, T defaultValue);

    /**
     * 刷新通用知识配置
     */
    void refresh();
}
