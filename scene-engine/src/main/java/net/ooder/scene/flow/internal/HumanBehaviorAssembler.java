package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.domain.spi.form.FormAccessContext;
import net.ooder.domain.spi.form.FormAccessResolver;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.HumanBehaviorKeys;
import net.ooder.scene.flow.definition.RedlineRuleEvaluator;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.operation.ActivityAuthorization;
import net.ooder.scene.flow.operation.HumanOperationEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HUMAN 行为属性单一装配器 —— P1（human_confirm）与 P2（flow_step(paused)）共用。
 *
 * <p><b>设计（docs/HUMAN对齐修复方案-基于测试审计-20260905.md F4/F5）</b>：
 * 24 个行为属性在此一次装满，两个产出事件经由同一装配路径，键名取自
 * {@link HumanBehaviorKeys}，值域取自 {@link ActivityDefinition.HumanMode#getUiType()} 与
 * {@link HumanOperationEngine}（操作集 + 权限的单一计算器）。交集字段相等由构造保证，
 * 并由 {@code HumanBehaviorAssemblerTest} 持续锁定。</p>
 *
 * <p><b>不做什么</b>（对齐修复方案 §六D2 原则）：不做双键名兼容（仅 uiType，无 humanModeUiType）、
 * 不做前端侧文案/操作集重建（后端权威，前端缺字段即不渲染）、不做确认卡语义分流
 * （message 等确认语义由本装配器统一携带）。</p>
 */
@Component
public class HumanBehaviorAssembler {

    private static final Logger log = LoggerFactory.getLogger(HumanBehaviorAssembler.class);

    /** 操作集/权限单一计算器（无状态，直接实例化，与 HumanOperationTool 同模式） */
    private final HumanOperationEngine operationEngine = new HumanOperationEngine();

    /** ★ C18(2026-09-10): 红线阈值 DSL 求值器（config.redlineWhen → 命中即强制人工） */
    private final RedlineRuleEvaluator redlineRuleEvaluator = new RedlineRuleEvaluator();

    /**
     * ★ 2026-11-08（流程权限窗口 · 裁决）：字段级权限合并只由表单真源侧
     * {@link FormAccessResolver} 实现一次（right.fieldPerm &gt; 顶层 permissions 矩阵
     * &gt; 字段 defaultAccess &gt; 环节默认）。本类只做消费，不在此另建合并逻辑。
     *
     * <p>可选注入：未注册时，只有“配置了字段权限覆盖”（config.right.fieldPerm / config.permissions）
     * 的 HUMAN 节点会在装配时显式抛错，避免静默放行；没有覆盖配置的存量流程不受影响。</p>
     */
    private FormAccessResolver formAccessResolver;

    /**
     * ★ 2026-11-09（闭环接线）：{@code SseEventPushListener / SseEventEmitter /
     * ActivityBehaviorAssembler} 都用 {@code new HumanBehaviorAssembler()} 作兜底实例，
     * Spring 只注入单例 bean 时这些兜底实例拿不到解析器，配了 fieldPerm 会误报
     * "FormAccessResolver 未注册"。这里把容器注入的实现提升为进程内共享默认实现，
     * 使所有实例（含 POJO 兜底）走同一份字段权限判定；未注册时仍保持 fail-closed。
     */
    private static volatile FormAccessResolver sharedFormAccessResolver;

    @Autowired(required = false)
    public void setFormAccessResolver(FormAccessResolver resolver) {
        this.formAccessResolver = resolver;
        if (resolver != null) {
            sharedFormAccessResolver = resolver;
        }
    }

    private FormAccessResolver effectiveFormAccessResolver() {
        FormAccessResolver local = formAccessResolver;
        return local != null ? local : sharedFormAccessResolver;
    }

    /**
     * ★ 2026-10-24（运营要求）：财务红线总开关。
     * <p>{@code false} → 不评估 {@code config.redlineWhen}、并忽略 {@code config.critical}
     * （HUMAN 节点不再被强制人工拦截）；对外发送/写配置的确认门由工具级
     * {@code timeoutBehavior=AUTO_REJECT + critical=true} 保证，不受本开关影响。</p>
     */
    @org.springframework.beans.factory.annotation.Value("${bpm.redline.enabled:true}")
    private boolean redlineEnabled = true;

    /**
     * ★ 2026-11-08（HUMAN 门口径统一）：人工门模式，与引擎 {@code ActivityDispatcher} 共用同一开关。
     * <p>STRICT（默认）时 HUMAN 事件的超时自动接受一律改写为升级人工（ESCALATE_HUMAN），
     * 避免"引擎已改为严格等人工，但前端超时仍自动通过"的口径撕裂；LEGACY 保持历史行为。</p>
     */
    @org.springframework.beans.factory.annotation.Value("${bpm.human.gate-mode:STRICT}")
    private String humanGateMode = "STRICT";

    /** 启动即打印开关，便于运维确认红线是否已放宽（false=不拦截）。 */
    @jakarta.annotation.PostConstruct
    void logRedlineSwitch() {
        log.info("[HumanBehaviorAssembler] 财务红线开关 bpm.redline.enabled={}（false=HUMAN 节点不再强制人工/忽略 critical）",
            redlineEnabled);
    }

    /** 通用确认属性白名单（config → 事件，逐键透传） */
    private static final List<String> GENERIC_CONFIRM_KEYS = Arrays.asList(
        HumanBehaviorKeys.CONFIRM_TYPE,
        HumanBehaviorKeys.MESSAGE,
        // ★ 2026-11-09：CHOICE 门的候选选项（config.options）必须与 confirmType 同路透传，
        //   否则前端收到 CHOICE 却没有可点选项（SSE dump：human_confirm 无 options）。
        HumanBehaviorKeys.OPTIONS,
        HumanBehaviorKeys.TIMEOUT,
        HumanBehaviorKeys.FALLBACK_STRATEGY,
        HumanBehaviorKeys.ACTIONS,
        HumanBehaviorKeys.KNOWLEDGE_REF,
        HumanBehaviorKeys.HOOKS,
        // ★ C17(2026-09-10): 强制人工标记透传（config.critical=true）→ human_confirm/flow_step 均携带
        HumanBehaviorKeys.CRITICAL);

    /**
     * 向 data 装配 HUMAN 行为属性全集。
     *
     * @param data        事件载荷（原地追加）
     * @param instance    流程实例
     * @param actDef      活动定义
     * @param actInstance 活动实例（可为 null → activityInstId 合成、无状态推断）
     * @param humanMode   人工模式（null → CONFIRM）
     */
    public void attach(Map<String, Object> data, ProcessInstance instance, ActivityDefinition actDef,
                       ActivityInstance actInstance, ActivityDefinition.HumanMode humanMode) {
        ActivityDefinition.HumanMode mode = humanMode != null ? humanMode : ActivityDefinition.HumanMode.CONFIRM;

        // ===== 定位与去重键（P1/P2 交集） =====
        data.put(HumanBehaviorKeys.PROCESS_INSTANCE_ID, instance.getInstanceId());
        data.put(HumanBehaviorKeys.ACTIVITY_ID, actDef.getActivityId());
        if (actInstance != null && actInstance.getInstanceId() != null) {
            data.put(HumanBehaviorKeys.ACTIVITY_INST_ID, actInstance.getInstanceId());
        } else {
            data.put(HumanBehaviorKeys.ACTIVITY_INST_ID,
                instance.getInstanceId() + "_" + actDef.getActivityId());
        }
        data.put(HumanBehaviorKeys.TIMESTAMP, System.currentTimeMillis());

        // ===== 模式与面板分派（单键 uiType，无双名） =====
        data.put(HumanBehaviorKeys.HUMAN_MODE, mode.getCode());
        data.put(HumanBehaviorKeys.UI_TYPE, mode.getUiType());

        // ===== config 白名单透传 + 模式专属透传 =====
        Map<String, Object> actConfig = actDef.getConfig();
        if (actConfig != null) {
            for (String key : GENERIC_CONFIRM_KEYS) {
                copyIfPresent(actConfig, data, key, key);
            }
            // ★ P1 键名断链修复(2026-09-08): 面板写 config.timeoutMs/timeoutPolicy，
            //   而白名单透传的是事件键 timeout/fallbackStrategy，二者键名不同 → 超时配置静默丢失。
            //   ★ PA-15(2026-09-11): 别名事实收敛到 HumanBehaviorKeys.CONFIG_TO_EVENT_ALIAS 单一权威源
            //   （同名白名单保留，兼容手改 JSON 的旧键）。
            for (Map.Entry<String, String> alias : HumanBehaviorKeys.CONFIG_TO_EVENT_ALIAS.entrySet()) {
                copyIfPresent(actConfig, data, alias.getKey(), alias.getValue());
            }
            // ★ 2026-11-15（超时键名收口）：别名表只认 `timeoutMs/timeoutPolicy`，
            //   但部分流程（如 6 个财务场景）只写了 `timeoutSeconds`，
            //   于是 human_confirm 不带任何超时 → 前端回落到 30 分钟默认值
            //   （客户环境实测卡片显示"1707 秒后超时"，而定义是 180s）。
            //   这里补一条 seconds → ms 的兜底，不改既有 timeoutMs 优先级。
            if (!data.containsKey(HumanBehaviorKeys.TIMEOUT)) {
                Object sec = actConfig.get("timeoutSeconds");
                long ms = -1L;
                if (sec instanceof Number) {
                    ms = ((Number) sec).longValue() * 1000L;
                } else if (sec != null) {
                    try {
                        ms = Long.parseLong(String.valueOf(sec).trim()) * 1000L;
                    } catch (NumberFormatException ignore) {
                        ms = -1L;
                    }
                }
                if (ms > 0) {
                    data.put(HumanBehaviorKeys.TIMEOUT, ms);
                }
            }
            passthroughModeConfig(actConfig, data, mode);
            // ★ DEAD-CONFIG-001(2026-11-08)：白名单外的"超时类"键会被静默丢弃（如 timeoutSeconds /
            //   timeoutBehavior）——这里只补一条 WARN 让它可见，不建立别名、不改行为。
            warnUnconsumedTimeoutKeys(actDef, actConfig, instance);
        }

        // ★ 2026-11-10（路线3 P0）：统一 human_confirm 契约 —— 某些流程只配 actions
        //   （confirmed/partial/rejected），某些只配 options；这里把 actions 归一成 options，
        //   保证前端/自动化只需读 options 即可渲染候选。
        if (!data.containsKey(HumanBehaviorKeys.OPTIONS)) {
            Object rawActions = data.get(HumanBehaviorKeys.ACTIONS);
            if (rawActions instanceof List) {
                List<Map<String, Object>> opts = new java.util.ArrayList<>();
                for (Object o : (List<?>) rawActions) {
                    if (!(o instanceof Map)) continue;
                    Map<?, ?> a = (Map<?, ?>) o;
                    Object value = a.get("value") != null ? a.get("value")
                            : (a.get("id") != null ? a.get("id") : a.get("action"));
                    Object label = a.get("label") != null ? a.get("label") : value;
                    if (value == null) continue;
                    Map<String, Object> one = new LinkedHashMap<>();
                    one.put("value", String.valueOf(value));
                    one.put("label", label == null ? String.valueOf(value) : String.valueOf(label));
                    if (Boolean.TRUE.equals(a.get("primary"))) {
                        one.put("recommended", true);
                    }
                    opts.add(one);
                }
                if (!opts.isEmpty()) {
                    data.put(HumanBehaviorKeys.OPTIONS, opts);
                }
            }
        }
        // ★ 2026-11-10（阶段门 options 透传）：业务层通过 GateOptionsRegistry 注册的候选，
        //   由 ActivityDispatcher 暂存到实例 ctx（`_gateOptions`/`_gateMessage`）后在此装配。
        // ★ 2026-11-11（多步门修复）：**必须覆盖**定义里的 config.options —— 定义只声明了第一步
        //   （如 dbfirst-intent 的 READ_EXISTING/NEW_TABLE），多步门第二步（设计强度）若不覆盖，
        //   会一直下发第一步的 message/options，用户永远无法确认第二步。
        Object gateOptions = instance.getContext() == null ? null : instance.getContext().get("_gateOptions");
        if (gateOptions instanceof List && !((List<?>) gateOptions).isEmpty()) {
            data.put(HumanBehaviorKeys.OPTIONS, gateOptions);
        }
        Object gateMessage = instance.getContext() == null ? null : instance.getContext().get("_gateMessage");
        if (gateMessage != null && !String.valueOf(gateMessage).isEmpty()) {
            data.put(HumanBehaviorKeys.MESSAGE, String.valueOf(gateMessage));
        }
        // ★★★ 2026-11-15（意图门选项兜底 · 现场实测）：运行态 ActivityDefinition 的 config 可能被
        //   裁剪成只剩 `domainRole/stage/tags`（客户 8014 日志实证 70 次：configKeys=[domainRole, stage, tags]），
        //   而权威 definition.json 里是完整的（message/confirmType/options/timeoutSeconds 齐全）——
        //   ⇒ 引擎下发的 human_confirm 只能落到下面的「确认使用 / 重新选择」通用兜底，
        //   用户看不到业务分支（从钉钉导入 / 上传数据 / 查询规则 / 重新描述），
        //   只能先点「重新选择」再由对话侧二次追问。
        //   兜底口径：HUMAN 分支门（producedOutputs 含 selectedBranch 或 confirmType=CHOICE）
        //   在 options 缺失时，用**定义出边**（`selectedBranch == 'x'`）合成业务选项，
        //   与 SseEventPushListener 的 CHOICE 卡同源（BranchChoiceOptions 口径），把选择权交还用户。
        if (!data.containsKey(HumanBehaviorKeys.OPTIONS) && isBranchGate(actDef)) {
            List<Map<String, Object>> branchOptions =
                branchOptionsFromTransitions(actInstance, actDef);
            if (!branchOptions.isEmpty()) {
                data.put(HumanBehaviorKeys.OPTIONS, branchOptions);
                if (!data.containsKey(HumanBehaviorKeys.CONFIRM_TYPE)) {
                    data.put(HumanBehaviorKeys.CONFIRM_TYPE, "CHOICE");
                }
                // 选项已是业务分支时，文案不能再用「— 请确认是否继续」的通用确认语（与可选项语义矛盾）
                Object curMsg = data.get(HumanBehaviorKeys.MESSAGE);
                if (curMsg == null || String.valueOf(curMsg).trim().isEmpty()) {
                    data.put(HumanBehaviorKeys.MESSAGE, "请选择执行方式：");
                }
                log.info("[HumanBehaviorAssembler] 定义 config 缺 options → 已按出边分支合成业务选项: "
                    + "activity={}, branches={}", actDef.getActivityId(), branchOptions.size());
            }
        }
        // ★ 2026-11-10（路线2 修复）：声明 humanConfirmRequired 但未配置 actions/options 的活动
        //   （如 dbfirst-tables-query）默认给「确认 / 重新选择」两项，避免前端收到空候选确认卡。
        if (!data.containsKey(HumanBehaviorKeys.OPTIONS) && actDef.isHumanConfirmRequired()) {
            List<Map<String, Object>> defaults = new java.util.ArrayList<>();
            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("value", "confirmed");
            ok.put("label", "确认使用");
            ok.put("recommended", true);
            defaults.add(ok);
            Map<String, Object> redo = new LinkedHashMap<>();
            redo.put("value", "rejected");
            redo.put("label", "重新选择");
            defaults.add(redo);
            data.put(HumanBehaviorKeys.OPTIONS, defaults);
        }
        // ★ 2026-11-10（P2 复核）：HUMAN 类型节点（如 business-pipeline/human_business_confirm）只配
        //   config.operations / approvalActions，既无 actions 也无 options ⇒ human_confirm 的 options 为空，
        //   前端卡片没有可点候选（实测 HumanGate options=0）。这里按 humanMode 给最小可操作候选，
        //   值仍走 /confirm 的 confirmed/rejected 契约（APPROVAL 沿用 approvalActions 的动作码）。
        if (!data.containsKey(HumanBehaviorKeys.OPTIONS)
                && actDef.getType() == ActivityType.HUMAN
                && (mode == ActivityDefinition.HumanMode.CONFIRM
                    || mode == ActivityDefinition.HumanMode.APPROVAL)) {
            data.put(HumanBehaviorKeys.OPTIONS, defaultHumanOptions(data, mode));
        }

        // ★ 2026-11-12（上传门端点透传）：候选里带 followUp=FILE_UPLOAD 时，把 config 的
        //   uploadUrl / acceptTypes / maxFileSize 等一并带到事件；否则前端 UPLOAD_OR_CHOICE
        //   卡片拿不到端点，选文件后无目标可投（实测表现为"选了没反应"）。
        passthroughUploadGateConfig(actConfig, data);

        // ★ 2026-11-08 STRICT 人工门：抑制超时自动接受（fallbackStrategy / hooks.onTimeout）
        applyStrictTimeoutGate(data, actDef);

        // ★ C18(2026-09-10) 红线阈值 DSL：config.redlineWhen 命中 → 强制人工（等同 critical=true）
        // ★ 2026-10-24：`bpm.redline.enabled=false` 时整体关闭（含 config.critical），避免流程被人工拦截。
        if (redlineEnabled) {
            applyRedlineRule(data, actDef, instance);
        } else if (Boolean.TRUE.equals(data.get(HumanBehaviorKeys.CRITICAL))) {
            data.remove(HumanBehaviorKeys.CRITICAL);
            log.info("[HumanBehaviorAssembler] 财务红线已关闭(bpm.redline.enabled=false)，忽略 critical: activity={}",
                actDef.getActivityId());
        }

        // ===== 默认 message（确认语义单源：后端注入，前端不再重建） =====
        Object message = data.get(HumanBehaviorKeys.MESSAGE);
        if (message == null || message.toString().isEmpty()) {
            data.put(HumanBehaviorKeys.MESSAGE, defaultMessage(actDef, mode));
        }
        data.put("activityDisplayName", actDef.getDisplayName());

        // ===== paused 横幅字幕 =====
        String pausedSubtitle = actDef.getSubtitle("paused");
        if (pausedSubtitle != null) {
            data.put(HumanBehaviorKeys.PAUSED_SUBTITLE, pausedSubtitle);
        }

        // ===== 操作栏：操作集 + 权限（单一计算器，一次解析） =====
        try {
            List<HumanOperationEngine.HumanOperation> ops = operationEngine.getAvailableOperations(
                instance, actDef.getActivityId());
            List<Map<String, Object>> opsAsMap = new java.util.ArrayList<>();
            for (HumanOperationEngine.HumanOperation op : ops) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("code", op.getCode());
                m.put("label", op.getLabel());
                m.put("icon", op.getIcon());
                m.put("requiresDesignerDefinition", op.isRequiresDesignerDefinition());
                opsAsMap.add(m);
            }
            data.put(HumanBehaviorKeys.AVAILABLE_OPERATIONS, opsAsMap);
            data.put(HumanBehaviorKeys.OPERATION_PERMISSIONS, operationEngine.resolveOperationPermissions(
                instance, actDef.getActivityId(), actInstance, ops));
        } catch (Exception e) {
            // ★ 2026-11-08（流程权限窗口）：权限计算失败必须让用户看见（工作流手册要求）。
            //   历史上此处静默输出空操作集，导致“按钮消失”被当成正常现象，权限问题无法定位。
            throw new IllegalStateException("availableOperations 计算失败: activity="
                + actDef.getActivityId() + ", user=" + instance.getUserId(), e);
        }

        // ===== 权限面板透出（字段级/按钮级）=====
        ActivityAuthorization.Snapshot authorization = ActivityAuthorization.resolve(actDef, instance);
        // ★ 2026-11-08（流程权限窗口 · 裁决）：字段权限不再由本类本地合并，统一消费
        //   FormAccessResolver（表单真源侧唯一实现）。无覆盖配置时不调用，存量流程无影响。
        Map<String, String> fieldPermissions = resolveFieldPermissions(actDef, instance, mode, authorization);
        if (!fieldPermissions.isEmpty()) {
            data.put(HumanBehaviorKeys.FIELD_PERMISSIONS, fieldPermissions);
        }
        data.put(HumanBehaviorKeys.CAN_INSTEAD_SIGN, authorization.isCanInsteadSign());
        data.put(HumanBehaviorKeys.CAN_TAKE_BACK, authorization.isCanTakeBack());
        data.put(HumanBehaviorKeys.CAN_DELEGATE, authorization.isCanDelegate());
        if (authorization.getRightGroup() != null) {
            data.put(HumanBehaviorKeys.RIGHT_GROUP, authorization.getRightGroup());
        }
        // ★ 2026-11-09（角色授权模型）：把三类人员的真实人员/角色透出给运行时页面，
        //   使「选择办理人、阅办人」时能直接拿到角色解析后的人员，而不是裸角色码。
        if (!authorization.getReaderIds().isEmpty() || !authorization.getReaderRoles().isEmpty()) {
            Map<String, Object> readers = new LinkedHashMap<>();
            readers.put("personIds", new java.util.ArrayList<>(authorization.getReaderIds()));
            readers.put("roles", new java.util.ArrayList<>(authorization.getReaderRoles()));
            data.put("readerCandidates", readers);
        }
        if (!authorization.getInsteadSignIds().isEmpty() || !authorization.getInsteadSignRoles().isEmpty()) {
            Map<String, Object> signers = new LinkedHashMap<>();
            signers.put("personIds", new java.util.ArrayList<>(authorization.getInsteadSignIds()));
            signers.put("roles", new java.util.ArrayList<>(authorization.getInsteadSignRoles()));
            data.put("insteadSignCandidates", signers);
        }
        if (!authorization.getAuthorization().isEmpty()) {
            data.put("authorization", authorization.getAuthorization());
        }

        // ===== 当前等待操作 =====
        Object pendingOp = null;
        Map<String, Object> ctx = instance.getContext();
        if (ctx != null) {
            pendingOp = ctx.get(HumanBehaviorKeys.PENDING_OPERATION_CTX + actDef.getActivityId());
        }
        if (pendingOp == null && actInstance != null) {
            switch (actInstance.getStatus().name()) {
                case "PAUSED":    pendingOp = "RESUME";  break;
                case "WITHDRAWN": pendingOp = "WITHDRAW"; break;
                case "RETURNED":  pendingOp = "RETURN";  break;
                default: break;
            }
        }
        if (pendingOp != null) {
            data.put(HumanBehaviorKeys.PENDING_OPERATION, pendingOp);
        }

        // ===== 路由强制化（F-D8, 2026-09-05） =====
        attachRouteContext(data, instance, actDef, actInstance);
    }

    /**
     * 字段权限消费点（唯一接口：{@link FormAccessResolver}）。
     *
     * <p><b>不做本地合并</b>：合并顺序（right.fieldPerm &gt; 顶层 permissions 矩阵 &gt;
     * 字段 defaultAccess &gt; 环节默认）由表单真源侧实现。本方法只构造上下文、校验契约、
     * 把 r/rw/hidden 投影成前端可消费的 readOnly/hidden。</p>
     *
     * <p><b>错误策略</b>：配置了字段权限覆盖但没有注册解析器、或缺少 projectId/formRef、
     * 或返回值越界，一律抛异常；绝不返回空 Map 默认放行。</p>
     */
    private Map<String, String> resolveFieldPermissions(ActivityDefinition actDef, ProcessInstance instance,
                                                        ActivityDefinition.HumanMode mode,
                                                        ActivityAuthorization.Snapshot authorization) {
        boolean overrideConfigured = !authorization.getFieldPerm().isEmpty()
            || (actDef.getConfig() != null && actDef.getConfig().get("permissions") != null);
        if (!overrideConfigured) {
            return Map.of();
        }
        FormAccessResolver resolver = effectiveFormAccessResolver();
        if (resolver == null) {
            throw new IllegalStateException("FormAccessResolver 未注册：活动 " + actDef.getActivityId()
                + " 配置了字段权限覆盖，但表单真源侧解析器缺失。字段级权限必须在表单真源侧合并，"
                + "禁止在流程引擎本地兜底或默认放行。");
        }
        Map<String, Object> ctx = instance.getContext();
        // 绑定来源：实例上下文 > 实例工程 > 节点 config（顶层 projectId/formRef 由
        // VfsFlowDefinitionLoader 的 B3 回落下沉到 config，是登记后的权威来源）。
        // 三者都没有才算上下文缺失，仍然抛错，不默认放行。
        String projectId = firstNonBlank(ctx == null ? null : ctx.get("projectId"),
            ctx == null ? null : ctx.get("_projectId"),
            instance.getProjectId(),
            actDef.getConfig() == null ? null : actDef.getConfig().get("projectId"));
        String formRef = firstNonBlank(ctx == null ? null : ctx.get("formRef"),
            actDef.getConfig() == null ? null : actDef.getConfig().get("formRef"));
        if (projectId == null || formRef == null) {
            throw new IllegalStateException("字段权限解析缺少上下文：activity=" + actDef.getActivityId()
                + ", projectId=" + projectId + ", formRef=" + formRef);
        }
        Set<String> roles = readRoles(ctx);
        FormAccessContext accessContext = new FormAccessContext(projectId, formRef,
            actDef.getActivityId(), mode == null ? "" : mode.name(), instance.getUserId(), roles);
        Map<String, String> resolved = resolver.resolve(accessContext);
        if (resolved == null || resolved.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : resolved.entrySet()) {
            String raw = e.getValue() == null ? "" : e.getValue().trim().toLowerCase();
            switch (raw) {
                case FormAccessResolver.ACCESS_HIDDEN:
                    out.put(e.getKey(), "hidden");
                    break;
                case FormAccessResolver.ACCESS_READ:
                case "readonly":
                case "read_only":
                    out.put(e.getKey(), "readOnly");
                    break;
                case FormAccessResolver.ACCESS_READ_WRITE:
                case "readwrite":
                case "read_write":
                    // rw = 页面默认可写，不下发覆盖
                    break;
                default:
                    throw new IllegalArgumentException("FormAccessResolver 返回非法 access: field="
                        + e.getKey() + ", access=" + e.getValue());
            }
        }
        return out;
    }

    private static String firstNonBlank(Object... values) {
        if (values == null) return null;
        for (Object v : values) {
            if (v != null && !String.valueOf(v).trim().isEmpty()) return String.valueOf(v).trim();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> readRoles(Map<String, Object> ctx) {
        Set<String> roles = new LinkedHashSet<>();
        if (ctx == null) return roles;
        Object direct = ctx.get("roles");
        if (direct instanceof Iterable) {
            for (Object r : (Iterable<Object>) direct) {
                if (r != null && !String.valueOf(r).trim().isEmpty()) roles.add(String.valueOf(r).trim());
            }
        } else if (direct != null) {
            for (String r : String.valueOf(direct).split(",")) {
                if (!r.trim().isEmpty()) roles.add(r.trim());
            }
        }
        Object user = ctx.get("user");
        if (user instanceof Map) {
            Object ur = ((Map<String, Object>) user).get("roles");
            if (ur instanceof Iterable) {
                for (Object r : (Iterable<Object>) ur) {
                    if (r != null && !String.valueOf(r).trim().isEmpty()) roles.add(String.valueOf(r).trim());
                }
            }
        }
        return roles;
    }

    /**
     * ★ F-D8/D10 路由上下文装配（统一版，2026-09-05 冲突裁决）：
     *
     * <p><b>体系分离</b>：HUMAN 节点执行（本方法，routeOptions 前进+回退合一）
     * 与 HUMAN-tools（LLM 统一控制的确认工具/phaseOptions）分离——phaseOptions 不进本装配器。</p>
     *
     * <p><b>routeOptions 合一结构</b>（前进与回退同列表，以 direction 区分）：</p>
     * <ul>
     *   <li>FORWARD（前进）：活动出边，按 ActivityDef Transition 定义规则
     *       （label/condition/isDefault）；仅非并行（splitMode != AND_SPLIT）下发。
     *       用户选择经 ROUTE_TO 强制执行（跳过条件判断）。</li>
     *   <li>BACKWARD（回退）：映射 ctworkflow 回退判断——
     *       ①显示定义是否可回退 = DESIGNER `config.operations` 含 RETURN 或存在 BACKWARD 转移定义；
     *       ②可回退列表权限 = `config.rollbackScope`：`participated`（默认，参与过的=本实例 COMPLETED 环节）
     *       / `any`（任意节点=定义内全部活动，排除当前与END）；
     *       ③BACKWARD 转移定义的目标始终纳入（fromDefinition=true）。
     *       用户选择经 RETURN 的 params.targetActivityId 精确退回。</li>
     * </ul>
     * 定义树来自 {@code actInstance.getProcessDefinition()}（ActivityDispatcher 执行时注入）；
     * 不可得时静默省略键（前端按无路由处理，不伪造）。历史 rollbackTargets 键已合并移除。
     */
    private void attachRouteContext(Map<String, Object> data, ProcessInstance instance,
                                    ActivityDefinition actDef, ActivityInstance actInstance) {
        try {
            net.ooder.scene.flow.definition.ProcessDefinition procDef =
                actInstance != null ? actInstance.getProcessDefinition() : actDef.getProcessDefinition();
            if (procDef == null) {
                return;
            }

            boolean parallel = actDef.getSplitMode() == net.ooder.bpm.metadata.enums.SplitMode.AND_SPLIT;
            List<Map<String, Object>> routeOptions = new java.util.ArrayList<>();

            // ===== FORWARD：按 Transition 定义规则（非并行才下发） =====
            List<net.ooder.scene.flow.definition.Transition> transitions = procDef.getTransitions();
            if (!parallel && transitions != null) {
                for (net.ooder.scene.flow.definition.Transition t : transitions) {
                    if (!actDef.getActivityId().equals(t.getSourceId())) continue;
                    if (t.getDirection() != null && t.getDirection().name().contains("BACKWARD")) continue;
                    routeOptions.add(routeEntry(t, procDef, "FORWARD", false));
                }
            }

            // ===== BACKWARD：ctworkflow 回退判断映射 =====
            Map<String, Object> actConfig = actDef.getConfig();
            boolean returnOpDefined = actConfig != null && actConfig.get("operations") instanceof List
                && ((List<?>) actConfig.get("operations")).contains("RETURN");
            List<net.ooder.scene.flow.definition.Transition> backwardDefs = new java.util.ArrayList<>();
            if (transitions != null) {
                for (net.ooder.scene.flow.definition.Transition t : transitions) {
                    if (actDef.getActivityId().equals(t.getSourceId())
                        && t.getDirection() != null && t.getDirection().name().contains("BACKWARD")) {
                        backwardDefs.add(t);
                    }
                }
            }
            boolean rollbackAllowed = returnOpDefined || !backwardDefs.isEmpty();
            if (rollbackAllowed) {
                String rollbackScope = actConfig != null && actConfig.get("rollbackScope") != null
                    ? actConfig.get("rollbackScope").toString() : "participated";
                java.util.Set<String> seen = new java.util.HashSet<>();
                // ① 显示定义的 BACKWARD 转移目标（fromDefinition=true）
                for (net.ooder.scene.flow.definition.Transition t : backwardDefs) {
                    routeOptions.add(routeEntry(t, procDef, "BACKWARD", true));
                    seen.add(t.getTargetId());
                }
                // ② 权限范围扩展：participated=本实例 COMPLETED 环节；any=定义内全部活动
                if ("any".equals(rollbackScope)) {
                    if (procDef.getActivities() != null) {
                        for (ActivityDefinition a : procDef.getActivities()) {
                            if (a.getActivityId() == null || seen.contains(a.getActivityId())
                                || a.getActivityId().equals(actDef.getActivityId())) continue;
                            if (a.getType() == ActivityType.END) continue;
                            routeOptions.add(backwardEntry(a.getActivityId(),
                                resolveActivityDisplayName(procDef, a.getActivityId()), false));
                            seen.add(a.getActivityId());
                        }
                    }
                } else { // participated（默认）
                    if (instance.getSwimLaneInstances() != null) {
                        for (net.ooder.scene.flow.instance.SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                            if (lane == null || lane.getActivities() == null) continue;
                            for (ActivityInstance ai : lane.getActivities()) {
                                if (ai == null || ai.getActivityId() == null || seen.contains(ai.getActivityId())) continue;
                                if (ai.getActivityId().equals(actDef.getActivityId())) continue;
                                if (ai.getStatus() == net.ooder.bpm.enums.ActivityStatus.COMPLETED) {
                                    routeOptions.add(backwardEntry(ai.getActivityId(),
                                        ai.getActivityDefinition() != null
                                            && ai.getActivityDefinition().getDisplayName() != null
                                            ? ai.getActivityDefinition().getDisplayName() : ai.getActivityId(), false));
                                    seen.add(ai.getActivityId());
                                }
                            }
                        }
                    }
                }
            }

            if (!routeOptions.isEmpty()) {
                data.put(HumanBehaviorKeys.ROUTE_OPTIONS, routeOptions);
            }
        } catch (Exception e) {
            log.warn("[HumanBehaviorAssembler] 路由上下文装配失败(非致命): activity={}, error={}",
                actDef.getActivityId(), e.getMessage());
        }
    }

    /** 是否为「分支选择门」—— 产出 selectedBranch，或定义显式声明 confirmType=CHOICE。 */
    private boolean isBranchGate(ActivityDefinition actDef) {
        if (actDef == null) return false;
        if (actDef.getProducedOutputs() != null && actDef.getProducedOutputs().contains("selectedBranch")) {
            return true;
        }
        Map<String, Object> cfg = actDef.getConfig();
        return cfg != null && "CHOICE".equalsIgnoreCase(String.valueOf(cfg.get("confirmType")));
    }

    /** 分支条件 {@code selectedBranch == 'x'}（单/双引号、允许空格） */
    private static final java.util.regex.Pattern BRANCH_COND =
        java.util.regex.Pattern.compile("selectedBranch\\s*==\\s*['\"]([^'\"]+)['\"]");

    /**
     * ★ 2026-11-15：用定义出边合成业务选项（运行态 config.options 缺失时的兜底）。
     *
     * <p>只取带 {@code selectedBranch == 'x'} 条件的 FORWARD 出边（无条件的默认兜底边不作为可选项），
     * 按 value 去重；label 优先取转移上的 label，其次目标活动 displayName，最后回落 value。</p>
     */
    private List<Map<String, Object>> branchOptionsFromTransitions(ActivityInstance actInstance,
                                                                   ActivityDefinition actDef) {
        List<Map<String, Object>> out = new java.util.ArrayList<>();
        try {
            net.ooder.scene.flow.definition.ProcessDefinition procDef =
                actInstance != null ? actInstance.getProcessDefinition() : actDef.getProcessDefinition();
            if (procDef == null || procDef.getTransitions() == null) {
                return out;
            }
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (net.ooder.scene.flow.definition.Transition t : procDef.getTransitions()) {
                if (t == null || !actDef.getActivityId().equals(t.getSourceId())) continue;
                if (t.getDirection() != null && t.getDirection().name().contains("BACKWARD")) continue;
                String cond = t.getCondition();
                if (cond == null) continue;
                java.util.regex.Matcher m = BRANCH_COND.matcher(cond);
                if (!m.find()) continue;
                String value = m.group(1);
                if (value == null || value.trim().isEmpty() || !seen.add(value)) continue;
                String label = t.getLabel();
                if (label == null || label.trim().isEmpty()) {
                    label = resolveActivityDisplayName(procDef, t.getTargetId());
                }
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("value", value);
                one.put("label", label == null || label.trim().isEmpty() ? value : label);
                out.add(one);
            }
        } catch (Exception e) {
            log.warn("[HumanBehaviorAssembler] 分支选项合成失败(非致命): activity={}, error={}",
                actDef != null ? actDef.getActivityId() : null, e.getMessage());
        }
        return out;
    }

    private Map<String, Object> routeEntry(net.ooder.scene.flow.definition.Transition t,
                                           net.ooder.scene.flow.definition.ProcessDefinition procDef,
                                           String direction, boolean fromDefinition) {
        Map<String, Object> opt = new LinkedHashMap<>();
        opt.put("activityId", t.getTargetId());
        String targetName = t.getLabel() != null && !t.getLabel().isEmpty()
            ? t.getLabel() : resolveActivityDisplayName(procDef, t.getTargetId());
        opt.put("displayName", targetName);
        opt.put("direction", direction);
        opt.put("fromDefinition", fromDefinition);
        if (t.getCondition() != null) opt.put("condition", t.getCondition());
        if ("FORWARD".equals(direction)) opt.put("isDefault", t.getIsDefault());
        return opt;
    }

    private Map<String, Object> backwardEntry(String activityId, String displayName, boolean fromDefinition) {
        Map<String, Object> opt = new LinkedHashMap<>();
        opt.put("activityId", activityId);
        opt.put("displayName", displayName);
        opt.put("direction", "BACKWARD");
        opt.put("fromDefinition", fromDefinition);
        return opt;
    }

    private String resolveActivityDisplayName(net.ooder.scene.flow.definition.ProcessDefinition procDef,
                                              String activityId) {
        if (procDef.getActivities() != null) {
            for (ActivityDefinition a : procDef.getActivities()) {
                if (activityId.equals(a.getActivityId()) && a.getDisplayName() != null) {
                    return a.getDisplayName();
                }
            }
        }
        return activityId;
    }

    /**
     * HUMAN 节点的最小候选集（仅在定义既无 actions 也无 options 时使用）。
     *
     * <p>APPROVAL：优先把 {@code config.approvalActions} 的动作码转成候选（APPROVE/REJECT/
     * REQUEST_CHANGES → 通过/驳回/请求修改），未配置时退回「通过/驳回」；
     * CONFIRM：退回「确认/取消」。值保持 /confirm 的决策契约，不改路由语义。</p>
     */
    private static List<Map<String, Object>> defaultHumanOptions(Map<String, Object> data,
                                                                 ActivityDefinition.HumanMode mode) {
        List<Map<String, Object>> opts = new java.util.ArrayList<>();
        if (mode == ActivityDefinition.HumanMode.APPROVAL) {
            Object rawActions = data.get(HumanBehaviorKeys.APPROVAL_ACTIONS);
            if (rawActions instanceof List) {
                for (Object o : (List<?>) rawActions) {
                    String code = o == null ? "" : String.valueOf(o).trim();
                    if (code.isEmpty()) {
                        continue;
                    }
                    opts.add(humanOption(code, approvalLabel(code), opts.isEmpty()));
                }
            }
            if (opts.isEmpty()) {
                opts.add(humanOption("approved", "通过", true));
                opts.add(humanOption("rejected", "驳回", false));
            }
            return opts;
        }
        opts.add(humanOption("confirmed", "确认", true));
        opts.add(humanOption("rejected", "取消", false));
        return opts;
    }

    private static Map<String, Object> humanOption(String value, String label, boolean recommended) {
        Map<String, Object> one = new LinkedHashMap<>();
        one.put("value", value);
        one.put("label", label);
        if (recommended) {
            one.put("recommended", true);
        }
        return one;
    }

    private static String approvalLabel(String code) {
        switch (code.toUpperCase()) {
            case "APPROVE":
                return "通过";
            case "REJECT":
                return "驳回";
            case "REQUEST_CHANGES":
                return "请求修改";
            default:
                return code;
        }
    }

    /** 上传门透传键（仅当候选含 followUp=FILE_UPLOAD 时生效） */
    private static final List<String> UPLOAD_GATE_KEYS = Arrays.asList(
        "uploadUrl", "acceptTypes", "maxFileSize", "maxFileCount", "multiFile",
        "category", "skipUploadLabel", "skipUploadTitle", "skipUploadBusyText");

    /**
     * 上传门端点透传：`config.options` 中任一项声明 {@code followUp=FILE_UPLOAD} 时，
     * 把 {@link #UPLOAD_GATE_KEYS} 白名单键从活动 config 复制到事件载荷。
     *
     * <p>不猜端点：config 没有 {@code uploadUrl} 就不补，保持"未配置即不渲染上传"的原意。</p>
     */
    private void passthroughUploadGateConfig(Map<String, Object> actConfig, Map<String, Object> data) {
        if (actConfig == null || !hasUploadFollowUp(data.get(HumanBehaviorKeys.OPTIONS))) {
            return;
        }
        for (String key : UPLOAD_GATE_KEYS) {
            Object v = actConfig.get(key);
            if (v != null && !data.containsKey(key)) {
                data.put(key, v);
            }
        }
    }

    private static boolean hasUploadFollowUp(Object options) {
        if (!(options instanceof List)) {
            return false;
        }
        for (Object o : (List<?>) options) {
            if (!(o instanceof Map)) {
                continue;
            }
            Object followUp = ((Map<?, ?>) o).get("followUp");
            if (followUp != null && "FILE_UPLOAD".equalsIgnoreCase(String.valueOf(followUp).trim())) {
                return true;
            }
        }
        return false;
    }

    /** 模式专属 config 透传（FORM/APPROVAL/DELEGATE；CONFIRM/EXCEPTION 无专属键） */
    private void passthroughModeConfig(Map<String, Object> actConfig, Map<String, Object> data,
                                       ActivityDefinition.HumanMode mode) {
        switch (mode) {
            case FORM:
                copyIfPresent(actConfig, data, HumanBehaviorKeys.FORM_SCHEMA, HumanBehaviorKeys.FORM_SCHEMA);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.FORM_FIELDS, HumanBehaviorKeys.FORM_FIELDS);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.REQUIRED_FIELDS, HumanBehaviorKeys.REQUIRED_FIELDS);
                break;
            case APPROVAL:
                copyIfPresent(actConfig, data, HumanBehaviorKeys.APPROVERS, HumanBehaviorKeys.APPROVERS);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.APPROVAL_LEVEL, HumanBehaviorKeys.APPROVAL_LEVEL);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.APPROVAL_ACTIONS, HumanBehaviorKeys.APPROVAL_ACTIONS);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.APPROVAL_TIMEOUT, HumanBehaviorKeys.APPROVAL_TIMEOUT);
                break;
            case DELEGATE:
                copyIfPresent(actConfig, data, HumanBehaviorKeys.DELEGATE_TARGETS, HumanBehaviorKeys.DELEGATE_TARGETS);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.DELEGATE_MODE, HumanBehaviorKeys.DELEGATE_MODE);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.DELEGATE_OPTIONS, HumanBehaviorKeys.DELEGATE_OPTIONS);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.H2A_CONFIG, HumanBehaviorKeys.H2A_CONFIG);
                copyIfPresent(actConfig, data, HumanBehaviorKeys.WITHDRAW_ENABLED, HumanBehaviorKeys.WITHDRAW_ENABLED);
                break;
            case CONFIRM:
            case EXCEPTION_INTERVENTION:
            default:
                break;
        }
    }

    /**
     * ★ C18(2026-09-10) 红线阈值 DSL 装配：{@code config.redlineWhen} 命中 → {@code critical=true} + 命中依据。
     *
     * <p>与 {@code config.critical} 的关系是"或"：{@code critical=true} 表示该节点恒为红线；
     * {@code redlineWhen} 按运行时数据判定（金额/对外承诺）。本方法**只置真、不置假**，
     * 故显式 {@code critical=true} 不会被表达式未命中覆盖。</p>
     *
     * <p>表达式未配置 → 直接返回（存量定义零回归）；求值异常 → fail-closed（按红线处理），
     * 绝不把异常静默记成"非红线"。</p>
     */
    private void applyRedlineRule(Map<String, Object> data, ActivityDefinition actDef, ProcessInstance instance) {
        Map<String, Object> actConfig = actDef.getConfig();
        Object expr = actConfig != null ? actConfig.get(HumanBehaviorKeys.REDLINE_WHEN) : null;
        if (expr == null || String.valueOf(expr).trim().isEmpty()) {
            return;
        }
        RedlineRuleEvaluator.Result r;
        try {
            r = redlineRuleEvaluator.evaluate(String.valueOf(expr), instance.getContext());
        } catch (Exception e) {
            r = null;
            log.warn("[HumanBehaviorAssembler] 红线条件求值异常，按红线处理(fail-closed): activity={}, err={}",
                actDef.getActivityId(), e.getMessage());
            data.put(HumanBehaviorKeys.CRITICAL, Boolean.TRUE);
            data.put(HumanBehaviorKeys.REDLINE_REASON, "红线条件求值异常(按红线处理): " + expr);
            return;
        }
        if (!r.isMatched()) {
            return;
        }
        data.put(HumanBehaviorKeys.CRITICAL, Boolean.TRUE);
        data.put(HumanBehaviorKeys.REDLINE_REASON, r.getReason());
        if (r.isDegraded()) {
            log.warn("[HumanBehaviorAssembler] 红线条件无法解析，按红线处理(fail-closed): activity={}, reason={}",
                actDef.getActivityId(), r.getReason());
        } else {
            log.info("[HumanBehaviorAssembler] 红线命中，强制人工: activity={}, reason={}",
                actDef.getActivityId(), r.getReason());
        }
    }

    private String defaultMessage(ActivityDefinition actDef, ActivityDefinition.HumanMode mode) {
        switch (mode) {
            case FORM:                   return actDef.getDisplayName() + " — 请填写表单后提交";
            case APPROVAL:               return actDef.getDisplayName() + " — 请审批";
            case DELEGATE:               return actDef.getDisplayName() + " — 请选择委托目标";
            case EXCEPTION_INTERVENTION: return actDef.getDisplayName() + " — 发生异常,请干预";
            case CONFIRM:
            default:                     return actDef.getDisplayName() + " — 请确认是否继续";
        }
    }

    private void copyIfPresent(Map<String, Object> src, Map<String, Object> dst, String srcKey, String dstKey) {
        Object v = src.get(srcKey);
        if (v != null) {
            dst.put(dstKey, v);
        }
    }

    /**
     * ★ 2026-11-08（STRICT 人工门）：抑制 HUMAN 事件载荷里的「超时自动接受」。
     *
     * <p><b>为什么必须在这里做</b>：引擎已把三条自动放行入口收口为「等人工」，
     * 但超时自动接受走的是另一条链——{@code hooks.onTimeout=AUTO_ACCEPT} /
     * {@code fallbackStrategy=auto_accept} 由前端确认卡或 ooder-pro 的
     * {@code BuildConfirmManager.resolveTimeoutResult} 消费。若只改引擎，超时会照样自动放行，
     * "等人"依旧不成立。</p>
     *
     * <p><b>改写规则</b>（仅 STRICT；LEGACY 原样不动）：</p>
     * <ul>
     *   <li>{@code fallbackStrategy} 为自动接受值（auto_accept / AUTO_ACCEPT / AUTO_ACCEPT_PARTIAL / AUTO_CONFIRM）
     *       → 改写为 {@code ESCALATE_HUMAN}；</li>
     *   <li>{@code hooks.onTimeout} 为 AUTO_ACCEPT → 复制 hooks 后剔除该键（不就地修改活动定义的 Map）。</li>
     * </ul>
     * <p>每次改写都落 WARN + {@code humanGateStrictSuppressed} 标记，抑制不静默。</p>
     */
    private void applyStrictTimeoutGate(Map<String, Object> data, ActivityDefinition actDef) {
        if (!isHumanGateStrict()) {
            return;
        }
        List<String> rewritten = new java.util.ArrayList<>();

        Object fallbackObj = data.get(HumanBehaviorKeys.FALLBACK_STRATEGY);
        if (fallbackObj != null && isAutoAcceptValue(String.valueOf(fallbackObj))) {
            data.put(HumanBehaviorKeys.FALLBACK_STRATEGY, HumanBehaviorKeys.TIMEOUT_FALLBACK_ESCALATE);
            rewritten.add("fallbackStrategy=" + fallbackObj + "→" + HumanBehaviorKeys.TIMEOUT_FALLBACK_ESCALATE);
        }

        Object hooksObj = data.get(HumanBehaviorKeys.HOOKS);
        if (hooksObj instanceof Map) {
            Map<?, ?> hooks = (Map<?, ?>) hooksObj;
            Object onTimeout = hooks.get("onTimeout");
            if (onTimeout != null && isAutoAcceptValue(String.valueOf(onTimeout))) {
                // 复制后改写：data.hooks 与 actDef.getConfig().hooks 是同一引用，不能就地删
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : hooks.entrySet()) {
                    copy.put(String.valueOf(e.getKey()), e.getValue());
                }
                copy.remove("onTimeout");
                data.put(HumanBehaviorKeys.HOOKS, copy);
                rewritten.add("hooks.onTimeout=" + onTimeout + "→剔除");
            }
        }

        if (!rewritten.isEmpty()) {
            String detail = String.join(";", rewritten);
            data.put(HumanBehaviorKeys.GATE_STRICT_SUPPRESSED, Boolean.TRUE);
            data.put(HumanBehaviorKeys.GATE_STRICT_SUPPRESSED_DETAIL, detail);
            log.warn("[HumanBehaviorAssembler] STRICT 人工门抑制超时自动接受: activity={}, {}, gateMode={}",
                actDef.getActivityId(), detail, humanGateMode);
        }
    }

    /** ★ DEAD-CONFIG-001：超时/降级类键（白名单外命中即 WARN） */
    private static final java.util.regex.Pattern UNCONSUMED_TIMEOUT_LIKE =
        java.util.regex.Pattern.compile("(?i).*(timeout|fallback|expire|deadline).*");

    /**
     * ★ DEAD-CONFIG-001：装配时未识别的"超时类"config 键 → WARN（定义名/活动 id/键名/键值）。
     *
     * <p>只做"响"，不做"通"：不建立别名、不改 fallback 行为、不改任何 definition.json。
     * 让 {@code timeoutSeconds} / {@code timeoutBehavior} 这类键在日志里立刻暴露，
     * 而不是被白名单静默吞掉后表现为"配了 180 秒、实际 30 分钟"。</p>
     */
    private void warnUnconsumedTimeoutKeys(ActivityDefinition actDef, Map<String, Object> actConfig,
                                           ProcessInstance instance) {
        for (Map.Entry<String, Object> e : actConfig.entrySet()) {
            String key = e.getKey();
            if (key == null || !UNCONSUMED_TIMEOUT_LIKE.matcher(key).matches()) {
                continue;
            }
            if (GENERIC_CONFIRM_KEYS.contains(key)
                || HumanBehaviorKeys.CONFIG_TO_EVENT_ALIAS.containsKey(key)) {
                continue;
            }
            log.warn("[HumanBehaviorAssembler] ★ DEAD-CONFIG 未识别超时键(按不存在处理，不会生效): "
                    + "definition={}, activity={}, key={}, value={}",
                instance != null ? instance.getDefinitionId() : "-",
                actDef.getActivityId(), key, e.getValue());
        }
    }

    private boolean isHumanGateStrict() {
        return !"LEGACY".equalsIgnoreCase(humanGateMode == null ? "" : humanGateMode.trim());
    }

    /** 自动接受值域（大小写不敏感）——含部分采纳：STRICT 下一律不放行 */
    private boolean isAutoAcceptValue(String v) {
        return "auto_accept".equalsIgnoreCase(v)
            || "AUTO_ACCEPT".equalsIgnoreCase(v)
            || "AUTO_ACCEPT_PARTIAL".equalsIgnoreCase(v)
            || "AUTO_CONFIRM".equalsIgnoreCase(v);
    }
}
