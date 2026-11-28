package net.ooder.scene.action.builtin;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionExecutor;
import net.ooder.scene.action.ActionResult;
import net.ooder.scene.skill.unit.action.UnifiedAction;
import net.ooder.scene.capability.CapabilityBinding;
import net.ooder.scene.group.SceneGroup;
import net.ooder.scene.group.SceneGroupManager;
import net.ooder.scene.participant.Participant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;

/**
 * Collaboration状态 UnifiedAction 实现
 *
 * <p>提供工作模式下的协作状态查询和Agent分配功能。</p>
 */
// ★ S3 二期 二-2：@Lazy(false) 强制提前初始化 —— 否则 lazy-init 下 @PostConstruct 不执行，
//   ActionExecutorImpl 动作注册表恒空（同 NlpSkillRegistry 既有先例）
@Component
@Lazy(false)
public class CollaborationActions {

    private static final Logger log = LoggerFactory.getLogger(CollaborationActions.class);

    @Autowired
    private SceneGroupManager sceneGroupManager;

    @Autowired
    private ActionExecutor actionExecutor;

    @PostConstruct
    public void init() {
        log.info("[CollaborationActions] 注册协作状态动作...");
        actionExecutor.registerAction(new CollaborationStatusAction(sceneGroupManager));
        actionExecutor.registerAction(new AssignAgentAction(sceneGroupManager));
        log.info("[CollaborationActions] 已注册 {} 个协作状态动作", 2);
    }

    // ========== CollaborationStatusAction ==========

    public static class CollaborationStatusAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(CollaborationStatusAction.class);
        private final SceneGroupManager sceneGroupManager;

        public CollaborationStatusAction(SceneGroupManager sceneGroupManager) {
            this.sceneGroupManager = sceneGroupManager;
        }

        @Override
        public String getActionId() {
            return "collaboration.status";
        }

        @Override
        public String getDescription() {
            return "查看协作状态，包括参与者、能力绑定和知识库信息，所有角色可访问";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return null;
        }

