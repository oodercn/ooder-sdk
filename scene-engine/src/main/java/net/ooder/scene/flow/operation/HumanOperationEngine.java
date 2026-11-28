package net.ooder.scene.flow.operation;

import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.bpm.enums.ActivityStatus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HUMAN一等公民操作引擎 — 管理人工节点的特殊操作。
 *
 * <h3>核心原则：</h3>
 * <p>HUMAN的特送/收回/退回/委托等特殊操作必须在DESIGNER中<strong>显示定义</strong>方可获得。
 * 非预定时期的H2A/H2H/H2T操作需在target目标上扩展模拟动态前置节点
 * 用于输送上下文构建临时闭环。</p>
 *
 * <h3>操作分类：</h3>
 * <pre>
 * 无需DESIGNER定义（默认可用）:
 *   SEND     — 任何HUMAN活动都可发送（正常推进）
 *   PAUSE    — 任何流程都可暂停
 *   RESUME   — 任何PAUSED流程都可恢复
 *   TERMINATE — 任何流程都可终止
 *
 * 需要DESIGNER定义（ActivityDefinition.config.operations包含）:
 *   SPECIAL_SEND — 特送（跨步骤跳过中间节点）
 *   WITHDRAW    — 收回（已发送但未执行的活动收回）
 *   RETURN      — 退回（Transition.BACKWARD + maxRetry限制）
 *   DELEGATE_H2A — 委托给Agent
 *   DELEGATE_H2H — 委托给其他人
 *   DELEGATE_H2T — 委托给Task
 * </pre>
 */
public class HumanOperationEngine {

    private static final Logger log = LoggerFactory.getLogger(HumanOperationEngine.class);

    /**
     * ★ M3 活动级委托(2026-09-08): 远端引擎桥 — HUMAN 委托转办(transferActivity)/收回(takeBack) 的 BPM 镜像通道。
     * POJO setter 注入（SkillFlowEngine.ensureBridgeInitialized 注入，与 RouteToEngine.setWorkflowBridge 同惯例）；
     * null/远端不可用时降级为纯本地语义（现状不回归）。
     */
    private net.ooder.scene.flow.remote.WorkflowBridge workflowBridge;

    public void setWorkflowBridge(net.ooder.scene.flow.remote.WorkflowBridge workflowBridge) {
        this.workflowBridge = workflowBridge;
    }

    /**
     * ★ 2026-09-12（③）：远端持久化委托（惰性补登"本地活动→远端活动实例"映射）。
     * 同为 POJO setter 注入（`SkillFlowEngine.ensureBridgeInitialized`），null 时退化为纯本地语义。
     */
    private net.ooder.scene.flow.internal.RemotePersistenceDelegator remotePersistenceDelegator;

    public void setRemotePersistenceDelegator(net.ooder.scene.flow.internal.RemotePersistenceDelegator d) {
        this.remotePersistenceDelegator = d;
    }

    /** HUMAN操作类型枚举 */
    public enum HumanOperation {
        SEND("SEND", "发送", false, "ri-send-plane-line"),
        SPECIAL_SEND("SPECIAL_SEND", "特送", true, "ri-skip-forward-line"),
        WITHDRAW("WITHDRAW", "收回", true, "ri-arrow-go-back-line"),
        RETURN("RETURN", "退回", true, "ri-close-circle-line"),
        PAUSE("PAUSE", "暂停", false, "ri-pause-circle-line"),
        RESUME("RESUME", "恢复", false, "ri-play-circle-line"),
        TERMINATE("TERMINATE", "终止", false, "ri-stop-circle-line"),
        DELEGATE_H2A("DELEGATE_H2A", "委托Agent", true, "ri-robot-line"),
        DELEGATE_H2H("DELEGATE_H2H", "委托他人", true, "ri-user-shared-line"),
        DELEGATE_H2T("DELEGATE_H2T", "委托Task", true, "ri-flashlight-line"),
        /** ★ Phase B-2: 例外介入 — loop>3 或 BACKWARD重试耗尽时用户决策操作 */
        INTERVENE_EXCEPTION("INTERVENE_EXCEPTION", "例外介入", false, "ri-error-warning-line"),
        /** ★ 例外介入认可出口 — 用户确认意图后认可继续(清除阻断标记,恢复路由) */
        APPROVE("APPROVE", "认可", false, "ri-check-double-line"),
        /** ★★★ v3 模式感知路由 — 用户从 nextRouteDefs 中选择目标步骤跳过条件判断直接路由 */
        ROUTE_TO("ROUTE_TO", "路由到", false, "ri-direction-line");

        private final String code;
        private final String label;
        private final boolean requiresDesignerDefinition;
        private final String icon;

        HumanOperation(String code, String label, boolean requiresDesignerDefinition, String icon) {
            this.code = code;
            this.label = label;
            this.requiresDesignerDefinition = requiresDesignerDefinition;
            this.icon = icon;
        }

        public String getCode() { return code; }
        public String getLabel() { return label; }
        public boolean isRequiresDesignerDefinition() { return requiresDesignerDefinition; }
        public String getIcon() { return icon; }

        public static HumanOperation fromCode(String code) {
            for (HumanOperation op : values()) {
                if (op.code.equals(code)) return op;
            }
            return null;
        }
    }

    /** 操作执行结果 */
    public static class OperationResult {
        private final boolean success;
        private final String message;
        private final Map<String, Object> data;

        private OperationResult(boolean success, String message, Map<String, Object> data) {
            this.success = success;
            this.message = message;
            this.data = data != null ? data : new HashMap<>();
        }

        public static OperationResult success(String message) { return new OperationResult(true, message, null); }
        public static OperationResult success(String message, Map<String, Object> data) { return new OperationResult(true, message, data); }
        public static OperationResult fail(String message) { return new OperationResult(false, message, null); }

        public boolean isSuccess() { return success; }
        public String getMessage() { return message; }
        public Map<String, Object> getData() { return data; }
    }

