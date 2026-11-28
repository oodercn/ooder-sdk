package net.ooder.scene.llm.config;

/**
 * ★ LLM 领域/流程分类 中间层配置的虚拟 sceneGroupId key 约定（2026-09-07 W3-3，spec 十二节）。
 *
 * <p>领域/分类 LLM 配置以约定虚拟 sceneGroupId 存放，key 约定为：</p>
 * <ul>
 *   <li>领域：{@code "domain:" + domain}</li>
 *   <li>分类：{@code "cls:" + classification}</li>
 * </ul>
 *
 * <p>与知识库中间层 {@link net.ooder.scene.skill.knowledge.KnowledgeTierKeys} 及
 * ooder-pro {@code LlmConfigService} tier 保存保持一致。</p>
 */
public final class LlmTierKeys {

    private LlmTierKeys() {
    }

    /** 领域层虚拟 sceneGroupId 前缀 */
    public static final String DOMAIN_KEY_PREFIX = "domain:";

    /** 流程分类层虚拟 sceneGroupId 前缀 */
    public static final String CLASSIFICATION_KEY_PREFIX = "cls:";

    /** 构造领域层 LLM 配置虚拟场景组id */
    public static String domainKey(String domain) {
        return DOMAIN_KEY_PREFIX + domain;
    }

    /** 构造流程分类层 LLM 配置虚拟场景组id */
    public static String classificationKey(String classification) {
        return CLASSIFICATION_KEY_PREFIX + classification;
    }
}