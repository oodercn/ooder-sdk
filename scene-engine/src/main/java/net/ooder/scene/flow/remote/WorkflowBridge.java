package net.ooder.scene.flow.remote;

import net.ooder.scene.flow.ActivityRouteResult;
import net.ooder.scene.flow.dto.WorklistItem;
import net.ooder.bpm.client.ProcessInst;

import java.util.List;
import java.util.Map;

/**
 * 轻量级Workflow桥接接口 — scene-engine层与BPM实现的解耦契约
 *
 * <p><b>架构声明（ARCH-003）：</b></p>
 * <blockquote>
 * scene-engine仅依赖本接口，不引用任何ooder-bpm-web类型（WorkflowClientService等）。<br>
 * 实现类由ooder-pro模块提供（RemoteWorkflowBridge），通过Spring @Autowired注入。<br>
 * <b>scene-engine的pom.xml禁止添加ooder-bpm-web依赖。</b>
 * </blockquote>
 *
 * <p><b>分层路径：</b></p>
 * <pre>
 * scene-engine:
 *   RouteToEngine / SkillFlowEngine → WorkflowBridge（接口） → [Spring注入]
 *
 * ooder-pro:
 *   RemoteWorkflowBridge implements WorkflowBridge → WorkflowClientService → CtWorkflowClientServiceImpl → AIServer
 *   StudioBpmClientProvider → @PostConstruct → remoteWorkflowBridge.setWorkflowClient(client)
 * </pre>
 *
 * <p><b>方法分类：</b></p>
 * <ul>
 *   <li>健康检查: checkHealth / isRemoteAvailable</li>
 *   <li>查询操作: getTodoList / getDoneList / getAllProcessInstances</li>
 *   <li>流程操作: newProcess / routeTo / routeBack / completeProcessInst</li>
 *   <li>定义注册: registerProcessDef</li>
 *   <li>路由查询: getNextRoutes</li>
 *   <li>VFS操作: vfsSave</li>
 * </ul>
 *
 * <p><b>2026-08-07 重构（Phase 2B）：</b>移除中间层 {@code RouteResult} DTO，
 * 方法返回直接实体类型或 boolean，消除中间转换层。{@code getNextRoutes} 返回
 * 类型化 {@link ActivityRouteResult.RouteOption} 列表，替代 {@code List<Map<String, Object>>}。</p>
 */
public interface WorkflowBridge {

    // ===== 健康检查 =====

    /**
     * 健康检查 — 检测BPM服务是否可用
     */
    boolean checkHealth();

    /**
     * 远程BPM服务是否可用
     */
    boolean isRemoteAvailable();

    // ===== 查询接口 =====

    /**
     * 获取待办列表
     */
    List<WorklistItem> getTodoList(String userId);

    /**
     * 获取已办列表
     */
    List<WorklistItem> getDoneList(String processInstId);

    /**
     * 获取所有流程实例
     */
    List<WorklistItem> getAllProcessInstances();

    // ===== 流程操作接口 =====

    /**
     * 创建流程实例
     *
     * @return 远程流程实例ID，失败返回 null
     */
    ProcessInst newProcess(String processDefId, String processInstName, String userId);

    /**
     * 路由到指定活动
     *
     * @return true=路由成功，false=路由失败
     */
    boolean routeTo(String activityInstId, String targetActivityDefId, String userId);

    /**
     * 路由到指定活动并指定下一办理人 — 多机多人协同方案扩展
     *
     * <p>与 {@link #routeTo} 的区别：本方法支持显式指定下一办理人，
     * 用于协同场景（如会签完成后路由到下一节点时指定办理人）。</p>
     *
     * <p>默认实现回退到 {@link #routeTo}（忽略 assigneeUserId），保证向后兼容。
     * RemoteWorkflowBridge 应覆盖此方法以支持办理人传递。</p>
     *
     * @param activityInstId      当前活动实例ID
     * @param targetActivityDefId 目标活动定义ID
     * @param userId              当前用户ID（用于权限检查）
     * @param assigneeUserId      下一办理人ID（USER/AGENT/LLM/REMOTE_MACHINE 的标识）
     * @return true=路由成功，false=路由失败
     */
    default boolean routeToWithAssignee(String activityInstId,
                                        String targetActivityDefId,
                                        String userId,
                                        String assigneeUserId) {
        return routeTo(activityInstId, targetActivityDefId, userId);
    }