    /**
     * 查询活动可用的操作列表（根据DESIGNER定义+当前状态+权限动态计算）
     *
     * @param instance 流程实例
     * @param activityId HUMAN活动ID
     * @return 可用操作列表
     */
    public List<HumanOperation> getAvailableOperations(ProcessInstance instance, String activityId) {
        List<HumanOperation> available = new ArrayList<>();
        ActivityInstance actInstance = instance.findActivityInstance(activityId);
        ActivityDefinition actDef = findActivityDefinition(instance, activityId);

        if (actInstance == null || actDef == null) {
            return available;
        }

        // ★ 默认可用操作（无需DESIGNER定义）
        available.add(HumanOperation.SEND);
        available.add(HumanOperation.PAUSE);
        available.add(HumanOperation.TERMINATE);
        // ★ 例外介入认可出口: 默认可用, 保证 HUMAN 介入时一定有"认可继续"按钮
        available.add(HumanOperation.APPROVE);

        // PAUSED状态可恢复
        if (actInstance.getStatus() == ActivityStatus.PAUSED) {
            available.add(HumanOperation.RESUME);
        }

        // ★★★ v3修复(2026-07-26) P1-2: 例外介入场景默认加入 INTERVENE_EXCEPTION
        // 原代码: getAvailableOperations 默认不含 INTERVENE_EXCEPTION, 只有 DESIGNER 显式配置才出现
        //        但 HumanOperationConfig 默认 operations 包含 INTERVENE_EXCEPTION, 两者不一致
        // 修复: 检测上下文中的 _interventionRequired 标记, 自动加入 INTERVENE_EXCEPTION
        // (此标记由 HumanEscalationService.handleHumanEscalation 注入, 是例外介入场景的明确信号)
        Object interventionRequired = instance.getContext().get("_interventionRequired");
        if (Boolean.TRUE.equals(interventionRequired)) {
            if (!available.contains(HumanOperation.INTERVENE_EXCEPTION)) {
                available.add(HumanOperation.INTERVENE_EXCEPTION);
            }
            // 例外介入场景下, INTERVENE_EXCEPTION 应排在 APPROVE 之前(主操作)
            // 但不强制重排, 由前端 OP_META 决定显示顺序(APPROVE primary=true 排最前)

            // ★★★ 方案C修复 (2026-07-29): 例外介入场景下过滤无关按钮，只保留有决策意义的操作
            // 根因: 例外介入面板显示 SEND/PAUSE/RESUME/RETURN/SPECIAL_SEND 等所有按钮，
            //       用户点击后都触发 resumeActivity，但路由根因未解决，导致死循环。
            // 修复: 例外介入是错误恢复场景，用户应做明确的决策（介入/认可/终止），
            //       移除会继续推进流程的按钮（SEND/PAUSE/RESUME/RETURN/SPECIAL_SEND/WITHDRAW/DELEGATE_*）。
            //       注: 不调用 CtWorkflowClientServiceImpl.can* 方法，因为 scene-engine 不依赖 ooder-bpm-web 模块。
            //       基于本地 _interventionRequired 标记过滤即可满足需求。
            available.removeIf(op -> op != HumanOperation.INTERVENE_EXCEPTION
                && op != HumanOperation.APPROVE
                && op != HumanOperation.TERMINATE);
            log.info("[HumanOperationEngine] ★ 例外介入场景按钮过滤: activity={}, 保留ops={}, instanceId={}",
                activityId, available, instance.getInstanceId());
            return available; // 直接返回，跳过后续 DESIGNER 定义追加（避免又加回一堆按钮）
        }

        // ★ 检查DESIGNER定义的操作（PA-17: 类型归一后再判定，避免字符串型配置被静默忽略）
        Map<String, Object> config = actDef.getConfig();
        if (config != null && config.containsKey("operations")) {
            for (String opCode : asStringList(config.get("operations"), "operations")) {
                HumanOperation hop = HumanOperation.fromCode(opCode);
                if (hop != null && !available.contains(hop)) {
                    available.add(hop);
                }
            }
        }

        // ★ 状态条件过滤
        ActivityStatus status = actInstance.getStatus();
        if (status == ActivityStatus.COMPLETED
            || status == ActivityStatus.FAILED) {
            // 已结束的活动只能退回
            available.removeIf(op -> op != HumanOperation.RETURN);
        }

        // ★ 2026-11-08（流程权限窗口）：消费设计器权限面板的 right.* / performerExpression。
        //   此前 getAvailableOperations 完全不看办理人与 canTakeBack/delegatable/operationExpression，
        //   任何用户进入页面都能看到全部按钮 —— 权限面板配了等于没配。
        ActivityAuthorization.Snapshot authorization = ActivityAuthorization.resolve(actDef, instance);
        if (!authorization.isPerformerAllowed()) {
            available.clear();
            available.add(HumanOperation.TERMINATE);
            log.info("[HumanOperationEngine] 当前用户不在节点办理人范围，仅保留 TERMINATE: activity={}, user={}",
                    activityId, instance.getUserId());
            return available;
        }
        available.removeIf(op -> !ActivityAuthorization.isOperationAllowed(authorization, op.getCode()));

        log.debug("[HumanOperationEngine] Available operations: activity={}, ops={}", activityId, available);
        return available;
    }

