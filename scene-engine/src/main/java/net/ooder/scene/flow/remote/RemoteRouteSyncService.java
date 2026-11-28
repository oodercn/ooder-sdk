package net.ooder.scene.flow.remote;

import net.ooder.scene.flow.ActivityRouteResult;
import net.ooder.scene.flow.RouteToEngine;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.internal.RemotePersistenceDelegator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 远端路由同步服务 — 本地路由决策 → 远端 BPM {@code routeTo} 镜像的**唯一入口**。
 *
 * <p><b>职责边界：</b>只负责"本地已经决定要前进到哪个活动"之后的远端镜像，不做本地路由决策，
 * 不改本地活动状态；本地推进由 {@code RoutingService}/{@code SkillFlowEngine} 负责。</p>
 *
 * <p><b>为什么需要独立服务：</b>此前远端同步逻辑分散在 {@code ActivityDispatcher}（内联方法）与
 * {@code ResumeService}（私有方法），两条路径的"哪些动作算前向"判定与失败语义容易漂移。
 * 收敛到本服务后：</p>
 * <ul>
 *   <li>{@link #isForwardRouteAction(ActivityRouteResult)} — 前向动作白名单（唯一判定）；</li>
 *   <li>{@link #syncForwardRoute(ProcessInstance, ActivityDefinition, ActivityRouteResult, ProcessDefinition, String)}
 *       — 按路由结果自动判定并同步；</li>
 *   <li>{@link #syncForwardRoute(ProcessInstance, String, String, ProcessDefinition, String)}
 *       — 显式 from/to 同步（HUMAN 恢复、legacy 路径）。</li>
 * </ul>
 *
 * <p><b>语义：</b>远端 {@code routeTo} 会完成当前活动并生成目标活动实例（含 performerList 办理人）。
 * 远端不可用或同步失败**不阻断本地推进**，仅 ERROR 留痕（降级追踪原则）。</p>
 *
 * <p>★★ O2(2026-11-06) 语义收敛：远端 {@code routeTo} 返回 false 时**不再"本地继续"**。
 * 返回值必须向上传递，由调用方结合实例状态（{@code ProcessStatus.ERROR}）中断本地推进；
 * HUMAN 目标失败时 {@code RouteToEngine} 已把实例置为显式异常态。</p>
 *
 * <p>★ 2026-11-11（映射缺失降级 · 方案1）：远端**没有**源活动实例映射时不算路由失败 ——
 * {@code RouteToEngine} 记 WARN 并返回 true（仅本地推进），实例状态不变（不置 PAUSED/ERROR），
 * 与 HUMAN 目标的既有降级口径一致。</p>
 *
 * <p><b>线程安全：</b>每次同步新建 {@link RouteToEngine} 并只注入 {@link WorkflowBridge}，
 * 避免共享实例上的 {@code localDefinition} 可变状态在并发流程间串扰。</p>
 *
 * @author ooder
 * @since 2026-11-02
 */
@Component
public class RemoteRouteSyncService {

    private static final Logger log = LoggerFactory.getLogger(RemoteRouteSyncService.class);

    /** 远端 BPM 桥接（未装配时同步降级为 no-op）。 */
    @Autowired(required = false)
    private WorkflowBridge workflowBridge;

    /** ★ 2026-11-06（D-W20·a）：START 活动完成回写 BPM（远端映射/活动实例解析复用其逻辑）。 */
    @Autowired(required = false)
    private RemotePersistenceDelegator remotePersistenceDelegator;

    /** ★ O2-a(2026-11-06)：快照服务 —— HUMAN 目标 routeTo 失败时把 ERROR/lastError 落盘。 */
    @Autowired(required = false)
    private net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService snapshotService;

    /**
     * 是否为需要远端镜像的前向推进动作。
     *
     * <p>排除：ARCHIVE（由 completeProcessInst 链路负责）、HUMAN_CHOICE/EVENT_WAIT/NO_MATCH/WITHDRAWN
     * （无前向目标或分支终止）、RETURNED（BACKWARD 语义，远端 routeBack 待接线）、
     * PARALLEL_TRIGGER（事件分支独立激活）。</p>
     */
    public boolean isForwardRouteAction(ActivityRouteResult routeResult) {
        if (routeResult == null || routeResult.getAction() == null) {
            return false;
        }
        switch (routeResult.getAction()) {
            case AUTO_ADVANCE:
            case TASK_COMPLETE:
            case SPECIAL_SEND:
            case DELEGATED:
            case LLM_DISPATCH:
                return true;
            default:
                return false;
        }
    }

    /**
     * 按路由结果同步远端（自动判定前向动作）。
     *
     * @param pathTag 调用路径标签（日志定位用，如 {@code ActivityDispatcher} / {@code ResumeService}）
     * @return true=已同步成功；false=非前向动作、无目标或远端同步失败
     */
    public boolean syncForwardRoute(ProcessInstance instance, ActivityDefinition actDef,
                                    ActivityRouteResult routeResult, ProcessDefinition definition,
                                    String pathTag) {
        if (actDef == null || !isForwardRouteAction(routeResult)) {
            return false;
        }
        return syncForwardRoute(instance, actDef.getActivityId(),
                routeResult.getNextActivityId(), definition, pathTag);
    }

    /**
     * 显式 from → to 同步远端（调用方自行保证是前向语义，如 HUMAN 恢复 / legacy 路径）。
     *
     * @return true=已同步成功；false=入参缺失、远端不可用或同步失败
     */
    public boolean syncForwardRoute(ProcessInstance instance, String fromActivityId,
                                    String toActivityId, ProcessDefinition definition,
                                    String pathTag) {
        if (instance == null || workflowBridge == null
                || fromActivityId == null || fromActivityId.isEmpty()
                || toActivityId == null || toActivityId.isEmpty()) {
            log.debug("[RemoteRouteSync] 跳过远端routeTo同步{}: 入参缺失或bridge未装配, instance={}, from={}, to={}",
                    pathTag, instance != null ? instance.getInstanceId() : null, fromActivityId, toActivityId);
            return false;
        }
        boolean success = false;
        try {
            // 每次新建：RouteToEngine.localDefinition 为可变字段，共享实例会在并发流程间串扰。
            RouteToEngine engine = new RouteToEngine();
            engine.setWorkflowBridge(workflowBridge);
            engine.setSnapshotService(snapshotService);
            success = engine.executeRouteTo(instance, fromActivityId, toActivityId, definition);
            if (success) {
                if (engine.isLastRouteDegraded()) {
                    // ★ 2026-11-11（映射缺失降级 · 方案1）：远端没有该活动的实例映射时**仅本地推进**，
                    //   实例保持原状态（不置 PAUSED/ERROR）。这不是失败，故记 WARN 而非 INFO success。
                    log.warn("[RemoteRouteSync] 远端routeTo未同步(映射缺失,仅本地推进){}: instance={}, from={}, to={}, 实例状态={}",
                            pathTag, instance.getInstanceId(), fromActivityId, toActivityId, instance.getStatus());
                } else {
                    log.info("[RemoteRouteSync] 远端routeTo同步{}: from={}, to={}, success=true",
                            pathTag, fromActivityId, toActivityId);
                }
            } else {
                // ★ O2(2026-11-06)：失败必须显式留痕并**向上返回**，调用方据此中断本地推进；
                //   不再出现"(本地继续)"语义。HUMAN 目标失败时实例已被 RouteToEngine 置 ERROR。
                log.error("[RemoteRouteSync] 远端routeTo同步失败{}: instance={}, from={}, to={}, 实例状态={}, lastError={}",
                        pathTag, instance.getInstanceId(), fromActivityId, toActivityId,
                        instance.getStatus(), instance.getLastError());
            }
        } catch (Exception e) {
            // ★ O2(2026-11-06)：异常同样必须上报（返回 false），由调用方决定是否中断。
            log.error("[RemoteRouteSync] 远端routeTo同步失败{}(异常): instance={}, from={}, to={}, error={}",
                    pathTag, instance.getInstanceId(), fromActivityId, toActivityId, e.getMessage(), e);
        } finally {
            // ★★★ 2026-11-06（D-W20·a）：**离开 START 时回写 BPM 侧活动完成**。
            //   远端 routeTo 正常时会顺带完成源活动（此时回写为幂等 no-op）；映射缺失/路由失败时
            //   BPM `__START` 会长期 PENDING，被 BpmTodoSyncListener 反复镜像成待办。
            completeStartActivityOnRemote(instance, fromActivityId, definition, pathTag);
        }
        return success;
    }

    /**
     * ★★★ 2026-11-06（D-W20·a）：若 {@code fromActivityId} 是 START 边界节点，则确保远端该活动为终态。
     *
     * <p>仅对 START 生效 —— 中间活动若远端路由失败**不能**在此完成，否则远端会出现
     * "活动已完成但流程没有下一个活动"的空转实例。</p>
     */
    private void completeStartActivityOnRemote(ProcessInstance instance, String fromActivityId,
                                               ProcessDefinition definition, String pathTag) {
        if (remotePersistenceDelegator == null) {
            return;
        }
        try {
            if (!isStartActivity(definition, fromActivityId)) {
                return;
            }
            boolean ok = remotePersistenceDelegator.completeRemoteActivityIfActive(instance, fromActivityId, definition);
            log.info("[RemoteRouteSync] ★ D-W20 START 远端完成回写{}: instance={}, activity={}, ok={}",
                    pathTag, instance.getInstanceId(), fromActivityId, ok);
        } catch (Exception e) {
            // 回写失败不阻断本地推进，但必须留痕（completeRemoteActivityIfActive 内部已 ERROR）。
            log.error("[RemoteRouteSync] ★ D-W20 START 远端完成回写异常{}: instance={}, activity={}, err={}",
                    pathTag, instance.getInstanceId(), fromActivityId, e.getMessage(), e);
        }
    }

    /** START 判定：优先按定义类型；定义不可用时按活动 ID 末段（START / ACTIVITY_START）兜底。 */
    private boolean isStartActivity(ProcessDefinition definition, String activityId) {
        if (activityId == null || activityId.isEmpty()) {
            return false;
        }
        if (definition != null) {
            try {
                Optional<ActivityDefinition> opt = definition.findActivity(activityId);
                if (opt.isPresent() && opt.get().getType() == net.ooder.bpm.metadata.enums.ActivityType.START) {
                    return true;
                }
            } catch (Exception ignore) {
                // 定义查询失败 → 走 ID 兜底
            }
        }
        String local = activityId.contains("__")
                ? activityId.substring(activityId.lastIndexOf("__") + 2) : activityId;
        if ("START".equalsIgnoreCase(local) || "ACTIVITY_START".equalsIgnoreCase(local)) {
            return true;
        }
        // ★ 2026-11-11（A 方案·消除技术债）：skill-flow（如 module-build）**没有显式 START 节点**，
        //   首个活动就是 HUMAN 门（`module-build__form_mode_select`）。它在远端由 newProcess 创建，
        //   离开它时必须回写完成 —— 否则远端该活动长期 PENDING：
        //   ① 被 BpmTodoSyncListener 反复镜像成待办；
        //   ② 收口时 checkOpenHumanActivities 命中 `activityDefIds=[module-build__form_mode_select]`
        //      而报 O2 拒绝收口（随后靠异步补收口兜底）。
        //   判定口径：定义里**没有 START 类型**时，把「首个非 END 活动」视作起始活动（兼容带前缀的运行期 ID）。
        if (definition != null) {
            try {
                java.util.List<ActivityDefinition> acts = definition.getAllActivities();
                if (acts != null && !acts.isEmpty()) {
                    boolean hasStart = false;
                    ActivityDefinition first = null;
                    for (ActivityDefinition a : acts) {
                        if (a == null) continue;
                        if (a.getType() == net.ooder.bpm.metadata.enums.ActivityType.START) {
                            hasStart = true;
                            break;
                        }
                        if (first == null && a.getType() != net.ooder.bpm.metadata.enums.ActivityType.END) {
                            first = a;
                        }
                    }
                    if (!hasStart && first != null) {
                        String firstId = first.getActivityId();
                        if (activityId.equals(firstId) || activityId.endsWith("__" + firstId)) {
                            return true;
                        }
                    }
                }
            } catch (Exception ignore) {
                // 定义查询失败 → 保持原有兜底口径
            }
        }
        return false;
    }
}