    /**
     * ★ E 批（2026-11-06）：逐个解析办理人 ID —— 后续路由创建活动时"一次写对"全部办理人。
     *
     * <p>口径（用户定）：配置里有几个照写几个，保真、不静默过滤；逐个解析，
     * 解析不了的由实现层打 WARN 并列出 id；**一个都解析不了返回空列表**，
     * 调用方据此整条活动不创建并报 ERROR。</p>
     *
     * <p>默认实现原样返回（不做人员表校验），保证未覆盖该方法的桥接实现行为不变。</p>
     *
     * @param ids 配置中的办理人 ID 列表（保序、可含不可解析项）
     * @return 可解析的办理人 ID 列表（保序）；空列表表示全部解析失败
     */
    default List<String> resolvePersons(List<String> ids) {
        return ids;
    }

    /**
     * ★ E 批（2026-11-06）：路由到指定活动并写入**全部**办理人（创建时一次写对）。
     *
     * <p>与 {@link #routeToWithAssignee} 的区别：多办理人不再被截断为第一个，
     * 全部写入远端活动的办理人行。默认实现回退到单办理人版本（取首个）。</p>
     *
     * @param activityInstId      当前活动实例ID
     * @param targetActivityDefId 目标活动定义ID
     * @param userId              当前用户ID
     * @param assignees           已解析的办理人 ID 列表（非空）
     * @return true=路由成功，false=路由失败
     */
    default boolean routeToWithAssignees(String activityInstId,
                                         String targetActivityDefId,
                                         String userId,
                                         List<String> assignees) {
        if (assignees == null || assignees.isEmpty()) {
            return routeTo(activityInstId, targetActivityDefId, userId);
        }
        return routeToWithAssignee(activityInstId, targetActivityDefId, userId, assignees.get(0));
    }

    /**
     * ★ 路由到指定活动（带类型信息）— ARCH-004 显式跨层映射
     *
     * <p>与 {@link #routeTo} 的区别：本方法携带 {@code activityType} 和 {@code taskMode}，
     * 让 BPM 实现层无需反向查询 ActivityDef 即可知晓目标活动的执行语义，
     * 配合 {@code net.ooder.scene.flow.mapping.ActivityTypeMapper} 完成显式映射。</p>
     *
     * <p>默认实现回退到 {@link #routeTo}（忽略类型信息），保证向后兼容。
     * RemoteWorkflowBridge 应覆盖此方法以支持类型传递。</p>
     *
     * @param activityInstId      当前活动实例ID
     * @param targetActivityDefId 目标活动定义ID
     * @param userId              当前用户ID（用于权限检查）
     * @param activityType        scene-engine ActivityType 字符串（TASK/LLM_AGENT/HUMAN/...）
     * @param taskMode            TASK 子模式字符串（SKILLS/SCENE_GROUP/SERVICE/SCRIPT），非 TASK 时传 null
     * @return true=路由成功，false=路由失败
     */
    default boolean routeToWithType(String activityInstId,
                                    String targetActivityDefId,
                                    String userId,
                                    String activityType,
                                    String taskMode) {
        return routeTo(activityInstId, targetActivityDefId, userId);
    }

    /**
     * ★ 2026-10-10（A2A 审计任务 T5）：带委托目标 agentId 的路由重载。
     *
     * <p>与 5 参重载的区别：额外携带活动级委托目标 {@code agentId}，供
     * {@code RouteToEngine.executeRouteTo} 在目标活动声明了
     * {@code delegationTargetAgentId} 时透传（实现层注入 {@code RightCtx.AGENT_ID}，
     * 打通 BPM routeTo 的活动级跨节点委托通道）。</p>
     *
     * <p><b>向后兼容</b>：默认实现忽略 {@code agentId}，回退到 5 参版本——
     * 未覆盖该方法的路由桥行为完全不变。{@code RemoteWorkflowBridge} 已覆盖此重载以注入 AGENT_ID。</p>
     *
     * @param agentId 委托目标执行体 ID；为空/未声明时语义等同 5 参重载
     * @return true=路由成功，false=路由失败
     */
    default boolean routeToWithType(String activityInstId,
                                    String targetActivityDefId,
                                    String userId,
                                    String activityType,
                                    String taskMode,
                                    String agentId) {
        return routeToWithType(activityInstId, targetActivityDefId, userId, activityType, taskMode);
    }

