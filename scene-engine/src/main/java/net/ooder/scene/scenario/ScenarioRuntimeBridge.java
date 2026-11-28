package net.ooder.scene.scenario;

import net.ooder.scene.capability.CapabilityBinding;
import net.ooder.scene.flow.constant.SceneGroupId;
import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.group.SceneGroupManager;
import net.ooder.scene.participant.Participant;
import net.ooder.scene.skill.knowledge.KnowledgeBinding;
import net.ooder.scene.skill.knowledge.SceneGroupKnowledgeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * 编排-运行时桥接器 - 将编排 ScenarioGroup 映射为运行时 SceneGroup。
 *
 * <p>核心职责：</p>
 * <ul>
 *   <li>将 {@link ScenarioGroup}(编排逻辑分组) 实例化为 {@link SceneGroup}(运行时场景组)</li>
 *   <li>在实例化过程中自动绑定知识库、能力、参与者</li>
 *   <li>维护 ScenarioGroup ↔ SceneGroup 的双向映射关系</li>
 *   <li>支持流水线式的编排组切换和进度查询</li>
 * </ul>
 *
 * <p>映射规则：</p>
 * <pre>
 *   ScenarioGroup.groupId       → SceneGroup.templateId (作为模板标识)
 *   ScenarioGroup.displayName   → SceneGroup.name
 *   ScenarioGroup.config        → SceneGroup.config
 *   ScenarioGroup.knowledgeGroupId → KnowledgeBinding 绑定
 *   ScenarioGroup.requiredCapabilities → CapabilityBinding 绑定
 * </pre>
 *
 * @since 2.5.0
 */
@Component
public class ScenarioRuntimeBridge {

    private static final Logger log = LoggerFactory.getLogger(ScenarioRuntimeBridge.class);

    @Autowired
    private SceneGroupManager sceneGroupManager;

    @Autowired
    private ScenarioGroupRegistry scenarioGroupRegistry;

    @Autowired(required = false)
    private SceneGroupKnowledgeService knowledgeService;

    /**
     * ScenarioGroup.groupId → SceneGroup.sceneGroupId 的映射
     */
    private final Map<String, String> scenarioToSceneMapping = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * SceneGroup.sceneGroupId → ScenarioGroup.groupId 的反向映射
     */
    private final Map<String, String> sceneToScenarioMapping = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 从编排场景组创建运行时场景组
     *
     * <p>流程：</p>
     * <ol>
     *   <li>从 Registry 查找 ScenarioGroup 定义</li>
     *   <li>通过 SceneGroupManager 创建 SceneGroup 实例</li>
     *   <li>链接知识库 (KnowledgeBinding)</li>
     *   <li>链接能力 (CapabilityBinding)</li>
     *   <li>添加创建者为 OWNER 参与者</li>
     *   <li>记录映射关系</li>
     * </ol>
     *
     * @param scenarioGroupId 编排场景组ID (如 SceneGroupId.UNDERSTAND)
     * @param creatorId       创建者ID
     * @param config          额外配置 (可与 ScenarioGroup.config 合并)
     * @return 创建的 SceneGroup，如果编排组不存在返回 null
     */
    public SceneGroup createSceneGroupFromScenario(String scenarioGroupId, String creatorId,
                                                    Map<String, Object> config) {
        // 1. 查找 ScenarioGroup
        ScenarioGroup scenarioGroup = scenarioGroupRegistry.getScenarioGroup(scenarioGroupId);
        if (scenarioGroup == null) {
            log.warn("[ScenarioRuntimeBridge] ScenarioGroup not found: {}", scenarioGroupId);
            return null;
        }

        // 检查是否已存在映射
        String existingSceneGroupId = scenarioToSceneMapping.get(scenarioGroupId);
        if (existingSceneGroupId != null) {
            SceneGroup existing = sceneGroupManager.getSceneGroup(existingSceneGroupId);
            if (existing != null && existing.getStatus() != SceneGroup.Status.DESTROYED) {
                log.info("[ScenarioRuntimeBridge] SceneGroup already exists for {}: {}", scenarioGroupId, existingSceneGroupId);
                return existing;
            }
        }

        // 2. 生成 SceneGroup ID 并创建
        String sceneGroupId = generateSceneGroupId(scenarioGroupId, creatorId);
        SceneGroup sceneGroup = sceneGroupManager.createSceneGroup(
                sceneGroupId,
                scenarioGroupId,  // templateId = scenarioGroupId
                creatorId,
                SceneGroup.CreatorType.USER
        );

        // 3. 设置名称和描述
        sceneGroup.setName(scenarioGroup.getDisplayName());
        sceneGroup.setDescription(scenarioGroup.getDescription());

        // 4. 合并配置
        Map<String, Object> mergedConfig = new HashMap<>(scenarioGroup.getConfig());
        if (config != null) {
            mergedConfig.putAll(config);
        }
        for (Map.Entry<String, Object> entry : mergedConfig.entrySet()) {
            sceneGroup.setConfig(entry.getKey(), entry.getValue());
        }

        // 标记关联的 ScenarioGroup ID
        sceneGroup.setConfig("scenarioGroupId", scenarioGroupId);

        // 5. 链接知识库
        bindKnowledge(sceneGroup, scenarioGroup);

        // 6. 链接能力
        bindCapabilities(sceneGroup, scenarioGroup);

        // 7. 添加创建者为 OWNER
        addCreatorAsOwner(sceneGroup, creatorId);

        // 8. 激活场景组
        sceneGroupManager.activateSceneGroup(sceneGroupId);

        // 9. 记录映射
        scenarioToSceneMapping.put(scenarioGroupId, sceneGroupId);
        sceneToScenarioMapping.put(sceneGroupId, scenarioGroupId);

        log.info("[ScenarioRuntimeBridge] Created SceneGroup {} from ScenarioGroup {}",
                sceneGroupId, scenarioGroupId);

        return sceneGroup;
    }

