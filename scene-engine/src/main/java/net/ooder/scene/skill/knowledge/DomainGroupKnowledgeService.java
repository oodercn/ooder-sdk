package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 域组知识服务接口 - L4域组知识层的读取服务。
 * <p>
 * 域组是跨场景组的知识共享单元，按业务域分类：
 * <ul>
 *   <li>DG-UI - UI域组(SG-UNDERSTAND/DESIGN/GENERATE/QUALITY)</li>
 *   <li>DG-BUSINESS - 业务域组(SG-INTEGRATE/WORK)</li>
 *   <li>DG-INFRASTRUCTURE - 基础设施域组(跨所有SG)</li>
 * </ul>
 *
 * @since 3.0
 */
public interface DomainGroupKnowledgeService {

    /**
     * 获取域组知识配置
     */
    Map<String, Object> getKnowledgeConfig(String domainGroupId);

    /**
     * 获取域组中指定key的知识项
     */
    <T> T getKnowledgeItem(String domainGroupId, String key);

    /**
     * 获取域组中指定key的知识项，带默认值
     */
    <T> T getKnowledgeItem(String domainGroupId, String key, T defaultValue);

    /**
     * 获取指定场景组所属的所有域组ID列表
     */
    List<String> getDomainGroupsForSceneGroup(String sceneGroupId);

    /**
     * 获取所有已注册的域组ID
     */
    List<String> getRegisteredGroupIds();

    /**
     * 刷新指定域组的知识配置
     */
    void refresh(String domainGroupId);

    /**
     * 刷新所有域组的知识配置
     */
    void refreshAll();
}