        @Override
        public String getCategory() {
            return "collaboration";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[CollaborationStatusAction] 执行查看协作状态...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");

            if (sceneGroupId == null || sceneGroupId.isEmpty()) {
                return ActionResult.failure("缺少必要参数: sceneGroupId");
            }

            try {
                SceneGroup group = sceneGroupManager.getSceneGroup(sceneGroupId);
                if (group == null) {
                    return ActionResult.failure("场景组不存在: " + sceneGroupId);
                }

                Map<String, Object> status = new LinkedHashMap<>();
                status.put("sceneGroupId", sceneGroupId);
                status.put("name", group.getName());
                status.put("status", group.getStatus().name());

                // 参与者列表
                List<Map<String, Object>> participants = new ArrayList<>();
                for (Participant p : group.getAllParticipants()) {
                    Map<String, Object> pMap = new LinkedHashMap<>();
                    pMap.put("participantId", p.getParticipantId());
                    pMap.put("name", p.getName());
                    pMap.put("type", p.getType().name());
                    pMap.put("role", p.getRole().name());
                    pMap.put("status", p.getStatus().name());
                    pMap.put("online", p.isOnline());
                    participants.add(pMap);
                }
                status.put("participants", participants);
                status.put("participantCount", participants.size());

                // 能力绑定状态
                List<Map<String, Object>> capabilities = new ArrayList<>();
                for (CapabilityBinding cb : group.getAllCapabilityBindings()) {
                    Map<String, Object> capMap = new LinkedHashMap<>();
                    capMap.put("capId", cb.getCapId());
                    capMap.put("capName", cb.getCapName());
                    capMap.put("status", cb.getStatus().name());
                    capMap.put("providerType", cb.getProviderType() != null ?
                        cb.getProviderType().name() : null);
                    capabilities.add(capMap);
                }
                status.put("capabilities", capabilities);

                // 知识库绑定状态
                List<Map<String, Object>> knowledgeBindings = new ArrayList<>();
                for (net.ooder.scene.skill.knowledge.KnowledgeBinding kb : group.getAllKnowledgeBindings()) {
                    Map<String, Object> kbMap = new LinkedHashMap<>();
                    kbMap.put("knowledgeBaseId", kb.getKnowledgeBaseId());
                    kbMap.put("knowledgeBaseName", kb.getKnowledgeBaseName());
                    kbMap.put("layer", kb.getLayer());
                    kbMap.put("status", kb.getStatus().name());
                    kbMap.put("priority", kb.getPriority());
                    knowledgeBindings.add(kbMap);
                }
                status.put("knowledgeBindings", knowledgeBindings);

                return ActionResult.success(status);
            } catch (Exception e) {
                log.error("[CollaborationStatusAction] 查询失败", e);
                return ActionResult.failure("查询失败: " + e.getMessage());
            }
        }
    }

    // ========== AssignAgentAction ==========

    public static class AssignAgentAction implements UnifiedAction {

        private static final Logger log = LoggerFactory.getLogger(AssignAgentAction.class);
        private final SceneGroupManager sceneGroupManager;

        public AssignAgentAction(SceneGroupManager sceneGroupManager) {
            this.sceneGroupManager = sceneGroupManager;
        }

        @Override
        public String getActionId() {
            return "collaboration.assignAgent";
        }

        @Override
        public String getDescription() {
            return "分配Agent到场景组，需要COORDINATOR及以上角色";
        }

        @Override
        public Map<String, Object> getParamSchema() {
            Map<String, Object> schema = new LinkedHashMap<>();
            schema.put("type", "object");
            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("sceneGroupId", Map.of("type", "string", "description", "场景组ID"));
            properties.put("agentId", Map.of("type", "string", "description", "Agent ID"));
            properties.put("agentName", Map.of("type", "string", "description", "Agent名称"));
            properties.put("role", Map.of("type", "string", "description", "Agent角色，默认LLM_ASSISTANT"));
            schema.put("properties", properties);
            schema.put("required", List.of("sceneGroupId", "agentId"));
            return schema;
        }

        @Override
        public String getRequiredRole() {
            return "COORDINATOR";
        }

        @Override
        public String getCategory() {
            return "collaboration";
        }

        @Override
        public ActionResult execute(ActionContext context) {
            log.info("[AssignAgentAction] 执行分配Agent...");
            Map<String, Object> params = context.getParams();
            String sceneGroupId = (String) params.get("sceneGroupId");
            String agentId = (String) params.get("agentId");
            String agentName = (String) params.getOrDefault("agentName", agentId);
            String roleStr = (String) params.getOrDefault("role", "LLM_ASSISTANT");

            if (sceneGroupId == null || agentId == null) {
                return ActionResult.failure("缺少必要参数: sceneGroupId, agentId");
            }

            try {
                SceneGroup group = sceneGroupManager.getSceneGroup(sceneGroupId);
                if (group == null) {
                    return ActionResult.failure("场景组不存在: " + sceneGroupId);
                }

                Participant.Role role = Participant.Role.valueOf(roleStr.toUpperCase());
                Participant agentParticipant = new Participant(
                    agentId, agentId, agentName, Participant.Type.AGENT);
                agentParticipant.setRole(role);

                boolean added = sceneGroupManager.addParticipant(sceneGroupId, agentParticipant);
                if (!added) {
                    // 尝试更新现有参与者角色
                    Participant existing = group.getParticipant(agentId);
                    if (existing != null) {
                        existing.setRole(role);
                        sceneGroupManager.saveSceneGroup(sceneGroupId);
                        added = true;
                    }
                }

                if (!added) {
                    return ActionResult.failure("Agent分配失败：可能已存在或场景组状态不允许");
                }

                log.info("[AssignAgentAction] Agent分配成功: sceneGroupId={}, agentId={}, role={}",
                    sceneGroupId, agentId, roleStr);

                Map<String, Object> data = new LinkedHashMap<>();
                data.put("sceneGroupId", sceneGroupId);
                data.put("agentId", agentId);
                data.put("role", roleStr);
                data.put("assignedBy", context.getUserId());
                data.put("assignedAt", System.currentTimeMillis());
                return ActionResult.success("Agent分配成功", data);
            } catch (Exception e) {
                log.error("[AssignAgentAction] 分配失败", e);
                return ActionResult.failure("分配失败: " + e.getMessage());
            }
        }
    }
}