    /**
     * 反向查找：根据运行时 SceneGroup 获取对应的编排 ScenarioGroup
     *
     * @param sceneGroupId 运行时场景组ID
     * @return 编排场景组，未找到返回 null
     */
    public ScenarioGroup getScenarioGroupForScene(String sceneGroupId) {
        String scenarioGroupId = sceneToScenarioMapping.get(sceneGroupId);
        if (scenarioGroupId == null) {
            // 尝试通过 SceneGroup 的 templateId 反查
            SceneGroup sceneGroup = sceneGroupManager.getSceneGroup(sceneGroupId);
            if (sceneGroup != null) {
                scenarioGroupId = sceneGroup.getTemplateId();
            }
        }
        if (scenarioGroupId == null) {
            return null;
        }
        return scenarioGroupRegistry.getScenarioGroup(scenarioGroupId);
    }

    /**
     * 切换到流水线中的下一个编排场景组
     *
     * <p>当前 SceneGroup 归档，创建下一个 ScenarioGroup 对应的 SceneGroup。</p>
     *
     * @param sceneGroupId 当前运行时场景组ID
     * @return 下一阶段创建的 SceneGroup，无下一阶段返回 null
     */
    public SceneGroup transitionToNextScenario(String sceneGroupId) {
        ScenarioGroup currentScenario = getScenarioGroupForScene(sceneGroupId);
        if (currentScenario == null) {
            log.warn("[ScenarioRuntimeBridge] No ScenarioGroup found for SceneGroup: {}", sceneGroupId);
            return null;
        }

        String nextGroupId = currentScenario.getNextGroupId();
        if (nextGroupId == null) {
            log.info("[ScenarioRuntimeBridge] No next ScenarioGroup after: {}", currentScenario.getGroupId());
            return null;
        }

        // 归档当前 SceneGroup
        SceneGroup currentScene = sceneGroupManager.getSceneGroup(sceneGroupId);
        if (currentScene != null) {
            currentScene.archive();
            log.info("[ScenarioRuntimeBridge] Archived current SceneGroup: {}", sceneGroupId);
        }

        // 获取当前场景组的创建者
        String creatorId = currentScene != null ? currentScene.getCreatorId() : "system";

        // 创建下一个编排组的运行时实例
        Map<String, Object> nextConfig = new HashMap<>();
        if (currentScene != null) {
            // 传递关键配置到下一阶段
            nextConfig.putAll(currentScene.getAllConfig());
            nextConfig.remove("scenarioGroupId"); // 移除旧关联
        }

        return createSceneGroupFromScenario(nextGroupId, creatorId, nextConfig);
    }

    /**
     * 获取编排场景组的进度信息
     *
     * @param sceneGroupId 运行时场景组ID
     * @return 进度信息Map
     */
    public Map<String, Object> getScenarioProgress(String sceneGroupId) {
        Map<String, Object> progress = new LinkedHashMap<>();

        ScenarioGroup scenarioGroup = getScenarioGroupForScene(sceneGroupId);
        if (scenarioGroup == null) {
            progress.put("found", false);
            return progress;
        }

        SceneGroup sceneGroup = sceneGroupManager.getSceneGroup(sceneGroupId);

        progress.put("found", true);
        progress.put("scenarioGroupId", scenarioGroup.getGroupId());
        progress.put("displayName", scenarioGroup.getDisplayName());
        progress.put("sceneGroupStatus", sceneGroup != null ? sceneGroup.getStatus().name() : "UNKNOWN");
        progress.put("nextGroupId", scenarioGroup.getNextGroupId());
        progress.put("fallbackAgentId", scenarioGroup.getFallbackAgentId());
        progress.put("parallel", scenarioGroup.isParallel());

        // 步骤进度
        List<String> stepIds = scenarioGroup.getStepIds();
        progress.put("totalSteps", stepIds.size());
        if (sceneGroup != null) {
            progress.put("participantCount", sceneGroup.getParticipantCount());
            progress.put("capabilityCount", sceneGroup.getCapabilityBindingCount());
            progress.put("knowledgeCount", sceneGroup.getAllKnowledgeBindings().size());
        }

        // 流水线位置
        int pipelinePosition = calculatePipelinePosition(scenarioGroup.getGroupId());
        int pipelineTotal = scenarioGroupRegistry.getAllScenarioGroups().size();
        progress.put("pipelinePosition", pipelinePosition);
        progress.put("pipelineTotal", pipelineTotal);
        progress.put("pipelineProgress", pipelineTotal > 0 ? (pipelinePosition * 100 / pipelineTotal) : 0);

        return progress;
    }