    /**
     * 查询可用操作的序列化列表（供SSE推送）
     */
    public List<Map<String, Object>> getAvailableOperationsAsMap(ProcessInstance instance, String activityId) {
        List<HumanOperation> ops = getAvailableOperations(instance, activityId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (HumanOperation op : ops) {
            Map<String, Object> m = new HashMap<>();
            m.put("code", op.getCode());
            m.put("label", op.getLabel());
            m.put("icon", op.getIcon());
            m.put("requiresDesignerDefinition", op.isRequiresDesignerDefinition());
            result.add(m);
        }
        return result;
    }

    /**
     * ★ 对齐修复(2026-09-05, F5): 操作权限解析收编至本引擎 —— 原 SseEventPushListener.resolveOperationPermissions
     * 私有实现删除，消除"操作集计算双路"。规则与 getAvailableOperations 同源。
     *
     * <p>对每个操作返回 {@code {available: boolean, reason?: String}}，供前端按钮启用/禁用：</p>
     * <ul>
     *   <li>WITHDRAW: 仅 PENDING</li>
     *   <li>RETURN: COMPLETED/FAILED/PAUSED</li>
     *   <li>SPECIAL_SEND/DELEGATE_*: 活动已结束则禁用</li>
     *   <li>RESUME: 仅 PAUSED</li>
     *   <li>SEND/PAUSE/TERMINATE/APPROVE/INTERVENE_EXCEPTION: 结束态禁用</li>
     *   <li>未知操作: 禁用</li>
     * </ul>
     */
    public Map<String, Object> resolveOperationPermissions(ProcessInstance instance, String activityId,
                                                           ActivityInstance actInstance, List<HumanOperation> ops) {
        Map<String, Object> permissions = new LinkedHashMap<>();
        if (ops == null || ops.isEmpty()) {
            return permissions;
        }
        ActivityStatus status = (actInstance != null)
            ? actInstance.getStatus() : ActivityStatus.PENDING;

        // ★ 2026-11-08（流程权限窗口）：按钮级权限与 getAvailableOperations 同源。
        ActivityAuthorization.Snapshot authorization =
                ActivityAuthorization.resolve(findActivityDefinition(instance, activityId), instance);

        for (HumanOperation op : ops) {
            String opCode = op.getCode();
            Map<String, Object> opPerm = new LinkedHashMap<>();
            boolean available = true;
            String reason = null;

            switch (opCode) {
                case "WITHDRAW":
                    if (status != ActivityStatus.PENDING) {
                        available = false;
                        reason = "仅待执行(PENDING)状态可收回，当前: " + status;
                    }
                    break;
                case "RETURN":
                    if (status != ActivityStatus.COMPLETED
                        && status != ActivityStatus.FAILED
                        && status != ActivityStatus.PAUSED) {
                        available = false;
                        reason = "仅已完成/失败/暂停状态可退回，当前: " + status;
                    }
                    break;
                case "SPECIAL_SEND":
                case "DELEGATE_H2A":
                case "DELEGATE_H2H":
                case "DELEGATE_H2T":
                    if (status == ActivityStatus.COMPLETED
                        || status == ActivityStatus.WITHDRAWN
                        || status == ActivityStatus.RETURNED) {
                        available = false;
                        reason = "活动已结束(" + status + ")，不可执行此操作";
                    }
                    break;
                case "RESUME":
                    if (status != ActivityStatus.PAUSED) {
                        available = false;
                        reason = "仅暂停状态可恢复，当前: " + status;
                    }
                    break;
                case "SEND":
                case "PAUSE":
                case "TERMINATE":
                case "APPROVE":
                case "INTERVENE_EXCEPTION":
                case "ROUTE_TO":
                    if (status == ActivityStatus.COMPLETED
                        || status == ActivityStatus.FAILED
                        || status == ActivityStatus.SKIPPED) {
                        available = false;
                        reason = "活动已结束(" + status + ")";
                    }
                    break;
                default:
                    available = false;
                    reason = "未知操作: " + opCode;
            }

            // ★ 2026-11-08（流程权限窗口）：权限面板配置的办理人/收回/委托/表达式
            //   与状态判定合并；两者都通过才 available=true。
            if (available && !ActivityAuthorization.isOperationAllowed(authorization, opCode)) {
                available = false;
                reason = ActivityAuthorization.denyReason(authorization, opCode);
            }
            opPerm.put("available", available);
            if (reason != null) opPerm.put("reason", reason);
            permissions.put(opCode, opPerm);
        }
        return permissions;
    }

    /**
     * 执行HUMAN操作
     */
    public OperationResult executeOperation(ProcessInstance instance, String activityId,
                                            HumanOperation operation, Map<String, Object> params) {
        // 权限检查: 需要DESIGNER定义的操作必须先检查定义
        ActivityDefinition actDef = findActivityDefinition(instance, activityId);
        if (operation.isRequiresDesignerDefinition()) {
            if (!isOperationDefined(actDef, operation)) {
                return OperationResult.fail("操作 " + operation.getLabel()
                    + " 未在DESIGNER中定义，不可执行。请在BPM设计器中配置operations字段。");
            }
        }

        // ★ 2026-11-08（流程权限窗口）：执行前复核权限面板配置，防止绕过前端直接调接口。
        ActivityAuthorization.Snapshot authorization = ActivityAuthorization.resolve(actDef, instance);
        if (!ActivityAuthorization.isOperationAllowed(authorization, operation.getCode())) {
            return OperationResult.fail(ActivityAuthorization.denyReason(authorization, operation.getCode()));
        }

        switch (operation) {
            case SPECIAL_SEND:
                return executeSpecialSend(instance, activityId, params);
            case WITHDRAW:
                return executeWithdraw(instance, activityId);
            case RETURN:
                return executeReturn(instance, activityId, params);
            case DELEGATE_H2A:
            case DELEGATE_H2H:
            case DELEGATE_H2T:
                return executeDelegate(instance, activityId, operation, params);
            case APPROVE:
                return executeApprove(instance, activityId, params);
            case INTERVENE_EXCEPTION:
                // ★★★ v3修复(2026-07-26) P0-1: INTERVENE_EXCEPTION 闭环补缺
                // 原代码走 default 分支返回"未实现"，导致例外介入面板点击"介入处理"按钮完全失效
                // 现补齐实现：清除例外介入标记 → 状态转 PENDING → RouteToEngine 重新路由
                return executeInterveneException(instance, activityId, params);
            case ROUTE_TO:
                // ★★★ v3 模式感知路由: 用户从 nextRouteDefs 中选择目标步骤直接路由
                // 清除介入标记后将流程路由到用户选择的目标活动
                return executeRouteTo(instance, activityId, params);
            default:
                return OperationResult.fail("操作 " + operation.getLabel() + " 未实现");
        }
    }

    /**
     * 检查操作是否在DESIGNER中定义
     */
    public boolean isOperationDefined(ActivityDefinition actDef, HumanOperation operation) {
        if (actDef == null || actDef.getConfig() == null) return false;
        List<String> ops = asStringList(actDef.getConfig().get("operations"), "operations");
        for (String op : ops) {
            if (operation.getCode().equals(op)) return true;
        }
        return false;
    }

    /**
     * ★ PA-17(2026-09-11 属性体系对齐): 集合语义 config 的类型归一。
     *
     * <p><b>缺口</b>：面板写入路径依赖前端 {@code _parseListValue} 白名单把逗号串转数组；
     * 而引擎侧读的是 {@code instanceof List}。凡不经过面板的写入路径（设计器保存 / JSON 直写 /
     * 外部导入 / 历史定义）若存成逗号分隔字符串，{@code instanceof List} 恒 false →
     * <b>白名单校验与 DESIGNER 声明被整段静默跳过</b>（特送目标任意、操作集退回默认）。</p>
     *
     * <p><b>修复</b>：统一在引擎侧做类型归一 —— {@code List} 原样；逗号分隔 {@code String} 拆分为列表；
     * 单值 {@code String} 视为单元素列表。归一发生时打 WARN，便于定位遗留定义并逐步治理。</p>
     *
     * @param value  原始 config 值
     * @param key    config 键名（仅用于日志）
     * @return 非空字符串列表（不可解析时返回空列表）
     */
    public static List<String> asStringList(Object value, String key) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        if (value instanceof Collection) {
            for (Object o : (Collection<?>) value) {
                if (o == null) continue;
                String s = o.toString().trim();
                if (!s.isEmpty()) out.add(s);
            }
            return out;
        }
        if (value instanceof String) {
            String s = ((String) value).trim();
            if (s.isEmpty() || "null".equalsIgnoreCase(s)) return out;
            for (String part : s.split(",")) {
                String p = part.trim();
                if (!p.isEmpty()) out.add(p);
            }
            log.warn("[HumanOperationEngine] config.{} 为字符串类型, 已归一为列表 {}（建议由面板/设计器保存为数组）",
                key, out);
            return out;
        }
        log.warn("[HumanOperationEngine] config.{} 类型不可识别: {}（已忽略）", key,
            value.getClass().getSimpleName());
        return out;
    }

    // ===== 私有实现 =====

