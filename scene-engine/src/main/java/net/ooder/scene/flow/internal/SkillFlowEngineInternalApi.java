package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.LlmAgentDelegate;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;

import java.util.Collection;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * SkillFlowEngine 内部回调 API — 阶段5/6重构(2026-07-25) 引入。
 *
 * <p><b>目的</b>：打破 {@code ResumeService} / {@code ActivityDispatcher} / {@code RoutingService}
 * 对 {@link SkillFlowEngine} 主类的反向依赖。这些抽取出的服务需要回调 SkillFlowEngine 中
 * 仍保留的核心执行方法（如 {@code executeActivity}、{@code continueExecution}、
 * {@code handleRouteResult}），直接 @Autowired SkillFlowEngine 会形成循环依赖。</p>
 *
 * <p><b>设计契约</b>：</p>
 * <ul>
 *   <li>SkillFlowEngine 实现此接口（package-private，不暴露给外部模块）。</li>
 *   <li>抽取出的服务通过 @Autowired 此接口获得回调句柄，Spring 注入 SkillFlowEngine 实例。</li>
 *   <li>接口仅包含"被抽取服务回调的核心方法"，不包含 FlowExecutionEngine 公共契约方法。</li>
 *   <li>所有方法签名与 SkillFlowEngine 中的同名 private/package 方法完全一致。</li>
 * </ul>
 *
 * <p><b>循环依赖处理</b>：Spring 通过字段注入（setter injection 语义）可解析
 * SkillFlowEngine → ResumeService → SkillFlowEngineInternalApi(SkillFlowEngine) 的循环，
 * 但建议配合 {@code @Lazy} 使用以避免启动期解析失败。</p>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 * @see ResumeService
 * @see ActivityDispatcher
 * @see RoutingService
 */
public interface SkillFlowEngineInternalApi {

    /**
     * 执行活动 — 核心派发入口，被 ResumeService.resumeActivity 回调。
     *
     * @param instance    流程实例
     * @param actInstance 活动实例
     * @param actDef      活动定义
     */
    void executeActivity(ProcessInstance instance, ActivityInstance actInstance, ActivityDefinition actDef);

    /**
     * 继续执行流程 — 从当前活动推进到下一个活动，被 ResumeService 回调。
     *
     * @param instance      流程实例
     * @param definition    流程定义
     * @param activityQueue 活动队列
     */
    void continueExecution(ProcessInstance instance, ProcessDefinition definition, Deque<String> activityQueue);

    /**
     * 处理路由结果 — 根据路由决策推进后续流程，被 RoutingService.handleRouteResult 回调。
     *
     * @param instance     流程实例
     * @param actDef       当前活动定义
     * @param actInstance  当前活动实例
     * @param routeResult  路由结果（包含下一活动 ID 等）
     */
    void handleRouteResult(ProcessInstance instance, ActivityDefinition actDef,
                           ActivityInstance actInstance,
                           net.ooder.scene.flow.ActivityRouteResult routeResult);

    /**
     * 写入执行摘要 — 被 ResumeService 在活动恢复完成后回调。
     *
     * @param instance    流程实例
     * @param actInstance 活动实例
     * @param actDef      活动定义
     * @param status      活动结束状态
     * @param summary     摘要文本
     */
    void writeExecutionSummary(ProcessInstance instance, ActivityInstance actInstance,
                               ActivityDefinition actDef, String status, String summary);

    /**
     * ★ 2026-11-15（收尾链优化）：**快速摘要 + 异步补全**（默认委托同步实现，保持兼容）。
     *
     * <p>活动主链（ActivityDispatcher 的 COMPLETED 分支）用它：骨架同步落库保证 HISTORY 立即可读，
     * VFS 读/补全放到后台线程，避免活动收尾白等数十秒。</p>
     */
    default void writeExecutionSummaryAsync(ProcessInstance instance, ActivityInstance actInstance,
                                            ActivityDefinition actDef, String status, String summary) {
        writeExecutionSummary(instance, actInstance, actDef, status, summary);
    }

