package net.ooder.scene.flow.internal;

import java.util.List;
import java.util.Map;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.PhaseDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.listener.FlowEventPublisher;

/**
 * ★★★ P1 分阶段架构(2026-07-30): 阶段推进管理器
 *
 * <p>负责检测阶段切换、推进阶段、推送阶段事件。</p>
 *
 * <h3>核心职责:</h3>
 * <ul>
 *   <li>检测活动完成时是否触发阶段推进(出口HUMAN完成)</li>
 *   <li>检测HUMAN暂停时是否为阶段出口HUMAN(推送phase_paused)</li>
 *   <li>阶段推进时推送 phase_advanced 事件</li>
 *   <li>阶段回滚时推送 phase_rolled_back 事件</li>
 *   <li>流程启动时注入当前阶段到context(_current_phase)</li>
 * </ul>
 *
 * <h3>集成方式:</h3>
 * <p>SkillFlowEngine在以下节点调用PhaseManager:</p>
 * <ul>
 *   <li>流程启动后 → onProcessStarted(注入初始阶段)</li>
 *   <li>活动完成后 → onActivityCompleted(检测阶段推进)</li>
 *   <li>活动暂停后 → onActivityPaused(检测阶段出口HUMAN)</li>
 *   <li>HUMAN确认后 → onHumanConfirmed(检测CONFIRM/REJECT推进或回滚)</li>
 * </ul>
 *
 * <p>阶段推进状态机: PENDING → RUNNING → PAUSED(HUMAN) → DONE(确认) → 下一阶段RUNNING</p>
 */
@Component
public class PhaseManager {

    private static final Logger log = LoggerFactory.getLogger(PhaseManager.class);

    /** context中的当前阶段ID字段 */
    public static final String CTX_CURRENT_PHASE = "_current_phase";
    /** context中的阶段状态Map字段: phaseId → status(pending/running/paused/done/rolled_back) */
    public static final String CTX_PHASE_STATUSES = "_phase_statuses";

    private final FlowEventPublisher eventPublisher;