    /** 特送 — 跨步骤routeTo（跳过中间节点） */
    private OperationResult executeSpecialSend(ProcessInstance instance, String activityId,
                                                Map<String, Object> params) {
        if (params == null || !params.containsKey("targetActivityId")) {
            return OperationResult.fail("特送操作需要指定 targetActivityId 参数");
        }
        String targetActivityId = (String) params.get("targetActivityId");

        // ★ 权限校验: 检查targetActivityId是否在DESIGNER定义的specialSendTargets中
        //   PA-17: 类型归一后判定 —— 此前 `instanceof List` 对字符串型配置恒 false，
        //   白名单被整段静默跳过（任何特送目标都被放行）。
        ActivityDefinition actDef = findActivityDefinition(instance, activityId);
        if (actDef != null && actDef.getConfig() != null
                && actDef.getConfig().containsKey("specialSendTargets")) {
            List<String> allowedTargets = asStringList(
                actDef.getConfig().get("specialSendTargets"), "specialSendTargets");
            if (!allowedTargets.isEmpty() && !allowedTargets.contains(targetActivityId)) {
                return OperationResult.fail("特送目标 " + targetActivityId
                    + " 不在DESIGNER定义的specialSendTargets中");
            }
        }

        // 执行特送: 直接将流程路由到目标活动
        instance.getContext().put("_routeToActivityId", targetActivityId);
        instance.getContext().put("_specialSendFrom", activityId);
        log.info("[HumanOperationEngine] SPECIAL_SEND: from={}, to={}", activityId, targetActivityId);
        return OperationResult.success("特送成功: " + activityId + " → " + targetActivityId);
    }

    /** 收回 — 重置已发送但未执行的活动状态 */
    private OperationResult executeWithdraw(ProcessInstance instance, String activityId) {
        ActivityInstance actInstance = instance.findActivityInstance(activityId);
        if (actInstance == null) {
            return OperationResult.fail("活动实例不存在: " + activityId);
        }

        // 收回条件: 活动状态必须是PENDING(已发送但未开始执行)
        if (actInstance.getStatus() != ActivityStatus.PENDING) {
            return OperationResult.fail("只能收回待执行(PENDING)的活动，当前状态: " + actInstance.getStatus());
        }

        actInstance.setStatus(ActivityStatus.WITHDRAWN);
        log.info("[HumanOperationEngine] WITHDRAW: activity={}", activityId);

        // ★ M3(2026-09-08) C6: 远端 BPM takeBack 镜像（删 RT_ACTIVITY_PERSON 行、恢复上一步办理）。
        //   本地状态保留为镜像（WITHDRAWN 终止分支语义不变）；远端失败仅告警不阻断本地收回（C3 惯例）。
        String remoteActivityInstId = resolveRemoteActivityInstId(instance, activityId);
        if (workflowBridge != null && workflowBridge.isRemoteAvailable() && remoteActivityInstId != null) {
            try {
                boolean ok = workflowBridge.takeBack(remoteActivityInstId, instance.getUserId());
                log.info("[HumanOperationEngine] WITHDRAW remote mirror: activity={}, remoteAct={}, success={}",
                    activityId, remoteActivityInstId, ok);
            } catch (Exception e) {
                log.warn("[HumanOperationEngine] WITHDRAW remote mirror failed(非致命): activity={}, error={}",
                    activityId, e.getMessage());
            }
        }
        return OperationResult.success("收回成功: " + activityId);
    }

    /** ★ M3: 解析本地活动ID → 远端活动实例ID（instance context `_remoteActivityInstMap`，与 RouteToEngine 同源） */
    private String resolveRemoteActivityInstId(ProcessInstance instance, String localActivityId) {
        Object mapping = instance.getContext().get("_remoteActivityInstMap");
        if (mapping instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, String> actMap = (Map<String, String>) mapping;
            return actMap.get(localActivityId);
        }
        return null;
    }

    /** 退回 — Transition.BACKWARD + maxRetry限制 */
    private OperationResult executeReturn(ProcessInstance instance, String activityId,
                                           Map<String, Object> params) {
        ActivityInstance actInstance = instance.findActivityInstance(activityId);
        if (actInstance == null) {
            return OperationResult.fail("活动实例不存在: " + activityId);
        }

        // ★ Phase A-2: 支持显式退回目标 — params.targetActivityId 可选
        // 未指定时由 RouteToEngine 委托给 legacy routeToNext 推断（默认退到上一节点）
        String reason = params != null ? (String) params.getOrDefault("reason", "") : "";
        Object targetParam = params != null ? params.get("targetActivityId") : null;
        String targetActivityId = targetParam != null ? targetParam.toString() : null;

        actInstance.setStatus(ActivityStatus.RETURNED);
        instance.getContext().put("_returnReason_" + activityId, reason);
        instance.getContext().put("_returnFrom", activityId);
        if (targetActivityId != null && !targetActivityId.isEmpty()) {
            instance.getContext().put("_returnToActivityId", targetActivityId);
        }

        log.info("[HumanOperationEngine] RETURN: activity={}, target={}, reason={}",
            activityId, targetActivityId != null ? targetActivityId : "(legacy inferred)", reason);
        return OperationResult.success("退回成功: " + activityId
            + (targetActivityId != null ? " → " + targetActivityId : ""));
    }

