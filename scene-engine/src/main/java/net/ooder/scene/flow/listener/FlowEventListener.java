package net.ooder.scene.flow.listener;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.PhaseDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.Map;

/**
 * 流程事件监听器接口 — 流程/活动生命周期事件的统一观察者。
 *
 * <h3>设计原则：</h3>
 * <ul>
 *   <li>所有SSE推送逻辑从硬编码抽取到监听器实现中</li>
 *   <li>SkillFlowEngine仅在关键节点调用监听器，不关心推送细节</li>
 *   <li>监听器通过Spring注册，可热插拔</li>
 *   <li>文件读写进度、变更追踪、产出物通知统一由此接口驱动</li>
 * </ul>
 *
 * <h3>事件分类：</h3>
 * <ul>
 *   <li>流程级：started/completed/failed/archived/paused/resumed</li>
 *   <li>活动级：started/completed/failed/paused/routed</li>
 *   <li>技能级：progress/artifactChanged/fileRead/fileWrite</li>
 * </ul>
 */
public interface FlowEventListener {

    /**
     * 流程开始
     */
    default void onProcessStarted(ProcessInstance instance, ProcessDefinition definition) {}

    /**
     * 流程完成
     */
    default void onProcessCompleted(ProcessInstance instance, ProcessDefinition definition) {}

    /**
     * 流程失败
     */
    default void onProcessFailed(ProcessInstance instance, ProcessDefinition definition, String error) {}

    /**
     * ★ 端到端 TERMINATE（2026-09-27）：流程被显式终止（用户/运维通过 /flow-terminate 触发）。
     * <p>区别于 FAILED（执行异常）与 CANCELLED-自愈：本事件表示<b>人为主动终止</b>，
     * 监听器应推送 flow_terminated 生命周期事件并收敛该实例的未决 HUMAN 门。</p>
     */
    default void onProcessTerminated(ProcessInstance instance, ProcessDefinition definition, String reason) {}

    /**
     * 流程归档
     */
    default void onProcessArchived(ProcessInstance instance, ProcessDefinition definition) {}

    /**
     * 流程暂停
     */
    default void onProcessPaused(ProcessInstance instance, ProcessDefinition definition) {}

    /**
     * 流程恢复
     */
    default void onProcessResumed(ProcessInstance instance, ProcessDefinition definition) {}

    /**
     * 活动开始执行
     */
    default void onActivityStarted(ProcessInstance instance, ActivityInstance actInstance,
                                    ActivityDefinition actDef, ProcessDefinition procDef) {}

    /**
     * 活动执行完成
     */
    default void onActivityCompleted(ProcessInstance instance, ActivityInstance actInstance,
                                      ActivityDefinition actDef, ProcessDefinition procDef) {}

    /**
     * 活动执行失败
     */
    default void onActivityFailed(ProcessInstance instance, ActivityInstance actInstance,
                                   ActivityDefinition actDef, ProcessDefinition procDef, String error) {}

    /**
     * ★ 活动暂停 — HUMAN/AGENT_EVENT/LLM_AGENT活动暂停等待外部输入时触发
     * 前端据此推送human_confirm确认框
     */
    default void onActivityPaused(ProcessInstance instance, ActivityInstance actInstance,
                                   ActivityDefinition actDef, ProcessDefinition procDef) {}

    /**
     * 活动路由完成（到达下一个活动）
     */
    default void onActivityRouted(ProcessInstance instance, ActivityInstance actInstance,
                                   ActivityDefinition actDef, ProcessDefinition procDef,
                                   String nextActivityId, String routeAction) {}

    /**
     * ★ 技能进度更新 — 文件读写进度、步骤进度等
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param skillId 技能ID
     * @param progressType 进度类型(file_read/file_write/step/compile)
     * @param progressData 进度数据（各类型格式不同）
     */
    default void onSkillProgress(String processInstId, String activityId, String skillId,
                                  String progressType, Map<String, Object> progressData) {}

    /**
     * ★ 产出物变更通知 — 文件创建/修改/删除
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param artifactType 产出物类型(cls/java/page/config/vfs)
     * @param artifactPath 产出物路径
     * @param action 操作类型(created/modified/deleted)
     * @param changeDetail 变更详情（行级操作记录）
     */
    default void onArtifactChanged(String processInstId, String activityId,
                                    String artifactType, String artifactPath,
                                    String action, Map<String, Object> changeDetail) {}

    /**
     * ★ 文件读取进度
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param filePath 文件路径
     * @param totalLines 总行数
     * @param currentLine 当前行数
     * @param status 状态(reading/completed/failed)
     */
    default void onFileReadProgress(String processInstId, String activityId,
                                     String filePath, int totalLines, int currentLine, String status) {}

    /**
     * ★ 文件写入变更
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param filePath 文件路径
     * @param operation 操作类型(write/delete/insert/replace)
     * @param lineNumber 行号
     * @param content 内容摘要
     * @param totalChanges 总变更数
     */
    default void onFileWriteChange(String processInstId, String activityId,
                                    String filePath, String operation,
                                    int lineNumber, String content, int totalChanges) {}

