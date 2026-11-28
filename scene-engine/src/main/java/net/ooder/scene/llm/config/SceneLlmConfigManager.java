package net.ooder.scene.llm.config;

public interface SceneLlmConfigManager {

    SceneLlmConfigInfo getLlmConfig(String sceneGroupId);

    /**
     * ★ 2026-09-07 W3-3 接线（spec）：按流程领域（ProcessDefinition.domain）获取中间层 LLM 配置。
     * 领域层为"系统/场景组 → 活动"之间的递进回退层；无配置返回 null（不回退默认，避免误覆盖）。
     */
    SceneLlmConfigInfo getLlmConfigByDomain(String domain);

    /**
     * ★ 2026-09-07 W3-3 接线（spec）：按流程分类（ProcessDefinition.classification）获取中间层 LLM 配置。
     * 分类层为"系统/领域 → 活动"之间的递进回退层；无配置返回 null（不回退默认，避免误覆盖）。
     */
    SceneLlmConfigInfo getLlmConfigByClassification(String classification);

    void setLlmConfig(String sceneGroupId, SceneLlmConfigInfo config);

    /**
     * ★ 2026-09-07 W3-3 接线（spec）：按流程领域保存/覆盖中间层 LLM 配置。返回保存后的配置；参数非法返回 null。
     */
    SceneLlmConfigInfo setDomainLlmConfig(String domain, SceneLlmConfigInfo config);

    /**
     * ★ 2026-09-07 W3-3 接线（spec）：按流程分类保存/覆盖中间层 LLM 配置。返回保存后的配置；参数非法返回 null。
     */
    SceneLlmConfigInfo setClassificationLlmConfig(String classification, SceneLlmConfigInfo config);

    void updateLlmConfig(String sceneGroupId, SceneLlmConfigInfo config);

    void resetLlmConfig(String sceneGroupId);

    boolean hasCustomConfig(String sceneGroupId);

    SceneLlmConfigInfo getDefaultConfig();

    void setDefaultConfig(SceneLlmConfigInfo defaultConfig);
}