    /** 委托 — H2A/H2H/H2T
     *  ★ F-D2(2026-09-05, 闭环分析 GAP#1/#2 判定环修复): 消费用户选择 params.delegateContext.targetId，
     *    优先级 用户选择 > DESIGNER dConfig.targetActivityId；二者皆无 → fail（不再静默丢弃用户决策）。
     *    生效目标写入 _delegateConfig_.targetActivityId 供 RouteToEngine DELEGATED 分支执行，
     *    用户原始选择留痕 _delegateTargetUser_{actId}（H2A Agent 派发消费）。 */
    private OperationResult executeDelegate(ProcessInstance instance, String activityId,
                                             HumanOperation delegateType, Map<String, Object> params) {
        ActivityDefinition actDef = findActivityDefinition(instance, activityId);

        // 检查DESIGNER中定义的委托配置
        String configKey = delegateType == HumanOperation.DELEGATE_H2A ? "h2aConfig"
            : delegateType == HumanOperation.DELEGATE_H2H ? "h2hConfig" : "h2tConfig";

        Map<String, Object> dConfig = null;
        if (actDef != null && actDef.getConfig() != null
                && actDef.getConfig().get(configKey) instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> cfg = (Map<String, Object>) actDef.getConfig().get(configKey);
            dConfig = cfg;
        }

        // ★ 用户选择优先
        String userTarget = null;
        String targetUserId = null;
        if (params != null && params.get("delegateContext") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> dCtx = (Map<String, Object>) params.get("delegateContext");
            Object t = dCtx.get("targetId");
            if (t != null && !t.toString().isEmpty()) {
                userTarget = t.toString();
            }
            // ★ M3(2026-09-08): 受托人（H2H 转办给人 — BPM transferActivity 语义，改办理人不改流程位置）
            Object tu = dCtx.get("targetUserId");
            if (tu != null && !tu.toString().isEmpty()) {
                targetUserId = tu.toString();
            }
        }

        // ★ 2026-09-11 接线(泛活动委托属性消费闭环): DESIGNER 声明(config.h2xConfig.*)作为
        //   用户未选择时的默认执行体。修复前 h2aConfig.targetAgentId / h2hConfig.targetUserId /
        //   targetGroupId / h2tConfig.targetTaskId 面板可配但零运行时消费。
        String declaredExecutor = resolveDeclaredDelegateTarget(delegateType, dConfig);
        if (delegateType == HumanOperation.DELEGATE_H2H
                && (targetUserId == null || targetUserId.isEmpty())) {
            targetUserId = declaredExecutor; // H2H 转办：声明的受托人作为默认办理人
        }
        // ★ H2A 声明的能力 ID 留痕（H2ADelegateDispatcher 派发时透传给 Agent；RouteToEngine 不清理此键）
        String declaredCapability = asNonEmpty(dConfig != null ? dConfig.get("capabilityId") : null);

        // ★ M3 H2H 转办分支: 用户指定受托人 → 远端 BPM transferActivity（重建 RT_ACTIVITY_PERSON 办理人行）
        //   语义修正: 委托他人 = "换人办"而非"换活动"；本地不再注入路由目标（远端为办理权威）。
        //   ★ ③(2026-09-12): 映射缺失时先**惰性补登记**（远端可能已有实例只是没登记）；
        //   ★ ④(2026-09-12): 仍无法转办 → **本地降级语义**（仅变更本地办理人 + 保持 PAUSED，不推进流程、不静默）。
        //   历史行为「降级为路由语义」会把活动直接 COMPLETED，导致受托人永远无待办（实测 P2P-12）。
        if (delegateType == HumanOperation.DELEGATE_H2H && targetUserId != null) {
            String remoteActivityInstId = resolveRemoteActivityInstId(instance, activityId);
            // ★ ③(2026-09-12) 惰性补映射: 远端其实有该活动实例、只是没登记时，先补登记（含命名空间回退）
            if (remoteActivityInstId == null && remotePersistenceDelegator != null) {
                remoteActivityInstId = remotePersistenceDelegator.ensureRemoteActivityMapping(
                        instance, activityId, instance.getDefinitionId());
                if (remoteActivityInstId != null) {
                    log.info("[HumanOperationEngine] ③ 惰性登记远端活动映射成功: activity={}, remoteAct={}",
                            activityId, remoteActivityInstId);
                }
            }
            if (workflowBridge != null && workflowBridge.isRemoteAvailable() && remoteActivityInstId != null) {
                boolean ok = workflowBridge.transferActivity(remoteActivityInstId, targetUserId, instance.getUserId());
                if (ok) {
                    instance.getContext().put("_delegateTransferUser_" + activityId, targetUserId);
                    log.info("[HumanOperationEngine] DELEGATE_H2H transfer: activity={}, remoteAct={}, performer={}, operator={}",
                        activityId, remoteActivityInstId, targetUserId, instance.getUserId());
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("delegateExecutor", targetUserId);
                    data.put("delegateMode", "TRANSFER");
                    // ★ 2026-09-12: 透出**远端活动实例 ID** —— 调用方（studio）据此为受托人建立
                    //   "活动级待办"镜像（工作台待办以 BPM 活动实例为锚点，可被 accept/审计追溯）。
                    data.put("remoteActivityInstId", remoteActivityInstId);
                    data.put("activityId", activityId);
                    return OperationResult.success("委托转办成功: 已转给 " + targetUserId + " 办理", data);
                }
                // ★ ④(2026-09-12): 远端 transferActivity 失败 → 本地降级（**不再 fail、不再降级为路由语义把活动完成**）
                return localDelegate(instance, activityId, targetUserId,
                    "远端 transferActivity 失败(remoteAct=" + remoteActivityInstId + ")");
            }
            // ★ ④(2026-09-12): 无远端活动实例 → 本地降级语义（仅变更本地办理人 + 保持 PAUSED，不推进流程）
            return localDelegate(instance, activityId, targetUserId,
                "远端引擎无该活动实例(remoteActivityInstId=null)，无法执行 BPM transferActivity");
        }

        String targetActivityId = userTarget;
        // ★ 缺陷修复(2026-09-11 排查): 原写法 `A == null || A.isEmpty() && dConfig != null` 受优先级影响
        //   短路为 `A == null` 即进入分支体 → dConfig 为 null 时 `dConfig.get(...)` 抛 NPE，
        //   异常被上层吞掉后表现为 HUMAN 操作 `{"success": false}` **且无 error 信息**（极难定位）。
        //   实测：human-interaction 的 human_approval（未声明 h2hConfig）提交 DELEGATE_H2H 复现。
        if ((targetActivityId == null || targetActivityId.isEmpty()) && dConfig != null) {
            Object cfgTarget = dConfig.get("targetActivityId");
            if (cfgTarget != null) targetActivityId = cfgTarget.toString();
        }
        // ★ 2026-09-11 接线(泛活动委托属性消费闭环): H2A 声明了执行体(Agent)但无路由目标时，
        //   按与「用户选择」同形态处理（C20 已验证路径：RouteToEngine 找不到该 ID 会告警跳过，
        //   真正的派发由 H2ADelegateDispatcher 按 _delegateTargetUser_ 完成）。此前该形态直接
        //   fail（"委托目标未指定"），导致面板声明的 h2aConfig.targetAgentId 永远无法生效。
        if ((targetActivityId == null || targetActivityId.isEmpty())
                && delegateType == HumanOperation.DELEGATE_H2A && declaredExecutor != null) {
            targetActivityId = declaredExecutor;
        }
        if (targetActivityId == null || targetActivityId.isEmpty()) {
            return OperationResult.fail("委托目标未指定: 用户未选择(delegateContext.targetId)"
                + "且DESIGNER未配置(" + configKey + ".targetActivityId)");
        }

        // 生效目标合并进委托配置（不改动 DESIGNER 原始 config）
        Map<String, Object> effectiveConfig = dConfig != null ? new LinkedHashMap<>(dConfig) : new LinkedHashMap<>();
        effectiveConfig.put("targetActivityId", targetActivityId);

        // 注入委托上下文
        instance.getContext().put("_delegateType_" + activityId, delegateType.getCode());
        instance.getContext().put("_delegateConfig_" + activityId, effectiveConfig);
        instance.getContext().put("_delegatedFrom_" + activityId, activityId);
        // ★ 2026-09-11 接线: 执行体 = 用户选择 → DESIGNER 声明（H2A Agent / H2H 受托人 / H2T 任务）
        String delegateExecutor = userTarget != null ? userTarget : declaredExecutor;
        instance.getContext().put("_delegateTargetUser_" + activityId,
            delegateExecutor != null ? delegateExecutor : "");
        if (declaredCapability != null) {
            instance.getContext().put("_delegateCapability_" + activityId, declaredCapability);
        }

        log.info("[HumanOperationEngine] DELEGATE: type={}, from={}, target={}, executor={}, source={}",
            delegateType.getCode(), activityId, targetActivityId, delegateExecutor,
            userTarget != null ? "user" : "designer");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("delegateExecutor", delegateExecutor != null ? delegateExecutor : "");
        data.put("delegateMode", "ROUTE");
        data.put("delegateTargetActivityId", targetActivityId);
        if (declaredCapability != null) data.put("capabilityId", declaredCapability);
        return OperationResult.success("委托成功: " + delegateType.getLabel() + " → " + targetActivityId, data);
    }