    /**
     * 回退到历史活动
     *
     * @return true=回退成功，false=回退失败
     */
    boolean routeBack(String fromActivityInstId, String toActivityInstHistoryId, String userId);

    /**
     * 收回(仅 HUMAN WITHDRAW 同步) — C3 对齐(2026-09-06)。
     *
     * <p>镜像 HUMAN 收回动作到远端引擎（BPM takeBack：删 RT_ACTIVITY_PERSON 行、恢复上一步办理）。
     * 默认实现返回 false（实现层可选支持），RemoteWorkflowBridge 覆盖。</p>
     *
     * @param activityInstId 目标活动实例ID(远端行主键，须 HUMAN 活动)
     * @param userId         当前用户ID
     * @return true=收回成功，false=失败/不支持
     */
    default boolean takeBack(String activityInstId, String userId) {
        return false;
    }

    /**
     * 退回上一历史(仅 HUMAN RETURN 无显式目标同步) — C3 对齐(2026-09-06)。
     *
     * <p>镜像 HUMAN 退回动作到远端引擎：取可退回历史列表首条作为 toHistoryId 后 routeBack。
     * 默认实现返回 false（实现层可选支持），RemoteWorkflowBridge 覆盖。</p>
     *
     * @param activityInstId 目标活动实例ID(远端行主键)
     * @param userId         当前用户ID
     * @return true=退回成功，false=失败/无历史/不支持
     */
    default boolean routeBackToPrevious(String activityInstId, String userId) {
        return false;
    }

    /**
     * ★ M3 活动级委托(2026-09-08): 委托转办（仅变更办理人，不改流程位置）。
     *
     * <p>镜像 HUMAN DELEGATE_H2H 到远端引擎（BPM transferActivity：重建 RT_ACTIVITY_PERSON 办理人行）。
     * 与 routeTo 语义互补：routeTo 移动流程位置，本方法只换"谁来办"。
     * 默认实现返回 false（实现层可选支持），RemoteWorkflowBridge 覆盖。</p>
     *
     * @param activityInstId 活动实例ID(远端行主键，须 HUMAN 活动)
     * @param performer      受托办理人 userId
     * @param userId         当前操作人(委托发起人)
     * @return true=转办成功，false=失败/不支持
     */
    default boolean transferActivity(String activityInstId, String performer, String userId) {
        return false;
    }

    /**
     * 完成流程实例
     *
     * @return true=完成成功，false=完成失败
     */
    boolean completeProcessInst(String processInstId);

    /**
     * ★★★ 2026-11-06（D-W20）：完成**单个远端活动实例**（不回退路由）。
     *
     * <p><b>为什么需要</b>：本地引擎离开 START 时只把**本地**活动置 COMPLETED，
     * BPM 侧 `__START` 活动实例仍停在 PENDING ⇒ {@code BpmTodoSyncListener} 按 BPM 活动列表
     * 重镜像出 START 待办（实测取消后 4 分钟内重生 5 例）。远端 `routeTo` 正常时会顺带完成
     * 源活动，但映射缺失/路由失败时源活动会长期滞留，必须有一条**显式完成单活动**的通道。</p>
     *
     * <p>默认实现返回 false（实现层可选支持），{@code RemoteWorkflowBridge} 覆盖为
     * {@code WorkflowClientService.endTask}。</p>
     *
     * @param activityInstId 远端活动实例 ID
     * @param userId         操作人（权限上下文）
     * @return true=已完成（或本就终态）；false=失败/不支持
     */
    default boolean completeActivity(String activityInstId, String userId) {
        return false;
    }

    /**
     * ★★★ 2026-11-06（D-W20）：查询远端活动实例状态码（用于"是否仍需回写完成"的判定）。
     *
     * @param activityInstId 远端活动实例 ID
     * @return 状态码（PENDING/RUNNING/COMPLETED/...）；实例不存在（已入历史）/失败返回 null
     */
    default String getActivityInstState(String activityInstId) {
        return null;
    }

    // ===== 定义注册 =====

    /**
     * 注册流程定义到远程BPM
     */
    boolean registerProcessDef(Map<String, Object> processDefData);

    // ===== 路由查询 =====