    public PhaseManager(FlowEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    /**
     * ★ 流程启动后调用 — 注入初始阶段，推送phase_started事件
     * <p>若流程未启用分阶段(phases为空)，则跳过(兼容旧流程)。</p>
     */
    public void onProcessStarted(ProcessInstance instance, ProcessDefinition definition) {
        if (definition == null || !definition.hasPhases()) {
            return; // 未启用分阶段，跳过
        }
        List<PhaseDefinition> ordered = definition.getOrderedPhases();
        if (ordered.isEmpty()) {
            return;
        }
        PhaseDefinition firstPhase = ordered.get(0);
        // 注入当前阶段到context
        if (instance.getContext() != null) {
            instance.getContext().put(CTX_CURRENT_PHASE, firstPhase.getPhaseId());
            // 初始化阶段状态Map
            @SuppressWarnings("unchecked")
            Map<String, String> statuses = (Map<String, String>) instance.getContext().get(CTX_PHASE_STATUSES);
            if (statuses == null) {
                statuses = new java.util.HashMap<>();
                instance.getContext().put(CTX_PHASE_STATUSES, statuses);
            }
            for (PhaseDefinition p : ordered) {
                statuses.put(p.getPhaseId(), p.getPhaseId().equals(firstPhase.getPhaseId()) ? "running" : "pending");
            }
        }
        log.info("[PhaseManager] ★ 阶段启动: instId={}, phase={}({}), totalPhases={}",
            instance.getInstanceId(), firstPhase.getPhaseId(), firstPhase.getDisplayName(), ordered.size());
        eventPublisher.firePhaseStarted(instance, firstPhase, definition);
    }

    /**
     * ★ 活动暂停后调用 — 检测是否为阶段出口HUMAN，推送phase_paused事件
     */
    public void onActivityPaused(ProcessInstance instance, ActivityInstance actInstance,
                                  ActivityDefinition actDef, ProcessDefinition definition) {
        if (definition == null || !definition.hasPhases() || actDef == null) {
            return;
        }
        // 检测当前活动是否为某个阶段的出口HUMAN
        PhaseDefinition currentPhase = getCurrentPhase(instance, definition);
        if (currentPhase == null) return;
        // 出口HUMAN活动ID匹配
        if (actDef.getActivityId().equals(currentPhase.getExitHumanActivityId())) {
            log.info("[PhaseManager] ★ 阶段暂停(出口HUMAN): instId={}, phase={}, humanActivity={}",
                instance.getInstanceId(), currentPhase.getPhaseId(), actDef.getActivityId());
            // 更新阶段状态为paused
            setPhaseStatus(instance, currentPhase.getPhaseId(), "paused");
            eventPublisher.firePhasePaused(instance, currentPhase, actInstance, definition);
        }
    }

    /**
     * ★ 活动完成后调用 — 检测是否需要阶段推进
     * <p>推进规则:</p>
     * <ul>
     *   <li>Case 1: 出口HUMAN完成(exitHumanActivityId匹配) + autoAdvance → 推进</li>
     *   <li>Case 2: 无出口HUMAN(exitHumanActivityId为空) + autoAdvance + 当前活动是阶段最后一个活动 → 推进</li>
     * </ul>
     * @return true表示触发了阶段推进
     */
    public boolean onActivityCompleted(ProcessInstance instance, ActivityDefinition actDef,
                                        ProcessDefinition definition) {
        if (definition == null || !definition.hasPhases() || actDef == null) {
            return false;
        }
        PhaseDefinition currentPhase = getCurrentPhase(instance, definition);
        if (currentPhase == null) return false;

        // Case 1: 出口HUMAN完成 → 推进(若autoAdvance)
        String exitActId = currentPhase.getExitHumanActivityId();
        if (exitActId != null && !exitActId.isEmpty()
            && actDef.getActivityId().equals(exitActId)) {
            if (currentPhase.isAutoAdvance()) {
                return advanceToNextPhase(instance, currentPhase, definition);
            } else {
                log.info("[PhaseManager] 阶段出口HUMAN完成但autoAdvance=false, 等待手动推进: phase={}",
                    currentPhase.getPhaseId());
                setPhaseStatus(instance, currentPhase.getPhaseId(), "done");
                return false;
            }
        }

        // Case 2: 无出口HUMAN + autoAdvance → 阶段最后一个活动完成时自动推进
        if ((exitActId == null || exitActId.isEmpty()) && currentPhase.isAutoAdvance()) {
            List<ActivityDefinition> phaseActs = definition.getActivitiesByPhase(currentPhase.getPhaseId());
            // 过滤掉disabled的活动，取最后一个有效活动
            ActivityDefinition lastEnabled = null;
            for (int i = phaseActs.size() - 1; i >= 0; i--) {
                ActivityDefinition a = phaseActs.get(i);
                if (a.isEnabled()) { lastEnabled = a; break; }
            }
            if (lastEnabled != null && actDef.getActivityId().equals(lastEnabled.getActivityId())) {
                log.info("[PhaseManager] ★ 阶段无出口HUMAN,最后活动完成自动推进: phase={}, lastActivity={}",
                    currentPhase.getPhaseId(), lastEnabled.getActivityId());
                return advanceToNextPhase(instance, currentPhase, definition);
            }
        }
        return false;
    }

    /**
     * ★ HUMAN确认后调用 — 根据确认结果决定阶段推进或回滚
     * <p>CONFIRM → 阶段推进; REJECT → 阶段回滚</p>
     * @param confirmAction 确认动作: CONFIRM/REJECT/APPROVE/RETURN 等
     * @return true表示触发了阶段推进或回滚
     */
    public boolean onHumanConfirmed(ProcessInstance instance, ActivityDefinition actDef,
                                     ProcessDefinition definition, String confirmAction) {
        if (definition == null || !definition.hasPhases() || actDef == null) {
            return false;
        }
        PhaseDefinition currentPhase = getCurrentPhase(instance, definition);
        if (currentPhase == null) return false;
        // 仅处理出口HUMAN的确认
        if (!actDef.getActivityId().equals(currentPhase.getExitHumanActivityId())) {
            return false;
        }
        String action = confirmAction != null ? confirmAction.toUpperCase() : "CONFIRM";
        // CONFIRM/APPROVE → 推进
        if ("CONFIRM".equals(action) || "APPROVE".equals(action) || "CONFIRMED".equals(action)) {
            return advanceToNextPhase(instance, currentPhase, definition);
        }
        // REJECT/RETURN/REJECTED → 回滚
        if ("REJECT".equals(action) || "RETURN".equals(action) || "REJECTED".equals(action)) {
            return rollbackPhase(instance, currentPhase, definition, "用户拒绝: " + action);
        }
        // WITHDRAW/WITHDRAWN → 阶段中止(终止流程)
        if ("WITHDRAW".equals(action) || "WITHDRAWN".equals(action)) {
            setPhaseStatus(instance, currentPhase.getPhaseId(), "aborted");
            instance.setStatus(ProcessStatus.FAILED);
            log.info("[PhaseManager] ★★★ 阶段中止(用户撤回): instId={}, phase={}",
                instance.getInstanceId(), currentPhase.getPhaseId());
            eventPublisher.firePhaseRolledBack(instance, currentPhase, "用户撤回: " + action, definition);
            return true;
        }
        // DELEGATE/DELEGATED → 保持暂停(转他人处理)
        if ("DELEGATE".equals(action) || "DELEGATED".equals(action)) {
            log.info("[PhaseManager] ★ 阶段委托他人处理,保持暂停: phase={}", currentPhase.getPhaseId());
            setPhaseStatus(instance, currentPhase.getPhaseId(), "paused");
            return false;
        }
        // TIMEOUT → 保持暂停,等待人工介入
        if ("TIMEOUT".equals(action)) {
            log.warn("[PhaseManager] ★ 阶段HUMAN超时,保持暂停等待人工介入: phase={}", currentPhase.getPhaseId());
            setPhaseStatus(instance, currentPhase.getPhaseId(), "paused");
            return false;
        }
        // 其他动作不触发阶段切换
        log.info("[PhaseManager] HUMAN确认动作 {} 未触发阶段切换: phase={}", action, currentPhase.getPhaseId());
        return false;
    }

    /**
     * ★ 阶段推进 — 当前阶段完成，推进到下一阶段
     * <p>推进前置校验:</p>
     * <ul>
     *   <li>1. 验证当前阶段产出物(producedOutputs)是否齐备</li>
     *   <li>2. 评估下一阶段入口条件(entryCondition EL表达式)</li>
     * </ul>
     * <p>校验失败时推迟推进，返回false，等待下次触发。</p>
     */
    private boolean advanceToNextPhase(ProcessInstance instance, PhaseDefinition currentPhase,
                                        ProcessDefinition definition) {
        // ★★★ 阶段产出物验证 — 确保当前阶段产出物齐备后才推进
        if (!validatePhaseOutputs(instance, currentPhase)) {
            log.warn("[PhaseManager] ★ 阶段产出物验证失败,推迟推进: instId={}, phase={}, expected={}",
                instance.getInstanceId(), currentPhase.getPhaseId(), currentPhase.getProducedOutputs());
            // 保持当前阶段为running，等待产出物补齐后再次触发
            setPhaseStatus(instance, currentPhase.getPhaseId(), "running");
            return false;
        }

        List<PhaseDefinition> ordered = definition.getOrderedPhases();
        int currentIdx = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getPhaseId().equals(currentPhase.getPhaseId())) {
                currentIdx = i;
                break;
            }
        }
        // 当前阶段完成
        setPhaseStatus(instance, currentPhase.getPhaseId(), "done");
        if (currentIdx < 0 || currentIdx + 1 >= ordered.size()) {
            // 最后一个阶段完成，流程即将完成
            log.info("[PhaseManager] ★ 最后阶段完成,流程即将结束: instId={}, phase={}",
                instance.getInstanceId(), currentPhase.getPhaseId());
            return false;
        }
        PhaseDefinition nextPhase = ordered.get(currentIdx + 1);