    /**
     * ★ 场景组协同动作（分享/委托）—— 2026-09-11。
     *
     * <p>设计口径（对齐需求③「以流程为协同载体、由流程监听器广播到 im」）：</p>
     * <ul>
     *   <li>分享/委托的业务链**不再直接写 im**，而是 fire 本事件；由监听器负责把记录同步到 im，
     *       im 仍是会话壳的唯一源。</li>
     *   <li>本方法不依赖 {@link ProcessInstance}（分享时未必有活跃实例），故以 convId/pid 显式承载。</li>
     * </ul>
     *
     * @param convId        会话 ID（im 壳定位键；为空则监听器跳过）
     * @param processInstId 流程实例 ID（可空；仅作记录）
     * @param action        动作（SHARE / DELEGATE_H2H / DELEGATE_H2A / DELEGATE_H2T …）
     * @param payload       明细（操作人、目标、角色、理由、场景组 ID 等）
     */
    default void onCollaborationAction(String convId, String processInstId, String action, Map<String, Object> payload) {}

    /**
     * ★ CRUD编排事件 — 附件解析/字段甄别/组件分流/CRUD审计等10种编排事件统一入口。
     *
     * <p>事件类型常量见 {@link FlowEventPublisher.CrudEventType}，包括：</p>
     * <ul>
     *   <li>PARSE_START / PARSE_DONE — 附件解析活动开始/完成</li>
     *   <li>DISCRIMINATE — 字段甄别完成</li>
     *   <li>CONFIRM_WAIT — 等待用户确认字段</li>
     *   <li>COMPONENT_ROUTE — 组件分流决策(Grid/Form)</li>
     *   <li>DESIGN_DONE — 四分离设计完成</li>
     *   <li>CONFIG_DONE — 配置生成完成</li>
     *   <li>AUDIT_RESULT — CRUD审计完成</li>
     *   <li>VALIDATE_RESULT — CRUD校验完成</li>
     *   <li>PROJECT_DONE — 项目集成完成</li>
     * </ul>
     *
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @param crudEventType CRUD事件类型(见FlowEventPublisher.CrudEventType常量)
     * @param eventData     事件数据(含fields/componentType/auditReport等)
     */
    default void onCrudEvent(String processInstId, String activityId,
                              String crudEventType, Map<String, Object> eventData) {}

    /**
     * ★ Phase B-2: 守卫升级事件 — HUMAN例外介入触发时通知监听器推送SSE。
     *
     * <p><b>触发场景：</b></p>
     * <ul>
     *   <li>BACKWARD重试次数超限（loop &gt; 3）</li>
     *   <li>全局BACKWARD次数超限（默认3次）</li>
     *   <li>无路由匹配 + noMatchPolicy=ESCALATE_HUMAN</li>
     *   <li>自活事件超时未触发（可选）</li>
     * </ul>
     *
     * <p><b>调用契约：</b>handleHumanEscalation设置instance.setStatus(PAUSED)后,
     * 通过本回调将intervention上下文推送给SSE监听器(emitGuardEvent仅推送到ContextEventBus,
     * SseEventPushListener无法感知,故需独立回调)。</p>
     *
     * @param instance            流程实例(已PAUSED, context含_interventionRequired/_exceptionContext等)
     * @param failedActDef        失败的活动定义
     * @param interventionActInst 合成的HUMAN EXCEPTION_INTERVENTION活动实例(状态PAUSED)
     * @param reasonCode          介入原因代码("backward_exhausted"/"global_backward_exceeded"/"no_route_matched")
     * @param message             人类可读消息(含全局回退次数统计)
     */
    default void onGuardEscalation(ProcessInstance instance, ActivityDefinition failedActDef,
                                    ActivityInstance interventionActInst, String reasonCode, String message) {}

    /**
     * ★★★ P1 分阶段架构(2026-07-30): 阶段事件
     */

    /** 阶段启动 — 阶段开始执行时触发 */
    default void onPhaseStarted(ProcessInstance instance, PhaseDefinition phase, ProcessDefinition procDef) {}

    /** 阶段暂停 — 阶段出口HUMAN触发时暂停 */
    default void onPhasePaused(ProcessInstance instance, PhaseDefinition phase,
                               ActivityInstance humanActInst, ProcessDefinition procDef) {}

    /** 阶段推进 — 当前阶段完成，推进到下一阶段 */
    default void onPhaseAdvanced(ProcessInstance instance, PhaseDefinition fromPhase,
                                  PhaseDefinition toPhase, ProcessDefinition procDef) {}

    /** 阶段回滚 — 阶段出口HUMAN被拒绝，回退到阶段入口 */
    default void onPhaseRolledBack(ProcessInstance instance, PhaseDefinition phase,
                                    String rollbackReason, ProcessDefinition procDef) {}

    /**
     * 获取监听器名称（用于日志和排序）
     */
    default String getName() { return this.getClass().getSimpleName(); }

    /**
     * 获取监听器优先级（数值越小越先执行）
     */
    default int getPriority() { return 100; }
}
