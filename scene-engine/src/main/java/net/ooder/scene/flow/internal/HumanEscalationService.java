package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.definition.GuardConfig;
import net.ooder.bpm.metadata.enums.NoMatchPolicy;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.listener.FlowEventPublisher;
import net.ooder.scene.flow.operation.HumanContextHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人工升级服务 — 阶段5重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担流程执行中"升级到人工介入"的判定与上下文写入职责：</p>
 * <ul>
 *   <li>{@link #handleHumanEscalation} — 创建 HUMAN 例外介入活动实例、注入上下文、推送 SSE 事件</li>
 *   <li>{@link #checkLoopEscalation} — 检查 BACKWARD 循环耗尽是否需要升级到人工介入（noMatchPolicy=ESCALATE_HUMAN）</li>
 *   <li>{@link #writeHumanModeContext} — 按 humanMode 写入活动上下文（formSchema/fields → _formFields 等）</li>
 *   <li>{@link #resolveHumanModeUiType} — humanMode → uiType 映射（FORM→form_panel 等）</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>{@code emitGuardEvent} 原为 SkillFlowEngine 内部方法，阶段3已迁移至 {@link SseEventEmitter}，
 *       本类通过 @Autowired {@link SseEventEmitter} 委托调用。</li>
 *   <li>{@code emitHumanConfirmRequiredEvent} 已在 {@link SseEventEmitter} 中实现，不在本类重复抽取。</li>
 *   <li>{@code eventPublisher.fireGuardEscalation} 通过 @Autowired {@link FlowEventPublisher} 直接调用
 *       （该方法不在 SseEventEmitter 中，因 fireGuardEscalation 属于 FlowEventListener 链的专用入口）。</li>
 *   <li>{@code getGuardConfig(instance)} 原为 SkillFlowEngine 私有方法（查 definitions Map），
 *       抽取后改为通过 {@link SkillFlowEngineInternalApi#getDefinition} 回调获取流程定义后读取 GuardConfig。</li>
 *   <li>{@code handleHumanEscalation} 被 {@code checkLoopEscalation} 内部调用，保持同类方法链式调用。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 * @see SseEventEmitter
 * @see SkillFlowEngineInternalApi
 */
@Component
public class HumanEscalationService {

    private static final Logger log = LoggerFactory.getLogger(HumanEscalationService.class);

    /** ★ SSE事件发射器 — emitGuardEvent 委托给 SseEventEmitter（阶段3已迁移） */
    @Autowired
    private SseEventEmitter sseEventEmitter;

    /** ★ 流程事件发布器 — fireGuardEscalation 推送 guard_escalation 到 FlowEventListener 链 */
    @Autowired
    private FlowEventPublisher eventPublisher;

    /** ★ SkillFlowEngine 回调句柄 — 用于 getDefinition（替代 definitions Map 访问） */
    @Autowired
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    /**
     * ★★★ Phase B-2: HUMAN 例外介入 — 当活动失败且无法自动恢复时，创建合成的 HUMAN EXCEPTION_INTERVENTION
     * 活动实例，挂起流程实例，推送 SSE 事件等待用户决策。
     *
     * <p><b>触发场景</b>：</p>
     * <ol>
     *   <li>BACKWARD 循环重试耗尽（loop &gt; 3）且 noMatchPolicy=ESCALATE_HUMAN → {@link #checkLoopEscalation}</li>
     *   <li>无路由匹配且 noMatchPolicy=ESCALATE_HUMAN → executeActivity 直接调用</li>
     * </ol>
     *
     * <p><b>执行步骤</b>：</p>
     * <ol>
     *   <li>创建合成 ActivityInstance, 状态=PAUSED, humanMode=EXCEPTION_INTERVENTION</li>
     *   <li>注入 _interventionRequired + _exceptionContext + _exceptionReason 上下文</li>
     *   <li>挂起流程实例 (instance.setStatus=PAUSED, 设置 _interventionActivityId)</li>
     *   <li>通过 emitGuardEvent 推送 guard_escalation SSE事件, 前端渲染HUMAN操作栏</li>
     *   <li>用户决策(RESUME_FORCE_RETRY / TERMINATE / MODIFY_CONTEXT / ESCALATE)后通过 resumeActivity 恢复</li>
     * </ol>
     *
     * @param instance      流程实例
     * @param failedActDef  失败的活动定义
     * @param reasonCode    介入原因代码（"backward_exhausted" / "global_backward_exceeded" / "no_route_matched"）
     */
    public void handleHumanEscalation(ProcessInstance instance, ActivityDefinition failedActDef, String reasonCode) {
        String failedActivityId = failedActDef.getActivityId();
        String interventionActivityId = "intervene-" + failedActivityId + "-" + System.currentTimeMillis();

        // ★ Step 1: 创建合成的HUMAN EXCEPTION_INTERVENTION活动实例
        ActivityInstance interventionAct = new ActivityInstance();
        interventionAct.setInstanceId(interventionActivityId);
        interventionAct.setActivityId(failedActivityId + "_intervene");
        interventionAct.setProcessInstanceId(instance.getInstanceId());
        interventionAct.setStatus(ActivityStatus.PAUSED);
        interventionAct.setStartTime(System.currentTimeMillis());
        interventionAct.setExtension("interventionFor", failedActivityId);
        interventionAct.setExtension("humanMode", "EXCEPTION_INTERVENTION");
        interventionAct.setExtension("interventionReason", reasonCode);

        // ★ Step 2: 注入介入操作上下文
        Map<String, Object> exceptionContext = new LinkedHashMap<>();
        exceptionContext.put("failedActivityId", failedActivityId);
        exceptionContext.put("reasonCode", reasonCode);
        exceptionContext.put("occurredAt", System.currentTimeMillis());

        // 收集重试统计信息(供SSE推送展示给用户)
        int globalBackwardCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String retryKey = "_retry_exceeded";
        Object retryExceeded = instance.getContext().get(retryKey);
        exceptionContext.put("globalBackwardCount", globalBackwardCount);
        exceptionContext.put("retryExceeded", retryExceeded);

        // 可用介入操作(默认全部可用, 无需DESIGNER定义)
        List<String> availableOps = Arrays.asList(
            "INTERVENE_EXCEPTION",  // 例外介入主操作(显示介入面板)
            "RESUME",                // 强制重试(忽略重试限制)
            "TERMINATE",             // 终止流程
            "SEND"                   // 跳过当前节点继续推进
        );
        exceptionContext.put("availableOperations", availableOps);

        instance.getContext().put("_interventionRequired", true);
        instance.getContext().put("_interventionActivityId", interventionActivityId);
        // ★★★ P2-3 修复(2026-07-27): 存储"未被后缀的真实 failedActivityId", 供 executeInterveneException
        //   通过合成 interventionActivityId (intervene-xxx) 反查真实失败活动ID, 用于上下文键清理与 findActivityInstance。
        //   原问题: 前端回传 activityId=intervene-{failedActId}-{ts}, 但上下文键是 _exceptionReason_{failedActivityId},
        //          导致 executeInterveneException 清理键时用错 activityId, 且 findActivityInstance(intervene-xxx) 返回 null。
        instance.getContext().put("_intervenedFailedActivityId", failedActivityId);
        instance.getContext().put("_exceptionContext_" + failedActivityId, exceptionContext);
        instance.getContext().put("_exceptionReason_" + failedActivityId, reasonCode);
        instance.getContext().put("_availableOperations_" + failedActivityId, availableOps);

        // ★ Step 3: 挂起流程实例
        instance.setStatus(ProcessStatus.PAUSED);
        instance.setCurrentActivityId(failedActivityId);
        instance.getContext().put("_guard_paused_reason", "HUMAN_ESCALATION");
        instance.getContext().put("_guard_paused_detail",
            "Activity " + failedActivityId + " escalated to HUMAN intervention: " + reasonCode);

        // ★ Step 4: 通过SSE推送介入事件
        String message = String.format("活动[%s]触发HUMAN介入: %s (全局回退次数=%d/3)",
            failedActDef.getDisplayName() != null ? failedActDef.getDisplayName() : failedActivityId,
            reasonCode, globalBackwardCount);
        sseEventEmitter.emitGuardEvent(instance, "guard_escalation", message);

        // ★★★ Phase B-2 SSE推送: 通过FlowEventListener链触发SseEventPushListener.onGuardEscalation
        // emitGuardEvent仅推送到ContextEventBus(面向StudioChatRouter/ChatContextManager),
        // SseEventPushListener无法感知, 故需独立调用eventPublisher.fireGuardEscalation
        // 将interventionRequired/exceptionContext/availableOperations推送到前端SSE通道
        if (eventPublisher != null) {
            try {
                eventPublisher.fireGuardEscalation(instance, failedActDef, interventionAct, reasonCode, message);
            } catch (Exception e) {
                log.warn("[HumanEscalationService] fireGuardEscalation failed (non-fatal): {}", e.getMessage());
            }
        }

        log.warn("[HumanEscalationService] HUMAN escalation triggered: activity={}, reason={}, interventionActId={}, globalBackward={}/3",
            failedActivityId, reasonCode, interventionActivityId, globalBackwardCount);
    }

    /**
     * ★★★ Phase B-3: loop >3 反向重试耗尽 → ESCALATE_HUMAN 触发 HUMAN 例外介入
     *
     * <p><b>调用契约：</b>当 canRetry() 返回 false 时（单边 maxRetry 耗尽 或 全局 BACKWARD 次数超限），
     * 调用本方法检查活动是否配置了 noMatchPolicy=ESCALATE_HUMAN。若是，调用 handleHumanEscalation
     * 让用户决策；若否，返回 false 让调用方继续执行原有 _retry_exceeded 逻辑。</p>
     *
     * <p><b>reason 区分：</b></p>
     * <ul>
     *   <li>global_backward_exceeded — 全局 BACKWARD 次数超限（_global_backward_count &gt;= maxBackwardCount）</li>
     *   <li>backward_exhausted       — 单条 BACKWARD 边 maxRetry 耗尽</li>
     * </ul>
     *
     * @param instance     流程实例
     * @param actDef       失败的活动定义（必须包含 noMatchPolicy）
     * @param edge         触发耗尽的 BACKWARD 转换（用于判断是 per-edge 还是 global）
     * @return true=已升级到HUMAN介入（调用方应停止后续路由）；false=未升级（调用方继续现有逻辑）
     */
    public boolean checkLoopEscalation(ProcessInstance instance, ActivityDefinition actDef, Transition edge) {
        if (actDef == null) return false;
        NoMatchPolicy policy = actDef.getNoMatchPolicy();
        if (policy != NoMatchPolicy.ESCALATE_HUMAN) {
            // 未配置 ESCALATE_HUMAN — 不触发例外介入, 保持原有行为
            return false;
        }
        // 区分 reason: 全局次数超限 vs 单边耗尽
        // ★ 阶段5重构: 原 getGuardConfig(instance) 查 definitions Map，改为通过 engineCallback.getDefinition 回调
        ProcessDefinition def = engineCallback.getDefinition(instance.getDefinitionId());
        GuardConfig guardConfig = def != null ? def.getGuardConfig() : new GuardConfig();
        int maxBackward = guardConfig.getEffectiveMaxBackwardCount();
        int globalRetryCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String reasonCode = (globalRetryCount >= maxBackward)
            ? "global_backward_exceeded"
            : "backward_exhausted";
        log.warn("[HumanEscalationService] ★★★ Phase B-3 loop>3 escalation: activity={}, policy={}, reason={}, globalBackward={}/{}, edgeRetry={}",
            actDef.getActivityId(), policy, reasonCode, globalRetryCount, maxBackward,
            edge != null ? edge.getMaxRetry() : -1);
        handleHumanEscalation(instance, actDef, reasonCode);
        return true;
    }

    /**
     * ★ P2-b: 写入 humanMode 上下文 — 按 humanMode 将活动配置中的专属字段注入流程上下文。
     *
     * <p>不同 humanMode 携带不同的配置数据到上下文，供前端渲染对应面板
     * (confirm_panel/form_panel/approval_panel/delegate_panel) 与 HumanOperationEngine 校验：</p>
     * <ul>
     *   <li>FORM — _formFields (字段定义), _formSubmitEndpoint, _requiredFormFields</li>
     *   <li>APPROVAL — _approvers (审批人列表), _approvalLevel, _approvalActions</li>
     *   <li>DELEGATE — _delegateTargets (委托目标), _delegateMode (H2A/H2H/H2T), _delegateOptions</li>
     *   <li>CONFIRM/EXCEPTION_INTERVENTION — 无额外标记，使用通用 confirm 流程</li>
     * </ul>
     *
     * <p>★★★ P2-4 重构(2026-07-27): 实现已迁移至 {@link HumanContextHelper#writeHumanModeContext}，
     * 本方法保留为委托入口，维持既有调用方契约 (ActivityDispatcher/外部调用方) 不变。
     * 原 private copyIfPresent 已删除，统一使用 HumanContextHelper.copyIfPresent。</p>
     *
     * @param instance   流程实例（context 被写入）
     * @param actDef     活动定义（config 被读取）
     * @param humanMode  人工模式
     */
    public void writeHumanModeContext(ProcessInstance instance, ActivityDefinition actDef,
                                       ActivityDefinition.HumanMode humanMode) {
        HumanContextHelper.writeHumanModeContext(instance, actDef, humanMode);
    }

    /** ★★★ P2-4 重构(2026-07-27): copyIfPresent 已迁移至 HumanContextHelper.copyIfPresent (静态) */
}