    /**
     * ★ 2026-09-11 接线: 读取 DESIGNER 在 {@code config.h2xConfig} 中声明的默认委托执行体。
     *
     * <p>映射：H2A→{@code targetAgentId}；H2H→{@code targetUserId}（缺失时 {@code targetGroupId}）；
     * H2T→{@code targetTaskId}。用户运行时选择优先，声明值仅作兜底。</p>
     */
    private String resolveDeclaredDelegateTarget(HumanOperation delegateType, Map<String, Object> dConfig) {
        if (dConfig == null || delegateType == null) {
            return null;
        }
        String key;
        switch (delegateType) {
            case DELEGATE_H2A: key = "targetAgentId"; break;
            case DELEGATE_H2H: key = "targetUserId"; break;
            case DELEGATE_H2T: key = "targetTaskId"; break;
            default: return null;
        }
        Object v = dConfig.get(key);
        if (delegateType == HumanOperation.DELEGATE_H2H) {
            v = asNonEmpty(v) != null ? v : dConfig.get("targetGroupId");
        }
        return asNonEmpty(v);
    }

    /** 非空字符串提取（null / 空串 / "null" 一律返回 null） */
    private static String asNonEmpty(Object v) {
        if (v == null) return null;
        String s = v.toString().trim();
        return (!s.isEmpty() && !"null".equalsIgnoreCase(s)) ? s : null;
    }

    /** ★ 认可 — 例外介入认可出口: 用户确认意图后认可继续, 清除阻断标记并恢复路由 */
    /**
     * ★ 2026-09-12（④）：H2H **本地降级转办**。
     *
     * <p>当远端无法执行 BPM `transferActivity`（无活动实例 / 调用失败）时，<b>不再</b>退回"路由语义"
     * （那会把活动直接 `COMPLETED`，受托人永远没有待办，实测 P2P-12）。本方法语义：</p>
     * <ul>
     *   <li>仅**登记本地办理人**（`instance.context["_delegateTransferUser_<act>"]` + 活动扩展 `delegateTargetUser`）；</li>
     *   <li>活动**保持暂停**（不 resume / 不 route）；</li>
     *   <li>返回 `data.noResume=true`（调用方据此跳过 `resumeActivity`）与 `data.degradeReason`（**降级可见、不静默**，
     *       前端据 `delegateMode=LOCAL` 在回执/会话留痕中显式标注）。</li>
     * </ul>
     */
    private OperationResult localDelegate(ProcessInstance instance, String activityId,
                                          String targetUserId, String reason) {
        instance.getContext().put("_delegateTransferUser_" + activityId, targetUserId);
        ActivityInstance act = instance.findActivityInstance(activityId);
        if (act != null) {
            act.setExtension("delegateTargetUser", targetUserId);
            act.getInputContext().put("delegateTargetUser", targetUserId);
        }
        log.warn("[HumanOperationEngine] DELEGATE_H2H **本地降级**(仅变更本地办理人，流程保持暂停): "
                + "activity={}, performer={}, reason={}", activityId, targetUserId, reason);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("delegateExecutor", targetUserId);
        data.put("delegateMode", "LOCAL");
        data.put("noResume", true);
        data.put("degradeReason", reason);
        return OperationResult.success(
            "委托已记录（本地转办：仅变更本地办理人，流程保持暂停）→ " + targetUserId, data);
    }

    private OperationResult executeApprove(ProcessInstance instance, String activityId,
                                            Map<String, Object> params) {
        // ★★★ P2-3 修复(2026-07-27): 合成 intervene-xxx ID 反查真实 failedActivityId
        // APPROVE 按钮在例外介入面板渲染, 前端回传 activityId=interventionActivityId (intervene-xxx)
        String realActivityId = resolveRealActivityId(instance, activityId);

        ActivityInstance actInstance = instance.findActivityInstance(realActivityId);
        if (actInstance == null) {
            // 降级: 不阻断, 例外介入核心是清理标记 + resumeActivity 重新路由
            log.warn("[HumanOperationEngine] APPROVE: 活动实例不存在 (可能已归档): realActivityId={}, syntheticId={}",
                realActivityId, activityId);
        }

        // ★ 写入认可上下文(供 RouteToEngine/SkillFlowEngine 感知用户已认可)
        // 用 realActivityId 匹配 RouteToEngine 的活动ID路由
        instance.getContext().put("_approvedActivity", realActivityId);
        instance.getContext().put("_approvedAt", System.currentTimeMillis());
        // ★ 例外介入标记采集须在清理之前完成（下方 flip 判定依赖它，见 T3-2 补丁说明）
        Map<String, Object> ctxForApprove = instance.getContext();
        boolean interventionContext = Boolean.TRUE.equals(ctxForApprove.get("_interventionRequired"))
            || ctxForApprove.containsKey("_routeBlocked_" + realActivityId)
            || ctxForApprove.containsKey("_noRouteMatched_" + realActivityId);
        // ★ 清除例外介入注入的路由阻断标记 (用 realActivityId 匹配注入键)
        instance.getContext().remove("_routeBlocked_" + realActivityId);
        instance.getContext().remove("_noRouteMatched_" + realActivityId);

        // ★ 活动状态从 PAUSED → PENDING, 交由 RouteToEngine 重新路由推进
        // ★★★ T3-2 补丁(2026-09-15): 仅「例外介入」语境下才 PENDING 化。
        //   常规审批/确认 HUMAN 节点上点击「认可」= 审批决策，必须保持 PAUSED 交给
        //   ResumeService.resumeActivity 走标准路径（完成活动 + 评估转移条件）；
        //   旧实现无条件 PAUSED→PENDING → resumeActivity 既找不到 PAUSED 活动、B-5 兜底也扫不到，
        //   直接返回 false → 流程卡死且审批决策（approvalAction）从未写入
        //   （实测：kb-maintain 审核节点点「认可」返回 flowResumed=false）。
        if (actInstance != null && actInstance.getStatus() == ActivityStatus.PAUSED && interventionContext) {
            actInstance.setStatus(ActivityStatus.PENDING);
        } else if (actInstance != null && actInstance.getStatus() == ActivityStatus.PAUSED) {
            log.info("[HumanOperationEngine] APPROVE: 常规审批节点保持 PAUSED 交标准 resume(不做 PENDING 化): activity={}, instId={}",
                realActivityId, instance.getInstanceId());
        }

        String reason = params != null ? (String) params.getOrDefault("reason", "") : "";
        if (reason != null && !reason.isEmpty()) {
            instance.getContext().put("_approveReason_" + realActivityId, reason);
        }

        log.info("[HumanOperationEngine] APPROVE: syntheticActivityId={}, realActivityId={}, reason={}",
            activityId, realActivityId, reason);
        return OperationResult.success("已认可，继续执行: " + realActivityId);
    }

