package net.ooder.bpm.client.ct;

import net.ooder.annotation.RouteToType;
import net.ooder.bpm.client.*;
import net.ooder.bpm.engine.BPMException;
import net.ooder.bpm.metadata.enums.right.RightCtx;
import net.ooder.common.ReturnType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 工作流引擎 — 流程状态生命周期核心，统一发布生命周期事件。
 *
 * <p><b>架构定位（ARCH-005）：</b></p>
 * <blockquote>
 * 替代原 {@code CtWorkflowClientServiceImpl} 中 {@code cacheManager.routeTo()} 越权承担流程状态流转的问题。<br>
 * 本类是流程状态的<b>唯一入口</b>，负责：<br>
 *   1. 流程状态流转（委托 {@link CtBPMCacheManager} 持久化）<br>
 *   2. 发布 {@link LifecycleEvent} 到 {@link LifecycleEventBus}（各引擎订阅）<br>
 * <b>禁止任何其他类直接调用 cacheManager.routeTo/mrouteto，必须通过本类。</b>
 * </blockquote>
 *
 * <p><b>核心方法：</b></p>
 * <ul>
 *   <li>{@link #routeTo} — 路由到下一活动，发布 ROUTE_TO 事件</li>
 *   <li>{@link #multiRouteTo} — 多目标路由（AND_SPLIT），发布 SPLIT 事件</li>
 *   <li>{@link #routeBack} — 回退到历史活动，发布 ROUTE_BACK 事件</li>
 *   <li>{@link #completeProcessInst} — 完成流程实例，发布 COMPLETE 事件</li>
 *   <li>{@link #suspendActivityInst} — 挂起活动，发布 SUSPEND 事件</li>
 *   <li>{@link #resumeActivityInst} — 恢复活动，发布 RESUME 事件</li>
 * </ul>
 *
 * <p><b>事件发布时序：</b></p>
 * <pre>
 * routeTo(activityInstId, activityDefId, ctx):
 *   1. cacheManager.routeTo(bean)           — 流程状态持久化（同步）
 *   2. eventBus.publish(ROUTE_TO 事件)      — 通知各引擎（同步，降级隔离）
 * </pre>
 */
public class CtWorkflowEngine {

    private final CtBPMCacheManager cacheManager;
    private final LifecycleEventBus eventBus;

    public CtWorkflowEngine(CtBPMCacheManager cacheManager, LifecycleEventBus eventBus) {
        this.cacheManager = cacheManager;
        this.eventBus = eventBus;
    }

    /**
     * 路由到下一活动 — 流程状态流转 + 发布 ROUTE_TO 事件。
     *
     * @param activityInstId 当前活动实例ID
     * @param nextActivityDefId 目标活动定义ID
     * @param ctx 权限上下文（含 USERID/PERFORMERS + ARCH-004 ACTIVITY_TYPE/TASK_MODE）
     * @return 路由结果
     */
    public ReturnType routeTo(String activityInstId, String nextActivityDefId,
                               Map<RightCtx, Object> ctx) throws BPMException {
        // 1. 构造 RouteBean
        RouteBean bean = new RouteBean();
        bean.setUIAction(RouteToType.RouteTo);
        bean.setActivityInstId(activityInstId);
        bean.setNextActivityDefId(nextActivityDefId);
        fillPerformers(bean, ctx);

        // 2. 流程状态持久化（核心）
        ReturnType result = cacheManager.routeTo(bean);

        // 3. 获取 processInstId（用于事件）
        String processInstId = resolveProcessInstId(activityInstId);

        // 4. 发布 ROUTE_TO 事件（各引擎订阅：dataEngine/fileEngine/rightEngine）
        eventBus.publish(LifecycleEvent.routeTo(activityInstId, nextActivityDefId, processInstId, ctx));

        return result;
    }

    /**
     * 多目标路由（AND_SPLIT）— 流程分裂 + 发布 SPLIT 事件。
     *
     * @param activityInstId 当前活动实例ID
     * @param nextActivityDefIds 目标活动定义ID列表
     * @param ctxs 每个目标的权限上下文
     * @return 路由结果
     */
    public ReturnType multiRouteTo(String activityInstId, List<String> nextActivityDefIds,
                                    List<Map<RightCtx, Object>> ctxs) throws BPMException {
        // 1. 构造 RouteToBean
        RouteToBean bean = new RouteToBean();
        bean.setActivityInstId(activityInstId);

        for (int k = 0; k < nextActivityDefIds.size(); k++) {
            RouteBean subbean = new RouteBean();
            subbean.setUIAction(RouteToType.Multirouteto);
            subbean.setActivityInstId(activityInstId);
            subbean.setNextActivityDefId(nextActivityDefIds.get(k));

            if (ctxs != null && k < ctxs.size()) {
                fillPerformers(subbean, ctxs.get(k));
            }

            PerformBean performBean = new PerformBean();
            performBean.setPerformSelect(subbean);
            bean.getMultiSelect().put(nextActivityDefIds.get(k), performBean);
        }

        // 2. 流程状态持久化
        ReturnType result = cacheManager.mrouteto(bean);

        // 3. 获取 processInstId
        String processInstId = resolveProcessInstId(activityInstId);

        // 4. 构造子活动实例ID列表（分裂事件需要）
        List<String> subActivityInstIds = new ArrayList<>();
        for (String defId : nextActivityDefIds) {
            subActivityInstIds.add(defId); // 注：实际应为生成的实例ID，这里用 defId 占位
        }

        // 5. 发布 SPLIT 事件
        Map<RightCtx, Object> firstCtx = (ctxs != null && !ctxs.isEmpty()) ? ctxs.get(0) : null;
        eventBus.publish(LifecycleEvent.split(activityInstId,
            subActivityInstIds.toArray(new String[0]), processInstId, firstCtx));

        return result;
    }

    /**
     * 回退到历史活动 — 流程回退 + 发布 ROUTE_BACK 事件。
     */
    public ReturnType routeBack(String activityInstId, String activityInstHistoryId,
                                  Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType result = cacheManager.routeBack(activityInstId, activityInstHistoryId);

        String processInstId = resolveProcessInstId(activityInstId);
        eventBus.publish(LifecycleEvent.routeBack(activityInstId, activityInstHistoryId, processInstId, ctx));

        return result;
    }

    /**
     * 完成流程实例 — 流程完成 + 发布 COMPLETE 事件。
     */
    public ReturnType completeProcessInst(String processInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType result = cacheManager.completeProcessInst(processInstId);

        eventBus.publish(LifecycleEvent.complete(processInstId, processInstId, ctx));

        return result;
    }

    /**
     * 挂起活动实例 — 发布 SUSPEND 事件。
     */
    public ReturnType suspendActivityInst(String activityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType result = cacheManager.suspendActivityInst(activityInstId);

        String processInstId = resolveProcessInstId(activityInstId);
        eventBus.publish(LifecycleEvent.suspend(activityInstId, processInstId, ctx));

        return result;
    }

    /**
     * 恢复活动实例 — 发布 RESUME 事件。
     */
    public ReturnType resumeActivityInst(String activityInstId, Map<RightCtx, Object> ctx) throws BPMException {
        ReturnType result = cacheManager.resumeActivityInst(activityInstId);

        String processInstId = resolveProcessInstId(activityInstId);
        eventBus.publish(LifecycleEvent.resume(activityInstId, processInstId, ctx));

        return result;
    }

    // ===== 私有方法 =====

    /**
     * 从 ctx 填充办理人到 RouteBean
     */
    private void fillPerformers(RouteBean bean, Map<RightCtx, Object> ctx) {
        if (ctx == null) return;

        @SuppressWarnings("unchecked")
        List<String> performIds = (List<String>) ctx.get(RightCtx.PERFORMERS);
        if (performIds != null && !performIds.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String personId : performIds) {
                sb.append(personId).append(";");
            }
            Perform perform = new Perform();
            perform.setPerforms(sb.substring(0, sb.length() - 1));
            bean.setPerforms(perform);
        }

        @SuppressWarnings("unchecked")
        List<String> readIds = (List<String>) ctx.get(RightCtx.READERS);
        if (readIds != null && !readIds.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (String personId : readIds) {
                sb.append(personId).append(";");
            }
            Perform reader = new Perform();
            reader.setReaders(sb.substring(0, sb.length() - 1));
            bean.setReaders(reader);
        }
    }

    /**
     * 通过 activityInstId 获取 processInstId
     */
    private String resolveProcessInstId(String activityInstId) {
        try {
            ActivityInst act = cacheManager.getActivityInst(activityInstId);
            return act != null ? act.getProcessInstId() : null;
        } catch (Exception e) {
            return null;
        }
    }

    // ===== Getter（供外部测试和监控） =====

    public LifecycleEventBus getEventBus() {
        return eventBus;
    }
}
