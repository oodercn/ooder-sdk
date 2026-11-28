package net.ooder.scene.action;

import net.ooder.scene.skill.unit.action.UnifiedAction;

import net.ooder.scene.event.SceneEventPublisher;
import net.ooder.scene.event.SceneEventType;
import net.ooder.scene.event.scenegroup.SceneGroupAuditEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 动作执行器实现
 *
 * <p>核心执行流程：查找 → 权限检查 → 执行 → 审计 → 返回结果</p>
 */
@Component
public class ActionExecutorImpl implements ActionExecutor {

    private static final Logger log = LoggerFactory.getLogger(ActionExecutorImpl.class);

    private final ConcurrentHashMap<String, UnifiedAction> actions = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private SceneEventPublisher sceneEventPublisher;

    /** ★ S3-二期(2026-10-07)：统一技能注册真源（可缺失 ⇒ 跳过统一入表，不影响既有动作注册）。 */
    @Autowired(required = false)
    private net.ooder.scene.skill.registry.SkillRegistrationTable skillRegistryTable;

    @Override
    public ActionResult execute(String actionId, ActionContext context) {
        // 1. 查找动作
        UnifiedAction action = actions.get(actionId);
        if (action == null) {
            log.warn("[ActionExecutor] 动作未找到: actionId={}", actionId);
            return ActionResult.failure("ACTION_NOT_FOUND", "动作未找到: " + actionId);
        }

        // 2. 权限检查
        String requiredRole = action.getRequiredRole();
        if (requiredRole != null && !requiredRole.isEmpty()) {
            String participantRole = context.getParticipantRole();
            if (participantRole == null || !hasRequiredRole(participantRole, requiredRole)) {
                log.warn("[ActionExecutor] 权限不足: actionId={}, requiredRole={}, participantRole={}",
                        actionId, requiredRole, participantRole);
                publishAuditEvent(actionId, context, false, "PERMISSION_DENIED");
                return ActionResult.failure("PERMISSION_DENIED",
                        "权限不足: 需要 " + requiredRole + " 角色，当前角色: " + participantRole);
            }
        }

        // 3. 执行动作
        ActionResult result;
        try {
            result = action.execute(context);
        } catch (Exception e) {
            log.error("[ActionExecutor] 动作执行异常: actionId={}", actionId, e);
            result = ActionResult.failure("EXECUTION_ERROR", "动作执行异常: " + e.getMessage());
        }

        // 4. 发布审计事件
        publishAuditEvent(actionId, context, result.isSuccess(),
                result.isSuccess() ? "SUCCESS" : (result.getErrorCode() != null ? result.getErrorCode() : "FAILURE"));

        return result;
    }

    /**
     * ★ S3 二期 二-2(2026-10-02)：只读列举全部已注册动作（供统一门面登记/派发）。
     *
     * <p>返回**副本**，调用方无法借此改动内部注册表。</p>
     */
    @Override
    public List<UnifiedAction> getAllActions() {
        return new ArrayList<>(actions.values());
    }

    @Override
    public List<UnifiedAction> getAvailableActions(String sceneGroupId, String role) {
        List<UnifiedAction> available = new ArrayList<>();
        for (UnifiedAction action : actions.values()) {
            String requiredRole = action.getRequiredRole();
            if (requiredRole == null || requiredRole.isEmpty() || hasRequiredRole(role, requiredRole)) {
                available.add(action);
            }
        }
        return available;
    }

    @Override
    public UnifiedAction getAction(String actionId) {
        return actions.get(actionId);
    }

    @Override
    public void registerAction(UnifiedAction action) {
        if (action == null || action.getActionId() == null) {
            log.warn("[ActionExecutor] 注册动作失败: action或actionId为null");
            return;
        }
        UnifiedAction existing = actions.putIfAbsent(action.getActionId(), action);
        if (existing != null) {
            log.warn("[ActionExecutor] 动作已存在，跳过注册: actionId={}", action.getActionId());
            return;
        }
        log.info("[ActionExecutor] 动作已注册: actionId={}, category={}", action.getActionId(), action.getCategory());
        // ★ S3-二期(2026-10-07)：入统一注册真源 —— 修复"UnifiedAction 从未进入全平台技能表"
        //   （既有 ActionToolAdapter 是死代码，UnifiedAction 实际只有本表可见）。
        registerUnified(action);
    }

    /** 投影为统一 SkillDefinition 入表（失败不影响既有动作注册）。 */
    private void registerUnified(UnifiedAction action) {
        if (skillRegistryTable == null) {
            return;
        }
        try {
            skillRegistryTable.register(net.ooder.scene.skill.registry.SkillDefinitions.of(
                action.getActionId(),
                net.ooder.scene.skill.registry.SkillCarrierKind.UNIFIED_ACTION,
                action.getActionId(),
                action.getDescription(),
                action.getClass().getName(),
                "category", action.getCategory()));
        } catch (Throwable t) {
            log.warn("[ActionExecutor] 统一入表失败(不影响既有注册): actionId={}, err={}",
                action.getActionId(), t.toString());
        }
    }

    @Override
    public boolean hasAction(String actionId) {
        return actions.containsKey(actionId);
    }

    /**
     * 角色层级匹配
     * OWNER(5) > MANAGER(4) > COORDINATOR(3) > LLM_ASSISTANT(2) > EMPLOYEE(1) > OBSERVER(0)
     */
    private boolean hasRequiredRole(String participantRole, String requiredRole) {
        String effectiveRole = (participantRole == null) ? "OWNER" : participantRole;
        if (effectiveRole.equals(requiredRole)) {
            return true;
        }
        int participantLevel = roleLevel(effectiveRole);
        int requiredLevel = roleLevel(requiredRole);
        return participantLevel >= requiredLevel;
    }

    private int roleLevel(String role) {
        if (role == null) return 0;
        switch (role.toUpperCase()) {
            case "OWNER": return 5;
            case "MANAGER": return 4;
            case "COORDINATOR": return 3;
            case "LLM_ASSISTANT": return 2;
            case "EMPLOYEE": return 1;
            case "OBSERVER": return 0;
            default: return 0;
        }
    }

    private void publishAuditEvent(String actionId, ActionContext context, boolean success, String reason) {
        if (sceneEventPublisher == null) return;
        try {
            SceneGroupAuditEvent event = SceneGroupAuditEvent.builder()
                    .source(this)
                    .eventType(success ? SceneEventType.CAPABILITY_INVOKED : SceneEventType.CAPABILITY_INVOCATION_FAILED)
                    .groupId(context.getSceneGroupId())
                    .operatorId(context.getUserId())
                    .participantRole(context.getParticipantRole())
                    .capabilityId(actionId)
                    .reason("UnifiedAction: " + actionId + " - " + reason)
                    .success(success)
                    .build();
            sceneEventPublisher.publish(event);
        } catch (Exception e) {
            log.debug("[ActionExecutor] 审计事件发布失败(非致命): {}", e.getMessage());
        }
    }
}