    /**
     * 获取候选路由（定义级，仅展示/审计；可执行性由本地决策）
     *
     * <p>★ 2026-09-06 契约修正（getNextRoutes-audit §7）：本接口<b>不承担"远程条件决策"</b>。
     * 路由条件求值由本地（scene 真实上下文）完成；远程仅按活动实例返回定义级候选
     * （无条件路由可执行，有条件路由仅作展示），供 HUMAN 选择面板/审计使用。</p>
     *
     * @param activityInstId 远端活动实例ID（无远端映射时传 null → 返回空，走本地决策）
     * @param processDefId   流程定义ID
     * @param activityDefId  当前活动定义ID
     * @param userId         当前用户ID（权限上下文；引擎侧当前无消费，保留契约）
     * @return 类型化路由选项列表，失败/不可得返回空列表
     */
    List<ActivityRouteResult.RouteOption> getNextRoutes(String activityInstId, String processDefId,
                                                        String activityDefId, String userId);

    /**
     * 查询远端活动实例ID — 按流程实例 + 活动定义获取当前活动实例（2.5 断链修复）。
     *
     * <p>★ 2026-09-06：用于登记本地→远端活动映射（起始活动/routeTo 新活动），
     * 使中间活动级远端 routeTo 可执行（此前 localToRemoteActInstId 全仓无写点，
     * 活动级远端路由被静默跳过或本地 ID 冒充远端实例 ID）。</p>
     *
     * @param processInstId 远端流程实例ID
     * @param activityDefId 活动定义ID（本地活动 ID = 远端 activityDefId，定义已注册）
     * @param userId        当前用户ID（权限上下文）
     * @return 远端活动实例ID；未命中/失败返回 null
     */
    String getRemoteActivityInstId(String processInstId, String activityDefId, String userId);

    // ===== 实例查询（#16 存在性探测） =====

    /**
     * ★★★ #16（2026-09-13）：查询**远端流程实例状态** —— 实例级存在性探测。
     *
     * <p><b>为什么需要</b>：重启后 {@code localToRemoteInstId} 内存映射丢失，恢复映射需要先确认
     * "远端是否已知该实例"。此前唯一手段是 {@link #getRemoteActivityInstId}（活动级），
     * 但它要求远端存在**该活动的实例**且当前用户有参与权限 —— 实测对"远端已建实例、
     * 但活动级镜像未路由"的流程恒为 null → 假阴性 → 误判"远端未知"。</p>
     *
     * <p>本方法走 {@code workflowClient.getProcessInst(pid)}（引擎侧仅 checkLogined + 主键
     * loadByKey，无用户级权限过滤），是**实例级、无权限敏感**的存在性证据。</p>
     *
     * @param processInstId 远端流程实例 ID（与本地实例 id 同体）
     * @return 状态码字符串（如 running/suspended/completed/notRunning）；未知/失败返回 null
     */
    default String getProcessInstState(String processInstId) {
        return null;
    }

    /**
     * ★ O2(2026-11-06)：最近一次远端 {@code routeTo} 的**失败明细**（mainCode/errorCode、subCode、message）。
     *
     * <p><b>为什么需要</b>：{@code routeTo*} 只返回 boolean，引擎返回码与异常文本全部留在实现层，
     * 调用方（{@code RouteToEngine}）无法把真实原因写进错误日志 ⇒ 排障只能靠猜。本方法为
     * **只读诊断**查询，语义为"同一线程上紧随 {@code routeTo*} 调用读取"；未失败/实现层未提供返回 null。</p>
     *
     * @return 失败明细文本；无失败明细或实现层未提供返回 null
     */
    default String getLastRouteFailureDetail() {
        return null;
    }

    /**
     * ★ O2(2026-11-06)：查询远端流程实例下**仍未完成**的活动定义 ID 列表（只读）。
     *
     * <p>口径：远端活动实例状态 ∉ {COMPLETED, ARCHIVED}（且非 CANCELLED/SKIPPED/WITHDRAWN/RETURNED/FAILED
     * 这类不再办理的终态）即视为"未完成活动仍在"。供归档收口前的护栏使用。</p>
     *
     * @param processInstId 远端流程实例 ID
     * @return 未完成活动定义 ID 列表（去重、保序）；<b>无法查询/实现层不支持返回 null</b>，调用方据此降级
     */
    default java.util.List<String> listUnfinishedActivityDefIds(String processInstId) {
        return null;
    }

    // ===== VFS操作 =====

    /**
     * VFS保存上下文数据
     *
     * @return true=保存成功，false=保存失败
     */
    boolean vfsSave(String processInstId, String activityDefId, Map<String, Object> contextData);
}