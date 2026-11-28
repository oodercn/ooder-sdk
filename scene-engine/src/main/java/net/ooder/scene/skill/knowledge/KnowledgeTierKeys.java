package net.ooder.scene.skill.knowledge;

/**
 * ★ 知识库 领域/流程分类 中间层绑定的虚拟 key 约定（2026-09-07 W2-3，spec 十三节）。
 *
 * <p>领域/分类绑定以约定虚拟 sceneGroupId 存放，与 LLM 记忆层 {@code SceneLlmConfigManagerImpl}
 * 及 ooder-pro {@code KnowledgeTierConfigService} 的 key 完全一致：</p>
 * <ul>
 *   <li>领域：{@code "domain:" + domain}，绑定行同时写 domain 列</li>
 *   <li>分类：{@code "cls:" + classification}，绑定行同时写 classification 列</li>
 * </ul>
 *
 * <p>引擎侧经 {@link KnowledgeBindingManager#getBindingsByDomain}/{@code getBindingsByClassification}
 * 读取，运行时经 {@code searchKnowledgeTiered} 以此虚拟 id 发起检索。</p>
 */
public final class KnowledgeTierKeys {

    private KnowledgeTierKeys() {
    }

    /** 领域层虚拟 sceneGroupId 前缀 */
    public static final String DOMAIN_KEY_PREFIX = "domain:";

    /** 流程分类层虚拟 sceneGroupId 前缀 */
    public static final String CLASSIFICATION_KEY_PREFIX = "cls:";

    /** 构造领域层绑定场景组id */
    public static String domainKey(String domain) {
        return DOMAIN_KEY_PREFIX + domain;
    }

    /** 构造流程分类层绑定场景组id */
    public static String classificationKey(String classification) {
        return CLASSIFICATION_KEY_PREFIX + classification;
    }
}