    /**
     * 查找活动实例 — 被 ResumeService/ActivityDispatcher 回调，查找指定流程实例中的活动实例。
     *
     * @param instance   流程实例
     * @param activityId 活动 ID
     * @return 活动实例；未找到返回 null
     */
    ActivityInstance findActivityInstance(ProcessInstance instance, String activityId);

    /**
     * 获取流程定义 — 被各服务回调，从 definitions Map 中查找。
     *
     * @param definitionId 流程定义 ID
     * @return 流程定义；未找到返回 null
     */
    ProcessDefinition getDefinition(String definitionId);

    /**
     * 获取流程实例 — 被各服务回调，从 instances Map 中查找。
     *
     * @param instanceId 流程实例 ID
     * @return 流程实例；未找到返回 null
     */
    ProcessInstance getProcessInstance(String instanceId);

    /**
     * ★★★ B5（2026-09-13）：注册（回填）流程实例到引擎运行实例表。
     *
     * <p><b>用途</b>：审计 B5 指出恢复路径"仅认内存"——实例不在内存即 {@code return false}，
     * 持久化快照从不回填。再水化（{@code ProcessInstanceSnapshotService.rehydrate}）出实例后，
     * 需要这一入口把它**显式**放回引擎，恢复流程才能继续。</p>
     *
     * <p><b>只读用途约束</b>：默认实现返回 {@code false}（不注册），
     * 即"没有显式实现就绝不静默接管"；{@code SkillFlowEngine} 覆盖为真实注册。</p>
     *
     * @param instance 再水化出的流程实例
     * @return true=已注册；false=未注册（调用方不得假设已接管）
     */
    default boolean registerProcessInstance(ProcessInstance instance) {
        return false;
    }

    /**
     * 获取所有流程实例 — 阶段7重构(2026-07-25) 引入，被 BpmWebQueryService 回调。
     *
     * <p>用于待办/已办/全量实例查询等需要遍历所有运行中实例的场景。</p>
     *
     * <p><b>TODO(phase7-wiring)</b>：SkillFlowEngine 需在后续接线步骤中覆盖此方法，
     * 返回 {@code instances.values()}。当前为 default 实现，抛出
     * UnsupportedOperationException — 本阶段不修改 SkillFlowEngine.java，
     * BpmWebQueryService 尚未被 SkillFlowEngine 委托调用，故此方法在接线前不会被触发。</p>
     *
     * @return 所有流程实例的集合
     */
    default Collection<ProcessInstance> getAllInstances() {
        throw new UnsupportedOperationException(
            "TODO(phase7-wiring): SkillFlowEngine must override getAllInstances() to return instances.values()");
    }

    /**
     * 路由到下一活动 — 被 ResumeService.resumeActivity 在 legacy 路径（/confirm 正常确认）回调。
     *
     * <p>根据当前活动的 SplitMode（XOR_SPLIT/AND_SPLIT/COMPLEX_SPLIT）匹配出边条件并推进后续活动。
     * 返回 true 表示流程已归档（发现虚拟结束节点），调用方应停止后续推进。</p>
     *
     * @param instance      流程实例
     * @param definition    流程定义
     * @param actDef        当前活动定义
     * @param actInstance   当前活动实例
     * @param activityQueue 活动队列（方法内会向其添加后续活动）
     * @return true=流程已归档；false=未归档，调用方应继续 continueExecution
     */
    boolean routeToNext(ProcessInstance instance, ProcessDefinition definition,
                        ActivityDefinition actDef, ActivityInstance actInstance,
                        Deque<String> activityQueue);

    /**
     * 发射 HUMAN_CONFIRM_REQUIRED 事件 — 被 HumanEscalationService 回调，
     * 委托给 {@link SseEventEmitter#emitHumanConfirmRequiredEvent}。
     *
     * @param instance    流程实例
     * @param actInstance  活动实例
     * @param actDef      活动定义
     * @param humanMode   人工模式
     */
    void emitHumanConfirmRequiredEvent(ProcessInstance instance, ActivityInstance actInstance,
                                       ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode);