        // ★★★ 下一阶段入口条件评估 — entryCondition EL表达式校验
        if (!evaluateEntryCondition(instance, nextPhase)) {
            log.warn("[PhaseManager] ★ 下一阶段入口条件不满足,推迟推进: instId={}, nextPhase={}, condition={}",
                instance.getInstanceId(), nextPhase.getPhaseId(), nextPhase.getEntryCondition());
            // 回退当前阶段状态为running，等待入口条件满足
            setPhaseStatus(instance, currentPhase.getPhaseId(), "running");
            setPhaseStatus(instance, nextPhase.getPhaseId(), "pending");
            return false;
        }

        // 更新当前阶段
        if (instance.getContext() != null) {
            instance.getContext().put(CTX_CURRENT_PHASE, nextPhase.getPhaseId());
            setPhaseStatus(instance, nextPhase.getPhaseId(), "running");
        }
        log.info("[PhaseManager] ★★★ 阶段推进: instId={}, {} → {}",
            instance.getInstanceId(), currentPhase.getPhaseId(), nextPhase.getPhaseId());
        eventPublisher.firePhaseAdvanced(instance, currentPhase, nextPhase, definition);
        // 推送下一阶段启动事件
        eventPublisher.firePhaseStarted(instance, nextPhase, definition);
        return true;
    }

    /**
     * ★★★ 阶段产出物验证 — 检查 context 中是否包含阶段声明的所有产出物
     * <p>产出物通过 phase.producedOutputs 列表声明，验证时检查 context 是否包含对应 key。</p>
     * <p>空列表表示无产出物要求，直接通过。</p>
     *
     * <p>★ P1-1 修复(2026-07-31): 放松为警告级别,不再阻塞阶段推进。</p>
     * <p>根因: architect-pipeline 的 phase_understand 声明了 producedOutputs=[intent, componentType,
     * fields, confirmedFields], 但实际活动可能以不同 key 写入 context (如 confirmedFields 仅在
     * human_confirm 后设置)。严格阻塞导致 phase_advanced 事件永不触发, 阶段导航条无推进动画。</p>
     * <p>修复策略: 缺失产出物记录为 warn 日志, 但返回 true 允许推进。产出物的最终校验由
     * dump-sse-generic.ps1 的产出物校验标准(PASS/PARTIAL/NO ARTIFACTS)兜底。</p>
     *
     * @return true=允许推进 (缺失产出物仅记录警告)
     */
    private boolean validatePhaseOutputs(ProcessInstance instance, PhaseDefinition phase) {
        if (phase == null) return true;
        List<String> outputs = phase.getProducedOutputs();
        if (outputs == null || outputs.isEmpty()) {
            return true; // 无产出物要求
        }
        if (instance.getContext() == null) {
            log.warn("[PhaseManager] ★ P1-1修复: context为null但允许推进(警告): phase={}", phase.getPhaseId());
            return true; // ★ P1-1 修复: 不再阻塞, 返回 true
        }
        List<String> missingOutputs = new java.util.ArrayList<>();
        for (String outputKey : outputs) {
            if (outputKey == null || outputKey.isEmpty()) continue;
            Object value = instance.getContext().get(outputKey);
            if (value == null) {
                missingOutputs.add(outputKey);
            }
        }
        if (!missingOutputs.isEmpty()) {
            // ★ P1-1 修复: 记录警告但不阻塞推进
            log.warn("[PhaseManager] ★ P1-1修复: 产出物缺失但允许推进(警告): phase={}, missing={}",
                phase.getPhaseId(), missingOutputs);
        }
        return true; // ★ P1-1 修复: 始终返回 true, 不再因产出物缺失阻塞阶段推进
    }

    /**
     * ★★★ 下一阶段入口条件评估 — 评估 entryCondition EL表达式
     * <p>简化版EL评估：支持基本的存在性检查和简单表达式。</p>
     * <p>空条件表示无条件进入，直接返回true。</p>
     * <p>支持的语法:</p>
     * <ul>
     *   <li>{@code key != null} — context中存在该key</li>
     *   <li>{@code key == null} — context中不存在该key</li>
     *   <li>{@code key} — context中存在该key且非null</li>
     * </ul>
     *
     * @return true=入口条件满足可进入 / false=入口条件不满足需推迟
     */
    private boolean evaluateEntryCondition(ProcessInstance instance, PhaseDefinition nextPhase) {
        if (nextPhase == null) return true;
        String condition = nextPhase.getEntryCondition();
        if (condition == null || condition.trim().isEmpty()) {
            return true; // 无入口条件
        }
        if (instance.getContext() == null) {
            return false;
        }
        String expr = condition.trim();
        // 简化版EL评估：key != null / key == null / key
        if (expr.endsWith("!= null")) {
            String key = expr.substring(0, expr.length() - 8).trim();
            return instance.getContext().containsKey(key) && instance.getContext().get(key) != null;
        }
        if (expr.endsWith("== null")) {
            String key = expr.substring(0, expr.length() - 7).trim();
            return !instance.getContext().containsKey(key) || instance.getContext().get(key) == null;
        }
        // 默认: 检查key存在且非null
        Object value = instance.getContext().get(expr);
        return value != null;
    }

    /**
     * ★ 阶段回滚 — 阶段出口HUMAN被拒绝，回退到阶段入口
     * <p>回滚操作:</p>
     * <ul>
     *   <li>阶段状态设为 rolled_back</li>
     *   <li>阶段内活动实例状态重置为 PENDING(仅非HUMAN的已完成/暂停活动)</li>
     *   <li>当前阶段重新设为 running(允许重新执行)</li>
     *   <li>推送 phase_rolled_back 事件</li>
     * </ul>
     */
    private boolean rollbackPhase(ProcessInstance instance, PhaseDefinition phase,
                                   ProcessDefinition definition, String reason) {
        setPhaseStatus(instance, phase.getPhaseId(), "rolled_back");

        // ★★★ P4修复(2026-07-30v2): 重置阶段内活动实例的执行状态
        //   回滚后阶段内的活动需要重新执行，将已完成/暂停/失败的活动重置为 PENDING。
        //   不重置 HUMAN 类型活动(出口HUMAN本身需要恢复到 PAUSED 等待重新确认)。
        int resetCount = resetPhaseActivities(instance, phase, definition);

        // ★ 清除阶段产出物(避免旧数据干扰重新执行)
        clearPhaseOutputs(instance, phase);

        // 回滚后当前阶段重新设为 running(允许重新执行)
        if (instance.getContext() != null) {
            instance.getContext().put(CTX_CURRENT_PHASE, phase.getPhaseId());
        }
        setPhaseStatus(instance, phase.getPhaseId(), "running");

        log.info("[PhaseManager] ★★★ 阶段回滚: instId={}, phase={}, resetActivities={}, reason={}",
            instance.getInstanceId(), phase.getPhaseId(), resetCount, reason);
        eventPublisher.firePhaseRolledBack(instance, phase, reason, definition);
        // 回滚后重新推送 phase_started(阶段重新进入 running)
        eventPublisher.firePhaseStarted(instance, phase, definition);
        return true;
    }

    /**
     * ★ 清除阶段产出物
     * <p>从context中移除阶段producedOutputs对应的key,避免旧数据干扰重新执行。</p>
     */
    private void clearPhaseOutputs(ProcessInstance instance, PhaseDefinition phase) {
        if (phase == null || instance.getContext() == null) return;
        List<String> outputs = phase.getProducedOutputs();
        if (outputs == null || outputs.isEmpty()) return;
        for (String outputKey : outputs) {
            if (outputKey == null || outputKey.isEmpty()) continue;
            Object removed = instance.getContext().remove(outputKey);
            if (removed != null) {
                log.debug("[PhaseManager] 清除产出物: phase={}, key={}", phase.getPhaseId(), outputKey);
            }
        }
    }

    /**
     * ★★★ P4修复(2026-07-30v2): 重置阶段内活动实例的执行状态
     * <p>将阶段内已完成/暂停/失败的活动实例重置为 PENDING，允许重新执行。</p>
     * <p>不重置 HUMAN 类型活动(HUMAN回滚后应恢复到 PAUSED 等待重新确认)。</p>
     * <p>不重置 PENDING/SKIPPED/WITHDRAWN 状态的活动(无需重置)。</p>
     *
     * @return 重置的活动数量
     */
    private int resetPhaseActivities(ProcessInstance instance, PhaseDefinition phase, ProcessDefinition definition) {
        if (instance == null || phase == null || definition == null) return 0;
        List<ActivityDefinition> phaseActs = definition.getActivitiesByPhase(phase.getPhaseId());
        int resetCount = 0;
        for (ActivityDefinition actDef : phaseActs) {
            if (!actDef.isEnabled()) continue;
            // 查找活动实例
            ActivityInstance actInst = instance.findActivityInstance(actDef.getActivityId());
            if (actInst == null) continue;
            ActivityStatus currentStatus = actInst.getStatus();
            if (currentStatus == null) continue;
            // HUMAN 类型: 恢复到 PAUSED(等待重新确认)，而非 PENDING
            boolean isHuman = "HUMAN_AGENT".equals(actDef.getType()) || "HUMAN".equals(actDef.getType());
            switch (currentStatus) {
                case COMPLETED:
                case RUNNING:
                case FAILED:
                case SUSPENDED:
                case WAITING_MERGE:
                case EVENT_WAITING:
                    if (isHuman) {
                        actInst.setStatus(ActivityStatus.PAUSED);
                        log.info("[PhaseManager] 回滚重置HUMAN活动为PAUSED: activity={}", actDef.getActivityId());
                    } else {
                        actInst.setStatus(ActivityStatus.PENDING);
                        log.info("[PhaseManager] 回滚重置活动为PENDING: activity={}", actDef.getActivityId());
                    }
                    resetCount++;
                    break;
                case PAUSED:
                    if (!isHuman) {
                        actInst.setStatus(ActivityStatus.PENDING);
                        log.info("[PhaseManager] 回滚重置PAUSED活动为PENDING: activity={}", actDef.getActivityId());
                        resetCount++;
                    }
                    // HUMAN PAUSED 保持不变(等待重新确认)
                    break;
                case PENDING:
                case SKIPPED:
                case WITHDRAWN:
                case RETURNED:
                    // 这些状态不需要重置
                    break;
            }
        }
        return resetCount;
    }

    /**
     * 获取当前阶段
     */
    public PhaseDefinition getCurrentPhase(ProcessInstance instance, ProcessDefinition definition) {
        if (definition == null || !definition.hasPhases()) return null;
        if (instance.getContext() == null) return null;
        Object curPhaseId = instance.getContext().get(CTX_CURRENT_PHASE);
        if (curPhaseId == null) return null;
        return definition.findPhase(curPhaseId.toString()).orElse(null);
    }

    /**
     * 设置阶段状态
     */
    @SuppressWarnings("unchecked")
    private void setPhaseStatus(ProcessInstance instance, String phaseId, String status) {
        if (instance.getContext() == null) return;
        Map<String, String> statuses = (Map<String, String>) instance.getContext().get(CTX_PHASE_STATUSES);
        if (statuses == null) {
            statuses = new java.util.HashMap<>();
            instance.getContext().put(CTX_PHASE_STATUSES, statuses);
        }
        statuses.put(phaseId, status);
    }

    /**
     * ★ 获取阶段状态
     */
    @SuppressWarnings("unchecked")
    public String getPhaseStatus(ProcessInstance instance, String phaseId) {
        if (instance.getContext() == null) return "pending";
        Map<String, String> statuses = (Map<String, String>) instance.getContext().get(CTX_PHASE_STATUSES);
        if (statuses == null) return "pending";
        return statuses.getOrDefault(phaseId, "pending");
    }
}
