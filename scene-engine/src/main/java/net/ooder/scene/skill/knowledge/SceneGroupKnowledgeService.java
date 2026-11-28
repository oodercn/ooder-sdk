package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 场景组知识服务 - 按SG分组加载和管理知识配置。
 * <p>
 * 替代原有 IntentKnowledgeConfig 单一大文件模式，
 * 将知识按 SG-UNDERSTAND/DESIGN/GENERATE/QUALITY/INTEGRATE 分组管理，
 * 支持运行期按需加载和动态更新。
 *
 * @since 2.5.0
 */
public interface SceneGroupKnowledgeService {

    /**
     * 获取指定场景组的知识配置
     *
     * @param groupId 场景组ID (SG-UNDERSTAND/SG-DESIGN/SG-GENERATE/SG-QUALITY/SG-INTEGRATE)
     * @return 知识配置Map，key为配置节名，value为配置内容
     */
    Map<String, Object> getKnowledgeConfig(String groupId);

    /**
     * 获取指定场景组的特定知识项
     *
     * @param groupId 场景组ID
     * @param key     知识项键名 (如 "intentKeywords", "buildLevelKeywords")
     * @param <T>     返回类型
     * @return 知识项值，不存在时返回null
     */
    <T> T getKnowledgeItem(String groupId, String key);

    /**
     * 获取指定场景组的特定知识项，带默认值
     */
    <T> T getKnowledgeItem(String groupId, String key, T defaultValue);

    /**
     * 获取指定场景组的字符串列表知识项
     */
    List<String> getStringList(String groupId, String key);

    /**
     * 获取指定场景组的映射知识项
     */
    Map<String, Object> getMap(String groupId, String key);

    /**
     * 刷新知识配置（从持久化源重新加载）
     */
    void refresh(String groupId);

    /**
     * 刷新所有场景组知识配置
     */
    void refreshAll();

    /**
     * 获取所有已注册的场景组ID
     */
    List<String> getRegisteredGroupIds();

    /**
     * 注册场景组知识配置源
     *
     * @param groupId 场景组ID
     * @param source  知识配置源
     */
    void registerSource(String groupId, SceneGroupKnowledgeSource source);

    /**
     * 注销场景组知识配置源
     */
    void unregisterSource(String groupId);
}