    /**
     * 获取指定 SceneGroup 关联的 ScenarioGroup ID
     *
     * @param sceneGroupId 运行时场景组ID
     * @return 编排场景组ID，未找到返回 null
     */
    public String getScenarioGroupIdForScene(String sceneGroupId) {
        String mapped = sceneToScenarioMapping.get(sceneGroupId);
        if (mapped != null) {
            return mapped;
        }
        // fallback: 通过 templateId 反查
        SceneGroup sceneGroup = sceneGroupManager.getSceneGroup(sceneGroupId);
        return sceneGroup != null ? sceneGroup.getTemplateId() : null;
    }

    /**
     * 移除映射关系（SceneGroup 销毁时调用）
     *
     * @param sceneGroupId 运行时场景组ID
     */
    public void removeMapping(String sceneGroupId) {
        String scenarioGroupId = sceneToScenarioMapping.remove(sceneGroupId);
        if (scenarioGroupId != null) {
            scenarioToSceneMapping.remove(scenarioGroupId);
        }
    }

    // ===== 私有方法 =====

    private String generateSceneGroupId(String scenarioGroupId, String creatorId) {
        return scenarioGroupId.toLowerCase().replace("sg-", "scene-") + "-" +
                creatorId + "-" + System.currentTimeMillis();
    }

    private void bindKnowledge(SceneGroup sceneGroup, ScenarioGroup scenarioGroup) {
        String knowledgeGroupId = scenarioGroup.getKnowledgeGroupId();
        if (knowledgeGroupId == null || knowledgeGroupId.isEmpty()) {
            return;
        }

        KnowledgeBinding binding = new KnowledgeBinding();
        binding.setSceneGroupId(sceneGroup.getSceneGroupId());
        binding.setKnowledgeBaseId(knowledgeGroupId);
        binding.setKnowledgeBaseName(knowledgeGroupId);
        binding.setBoundBy("ScenarioRuntimeBridge");
        binding.setLayer("scenario");
        binding.setPriority(10);
        binding.activate();

        sceneGroup.addKnowledgeBinding(binding);
        log.debug("[ScenarioRuntimeBridge] Bound knowledge {} to SceneGroup {}",
                knowledgeGroupId, sceneGroup.getSceneGroupId());
    }

    private void bindCapabilities(SceneGroup sceneGroup, ScenarioGroup scenarioGroup) {
        List<String> capabilities = scenarioGroup.getRequiredCapabilities();
        if (capabilities == null || capabilities.isEmpty()) {
            return;
        }

        for (int i = 0; i < capabilities.size(); i++) {
            String capId = capabilities.get(i);
            String bindingId = "cap-" + sceneGroup.getSceneGroupId() + "-" + capId;

            CapabilityBinding binding = new CapabilityBinding(
                    bindingId,
                    sceneGroup.getSceneGroupId(),
                    capId
            );
            binding.setCapName(capId);
            binding.setProviderType(CapabilityBinding.ProviderType.PLATFORM);
            binding.setPriority(i);
            binding.activate();

            sceneGroup.addCapabilityBinding(binding);
            log.debug("[ScenarioRuntimeBridge] Bound capability {} to SceneGroup {}",
                    capId, sceneGroup.getSceneGroupId());
        }
    }

    private void addCreatorAsOwner(SceneGroup sceneGroup, String creatorId) {
        Participant participant = new Participant(
                creatorId, creatorId, creatorId, Participant.Type.USER
        );
        participant.setRole(Participant.Role.OWNER);
        participant.join();
        participant.activate();

        sceneGroup.addParticipant(participant);
        log.debug("[ScenarioRuntimeBridge] Added creator {} as OWNER to SceneGroup {}",
                creatorId, sceneGroup.getSceneGroupId());
    }

    private int calculatePipelinePosition(String scenarioGroupId) {
        // 流水线顺序: SG-UNDERSTAND → SG-DESIGN → SG-GENERATE → SG-QUALITY → SG-INTEGRATE → SG-WORK
        String[] pipeline = {SceneGroupId.UNDERSTAND, SceneGroupId.DESIGN, SceneGroupId.GENERATE, SceneGroupId.QUALITY, SceneGroupId.INTEGRATE, SceneGroupId.WORK};
        for (int i = 0; i < pipeline.length; i++) {
            if (pipeline[i].equals(scenarioGroupId)) {
                return i + 1;
            }
        }
        return 0;
    }
}