    /**
     * ★★★ v3新增(2026-07-26) P0-1: 例外介入操作执行
     *
     * <p>用户在例外介入面板选择 INTERVENE_EXCEPTION 时的处理逻辑：
     * 1. 清除 HumanEscalationService 注入的例外介入标记
     *    (_interventionRequired / _exceptionReason_ / _interventionActivityId)
     * 2. 清除路由阻断标记 (_routeBlocked_ / _noRouteMatched_)
     * 3. 状态从 PAUSED → PENDING，允许 RouteToEngine 重新路由
     * 4. 若用户指定 targetActivityId (params)，则注入 _interveneTargetId_
     *    供 RouteToEngine 优先路由到指定目标活动
     * </p>
     *
     * <p>区别于 APPROVE：APPROVE 是"认可继续原路由"，INTERVENE_EXCEPTION 是
     * "用户介入决策后继续"，可能携带新的 targetActivityId 改变路由走向。</p>
     *
     * <p>消费者：RouteToEngine.checkInterveneRoute 会读取 _interveneTargetId_ 优先路由；
     * 若无 targetActivityId 则回退到默认路由逻辑。</p>
     *
     * <p>★★★ P2-3 修复(2026-07-27): intervene-xxx 命名空间独立识别</p>
     * <p><b>原问题</b>: 前端回传的 activityId 是合成的 interventionActivityId
     * (格式 {@code intervene-{failedActId}-{ts}})，并非真实活动定义ID。导致两个缺陷:</p>
     * <ol>
     *   <li>{@code instance.findActivityInstance(intervene-xxx)} 返回 null — 合成活动实例
     *       由 HumanEscalationService 创建但未加入 instance 的 swimLane 活动列表, 操作直接失败
     *       返回 "活动实例不存在"。</li>
     *   <li>上下文键清理用错 activityId — 上下文键是 {@code _exceptionReason_{failedActivityId}}
     *       (真实ID), 但清理时用 {@code _exceptionReason_{intervene-xxx}} (合成ID), 键不匹配无法清除。</li>
     * </ol>
     * <p><b>修复</b>: 通过 {@code _intervenedFailedActivityId} 上下文键反查真实失败活动ID
     * (由 HumanEscalationService/SkillFlowEngine/RoutingService 的 handleHumanEscalation 注入),
     * 用真实ID进行 findActivityInstance 与上下文键清理。合成 interventionActivityId 仅用于
     * _intervenedActivity 标记(供 RouteToEngine 感知用户已介入)。</p>
     */
    private OperationResult executeInterveneException(ProcessInstance instance, String activityId,
                                                       Map<String, Object> params) {
        // ★★★ P2-3 修复(2026-07-27): 解析真实 failedActivityId
        // activityId 可能是合成的 interventionActivityId (intervene-{failedActId}-{ts}),
        // 通过 resolveRealActivityId 反查 _intervenedFailedActivityId 上下文键
        String realActivityId = resolveRealActivityId(instance, activityId);
        boolean isSyntheticInterveneId = activityId != null && activityId.startsWith("intervene-");

        // ★★★ P2-3 修复: 用 realActivityId 查找活动实例 (合成 intervene-xxx 不在 swimLane 中)
        ActivityInstance actInstance = instance.findActivityInstance(realActivityId);
        if (actInstance == null) {
            // 降级: 若真实ID也找不到 (可能活动实例已归档), 不阻断操作, 仅记录警告
            // 例外介入的核心是清理上下文标记 + resumeActivity 重新路由, findActivityInstance 非必需
            log.warn("[HumanOperationEngine] INTERVENE_EXCEPTION: 活动实例不存在 (可能已归档): realActivityId={}, syntheticId={}",
                realActivityId, activityId);
        }

        // 1. 写入介入上下文(供 RouteToEngine 感知用户已介入决策)
        // ★ 用 realActivityId 作为 _intervenedActivity (RouteToEngine 按真实活动ID路由)
        instance.getContext().put("_intervenedActivity", realActivityId);
        instance.getContext().put("_intervenedAt", System.currentTimeMillis());
        // 保留合成 interventionActivityId 用于 SSE 追踪 (非路由消费)
        if (isSyntheticInterveneId) {
            instance.getContext().put("_intervenedSyntheticId", activityId);
        }

        // 2. 清除例外介入注入的标记 (用 realActivityId 匹配 handleHumanEscalation 注入的键)
        instance.getContext().remove("_interventionRequired_" + realActivityId);
        instance.getContext().remove("_interventionRequired");
        instance.getContext().remove("_exceptionReason_" + realActivityId);
        instance.getContext().remove("_exceptionContext_" + realActivityId);
        instance.getContext().remove("_availableOperations_" + realActivityId);
        instance.getContext().remove("_interventionActivityId");
        instance.getContext().remove("_intervenedFailedActivityId");

        // 3. 清除路由阻断标记(与 APPROVE 一致, 用 realActivityId)
        instance.getContext().remove("_routeBlocked_" + realActivityId);
        instance.getContext().remove("_noRouteMatched_" + realActivityId);

        // 4. 处理用户指定的介入目标(可选)
        if (params != null) {
            Object targetObj = params.get("targetActivityId");
            if (targetObj != null && !targetObj.toString().isEmpty()) {
                instance.getContext().put("_interveneTargetId_" + realActivityId, targetObj.toString());
                log.info("[HumanOperationEngine] INTERVENE_EXCEPTION: 用户指定介入目标 activity={} → target={}",
                    realActivityId, targetObj);
            }
            Object reasonObj = params.get("reason");
            if (reasonObj != null && !reasonObj.toString().isEmpty()) {
                instance.getContext().put("_interveneReason_" + realActivityId, reasonObj.toString());
            }
        }

        // 5. 状态从 PAUSED → PENDING, 交由 RouteToEngine 重新路由
        if (actInstance != null && actInstance.getStatus() == ActivityStatus.PAUSED) {
            actInstance.setStatus(ActivityStatus.PENDING);
        }

        log.info("[HumanOperationEngine] INTERVENE_EXCEPTION: syntheticActivityId={}, realActivityId={}, params={}",
            activityId, realActivityId, params != null ? params.keySet() : "null");
        return OperationResult.success("例外介入处理完成，继续执行: " + realActivityId);
    }

