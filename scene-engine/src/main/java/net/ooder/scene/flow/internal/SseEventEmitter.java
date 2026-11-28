package net.ooder.scene.flow.internal;

import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.event.AgentEventBridgePort;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.listener.FlowEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SSE事件发射器 — 阶段3重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>统一承担流程引擎对外的"事件推送"职责，涵盖三类通道：</p>
 * <ul>
 *   <li><b>SkillFlow 通道</b>：{@link #publishFlowEvent} 通过 {@link FlowEventPublisher#fireSkillProgress}
 *       分发通用流程事件（如 FLOW_CRUD_MERGE_CONFLICT），由 FlowEventListener 链消费并转 SSE。</li>
 *   <li><b>Agent-Event 通道</b>：{@link #publishEvent} 通过 {@link AgentEventBridge#publishEvent}
 *       发布跨流程事件，触发 AGENT_EVENT 活动的 resume。</li>
 *   <li><b>ContextEventBus 通道</b>：{@link #emitHumanConfirmRequiredEvent} 与 {@link #emitGuardEvent}
 *       直接走 {@link ContextEventBus}，由 StudioChatRouter / ChatContextManager 等消费端转 SSE。</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>抽取 {@code publishFlowEvent / publishEvent / emitHumanConfirmRequiredEvent} 三个方法。</li>
 *   <li>将 {@code emitGuardEvent} 从 {@link GuardService} 迁移到此处，统一所有 SSE 事件入口；
 *       {@link GuardService} 改为依赖 {@code SseEventEmitter}，避免事件发射逻辑散落两处。</li>
 *   <li>一并迁移辅助方法 {@code resolveHumanModeUiType} 与 {@code copyIfPresent}，
 *       它们仅服务于 {@code emitHumanConfirmRequiredEvent}。</li>
 * </ul>
 *
 * <p><b>调用契约</b>：所有方法均吞掉异常（仅 warn/debug 日志），保证 SSE 推送失败不阻塞主流程。</p>
 *
 * @author ooder
 * @since 2.3
 */
@Component
public class SseEventEmitter {

    private static final Logger log = LoggerFactory.getLogger(SseEventEmitter.class);

    /** ★ SkillFlow 事件发布器 — Spring @Component 单例，与 DBFirstOrchestrator 等调用方共享同一实例 */
    @Autowired
    private FlowEventPublisher eventPublisher;

    /** ★ HUMAN 行为属性单源装配器（F4, 2026-09-05）— human_confirm 与 flow_step(paused) 共用。
     *  内联默认实例：无 Spring 环境下（单元测试/工具路径）同样可用；容器内由单例覆盖。 */
    @Autowired(required = false)
    private HumanBehaviorAssembler humanBehaviorAssembler = new HumanBehaviorAssembler();

    /** ★ Agent-Event 桥接 — 可选注入（运行时可能不可用） */
    @Autowired(required = false)
    private AgentEventBridgePort agentEventBridge;

    /**
     * ★ T29: 发布流程事件 — 复用 FlowEventPublisher 的技能进度通道分发通用流程事件。
     *
     * <p>异常被吞掉，仅 warn 日志，避免 SSE 推送失败阻塞主流程。</p>
     *
     * @param eventType 事件类型标识(如 FLOW_CRUD_MERGE_CONFLICT)
     * @param data      事件数据
     */
    public void publishFlowEvent(String eventType, Map<String, Object> data) {
        try {
            eventPublisher.fireSkillProgress(null, null, null, eventType, data);
        } catch (Exception e) {
            log.warn("[SseEventEmitter] publishFlowEvent failed: type={}, error={}", eventType, e.getMessage());
        }
    }

    /**
     * ★ 发布 Agent-Event — Agent产出物完成时调用，触发 AGENT_EVENT 活动的 resume。
     *
     * <p>当 {@link AgentEventBridge} 不可用时仅 debug 日志，不抛异常。</p>
     *
     * @param processInstId 发布者流程实例ID
     * @param eventType 事件类型标识
     * @param eventData 事件数据
     */
    public void publishEvent(String processInstId, String eventType, Map<String, Object> eventData) {
        if (agentEventBridge != null) {
            agentEventBridge.publishEvent(processInstId, eventType, eventData);
            log.info("[SseEventEmitter] 事件已发布: processInstId={}, eventType={}", processInstId, eventType);
        } else {
            log.debug("[SseEventEmitter] AgentEventBridge不可用，事件未发布: eventType={}", eventType);
        }
    }

    /**
     * ★ 发射 HUMAN_CONFIRM_REQUIRED 事件 — 供 SSE 桥接转发 human_confirm 到前端。
     *
     * <p>携带活动配置中的 confirmType/message/timeout/actions 等标准属性，
     * confirmId 使用 processInstanceId，前端回传时通过 /confirm 端点调用 resumeActivity 恢复流程。</p>
     *
     * <p>★★ P2-b: 按 humanMode 附加模式专属字段（humanMode/uiType/formSchema/approvers/delegateTargets），
     * 前端 SseEventPushListener.resolveHumanModeUiType 同步映射为 humanModeUiType 用于面板分派。</p>
     *
     * <p>★★★ 参数强制(2026-07-24): activityInstId 必填 — 前端按此渲染确认框到对应 activityInst 层内。
     * actInstance 为当前暂停的活动实例，其 instanceId 为页面唯一渲染标记。</p>
     *
     * @param instance    流程实例（提供 processInstanceId）
     * @param actInstance 当前暂停的活动实例（提供 activityInstId；null 时使用合成 ID）
     * @param actDef      活动定义（提供 activityId/displayName/config）
     * @param humanMode   人工模式（FORM/APPROVAL/DELEGATE/CONFIRM/EXCEPTION_INTERVENTION）
     */
    public void emitHumanConfirmRequiredEvent(ProcessInstance instance, ActivityInstance actInstance,
                                              ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode) {
        try {
            ContextEventBus bus = ContextEventBus.getInstance();
            Map<String, Object> data = new LinkedHashMap<>();

            // ★ 行为属性全集由 HumanBehaviorAssembler 单源装配（F4，2026-09-05）：
            //   定位键/humanMode/uiType/白名单透传/默认message/操作集/权限/pendingOperation
            //   与 flow_step(paused) 完全同路径，交集字段相等由构造保证。
            humanBehaviorAssembler.attach(data, instance, actDef, actInstance, humanMode);

            // ★ 2026-11-15（P0）：人工门事件**必须带会话号**。
            //   缺陷实证（8014 财务域 d90d06c7）：门载荷 conversationId 为空 ⇒ 实例 ctx 会话键
            //   在 resume/持久化后与调用方不一致 ⇒ 后续 launch 的“按场景+会话”复用全部 miss
            //   ⇒ 二次 launch 被引擎守卫拒绝，用户看到“该智能体启动任务时发生系统异常”。
            //   以实例 ctx 为权威补种（不改已有值）。
            if (instance != null && instance.getContext() != null) {
                Object ctxConvId = instance.getContext().get("conversationId");
                if (ctxConvId != null && !String.valueOf(ctxConvId).trim().isEmpty()) {
                    data.putIfAbsent("conversationId", String.valueOf(ctxConvId).trim());
                }
            }

            // 确认卡专属：confirmId=processInstanceId（/confirm 端点按实例 resume 的契约）
            data.put("confirmId", instance.getInstanceId());
            data.put("activityName", actDef.getDisplayName());

            ContextEvent event = new ContextEvent(
                ContextEvent.Type.HUMAN_CONFIRM_REQUIRED,
                instance.getInstanceId());
            event.setData(data);
            bus.publish(event);
        } catch (Exception e) {
            log.debug("[SseEventEmitter] Failed to emit HUMAN_CONFIRM_REQUIRED event: {}", e.getMessage());
        }
    }

    /**
     * ★ 发射守卫事件 — 通过 ContextEventBus 通知前端。
     *
     * <p>使用单例 {@link ContextEventBus#getInstance()}，与 StudioChatRouter / ChatContextManager 等消费端对齐。
     * 异常被吞掉，仅 warn 日志。</p>
     *
     * <p><b>迁移说明</b>：原位于 {@link GuardService}，阶段3重构统一到 SseEventEmitter，
     * {@link GuardService#emitGuardEvent} 改为委托本方法。</p>
     *
     * @param instance   流程实例（用于读取 instanceId/currentActivityId）
     * @param eventType  事件类型：guard_warning / guard_paused / guard_escalation
     * @param message    事件消息（前端展示用）
     */
    public void emitGuardEvent(ProcessInstance instance, String eventType, String message) {
        try {
            ContextEventBus bus = ContextEventBus.getInstance();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("processInstanceId", instance.getInstanceId());
            data.put("currentActivityId", instance.getCurrentActivityId());
            data.put("message", message);
            data.put("timestamp", System.currentTimeMillis());

            ContextEvent.Type type = "guard_paused".equals(eventType)
                ? ContextEvent.Type.GUARD_PAUSED : ContextEvent.Type.GUARD_WARNING;
            ContextEvent event = new ContextEvent(type, instance.getInstanceId());
            event.setData(data);
            bus.publish(event);
        } catch (Exception e) {
            log.warn("[SseEventEmitter] Failed to emit guard event: type={}, error={}", eventType, e.getMessage());
        }
    }

    // ===== 内部辅助方法（仅服务于 emitHumanConfirmRequiredEvent） =====

    /**
     * ★★★ HUMAN自动放行事件 (2026-07-29) — 当config.autoPass=true时，
     * HUMAN节点不暂停流程，直接发射此事件通知前端节点已自动通过。
     *
     * <p>事件类型：HUMAN_AUTO_PASSED，通过 ContextEventBus 传播，
     * 前端SSE推送为 flow_step(auto_passed) 事件，告知用户此审批/确认节点已自动通过。</p>
     *
     * @param instance    流程实例
     * @param actInstance  活动实例
     * @param actDef      活动定义
     * @param humanMode   人工模式
     */
    public void emitHumanAutoPassedEvent(ProcessInstance instance, ActivityInstance actInstance,
                                          ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode) {
        try {
            ContextEventBus bus = ContextEventBus.getInstance();
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("processInstanceId", instance.getInstanceId());
            data.put("activityId", actDef.getActivityId());
            if (actInstance != null && actInstance.getInstanceId() != null) {
                data.put("activityInstId", actInstance.getInstanceId());
            } else {
                data.put("activityInstId", instance.getInstanceId() + "_" + actDef.getActivityId());
            }
            data.put("activityName", actDef.getDisplayName());
            data.put("confirmId", instance.getInstanceId());
            data.put("timestamp", System.currentTimeMillis());
            data.put("humanMode", humanMode != null ? humanMode.getCode() : "CONFIRM");
            data.put("autoPassed", true);
            data.put("autoPassedReason", "config.autoPass=true");
            data.put("uiType", humanMode != null ? humanMode.getUiType()
                : ActivityDefinition.HumanMode.CONFIRM.getUiType());
            // ★★★ P0(2026-08-14): 从活动定义读取 autoPassed 字幕, 供前端展示
            String autoPassedSubtitle = actDef.getSubtitle("autoPassed");
            if (autoPassedSubtitle != null) {
                data.put("autoPassedSubtitle", autoPassedSubtitle);
            }

            // 写入humanMode对应的默认结果
            if (humanMode != null) {
                switch (humanMode) {
                    case APPROVAL:
                        data.put("approvalResult", "APPROVED");
                        data.put("approvedForDeploy", true);
                        break;
                    case CONFIRM:
                        data.put("confirmed", true);
                        break;
                    case FORM:
                        data.put("formSupplementData", new LinkedHashMap<>());
                        break;
                    case DELEGATE:
                        data.put("delegateResult", "AUTO_DELEGATED");
                        break;
                    default:
                        data.put("confirmed", true);
                }
            }

            // ★★★ 使用独立事件类型HUMAN_AUTO_PASSED (2026-07-29) — 不复用HUMAN_CONFIRM_REQUIRED
            // 前端根据此类型不渲染审批面板，而是显示"已自动通过"提示
            ContextEvent event = new ContextEvent(
                ContextEvent.Type.HUMAN_AUTO_PASSED,
                instance.getInstanceId());
            event.setData(data);
            bus.publish(event);

            log.info("[SseEventEmitter] HUMAN_AUTO_PASSED event emitted: activity={}, humanMode={}, instanceId={}",
                actDef.getActivityId(), humanMode, instance.getInstanceId());
        } catch (Exception e) {
            log.debug("[SseEventEmitter] Failed to emit HUMAN_AUTO_PASSED event: {}", e.getMessage());
        }
    }
}
