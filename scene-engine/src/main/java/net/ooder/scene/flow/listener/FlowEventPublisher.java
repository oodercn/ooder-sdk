package net.ooder.scene.flow.listener;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.PhaseDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 流程事件发布器 — 管理FlowEventListener的注册和事件分发。
 *
 * <p>SkillFlowEngine在关键节点调用此发布器，由发布器遍历所有注册监听器。</p>
 * <p>监听器通过Spring自动注册，支持热插拔。</p>
 */
@Component
public class FlowEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(FlowEventPublisher.class);

    private final List<FlowEventListener> listeners = new CopyOnWriteArrayList<>();

    // ==================== ★ 三层归一展现：子流程父上下文注册表 (P6-P7/H6) ====================
    //
    // 设计目的：
    //   1. P6-P7: 当 designerfirst/crud/dbfirst/viewfirst 子流程被父流程同步触发时，
    //      其 SSE 事件 (flow_designerfirst_* / flow_crud_* / flow_dbfirst_* / flow_viewfirst_*)
    //      必须携带 parentInstId / parentActivityId 字段，前端据此将子流程嵌套到父活动的
    //      activity-body 中（三层归一展现：Process/Activity/History），避免顶层平铺渲染。
    //   2. H6: 心跳线程据此判断父流程是否被子流程阻塞，停止"幽灵心跳"推送
    //      （父 LLM_AGENT 活动被同步子流程阻塞时，其心跳仍在报告"处理中"，与实际不符）。
    //
    // 注册时机：RadChatScene.startDesignerFirstOrchestration() 等入口在调用 orchestrate() 前
    //          调用 registerSubFlowParent()，在 finally 块调用 unregisterSubFlowParent()。
    //
    // 注入策略：fireCrudEvent / fireDbFirstEvent / fireViewFirstEvent / fireDesignerFirstEvent
    //          四个统一入口在分发前自动注入 parentInstId/parentActivityId（若已注册且 eventData 非 null）。

    /** ★ 子流程 processInstId → 父上下文映射 */
    private final ConcurrentHashMap<String, ParentContext> subFlowParentMap = new ConcurrentHashMap<>();

    /** ★ 父流程 processInstId → 活跃子流程计数（用于 H6 心跳守卫判断） */
    private final ConcurrentHashMap<String, AtomicInteger> parentActiveSubFlowCount = new ConcurrentHashMap<>();

    /**
     * ★ 父上下文 — 子流程归属的父流程与活动信息。
     */
    public static final class ParentContext {
        public final String parentInstId;
        public final String parentActivityId;
        public ParentContext(String parentInstId, String parentActivityId) {
            this.parentInstId = parentInstId;
            this.parentActivityId = parentActivityId;
        }
    }

    /**
     * ★ 注册子流程父上下文 — 在调用子流程 orchestrate() 前调用。
     *
     * @param subProcessInstId  子流程实例ID（如 designerfirst-xxx）
     * @param parentInstId      父流程实例ID（若为 null 表示无父流程，则不注册）
     * @param parentActivityId  父流程触发子流程的活动ID
     */
    public void registerSubFlowParent(String subProcessInstId, String parentInstId, String parentActivityId) {
        if (subProcessInstId == null || subProcessInstId.isEmpty()) {
            return;
        }
        if (parentInstId == null || parentInstId.isEmpty()) {
            // 无父流程（顶层流程），不注册 — 事件正常平铺
            return;
        }
        ParentContext ctx = new ParentContext(parentInstId, parentActivityId);
        subFlowParentMap.put(subProcessInstId, ctx);
        parentActiveSubFlowCount.computeIfAbsent(parentInstId, k -> new AtomicInteger(0)).incrementAndGet();
        log.info("[FlowEventPublisher] ★ 注册子流程父上下文: sub={}, parent={}, parentAct={}",
            subProcessInstId, parentInstId, parentActivityId);
    }

    /**
     * ★ 注销子流程父上下文 — 在子流程 orchestrate() 结束后（finally 块）调用。
     */
    public void unregisterSubFlowParent(String subProcessInstId) {
        if (subProcessInstId == null || subProcessInstId.isEmpty()) {
            return;
        }
        ParentContext ctx = subFlowParentMap.remove(subProcessInstId);
        if (ctx != null && ctx.parentInstId != null) {
            AtomicInteger cnt = parentActiveSubFlowCount.get(ctx.parentInstId);
            if (cnt != null && cnt.decrementAndGet() <= 0) {
                parentActiveSubFlowCount.remove(ctx.parentInstId);
            }
            log.info("[FlowEventPublisher] ★ 注销子流程父上下文: sub={}, parent={}",
                subProcessInstId, ctx.parentInstId);
        }
    }

    /**
     * ★ 获取子流程的父上下文（供 DesignerFirstOrchestrator 推送 flow_start 时读取父字段）。
     */
    public ParentContext getParentContext(String subProcessInstId) {
        if (subProcessInstId == null || subProcessInstId.isEmpty()) {
            return null;
        }
        return subFlowParentMap.get(subProcessInstId);
    }

    /**
     * ★ H6 心跳守卫：判断父流程是否有活跃子流程（子流程同步阻塞父活动期间，应停止父心跳）。
     *
     * @param parentProcessInstId 父流程实例ID
     * @return true 表示有活跃子流程，心跳线程应跳过推送
     */
    public boolean isSubFlowActiveForParent(String parentProcessInstId) {
        if (parentProcessInstId == null || parentProcessInstId.isEmpty()) {
            return false;
        }
        AtomicInteger cnt = parentActiveSubFlowCount.get(parentProcessInstId);
        return cnt != null && cnt.get() > 0;
    }

    /**
     * ★ 向 eventData 注入父上下文字段（若已注册子流程父上下文）。
     * 不覆盖调用方已显式设置的字段值。
     */
    private void injectParentContextIfNeeded(String subProcessInstId, Map<String, Object> eventData) {
        if (eventData == null || subProcessInstId == null || subProcessInstId.isEmpty()) {
            return;
        }
        ParentContext ctx = subFlowParentMap.get(subProcessInstId);
        if (ctx == null) {
            return;
        }
        if (!eventData.containsKey("parentInstId")) {
            eventData.put("parentInstId", ctx.parentInstId);
        }
        if (!eventData.containsKey("parentActivityId")) {
            eventData.put("parentActivityId", ctx.parentActivityId);
        }
    }

    /**
     * ★ CRUD编排SSE事件类型常量 — 10种FLOW_CRUD_*事件。
     *
     * <p>对齐 attachment-crud-orchestration-alignment.md §3.6 的SSE事件闭环规范，
     * 覆盖附件解析→字段甄别→组件分流→CRUD生成→审计校验→项目集成全链路。</p>
     *
     * <p>事件名采用snake_case(全小写下划线)，与现有 flow_step/harness_step 等保持一致；
     * 常量名采用UPPER_SNAKE_CASE，便于Java代码引用。</p>
     */
    public static final class CrudEventType {
        /** 附件解析活动开始 */
        public static final String PARSE_START        = "flow_crud_parse_start";
        /** 附件解析活动完成 */
        public static final String PARSE_DONE         = "flow_crud_parse_done";
        /** 字段甄别完成 */
        public static final String DISCRIMINATE       = "flow_crud_discriminate";
        /** 等待用户确认字段 */
        public static final String CONFIRM_WAIT       = "flow_crud_confirm_wait";
        /** 组件分流决策(Grid/Form) */
        public static final String COMPONENT_ROUTE    = "flow_crud_component_route";
        /** 四分离设计完成 */
        public static final String DESIGN_DONE        = "flow_crud_design_done";
        /** 配置生成完成 */
        public static final String CONFIG_DONE        = "flow_crud_config_done";
        /** CRUD审计完成 */
        public static final String AUDIT_RESULT       = "flow_crud_audit_result";
        /** CRUD校验完成 */
        public static final String VALIDATE_RESULT    = "flow_crud_validate_result";
        /** 项目集成完成 */
        public static final String PROJECT_DONE       = "flow_crud_project_done";

        private CrudEventType() {}
    }

    
    

    /**
     * 注册监听器
     */
    public void addListener(FlowEventListener listener) {
        listeners.add(listener);
        listeners.sort(Comparator.comparingInt(FlowEventListener::getPriority));
        log.info("[FlowEventPublisher] Listener registered: {} (priority={})", listener.getName(), listener.getPriority());
    }

    /**
     * 移除监听器
     */
    public void removeListener(FlowEventListener listener) {
        listeners.remove(listener);
    }

    /**
     * 获取已注册的监听器数量
     */
    public int getListenerCount() {
        return listeners.size();
    }

    // ===== 流程级事件 =====

    /**
     * ★ 场景组协同动作（分享/委托）—— 2026-09-11。
     *
     * <p>业务链（分享端点 / HUMAN 委托操作）在动作成功后 fire 本事件；
     * 由监听器统一把记录同步到 im 壳（im 仍是唯一源），业务链不再直写 im。</p>
     * <p>不依赖 {@link ProcessInstance}：分享等动作可能发生在无活跃实例的会话上。</p>
     */
    public void fireCollaborationAction(String convId, String processInstId, String action, Map<String, Object> payload) {
        if (convId == null || convId.isEmpty()) {
            return;
        }
        for (FlowEventListener l : listeners) {
            try { l.onCollaborationAction(convId, processInstId, action, payload); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onCollaborationAction: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessStarted(ProcessInstance instance, ProcessDefinition definition) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessStarted(instance, definition); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessStarted: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessCompleted(ProcessInstance instance, ProcessDefinition definition) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessCompleted(instance, definition); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessCompleted: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessFailed(ProcessInstance instance, ProcessDefinition definition, String error) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessFailed(instance, definition, error); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessFailed: {}", l.getName(), e.getMessage()); }
        }
    }

    /**
     * ★ 端到端 TERMINATE（2026-09-27）：人为显式终止流程。
     * <p>由 {@code SkillFlowEngine.terminate} 在实例置 CANCELLED 后触发；
     * SseEventPushListener 据此推送 flow_terminated 生命周期事件并收敛未决 HUMAN 门。</p>
     */
    public void fireProcessTerminated(ProcessInstance instance, ProcessDefinition definition, String reason) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessTerminated(instance, definition, reason); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessTerminated: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessArchived(ProcessInstance instance, ProcessDefinition definition) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessArchived(instance, definition); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessArchived: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessPaused(ProcessInstance instance, ProcessDefinition definition) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessPaused(instance, definition); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessPaused: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireProcessResumed(ProcessInstance instance, ProcessDefinition definition) {
        for (FlowEventListener l : listeners) {
            try { l.onProcessResumed(instance, definition); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onProcessResumed: {}", l.getName(), e.getMessage()); }
        }
    }

    /**
     * ★ Phase B-2: 守卫升级事件 — HUMAN例外介入触发时通知所有监听器。
     *
     * <p>handleHumanEscalation在instance.setStatus(PAUSED)后调用本方法,
     * SseEventPushListener据此推送guard_escalation SSE事件(含interventionRequired/
     * exceptionContext/availableOperations字段),前端渲染HUMAN介入操作栏。</p>
     *
     * <p>与emitGuardEvent(ContextEventBus)互补: 后者面向ContextEventBus消费端
     * (StudioChatRouter/ChatContextManager), 本方法面向FlowEventListener链(SseEventPushListener)。</p>
     */
    public void fireGuardEscalation(ProcessInstance instance, ActivityDefinition failedActDef,
                                     ActivityInstance interventionActInst, String reasonCode, String message) {
        for (FlowEventListener l : listeners) {
            try { l.onGuardEscalation(instance, failedActDef, interventionActInst, reasonCode, message); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onGuardEscalation: {}", l.getName(), e.getMessage()); }
        }
    }

    // ===== ★★★ P1 分阶段架构: 阶段级事件(2026-07-30) =====

    public void firePhaseStarted(ProcessInstance instance, PhaseDefinition phase, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onPhaseStarted(instance, phase, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onPhaseStarted: {}", l.getName(), e.getMessage()); }
        }
    }

    public void firePhasePaused(ProcessInstance instance, PhaseDefinition phase,
                                ActivityInstance humanActInst, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onPhasePaused(instance, phase, humanActInst, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onPhasePaused: {}", l.getName(), e.getMessage()); }
        }
    }

    public void firePhaseAdvanced(ProcessInstance instance, PhaseDefinition fromPhase,
                                  PhaseDefinition toPhase, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onPhaseAdvanced(instance, fromPhase, toPhase, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onPhaseAdvanced: {}", l.getName(), e.getMessage()); }
        }
    }

    public void firePhaseRolledBack(ProcessInstance instance, PhaseDefinition phase,
                                     String rollbackReason, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onPhaseRolledBack(instance, phase, rollbackReason, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onPhaseRolledBack: {}", l.getName(), e.getMessage()); }
        }
    }

    // ===== 活动级事件 =====

    public void fireActivityStarted(ProcessInstance instance, ActivityInstance actInstance,
                                     ActivityDefinition actDef, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onActivityStarted(instance, actInstance, actDef, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onActivityStarted: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireActivityCompleted(ProcessInstance instance, ActivityInstance actInstance,
                                       ActivityDefinition actDef, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onActivityCompleted(instance, actInstance, actDef, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onActivityCompleted: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireActivityFailed(ProcessInstance instance, ActivityInstance actInstance,
                                    ActivityDefinition actDef, ProcessDefinition procDef, String error) {
        for (FlowEventListener l : listeners) {
            try { l.onActivityFailed(instance, actInstance, actDef, procDef, error); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onActivityFailed: {}", l.getName(), e.getMessage()); }
        }
    }

    /**
     * ★ 活动暂停事件 — HUMAN/AGENT_EVENT/LLM_AGENT暂停时触发
     */
    public void fireActivityPaused(ProcessInstance instance, ActivityInstance actInstance,
                                    ActivityDefinition actDef, ProcessDefinition procDef) {
        for (FlowEventListener l : listeners) {
            try { l.onActivityPaused(instance, actInstance, actDef, procDef); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onActivityPaused: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireActivityRouted(ProcessInstance instance, ActivityInstance actInstance,
                                    ActivityDefinition actDef, ProcessDefinition procDef,
                                    String nextActivityId, String routeAction) {
        for (FlowEventListener l : listeners) {
            try { l.onActivityRouted(instance, actInstance, actDef, procDef, nextActivityId, routeAction); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onActivityRouted: {}", l.getName(), e.getMessage()); }
        }
    }

    // ===== 技能级事件 =====

    public void fireSkillProgress(String processInstId, String activityId, String skillId,
                                   String progressType, Map<String, Object> progressData) {
        for (FlowEventListener l : listeners) {
            try { l.onSkillProgress(processInstId, activityId, skillId, progressType, progressData); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onSkillProgress: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireArtifactChanged(String processInstId, String activityId,
                                     String artifactType, String artifactPath,
                                     String action, Map<String, Object> changeDetail) {
        for (FlowEventListener l : listeners) {
            try { l.onArtifactChanged(processInstId, activityId, artifactType, artifactPath, action, changeDetail); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onArtifactChanged: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireFileReadProgress(String processInstId, String activityId,
                                      String filePath, int totalLines, int currentLine, String status) {
        for (FlowEventListener l : listeners) {
            try { l.onFileReadProgress(processInstId, activityId, filePath, totalLines, currentLine, status); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onFileReadProgress: {}", l.getName(), e.getMessage()); }
        }
    }

    public void fireFileWriteChange(String processInstId, String activityId,
                                     String filePath, String operation,
                                     int lineNumber, String content, int totalChanges) {
        for (FlowEventListener l : listeners) {
            try { l.onFileWriteChange(processInstId, activityId, filePath, operation, lineNumber, content, totalChanges); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onFileWriteChange: {}", l.getName(), e.getMessage()); }
        }
    }

    // ===== ★ CRUD编排事件 =====

    /**
     * ★ 发布CRUD编排事件 — 统一入口，分发到所有注册监听器的 onCrudEvent 方法。
     *
     * <p>使用示例：</p>
     * <pre>{@code
     * Map<String, Object> data = new LinkedHashMap<>();
     * data.put("fields", parsedFields);
     * data.put("componentType", "FORM");
     * eventPublisher.fireCrudEvent(processInstId, activityId,
     *     FlowEventPublisher.CrudEventType.PARSE_DONE, data);
     * }</pre>
     *
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @param crudEventType CRUD事件类型(见 {@link CrudEventType} 常量)
     * @param eventData     事件数据(允许null)
     */
    public void fireCrudEvent(String processInstId, String activityId,
                               String crudEventType, Map<String, Object> eventData) {
        requireFlowEventParams(processInstId, activityId, "fireCrudEvent/" + crudEventType);
        if (eventData == null) eventData = new LinkedHashMap<>();
        if (!eventData.containsKey("activityInstId")) {
            eventData.put("activityInstId", processInstId + "_" + activityId);
        }
        // ★ P6-P7: 自动注入父上下文字段（子流程事件三层归一展现）
        injectParentContextIfNeeded(processInstId, eventData);
        for (FlowEventListener l : listeners) {
            try { l.onCrudEvent(processInstId, activityId, crudEventType, eventData); }
            catch (Exception e) { log.warn("[FlowEventPublisher] {} error in onCrudEvent({}): {}", l.getName(), crudEventType, e.getMessage()); }
        }
    }

    /**
     * 参数强制校验 — 所有流程事件必须携带 processInstId + activityId。
     *
     * <p>流程级生命周期事件（fireProcessStarted 等）不经过此校验。</p>
     *
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @param eventDesc     事件描述（用于错误日志定位）
     */
    private void requireFlowEventParams(String processInstId, String activityId, String eventDesc) {
        if (processInstId == null || processInstId.isEmpty()) {
            throw new IllegalStateException("[FlowEventPublisher] " + eventDesc + " 缺失 processInstId");
        }
        if (activityId == null || activityId.isEmpty()) {
            throw new IllegalStateException("[FlowEventPublisher] " + eventDesc + " 缺失 activityId");
        }
    }

    }