    /**
     * ★★★ v3 模式感知路由: 用户从 nextRouteDefs 中选择目标步骤, 跳过条件判断直接路由
     *
     * <p>与 INTERVENE_EXCEPTION 的区别:
     * <ul>
     *   <li>INTERVENE_EXCEPTION 清除介入标记后走原路由逻辑(条件判断可能再次失败)</li>
     *   <li>ROUTE_TO 清除介入标记后强制路由到用户指定的 targetActivityId, 跳过条件判断</li>
     * </ul>
     * </p>
     *
     * <p>消费者: RouteToEngine 会读取 _routeToActivityId 优先路由(与 SPECIAL_SEND 一致);
     * 若 targetActivityId 为空则回退到 INTERVENE_EXCEPTION 逻辑。</p>
     *
     * @param instance 流程实例
     * @param activityId 活动ID(可能为合成 intervene-xxx)
     * @param params 参数, 必须含 targetActivityId
     */
    private OperationResult executeRouteTo(ProcessInstance instance, String activityId,
                                            Map<String, Object> params) {
        // 参数校验: targetActivityId 必填
        String targetActivityId = null;
        if (params != null && params.containsKey("targetActivityId")) {
            Object targetObj = params.get("targetActivityId");
            if (targetObj != null && !targetObj.toString().isEmpty()) {
                targetActivityId = targetObj.toString();
            }
        }
        if (targetActivityId == null) {
            return OperationResult.fail("路由操作需要指定 targetActivityId 参数");
        }

        // 解析真实活动ID (同 INTERVENE_EXCEPTION)
        String realActivityId = resolveRealActivityId(instance, activityId);

        // 1. 写入介入上下文, 标记用户已决策
        instance.getContext().put("_intervenedActivity", realActivityId);
        instance.getContext().put("_intervenedAt", System.currentTimeMillis());

        // 2. 清除例外介入标记
        instance.getContext().remove("_interventionRequired_" + realActivityId);
        instance.getContext().remove("_interventionRequired");
        instance.getContext().remove("_exceptionReason_" + realActivityId);
        instance.getContext().remove("_exceptionContext_" + realActivityId);
        instance.getContext().remove("_availableOperations_" + realActivityId);
        instance.getContext().remove("_interventionActivityId");
        instance.getContext().remove("_intervenedFailedActivityId");

        // 3. 清除路由阻断标记
        instance.getContext().remove("_routeBlocked_" + realActivityId);
        instance.getContext().remove("_noRouteMatched_" + realActivityId);

        // 4. ★ 核心: 注入目标活动ID, RouteToEngine 会优先读取 _routeToActivityId 路由(与 SPECIAL_SEND 一致)
        instance.getContext().put("_routeToActivityId", targetActivityId);
        instance.getContext().put("_routeToOrigin", realActivityId);
        log.info("[HumanOperationEngine] ROUTE_TO: from={}, to={}", realActivityId, targetActivityId);

        // 5. 状态从 PAUSED → PENDING
        ActivityInstance actInstance = instance.findActivityInstance(realActivityId);
        if (actInstance != null && actInstance.getStatus() == ActivityStatus.PAUSED) {
            actInstance.setStatus(ActivityStatus.PENDING);
        }

        return OperationResult.success("路由到目标活动: " + targetActivityId);
    }

    // ===== 工具方法 =====

    /**
     * ★★★ P2-3 修复(2026-07-27): 解析真实活动ID (处理合成 intervene-xxx 命名空间)
     *
     * <p>例外介入场景下, 前端回传的 activityId 是合成的 interventionActivityId
     * (格式 {@code intervene-{failedActId}-{ts}}), 由 HumanEscalationService 等
     * handleHumanEscalation 方法生成。该合成ID不对应 instance 中的真实活动实例
     * (合成活动未加入 swimLane), 且上下文键以真实 failedActivityId 为后缀。</p>
     *
     * <p>本方法通过 {@code _intervenedFailedActivityId} 上下文键反查真实失败活动ID。
     * 若 activityId 不以 {@code intervene-} 开头, 或上下文键缺失, 则原样返回 activityId
     * (兼容非介入场景的普通活动ID)。</p>
     *
     * @param instance   流程实例 (读取 _intervenedFailedActivityId 上下文键)
     * @param activityId 前端回传的活动ID (可能是合成 intervene-xxx 或真实ID)
     * @return 真实活动ID (用于 findActivityInstance 与上下文键清理)
     */
    private String resolveRealActivityId(ProcessInstance instance, String activityId) {
        if (activityId == null) return activityId;
        if (!activityId.startsWith("intervene-")) return activityId; // 非合成ID, 原样返回
        if (instance == null || instance.getContext() == null) return activityId;
        Object storedFailedId = instance.getContext().get("_intervenedFailedActivityId");
        if (storedFailedId != null && !storedFailedId.toString().isEmpty()) {
            log.info("[HumanOperationEngine] resolveRealActivityId: 合成ID {} → 真实failedActivityId={}",
                activityId, storedFailedId);
            return storedFailedId.toString();
        }
        log.warn("[HumanOperationEngine] resolveRealActivityId: _intervenedFailedActivityId 缺失, " +
            "回退原合成ID (可能找不到活动实例): {}", activityId);
        return activityId;
    }

    /** 从ActivityInstance中获取ActivityDefinition — 轻量化查找，不再依赖存储完整ProcessDefinition */
    private ActivityDefinition findActivityDefinition(ProcessInstance instance, String activityId) {
        // ★ 2026-08-12 轻量化: 改用actInstance.getActivityDefinition()，
        //   该字段由ActivityDispatcher在执行时注入，避免在扩展属性中存储完整ProcessDefinition。
        //   回退: actInstance.getActivityDefinition()可能为null（如恢复场景），
        //   兜底从definitionId反查。
        ActivityInstance actInstance = instance.findActivityInstance(activityId);
        if (actInstance != null) {
            ActivityDefinition actDef = actInstance.getActivityDefinition();
            if (actDef != null) {
                return actDef;
            }
        }
        // ★ C20(2026-09-10) 兜底补全（实测缺陷）: 在"新起/恢复"的 HUMAN 节点上
        //   actInstance.getActivityDefinition() 恒为 null（ActivityDispatcher 未回填该字段），
        //   原实现只 warn、不兜底 → 凡"需 DESIGNER 定义"的操作（DELEGATE_H2A/H2H/H2T、SPECIAL_SEND、
        //   RETURN 等）在真实暂停节点上**必然被拒**（判定环假死：面板能点、后端永远说"未在DESIGNER中定义"）。
        //   实测证据：human-interaction 的 human_approval（config.operations 已含 DELEGATE_H2A）
        //   暂停后提交 DELEGATE_H2A 被拒，日志 `findActivityDefinition: actInstance.getActivityDefinition()=null`。
        //   修复：按 activityId 从 HumanOperationTool 注入的 _processDefinition 扩展中反查（该注入本就在
        //   executeOperation 之前完成，注释即声明"HumanOperationEngine 依赖此读取 config"，此前未落地）。
        ActivityDefinition fromDef = findActivityDefinitionInProcessDef(instance, activityId);
        if (fromDef != null) {
            return fromDef;
        }
        log.warn("[HumanOperationEngine] findActivityDefinition: actInstance.getActivityDefinition()=null 且无 _processDefinition 兜底: activity={}, instance={}",
                activityId, instance.getInstanceId());
        return null;
    }

    /** ★ C20: 从实例扩展中的流程定义按 activityId 反查活动定义（需 DESIGNER 定义类操作的兜底真源） */
    private ActivityDefinition findActivityDefinitionInProcessDef(ProcessInstance instance, String activityId) {
        try {
            Object defObj = instance.getExtension("_processDefinition");
            if (defObj instanceof net.ooder.scene.flow.definition.ProcessDefinition) {
                java.util.Optional<ActivityDefinition> found =
                        ((net.ooder.scene.flow.definition.ProcessDefinition) defObj).findActivity(activityId);
                if (found != null && found.isPresent()) {
                    return found.get();
                }
            }
        } catch (Exception e) {
            log.debug("[HumanOperationEngine] 活动定义兜底反查失败: activity={}, err={}", activityId, e.getMessage());
        }
        return null;
    }
}
