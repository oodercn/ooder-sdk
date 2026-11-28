package net.ooder.scene.skill.knowledge;

import java.util.List;

/**
 * 业务领域注册服务 — 提供领域配置的查询API。
 * <p>
 * 从 domain-registry.json 加载配置，支持：
 * - 按domainId查询领域配置
 * - 按workMode查询领域列表
 * - 按sceneId查询领域配置
 * - 按关键词匹配查询领域配置
 * <p>
 * 通过 SceneGroupKnowledgeService 的 SG-WORK 组加载 domain-registry.json。
 *
 * @since 2.5.0
 */
public interface DomainRegistryService {

    /**
     * 根据领域ID获取领域配置
     *
     * @param domainId 领域ID（如 "patent-examination"）
     * @return 领域配置，不存在时返回null
     */
    DomainConfig getDomain(String domainId);

    /**
     * 根据工作模式获取所有领域配置
     *
     * @param workMode 工作模式（如 "work"）
     * @return 匹配的领域配置列表
     */
    List<DomainConfig> getDomainsByWorkMode(String workMode);

    /**
     * 根据场景ID获取领域配置
     *
     * @param sceneId 场景ID（如 "patent-review-scene"）
     * @return 领域配置，不存在时返回null
     */
    DomainConfig getDomainBySceneId(String sceneId);

    /**
     * 根据用户输入的关键词匹配领域配置
     * <p>
     * 遍历所有已注册领域的 keywords.routing 列表，
     * 返回第一个关键词匹配的领域配置。
     *
     * @param input 用户输入文本
     * @return 匹配的领域配置，无匹配时返回null
     */
    DomainConfig getDomainByKeywords(String input);

    /**
     * 获取所有已注册的领域配置
     *
     * @return 所有领域配置列表
     */
    List<DomainConfig> getAllDomains();

    /**
     * 获取所有领域的意图分发提示文本
     * <p>
     * 将所有领域的 intentDispatchHint 拼接为完整的分发提示，
     * 供 IntentDispatchScene 的 system prompt 使用。
     *
     * @return 拼接后的意图分发提示
     */
    String buildIntentDispatchHints();

    /**
     * 根据工作模式动态构建允许的场景集合
     * <p>
     * 基础场景 + 各领域注册的 sceneId 组合为完整的允许列表。
     *
     * @param workMode 工作模式
     * @param baseScenes 基础场景ID集合
     * @return 扩展后的允许场景集合
     */
    java.util.Set<String> buildAllowedScenes(String workMode, java.util.Set<String> baseScenes);
}
