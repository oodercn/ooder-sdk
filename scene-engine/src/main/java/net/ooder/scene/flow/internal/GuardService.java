package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.definition.GuardConfig;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.bpm.enums.ProcessStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 守卫服务 — 阶段2重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担三级守卫体系中的"流程级"与"活动级"守卫检查：</p>
 * <ul>
 *   <li>{@link #checkProcessGuard} — LLM 轮次计数 + Token 累计守卫（流程级）</li>
 *   <li>{@link #checkActivityGuard} — 活动内 LLM 循环守卫（活动级，默认 3 次）</li>
 *   <li>{@link #getGuardConfig} — 从流程定义读取 GuardConfig（兼容旧流程的兜底默认值）</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>{@code checkActivityGuard} 原 SkillFlowEngine 内部调用 {@code findActivityInstance(instance, activityId)}
 *       查找活动实例；抽取后改为由调用方显式传入 {@link ActivityInstance} 参数，避免对 SkillFlowEngine
 *       内部方法的反向依赖（否则会形成 SkillFlowEngine → GuardService → SkillFlowEngine 循环）。</li>
 *   <li>{@code getGuardConfig} 原接收 {@link ProcessInstance} 并查 SkillFlowEngine.definitions Map；
 *       抽取后改为接收 {@link ProcessDefinition} 参数，调用方自行 lookup。</li>
 *   <li><b>阶段3重构(2026-07-25)</b>：{@code emitGuardEvent} 方法迁移至 {@link SseEventEmitter#emitGuardEvent}，
 *       本类保留 {@code emitGuardEvent} 签名做委托，避免破坏 28+ 处 {@code guardService.emitGuardEvent(...)} 调用。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 */
@Component
public class GuardService {

    private static final Logger log = LoggerFactory.getLogger(GuardService.class);

    /** ★ 阶段3重构(2026-07-25): SSE事件发射器 — emitGuardEvent 委托给 SseEventEmitter，统一所有 SSE 推送入口 */
    @Autowired
    private SseEventEmitter sseEventEmitter;

    /**
     * ★ 流程级守卫检查 — LLM轮次计数 + Token累计守卫。
     *
     * <p>每次活动执行前递增_llm_round_count，检查：</p>
     * <ul>
     *   <li>llmRoundWarnAt: 发出警告SSE事件</li>
     *   <li>maxLlmRounds(默认100): 暂停流程，用户选择继续或终止</li>
     *   <li>tokenWarnAt: 发出Token警告</li>
     *   <li>maxTotalTokens: 暂停流程</li>
     * </ul>
     *
     * @param instance   流程实例（守卫触发时修改其 status/context）
     * @param definition  流程定义（读取 GuardConfig.ProcessGuard）
     * @param activityId  当前活动 ID（仅用于日志）
     * @return true=通过守卫；false=守卫触发，流程暂停
     */
    public boolean checkProcessGuard(ProcessInstance instance, ProcessDefinition definition, String activityId) {
        GuardConfig.ProcessGuard processGuard = definition.getGuardConfig().getProcessLevel();

        // 递增LLM轮次计数
        int llmRoundCount = (int) instance.getContext().getOrDefault("_llm_round_count", 0) + 1;
        instance.getContext().put("_llm_round_count", llmRoundCount);

        // LLM轮次警告阈值
        if (llmRoundCount >= processGuard.getLlmRoundWarnAt()
            && !Boolean.TRUE.equals(instance.getContext().get("_llm_round_warn_sent"))) {
            instance.getContext().put("_llm_round_warn_sent", true);
            log.warn("[GUARD] Process LLM round warning: round={}/{}, instance={}",
                llmRoundCount, processGuard.getMaxLlmRounds(), instance.getInstanceId());
            // ★ 发出SSE守卫警告事件（前端展示提示）
            emitGuardEvent(instance, "guard_warning", "LLM调度已达" + llmRoundCount + "轮，上限" + processGuard.getMaxLlmRounds() + "轮");
        }

        // LLM轮次上限 — 暂停流程
        if (llmRoundCount >= processGuard.getMaxLlmRounds()) {
            instance.setStatus(ProcessStatus.PAUSED);
            instance.getContext().put("_guard_paused_reason", "LLM轮次超限");
            instance.getContext().put("_guard_paused_detail", "已达" + llmRoundCount + "轮，上限" + processGuard.getMaxLlmRounds() + "轮");
            log.warn("[GUARD] Process paused: LLM round limit reached ({}/{}), instance={}",
                llmRoundCount, processGuard.getMaxLlmRounds(), instance.getInstanceId());
            emitGuardEvent(instance, "guard_paused", "LLM调度轮次已达上限" + processGuard.getMaxLlmRounds() + "轮，是否继续？");
            return false;
        }

        // Token累计守卫
        int totalTokens = (int) instance.getContext().getOrDefault("_total_tokens_used", 0);
        if (totalTokens >= processGuard.getTokenWarnAt()
            && !Boolean.TRUE.equals(instance.getContext().get("_token_warn_sent"))) {
            instance.getContext().put("_token_warn_sent", true);
            log.warn("[GUARD] Process token warning: tokens={}/{}, instance={}",
                totalTokens, processGuard.getMaxTotalTokens(), instance.getInstanceId());
            emitGuardEvent(instance, "guard_warning", "Token消耗已达" + totalTokens + "，上限" + processGuard.getMaxTotalTokens());
        }

        if (totalTokens >= processGuard.getMaxTotalTokens()) {
            instance.setStatus(ProcessStatus.PAUSED);
            instance.getContext().put("_guard_paused_reason", "Token超限");
            instance.getContext().put("_guard_paused_detail", "Token消耗已达" + totalTokens + "，上限" + processGuard.getMaxTotalTokens());
            log.warn("[GUARD] Process paused: token limit reached ({}/{}), instance={}",
                totalTokens, processGuard.getMaxTotalTokens(), instance.getInstanceId());
            emitGuardEvent(instance, "guard_paused", "Token消耗已达上限" + processGuard.getMaxTotalTokens() + "，是否继续？");
            return false;
        }

        return true;
    }

    /**
     * ★ 活动级守卫检查 — 活动LLM循环守卫(默认3次)。
     *
     * <p>同一活动内LLM调用次数超过maxLlmLoopCount时发出警告（不暂停流程）。</p>
     *
     * @param instance     流程实例
     * @param actDef       活动定义（读取 ActivityGuard 配置）
     * @param activityId   活动 ID
     * @param actInstance  活动实例（用于读写 _llm_loop_count 计数）— 由调用方通过 findActivityInstance 查找后传入
     * @return true=通过守卫（活动级守卫不暂停流程，仅警告）
     */
    public boolean checkActivityGuard(ProcessInstance instance, ActivityDefinition actDef, String activityId,
                                       ActivityInstance actInstance) {
        GuardConfig.ActivityGuard actGuard = actDef.getGuardConfig();
        int maxLlmLoop = actGuard.getMaxLlmLoopCount();

        if (actInstance == null) return true;

        int loopCount = actInstance.getExtensions() != null
            ? (int) actInstance.getExtensions().getOrDefault("_llm_loop_count", 0) + 1 : 1;
        actInstance.getExtensions().put("_llm_loop_count", loopCount);

        if (loopCount >= maxLlmLoop) {
            // 检查是否已触发过守卫（避免重复暂停）
            if (Boolean.TRUE.equals(actInstance.getExtensions().get("_llm_loop_guard_triggered"))) {
                // 用户选择继续后不再重复触发
                return true;
            }
            actInstance.getExtensions().put("_llm_loop_guard_triggered", true);
            log.warn("[GUARD] Activity LLM loop guard: loopCount={}/{}, activity={}, instance={}",
                loopCount, maxLlmLoop, activityId, instance.getInstanceId());
            emitGuardEvent(instance, "guard_warning",
                "活动[" + actDef.getDisplayName() + "]LLM循环已达" + loopCount + "次，上限" + maxLlmLoop + "次");
            // 不暂停，只发出警告；若需暂停改为return false
            return true;
        }

        return true;
    }

    /**
     * ★ 获取流程的GuardConfig — 从流程定义中读取，兼容旧流程。
     *
     * @param def 流程定义（由调用方从 definitions Map 中查找后传入）
     * @return GuardConfig；若 def 为 null 返回默认空配置
     */
    public GuardConfig getGuardConfig(ProcessDefinition def) {
        return def != null ? def.getGuardConfig() : new GuardConfig();
    }

    /**
     * ★ 发出守卫事件 — 委托给 {@link SseEventEmitter#emitGuardEvent}。
     *
     * <p><b>阶段3重构(2026-07-25)</b>：方法体已迁移至 SseEventEmitter，此处保留签名以兼容
     * {@code guardService.emitGuardEvent(...)} 的所有调用点（GuardService 内部与 SkillFlowEngine 等均通过此入口）。</p>
     *
     * @param instance  流程实例（用于读取 instanceId/currentActivityId）
     * @param eventType 事件类型：guard_warning / guard_paused / guard_escalation
     * @param message   事件消息（前端展示用）
     */
    public void emitGuardEvent(ProcessInstance instance, String eventType, String message) {
        sseEventEmitter.emitGuardEvent(instance, eventType, message);
    }
}
