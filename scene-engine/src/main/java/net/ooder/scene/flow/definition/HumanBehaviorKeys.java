package net.ooder.scene.flow.definition;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * HUMAN 行为属性字典 — 三个产出点共用的键名单一权威源。
 *
 * <p><b>背景</b>（docs/HUMAN域方法审计与行为属性对齐方案-20260905.md §四）：
 * HUMAN 行为属性存在三个产出点，历史上键名各自漂移，每新增一个模式属性需改 3+1 处：</p>
 * <ul>
 *   <li><b>P1</b> {@code SseEventEmitter.emitHumanConfirmRequiredEvent} → human_confirm 事件</li>
 *   <li><b>P2</b> {@code SseEventPushListener}(ooder-pro) onActivityPaused → flow_step(paused) 事件</li>
 *   <li><b>P3</b> {@code HumanContextHelper.writeHumanModeContext} → instance context（{@code _} 前缀键）</li>
 * </ul>
 *
 * <p><b>约定</b>：事件键（P1/P2）使用本类常量；context 键（P3）= {@link #CTX_PREFIX} + 事件键；
 * P1/P2 交集字段必须逐键相等（对齐验收基线 #2）。uiType 值域由
 * {@link HumanMode#getUiType()} 单源定义（bug-1 修复后的唯一来源）。</p>
 *
 * @since 2026-09-05
 */
public final class HumanBehaviorKeys {

    private HumanBehaviorKeys() {
    }

    // ===== 定位与去重（P1/P2 交集） =====

    /** 流程实例ID（SseEventDto.processInstId 同义；human_confirm 侧历史名为 processInstanceId） */
    public static final String PROCESS_INSTANCE_ID = "processInstanceId";
    /** 活动定义ID */
    public static final String ACTIVITY_ID = "activityId";
    /** 活动实例ID — 前端注入 activity-body 的唯一渲染锚点（P0 约定：必填，缺失时后端合成） */
    public static final String ACTIVITY_INST_ID = "activityInstId";
    /** 确认去重/回传键 — human_confirm 侧 = processInstanceId（/confirm 端点按实例 resume） */
    public static final String CONFIRM_ID = "confirmId";
    /** 时间戳 */
    public static final String TIMESTAMP = "timestamp";

    // ===== 模式与面板分派 =====

    /** 人工模式：{@link HumanMode#getCode()} */
    public static final String HUMAN_MODE = "humanMode";
    /**
     * 面板分派标识（唯一键）：值域 = {@link HumanMode#getUiType()}
     * （confirm_panel/form_panel/approval_panel/delegate_panel/exception_panel）。
     * 历史 P2 双名 {@code humanModeUiType} 已随 F4 装配器单源化移除（2026-09-05）。
     */
    public static final String UI_TYPE = "uiType";

    // ===== 通用确认属性（config 白名单透传） =====

    public static final String CONFIRM_TYPE = "confirmType";
    public static final String MESSAGE = "message";
    /**
     * ★ 2026-11-09：CHOICE 确认门的候选选项（config.options → 事件 options）。
     *
     * <p>定义侧 {@code config.options}（[{label,value,description,followUp,recommended}]）
     * 此前不在白名单，装配时被静默丢弃 ⇒ 前端只收到 confirmType=CHOICE 却无选项可点。</p>
     */
    public static final String OPTIONS = "options";
    public static final String TIMEOUT = "timeout";
    public static final String FALLBACK_STRATEGY = "fallbackStrategy";
    /**
     * ★ P1 键名断链修复(2026-09-08): 活动面板写入的 config 键名（HumanOperationConfig path）
     * 与事件载荷键名(TIMEOUT/FALLBACK_STRATEGY)不一致，装配器需按此别名透传，否则配置静默丢失。
     */
    public static final String ACTIVITY_TIMEOUT_MS = "timeoutMs";
    public static final String ACTIVITY_TIMEOUT_POLICY = "timeoutPolicy";

    /**
     * ★ PA-15（2026-09-11 属性体系对齐）：活动 config 键 → 事件载荷键的**别名表（单一权威源）**。
     *
     * <p>面板 {@code @BpmField.path} 写入的是 {@code config.timeoutMs} / {@code config.timeoutPolicy}，
     * 而事件消费方（前端确认卡 / SseEventAssembler / AgentEventConfig）读的是
     * {@code timeout} / {@code fallbackStrategy}（历史命名）。此前该"同一语义两套键名"的事实
     * 只存在于装配器的两行硬编码里，无法被 schema（PA-32 的 consumer 提示）与文档引用。</p>
     *
     * <p>键 = 活动 config 键，值 = 事件载荷键。装配器按本表逐项别名透传（同名键保留，
     * 兼容手改 JSON 的旧键）。<b>改键名或新增别名请只改此表。</b></p>
     */
    public static final Map<String, String> CONFIG_TO_EVENT_ALIAS;
    static {
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put(ACTIVITY_TIMEOUT_MS, TIMEOUT);
        aliases.put(ACTIVITY_TIMEOUT_POLICY, FALLBACK_STRATEGY);
        CONFIG_TO_EVENT_ALIAS = Collections.unmodifiableMap(aliases);
    }

    public static final String ACTIONS = "actions";
    public static final String KNOWLEDGE_REF = "knowledgeRef";
    public static final String HOOKS = "hooks";
    /** paused 横幅字幕（actDef.getSubtitle("paused")） */
    public static final String PAUSED_SUBTITLE = "pausedSubtitle";
    /**
     * ★ C17(2026-09-10): 强制人工标记 —— DESIGNER 在 HUMAN 节点 config 声明 {@code critical=true} 时透传，
     * 前端据此**短路 flash 自动放行**（{@code NlpChatInline._renderHumanConfirm} 判 critical/isCritical）。
     * 用于「钱 / 合同 / 对外承诺」等不可自动放行的节点。
     */
    public static final String CRITICAL = "critical";
    /**
     * ★ C18(2026-09-10): 红线阈值 DSL —— HUMAN 节点 config 键（**非事件键**，不随白名单透传）。
     * 条件表达式命中时视同 {@code critical=true}（前端短路自动放行 + 超时禁止自动通过）。
     * 语法/语义见 {@link RedlineRuleEvaluator}。用于「金额超过 X 必须人工」「对外承诺必须人工」。
     */
    public static final String REDLINE_WHEN = "redlineWhen";
    /**
     * ★ C18(2026-09-10): 红线命中依据（事件键）—— 装配器在表达式命中时下发，
     * 供前端展示"为什么必须人工"（如 {@code amount>50000 → 命中红线（amount=120000）}）。
     */
    public static final String REDLINE_REASON = "redlineReason";
    /**
     * ★ 2026-11-08（STRICT 人工门）：超时自动接受被抑制标记（事件键，布尔）。
     * 装配器在 {@code bpm.human.gate-mode=STRICT} 时把 {@code fallbackStrategy=auto_accept}
     * 与 {@code hooks.onTimeout=AUTO_ACCEPT} 统一改写为 {@code ESCALATE_HUMAN} 并置本标记，
     * 供前端/审计确认"此处不是自动放行，而是升级人工"。
     */
    public static final String GATE_STRICT_SUPPRESSED = "humanGateStrictSuppressed";
    /** ★ 2026-11-08：STRICT 抑制明细（被改写的原值，如 {@code fallbackStrategy:auto_accept;hooks.onTimeout:AUTO_ACCEPT}） */
    public static final String GATE_STRICT_SUPPRESSED_DETAIL = "humanGateStrictSuppressionDetail";
    /** ★ 2026-11-08：STRICT 下超时兜底策略（不放行、升级人工） */
    public static final String TIMEOUT_FALLBACK_ESCALATE = "ESCALATE_HUMAN";

    // ===== FORM 专属 =====
    // 注：formSubmitEndpoint 已删除（2026-09-05）—— 历史上透传到前端后无任何引用（伪配置），
    //     表单提交统一走 /confirm（resumeActivity）。依据：闭环分析 GAP#5。

    public static final String FORM_SCHEMA = "formSchema";
    public static final String FORM_FIELDS = "fields";
    public static final String REQUIRED_FIELDS = "requiredFields";
    /**
     * ★ 2026-11-08（流程权限窗口）：字段级权限（activity.right.fieldPerm / config.fieldPerm）。
     * 形如 {@code {fieldName: "hidden"|"readOnly"|"editable"}}，由展示端与表单定义 permissions 合并。
     */
    public static final String FIELD_PERMISSIONS = "fieldPermissions";
    /** 节点级权限开关（设计器权限面板 right.*） — 供审批页按钮显示/置灰。 */
    public static final String CAN_INSTEAD_SIGN = "canInsteadSign";
    public static final String CAN_TAKE_BACK = "canTakeBack";
    public static final String CAN_DELEGATE = "canDelegate";
    public static final String RIGHT_GROUP = "rightGroup";

    // ===== APPROVAL 专属 =====

    public static final String APPROVERS = "approvers";
    public static final String APPROVAL_LEVEL = "approvalLevel";
    public static final String APPROVAL_ACTIONS = "approvalActions";
    public static final String APPROVAL_TIMEOUT = "approvalTimeout";

    // ===== DELEGATE 专属 =====

    public static final String DELEGATE_TARGETS = "delegateTargets";
    public static final String DELEGATE_MODE = "delegateMode";
    public static final String DELEGATE_OPTIONS = "delegateOptions";
    public static final String H2A_CONFIG = "h2aConfig";
    public static final String WITHDRAW_ENABLED = "withdrawEnabled";

    // ===== 操作栏（P2 权威源；P3 例外介入旁路） =====

    /** 可用操作集 — 单一计算器：HumanOperationEngine.getAvailableOperations */
    public static final String AVAILABLE_OPERATIONS = "availableOperations";
    /** 操作权限校验结果（available/disabled+reason） */
    public static final String OPERATION_PERMISSIONS = "operationPermissions";
    /** 当前等待响应的操作（PAUSED→RESUME 等退化推断） */
    public static final String PENDING_OPERATION = "pendingOperation";
    /** 阶段出口 HUMAN 决策选项 */
    public static final String PHASE_OPTIONS = "phaseOptions";

    // ===== 路由强制化（F-D8/D10, 2026-09-05 冲突裁决统一版） =====

    /**
     * 统一路由选项（前进+回退合一，direction 区分）：
     * FORWARD=[{activityId, displayName, condition, isDefault, direction:"FORWARD"}]
     *   —— 按 ActivityDef Transition 定义规则；非并行(≠AND_SPLIT)下发；≥2 强制选择框、==1 "下一步"；
     *      ROUTE_TO 强制执行。历史 nextRouteDefs（例外面板）与 rollbackTargets 均已合并入此键。
     * BACKWARD=[{activityId, displayName, direction:"BACKWARD", fromDefinition}]
     *   —— ctworkflow 回退判断映射：显示定义(operations 含 RETURN 或 BACKWARD 转移)决定是否可回退；
     *      rollbackScope=participated(默认,COMPLETED 环节)/any(任意节点) 决定列表权限。
     *      RETURN 的 params.targetActivityId 精确退回。
     * phaseOptions 不属本键——HUMAN-tools(LLM 统一控制)体系，与 HUMAN 节点执行分离。
     */
    public static final String ROUTE_OPTIONS = "routeOptions";

    // ===== EXCEPTION_INTERVENTION 专属（升级旁路 → 待并入标准通道） =====

    public static final String FAILED_ACTIVITY_ID = "failedActivityId";
    public static final String REASON_CODE = "reasonCode";
    public static final String OCCURRED_AT = "occurredAt";
    public static final String GLOBAL_BACKWARD_COUNT = "globalBackwardCount";
    public static final String RETRY_EXCEEDED = "retryExceeded";
    public static final String EXCEPTION_CONTEXT = "exceptionContext";

    // ===== P3 context 键规则 =====

    /** instance context 键前缀：context 键 = CTX_PREFIX + 事件键（如 _formFields / _approvers / _pendingOperation_） */
    public static final String CTX_PREFIX = "_";
    /** 动态键模板：_pendingOperation_{actId} / _exceptionContext_{actId} / _availableOperations_{actId} */
    public static final String PENDING_OPERATION_CTX = CTX_PREFIX + PENDING_OPERATION + "_";
    public static final String EXCEPTION_CONTEXT_CTX = CTX_PREFIX + EXCEPTION_CONTEXT + "_";
    public static final String AVAILABLE_OPERATIONS_CTX = CTX_PREFIX + AVAILABLE_OPERATIONS + "_";
}
