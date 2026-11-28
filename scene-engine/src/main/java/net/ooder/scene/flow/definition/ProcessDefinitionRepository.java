package net.ooder.scene.flow.definition;

import java.util.List;

/**
 * 流程定义统一读写接口 - 覆盖流程/泳道/活动/路由/知识/插件全量CRUD。
 *
 * <p>定义层与运行时层分离：</p>
 * <ul>
 *   <li>定义层：ProcessDefinitionRepository → JSON持久化</li>
 *   <li>运行时：SkillFlowEngine → 内存执行 + 检查点</li>
 *   <li>知识层：KnowledgeLayerAccessor → 5级绑定驱动加载</li>
 * </ul>
 */
public interface ProcessDefinitionRepository {

    // ===== 流程级 CRUD =====

    /** 加载流程定义 */
    ProcessDefinition load(String definitionId);

    /** 保存流程定义 */
    void save(ProcessDefinition definition);

    /** 删除流程定义 */
    void delete(String definitionId);

    /** 按工作模式列出流程定义 */
    List<ProcessDefinition> listByWorkMode(String workMode);

    /** 列出所有流程定义 */
    List<ProcessDefinition> listAll();

    // ===== 泳道级 CRUD =====

    /** 加载泳道定义 */
    SwimLaneDefinition loadSwimLane(String definitionId, String laneId);

    /** 保存泳道定义 */
    void saveSwimLane(String definitionId, SwimLaneDefinition swimLane);

    /** 删除泳道定义 */
    void deleteSwimLane(String definitionId, String laneId);

    // ===== 活动级 CRUD =====

    /** 加载活动定义 */
    ActivityDefinition loadActivity(String definitionId, String activityId);

    /** 保存活动定义 */
    void saveActivity(String definitionId, ActivityDefinition activity);

    /** 删除活动定义 */
    void deleteActivity(String definitionId, String activityId);

    // ===== 路由级 CRUD =====

    /** 加载路由定义 */
    Transition loadTransition(String definitionId, String transitionId);

    /** 保存路由定义 */
    void saveTransition(String definitionId, Transition transition);

    /** 删除路由定义 */
    void deleteTransition(String definitionId, String transitionId);

    /** 加载指定源的所有出边路由 */
    List<Transition> loadOutgoingTransitions(String definitionId, String sourceId);

    /** 加载指定源的所有入边路由 */
    List<Transition> loadIncomingTransitions(String definitionId, String targetId);

    /** 加载流程的所有路由 */
    List<Transition> loadAllTransitions(String definitionId);

    // ===== 知识绑定 CRUD =====

    /** 加载知识绑定（按粒度过滤，null=不过滤） */
    List<KnowledgeBinding> loadKnowledgeBindings(String definitionId, String swimLaneId, String activityId);

    /** 保存知识绑定 */
    void saveKnowledgeBinding(String definitionId, KnowledgeBinding binding);

    /** 删除知识绑定 */
    void deleteKnowledgeBinding(String definitionId, String bindingId);

    // ===== LLM插件 CRUD =====

    /** 加载LLM插件 */
    LlmPluginDefinition loadLlmPlugin(String pluginId);

    /** 保存LLM插件 */
    void saveLlmPlugin(LlmPluginDefinition plugin);

    /** 删除LLM插件 */
    void deleteLlmPlugin(String pluginId);

    /** 列出所有LLM插件 */
    List<LlmPluginDefinition> listLlmPlugins();

    // ===== 能力插件 CRUD =====

    /** 加载能力插件 */
    CapabilityPluginDefinition loadCapabilityPlugin(String pluginId);

    /** 保存能力插件 */
    void saveCapabilityPlugin(CapabilityPluginDefinition plugin);

    /** 删除能力插件 */
    void deleteCapabilityPlugin(String pluginId);

    /** 列出所有能力插件 */
    List<CapabilityPluginDefinition> listCapabilityPlugins();
}