    /**
     * ★★★ HUMAN自动放行事件 (2026-07-29) — 当config.autoPass=true时，
     * HUMAN节点不暂停流程，直接发射此事件通知前端节点已自动通过。
     *
     * @param instance    流程实例
     * @param actInstance  活动实例
     * @param actDef      活动定义
     * @param humanMode   人工模式
     */
    void emitHumanAutoPassedEvent(ProcessInstance instance, ActivityInstance actInstance,
                                   ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode);

    /**
     * 发射守卫事件 — 被 GuardService 回调，委托给 {@link SseEventEmitter#emitGuardEvent}。
     *
     * @param instance   流程实例
     * @param eventType  事件类型
     * @param message    事件消息
     */
    void emitGuardEvent(ProcessInstance instance, String eventType, String message);

    /**
     * 发射流程事件 — 被各服务回调，委托给 {@link SseEventEmitter#publishFlowEvent}。
     *
     * @param eventType 事件类型
     * @param data      事件数据
     */
    void publishFlowEvent(String eventType, Map<String, Object> data);

    /**
     * 发射 Agent-Event — 被各服务回调，委托给 {@link SseEventEmitter#publishEvent}。
     *
     * @param processInstId 流程实例 ID
     * @param eventType     事件类型
     * @param eventData     事件数据
     */
    void publishEvent(String processInstId, String eventType, Map<String, Object> eventData);

    /**
     * ★★★ Loop修复 (2026-07-27): 获取活动执行器 — 被 ActivityDispatcher.executeSkillsTask 回调。
     *
     * <p><b>根因</b>：阶段6重构(2026-07-25) 将 executeSkillsTask 从 SkillFlowEngine 迁移到
     * ActivityDispatcher，但 ActivityDispatcher 创建了自己的 activityExecutors map（空的），
     * 而 NlpSkillRegistry 仍然通过 SkillFlowEngine.registerActivityExecutor 注册到
     * SkillFlowEngine.activityExecutors。导致所有 NLP 技能（如 ee_module_info_extract）
     * 执行时 "No executor registered"，moduleName/caption/fields 无法被提取，
     * 最终 nlp_build_component 返回 saved=false、className=null。</p>
     *
     * <p><b>修复</b>：ActivityDispatcher 通过此方法从 SkillFlowEngine.activityExecutors
     * 获取执行器，而非使用自己的空 map。</p>
     *
     * @param skillId 技能 ID
     * @return 活动执行器；未找到返回 null
     */
    net.ooder.scene.flow.SkillFlowEngine.ActivityExecutor getActivityExecutor(String skillId);

    /**
     * 启动流程执行 — 被 ActivityDispatcher.executeSubProcessActivity 回调。
     *
     * <p>★ P0 修复(2026-07-26): 将此方法从 FlowExecutionEngine 提升到 SkillFlowEngineInternalApi，
     * 避免 Spring JDK 代理仅实现 SkillFlowEngineInternalApi 时 (FlowExecutionEngine) 强转失败
     * 导致 ClassCastException: com.sun.proxy.$Proxy cannot be cast to FlowExecutionEngine</p>
     *
     * @param flowDefinitionId 流程定义ID
     * @param context 执行上下文参数
     * @return 执行ID的 CompletableFuture
     */
    CompletableFuture<String> startExecution(String flowDefinitionId, Map<String, Object> context);

    /**
     * 启动子流程 — 被 LlmAgentDelegateImpl 回调。
     *
     * <p>★ P0 修复(2026-07-26): 将此方法提升到 SkillFlowEngineInternalApi，
     * 避免 (SkillFlowEngine) engineCallback 强转失败</p>
     *
     * @param subProcessDefId 子流程定义ID
     * @param inputContext 输入上下文
     * @param parentInstanceId 父流程实例ID
     * @return 子流程执行结果
     */
    LlmAgentDelegate.SubProcessResult startSubProcess(String subProcessDefId,
                                                       Map<String, Object> inputContext,
                                                       String parentInstanceId);
}
