package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.ooder.bpm.metadata.annotation.BpmCollectionItem;
import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

/**
 * HUMAN 人工操作配置 — 设计器 human-op 面板 Bean（仅 HUMAN 活动显示）。
 *
 * <p>★ 键契约对齐(2026-09-06 设计器对齐审计)：本 Bean 仅驱动面板 schema，运行时直接消费
 * activity.config 的<b>扁平键</b>（HumanOperationEngine / HumanContextHelper / ActivityDispatcher /
 * HumanBehaviorAssembler），因此每个字段必须声明 {@code path = "config.<key>"}，
 * 由前端按 path 写入 config，消除"面板写顶层、运行时读 config"断链。</p>
 *
 * <p>承载在 activity.config 内，权威键清单：</p>
 * <ul>
 *   <li>操作权限 — operations / specialSendTargets（HumanOperationEngine）</li>
 *   <li>自动放行 — autoPass / autoPassDelayMs / skipWhenInputsMissing（ActivityDispatcher 两路显式放行）</li>
 *   <li>CONFIRM — confirmType / message / timeoutMs / timeoutPolicy（HumanBehaviorAssembler 白名单）</li>
 *   <li>FORM — formSchema / fields / requiredFields（HumanContextHelper → _formFields）</li>
 *   <li>APPROVAL — approvers / approvalLevel / approvalActions / approvalTimeout（→ _approvers 等）</li>
 *   <li>DELEGATE — delegateTargets / delegateMode / withdrawEnabled（→ _delegateTargets 等）；
 *       h2aConfig/h2hConfig/h2tConfig 嵌套 Map（executeDelegate 消费 targetActivityId）</li>
 * </ul>
 *
 * <p>L3 消费：{@code HumanOperationEngine.getAvailableOperations} / {@code SkillFlowEngine.executeHumanActivity}</p>
 */
@BpmPanel(id = "human-op", name = "人工操作", icon = "👤", targetEntity = "activity",
          applicableTypes = {"HUMAN"}, order = 10)
public class HumanOperationConfig {

    // ===== 操作权限 =====

    /** 可用操作列表（11种，5个默认可用始终启用） */
    @BpmField(label = "可用操作", type = "grid", section = "操作权限", order = 1, path = "config.operations",
              description = "SEND/PAUSE/RESUME/TERMINATE/INTERVENE_EXCEPTION/APPROVE默认可用，其余需显式启用",
              consumer = "HumanOperationEngine#getAvailableOperations / #isOperationDefined",
              observeKey = "availableOperations")
    @BpmCollectionItem(itemLabel = "操作")
    private List<String> operations = new ArrayList<>(Arrays.asList(
        "SEND", "PAUSE", "RESUME", "TERMINATE", "INTERVENE_EXCEPTION", "APPROVE"
    ));

    /** 特送目标活动ID列表（operations含SPECIAL_SEND时配置） */
    @BpmField(label = "特送目标", type = "text", section = "操作权限", order = 2, path = "config.specialSendTargets",
              description = "SPECIAL_SEND操作的目标活动ID列表，逗号分隔",
              consumer = "HumanOperationEngine#executeSpecialSend(白名单校验)",
              visibleWhen = "config.operations contains 'SPECIAL_SEND'")
    private String specialSendTargets;

    /**
     * ★ PA-19（2026-09-11 属性体系对齐）：退回/回退的目标范围。
     *
     * <p>运行时早已读取 {@code config.rollbackScope}（{@code HumanBehaviorAssembler} 生成
     * routeOptions 时判定），但此前**无任何面板出口** → 恒为默认 {@code participated}
     * （只能退回流程定义中显式声明 BACKWARD 的目标）。补齐面板后可按需放开为流程内任意活动。</p>
     */
    @BpmField(label = "退回范围", type = "select", defaultValue = "participated", section = "操作权限", order = 3,
              path = "config.rollbackScope",
              enumClass = "net.ooder.scene.flow.definition.HumanOperationConfig$RollbackScope",
              description = "participated=仅流程定义中显式 BACKWARD 的目标（默认）；any=本流程内任意活动",
              consumer = "HumanBehaviorAssembler(routeOptions 生成:217-228)",
              visibleWhen = "config.operations contains 'RETURN'")
    private String rollbackScope = "participated";

    // ===== 权限表达式（2026-11-08 流程权限窗口）=====

    /**
     * 办理人表达式（config.right.performerExpression）。
     *
     * <p>与旧面板 {@code right.performer} 同源；运行时 {@code UnifiedPerformerConfig}
     * 会把它桥接为 {@code EXPRESSION} 办理人条目，{@code ActivityAuthorization}
     * 用于待办过滤。表达式返回用户 ID、角色（{@code role:manager}）或列表。</p>
     */
    @BpmField(label = "办理人表达式", type = "textarea", section = "权限表达式", order = 6,
              path = "config.right.performerExpression",
              placeholder = "['u_manager'] 或 role:manager 或 ${form.owner}",
              description = "表达式结果作为节点办理人；支持列表/逗号分隔/role: 前缀",
              consumer = "UnifiedPerformerConfig#fromConfig / ActivityAuthorization#resolve",
              observeKey = "performerExpression")
    private String performerExpression;

    /** 静态办理人（config.right.performer），与表达式二选一。 */
    @BpmField(label = "办理人", type = "text", section = "权限表达式", order = 7,
              path = "config.right.performer",
              placeholder = "u_manager,u_clerk 或 role:manager",
              description = "静态用户ID/角色，逗号分隔；表达式请填上一项",
              consumer = "UnifiedPerformerConfig#fromConfig / ActivityAuthorization#resolve")
    private String performer;

    /** 操作权限表达式（config.right.operationExpression）— false 时隐藏审批类操作。 */
    @BpmField(label = "操作权限表达式", type = "textarea", section = "权限表达式", order = 8,
              path = "config.right.operationExpression",
              placeholder = "${form.amount >= 5000} 或 hasAnyRole('manager','director')",
              description = "为 false 时隐藏 SEND/APPROVE/RETURN/SPECIAL_SEND/DELEGATE/WITHDRAW，仅保留 TERMINATE",
              consumer = "HumanOperationEngine#getAvailableOperations / ActivityAuthorization#isOperationAllowed",
              observeKey = "operationExpression")
    private String operationExpression;

    /** 可收回（config.right.canTakeBack）— 控制 WITHDRAW 按钮。 */
    @BpmField(label = "允许收回", type = "checkbox", defaultValue = "true", section = "权限表达式", order = 9,
              path = "config.right.canTakeBack",
              description = "false 时 WITHDRAW 不可用",
              consumer = "ActivityAuthorization#isOperationAllowed",
              observeKey = "canTakeBack")
    private boolean canTakeBack = true;

    /** 可委托（config.right.delegatable）— 控制 DELEGATE_* 按钮。 */
    @BpmField(label = "允许委托", type = "checkbox", defaultValue = "true", section = "权限表达式", order = 10,
              path = "config.right.delegatable",
              description = "false 时 DELEGATE_H2A/H2H/H2T 不可用",
              consumer = "ActivityAuthorization#isOperationAllowed",
              observeKey = "canDelegate")
    private boolean delegatable = true;

    /** 可代签（config.right.canInsteadSign）— 透出给审批页显示“代签”入口。 */
    @BpmField(label = "允许代签", type = "checkbox", defaultValue = "false", section = "权限表达式", order = 11,
              path = "config.right.canInsteadSign",
              description = "透出 canInsteadSign=true 供审批页显示代签入口",
              consumer = "HumanBehaviorAssembler(事件键 canInsteadSign)")
    private boolean canInsteadSign = false;

    /** 权限组（config.right.rightGroup）— 透出给展示端/审计。 */
    @BpmField(label = "权限组", type = "select", defaultValue = "PERFORMER", section = "权限表达式", order = 12,
              path = "config.right.rightGroup",
              enumClass = "net.ooder.scene.flow.definition.HumanOperationConfig$RightGroup",
              description = "PERFORMER=办理人；SPONSOR=发起人；MONITOR=监控人；COORDINATOR=协办人",
              consumer = "HumanBehaviorAssembler(事件键 rightGroup)")
    private String rightGroup = "PERFORMER";

    /** 字段级权限（config.right.fieldPerm）— JSON 对象，值 hidden/readOnly/editable。 */
    @BpmField(label = "字段权限(JSON)", type = "textarea", section = "权限表达式", order = 13,
              path = "config.right.fieldPerm",
              placeholder = "{\"amount\":\"readOnly\",\"approvalRemark\":\"hidden\"}",
              description = "按字段名声明 hidden/readOnly/editable；与表单 permissions/defaultAccess 合并",
              consumer = "HumanBehaviorAssembler(事件键 fieldPermissions) / FormPermissions",
              observeKey = "fieldPermissions")
    private String fieldPerm;

    // ===== 角色授权模型（2026-11-09 模板 + 动态参数 · 三类人员）=====

    /** 阅办人（config.right.reader）：role:/group:/人员ID，由工具从 org 动态选择。 */
    @BpmField(label = "阅办人", type = "text", section = "权限表达式", order = 14,
              path = "config.right.reader",
              placeholder = "role:hft-role-accountant",
              description = "只读可见待办的人员；支持角色/岗位/人员 ID，由授权模型工具解析",
              consumer = "ActivityAuthorization#isReaderAllowed / HumanBehaviorAssembler(事件键 readerCandidates)",
              observeKey = "readerCandidates")
    private String reader;

    /** 代签人（config.right.insteadSign）：who 可代签。 */
    @BpmField(label = "代签人", type = "text", section = "权限表达式", order = 15,
              path = "config.right.insteadSign",
              placeholder = "role:hft-role-cfo",
              description = "可代签的人员；非空时自动置 canInsteadSign=true",
              consumer = "ActivityAuthorization#isInsteadSignAllowed / HumanBehaviorAssembler(事件键 insteadSignCandidates)",
              observeKey = "insteadSignCandidates")
    private String insteadSign;

    /**
     * 角色授权模型（config.right.authorization）：模板 + 动态参数 + 三类人员 + 已解析人员。
     *
     * <p>由设计器「角色授权模型（模板+动态参数）」工具写入，JSON 对象；
     * 运行时 ActivityAuthorization 直接消费，禁止手写空桩。</p>
     */
    @BpmField(label = "角色授权模型(JSON)", type = "textarea", section = "权限表达式", order = 16,
              path = "config.right.authorization",
              placeholder = "{\"templateId\":\"PerformerSelectedID\",\"params\":{},\"categories\":{...}}",
              description = "模板 + 动态参数 + 办理人/阅办人/代签人三类人员；由工具从 org 解析真实人员后写入",
              consumer = "ActivityAuthorization#resolve / HumanBehaviorAssembler(事件键 authorization)",
              observeKey = "authorization")
    private String authorization;

    // ===== 自动放行（两路显式声明 — 2026-09-05 裁决）=====

    /** 自动放行开关（config.autoPass）— true 时 HUMAN 不暂停，延迟后自动通过 */
    @BpmField(label = "自动放行", type = "checkbox", defaultValue = "false", section = "自动放行", order = 3,
              path = "config.autoPass",
              description = "true=不等待人工，延迟后自动通过；默认强制人工处理",
              consumer = "ActivityDispatcher(HUMAN 挂起判定) → 前端 autoPass 放行",
              observeKey = "autoPass")
    private boolean autoPass = false;

    /** 自动放行延迟毫秒（config.autoPassDelayMs，默认3000，上限5000） */
    @BpmField(label = "放行延迟(ms)", type = "number", defaultValue = "3000", section = "自动放行", order = 4,
              path = "config.autoPassDelayMs", unit = "毫秒",
              description = "autoPass=true时前端展示窗口时长，上限 bpm.timeout.human-auto-pass-max-delay-ms(默认5000)",
              consumer = "ActivityDispatcher:1004-1006(受全局上限 Math.min 截断)",
              visibleWhen = "config.autoPass == 'true'")
    private long autoPassDelayMs = 3000;

    /** requiredInputs 缺失时是否跳过（config.skipWhenInputsMissing）— 缺省一律挂起等人工 */
    @BpmField(label = "缺失输入即放行", type = "checkbox", defaultValue = "false", section = "自动放行", order = 5,
              path = "config.skipWhenInputsMissing",
              description = "requiredInputs不满足时true=自动通过；false(默认)=挂起等人工并提示缺失项")
    private boolean skipWhenInputsMissing = false;

    // ===== CONFIRM 子配置（humanMode=CONFIRM）=====

    @BpmField(label = "确认类型", type = "text", defaultValue = "general_confirm", section = "确认配置", order = 20,
              path = "config.confirmType",
              placeholder = "general_confirm / form_fill / 自定义",
              visibleWhen = "humanMode == 'CONFIRM'")
    private String confirmType = "general_confirm";

    @BpmField(label = "确认提示语", type = "textarea", section = "确认配置", order = 21,
              path = "config.message",
              description = "确认面板 message；空则由 HumanBehaviorAssembler 注入默认提示",
              visibleWhen = "humanMode == 'CONFIRM'")
    private String message;

    @BpmField(label = "超时时间", type = "number", defaultValue = "300000", section = "确认配置", order = 22,
              path = "config.timeoutMs", unit = "毫秒",
              description = "面板键为 timeoutMs；装配器按别名透传为事件键 timeout（HumanBehaviorAssembler:92）",
              consumer = "HumanBehaviorAssembler(别名 timeout) → human_confirm 事件",
              observeKey = "timeout",
              visibleWhen = "humanMode == 'CONFIRM'")
    private long timeoutMs = 300000;

    @BpmField(label = "超时策略", type = "select", defaultValue = "SKIP", section = "确认配置", order = 23,
              path = "config.timeoutPolicy",
              enumClass = "net.ooder.scene.flow.definition.HumanOperationConfig$TimeoutPolicy",
              description = "面板键为 timeoutPolicy；装配器按别名透传为事件键 fallbackStrategy（HumanBehaviorAssembler:93）",
              consumer = "HumanBehaviorAssembler(别名 fallbackStrategy) → 超时分支(SKIP/RETRY/FAIL/ESCALATE_HUMAN)",
              observeKey = "fallbackStrategy",
              visibleWhen = "humanMode == 'CONFIRM'")
    private String timeoutPolicy = "SKIP";

    /**
     * ★ C18(2026-09-10): 财务红线 —— 声明为 critical 的 HUMAN 节点，其确认**禁止自动放行**。
     *
     * <p>前端：flash 强度不自动确认（{@code NlpChatInline._renderHumanConfirm} 短路）；
     * 后端：确认超时不自动放行（{@code BuildConfirmManager} 按 {@code bpm.confirm.redline.timeout-behavior}
     * 默认升级人工）。适用于钱 / 合同 / 对外承诺等不可自动放行的节点。</p>
     */
    @BpmField(label = "强制人工（红线）", type = "checkbox", defaultValue = "false", section = "确认配置", order = 24,
              path = "config.critical",
              description = "开启后：快速模式不自动放行、确认超时不自动通过（默认升级人工）",
              consumer = "HumanBehaviorAssembler#attach(事件 critical) → 前端短路 + BuildConfirmManager 超时护栏",
              observeKey = "critical",
              visibleWhen = "humanMode == 'CONFIRM'")
    private boolean critical = false;

    /**
     * ★ C18(2026-09-10): 红线阈值 DSL —— 按运行时数据判定是否强制人工（金额 / 对外承诺）。
     *
     * <p>语法：{@code 变量 运算符 字面量}（运算符 {@code >= > <= < == !=}），
     * 支持 {@code &&}（优先）/ {@code ||} 组合与外层括号，裸变量按真值判定；
     * 变量取自流程实例 context（如 {@code amount} / {@code currency} / {@code commitment}）。
     * 金额支持千分位与货币符号（{@code 120,000.00} / {@code ￥50000}）。</p>
     *
     * <p>命中即等同 {@code critical=true}（前端不自动放行、超时禁止自动通过）；
     * 表达式**写错时按红线处理**（fail-closed）。语义与用例见 {@link RedlineRuleEvaluator}。</p>
     */
    @BpmField(label = "红线条件(redlineWhen)", type = "textarea", section = "确认配置", order = 25,
              path = "config.redlineWhen",
              description = "条件命中即强制人工。示例：amount > 50000 ／ amount >= 50000 && currency == 'CNY' ／ commitment。"
                  + "留空=不启用（该节点行为不变）。表达式非法时按红线处理（fail-closed）",
              consumer = "RedlineRuleEvaluator → HumanBehaviorAssembler#applyRedlineRule(置 critical=true)",
              observeKey = "redlineReason",
              visibleWhen = "humanMode == 'CONFIRM'")
    private String redlineWhen;

    // ===== FORM 子配置（humanMode=FORM）=====

    @BpmField(label = "表单Schema", type = "textarea", section = "表单配置", order = 30,
              path = "config.formSchema",
              description = "JSON数组表单结构；与fields同现时formSchema胜出（写入_formFields）",
              visibleWhen = "humanMode == 'FORM'")
    private String formSchema;

    @BpmField(label = "表单字段(fields)", type = "textarea", section = "表单配置", order = 31,
              path = "config.fields",
              description = "formSchema的别名兼容键；建议只配 formSchema",
              visibleWhen = "humanMode == 'FORM'")
    private String fields;

    @BpmField(label = "必填字段", type = "text", section = "表单配置", order = 32,
              path = "config.requiredFields",
              description = "逗号分隔必填字段名（写入_requiredFormFields）",
              visibleWhen = "humanMode == 'FORM'")
    private String requiredFields;

    // ===== APPROVAL 子配置（humanMode=APPROVAL）=====

    @BpmField(label = "审批人", type = "grid", section = "审批配置", order = 40,
              path = "config.approvers",
              description = "审批人ID列表（写入_approvers）",
              visibleWhen = "humanMode == 'APPROVAL'")
    @BpmCollectionItem(itemLabel = "审批人")
    private List<String> approvers = new ArrayList<>();

    @BpmField(label = "审批层级", type = "text", defaultValue = "standard", section = "审批配置", order = 41,
              path = "config.approvalLevel",
              placeholder = "standard / manager / director",
              visibleWhen = "humanMode == 'APPROVAL'")
    private String approvalLevel = "standard";

    @BpmField(label = "审批动作", type = "grid", section = "审批配置", order = 42,
              path = "config.approvalActions",
              description = "如 APPROVE/REJECT/REQUEST_CHANGES（写入_approvalActions）",
              visibleWhen = "humanMode == 'APPROVAL'")
    @BpmCollectionItem(itemLabel = "动作")
    private List<String> approvalActions = new ArrayList<>();

    @BpmField(label = "审批超时", type = "number", defaultValue = "300000", section = "审批配置", order = 43,
              path = "config.approvalTimeout", unit = "毫秒",
              description = "超时由 noMatchPolicy/fallbackStrategy 兜底（写入_approvalTimeout）",
              visibleWhen = "humanMode == 'APPROVAL'")
    private long approvalTimeout = 300000;

    // ===== DELEGATE 子配置（humanMode=DELEGATE）=====

    @BpmField(label = "委托模式", type = "select", section = "委托配置", order = 50,
              path = "config.delegateMode",
              enumClass = "net.ooder.scene.flow.definition.HumanOperationConfig$DelegateMode",
              visibleWhen = "humanMode == 'DELEGATE'")
    private String delegateMode;

    @BpmField(label = "委托目标", type = "grid", section = "委托配置", order = 51,
              path = "config.delegateTargets",
              description = "候选目标列表供用户选择（写入_delegateTargets）；执行时用户选择优先",
              visibleWhen = "humanMode == 'DELEGATE'")
    @BpmCollectionItem(itemLabel = "目标")
    private List<String> delegateTargets = new ArrayList<>();

    @BpmField(label = "允许撤回", type = "checkbox", defaultValue = "false", section = "委托配置", order = 52,
              path = "config.withdrawEnabled",
              visibleWhen = "humanMode == 'DELEGATE'")
    private boolean withdrawEnabled = false;

    // ===== 委托操作目标（operations 含 DELEGATE_* 时；executeDelegate 消费 targetActivityId）=====

    /** H2A委托配置（人→Agent） */
    @BpmField(label = "H2A目标Agent", type = "text", section = "委托操作目标", order = 60,
              path = "config.h2aConfig.targetAgentId",
              description = "DELEGATE_H2A操作的目标Agent ID",
              visibleWhen = "config.operations contains 'DELEGATE_H2A'")
    private String h2aTargetAgentId;

    @BpmField(label = "H2A能力ID", type = "text", section = "委托操作目标", order = 61,
              path = "config.h2aConfig.capabilityId",
              visibleWhen = "config.operations contains 'DELEGATE_H2A'")
    private String h2aCapabilityId;

    @BpmField(label = "H2A默认目标活动", type = "text", section = "委托操作目标", order = 62,
              path = "config.h2aConfig.targetActivityId",
              description = "用户未选择时的默认执行目标活动ID",
              visibleWhen = "config.operations contains 'DELEGATE_H2A'")
    private String h2aTargetActivityId;

    /** H2H委托配置（人→人） */
    @BpmField(label = "H2H目标用户", type = "text", section = "委托操作目标", order = 63,
              path = "config.h2hConfig.targetUserId",
              visibleWhen = "config.operations contains 'DELEGATE_H2H'")
    private String h2hTargetUserId;

    @BpmField(label = "H2H目标用户组", type = "text", section = "委托操作目标", order = 64,
              path = "config.h2hConfig.targetGroupId",
              visibleWhen = "config.operations contains 'DELEGATE_H2H'")
    private String h2hTargetGroupId;

    @BpmField(label = "H2H默认目标活动", type = "text", section = "委托操作目标", order = 65,
              path = "config.h2hConfig.targetActivityId",
              visibleWhen = "config.operations contains 'DELEGATE_H2H'")
    private String h2hTargetActivityId;

    /** H2T委托配置（人→任务） */
    @BpmField(label = "H2T目标任务", type = "text", section = "委托操作目标", order = 66,
              path = "config.h2tConfig.targetTaskId",
              visibleWhen = "config.operations contains 'DELEGATE_H2T'")
    private String h2tTargetTaskId;

    @BpmField(label = "H2T默认目标活动", type = "text", section = "委托操作目标", order = 67,
              path = "config.h2tConfig.targetActivityId",
              visibleWhen = "config.operations contains 'DELEGATE_H2T'")
    private String h2tTargetActivityId;

    // ===== 枚举 =====

    public enum TimeoutPolicy {
        SKIP("SKIP", "跳过"),
        RETRY("RETRY", "重试"),
        FAIL("FAIL", "失败"),
        AUTO_ACCEPT_PARTIAL("AUTO_ACCEPT_PARTIAL", "部分成功继续"),
        ESCALATE_HUMAN("ESCALATE_HUMAN", "升级人工");
        private final String code;
        private final String label;
        TimeoutPolicy(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    public enum DelegateMode {
        H2A("H2A", "人→Agent"),
        H2H("H2H", "人→人"),
        H2T("H2T", "人→任务");
        private final String code;
        private final String label;
        DelegateMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    /**
     * ★ PA-19（2026-09-11）：退回/回退目标范围 —— 与运行时 {@code HumanBehaviorAssembler} 的
     * {@code rollbackScope} 判定值域一致（{@code "any"} 为放开，其余按 participated 处理）。
     */
    public enum RollbackScope {
        PARTICIPATED("participated", "仅显式回退目标"),
        ANY("any", "流程内任意活动");
        private final String code;
        private final String label;
        RollbackScope(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    /** 权限组（右侧面板 rightGroup）— 与旧 BPM RightGroupEnums 对齐。 */
    public enum RightGroup {
        PERFORMER("PERFORMER", "办理人"),
        SPONSOR("SPONSOR", "发起人"),
        MONITOR("MONITOR", "监控人"),
        COORDINATOR("COORDINATOR", "协办人");
        private final String code;
        private final String label;
        RightGroup(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    // ===== fromConfig / toConfig（键契约与 path 注解一致）=====

    @SuppressWarnings("unchecked")
    public static HumanOperationConfig fromConfig(Map<String, Object> config) {
        if (config == null) return new HumanOperationConfig();
        HumanOperationConfig c = new HumanOperationConfig();

        Object ops = config.get("operations");
        if (ops instanceof List) {
            c.operations = new ArrayList<>((List<String>) ops);
        }

        c.specialSendTargets = getStr(config, "specialSendTargets");
        // ★ PA-19: 退回范围（运行时读取键 config.rollbackScope）
        c.rollbackScope = getStr(config, "rollbackScope", "participated");

        // 自动放行
        Object ap = config.get("autoPass");
        if (ap != null) c.autoPass = Boolean.parseBoolean(ap.toString());
        c.autoPassDelayMs = getLong(config, "autoPassDelayMs", 3000);
        Object sw = config.get("skipWhenInputsMissing");
        if (sw != null) c.skipWhenInputsMissing = Boolean.parseBoolean(sw.toString());

        // CONFIRM（扁平）
        c.confirmType = getStr(config, "confirmType", "general_confirm");
        c.message = getStr(config, "message");
        c.timeoutMs = getLong(config, "timeoutMs", 300000);
        c.timeoutPolicy = getStr(config, "timeoutPolicy", "SKIP");

        // FORM（扁平）
        c.formSchema = getStr(config, "formSchema");
        c.fields = getStr(config, "fields");
        c.requiredFields = getStr(config, "requiredFields");

        // APPROVAL（扁平）
        Object approvers = config.get("approvers");
        if (approvers instanceof List) {
            c.approvers = new ArrayList<>((List<String>) approvers);
        }
        c.approvalLevel = getStr(config, "approvalLevel", "standard");
        Object actions = config.get("approvalActions");
        if (actions instanceof List) {
            c.approvalActions = new ArrayList<>((List<String>) actions);
        }
        c.approvalTimeout = getLong(config, "approvalTimeout", 300000);

        // DELEGATE（扁平 + h2x 嵌套 Map）
        c.delegateMode = getStr(config, "delegateMode");
        Object targets = config.get("delegateTargets");
        if (targets instanceof List) {
            c.delegateTargets = new ArrayList<>((List<String>) targets);
        }
        Object we = config.get("withdrawEnabled");
        if (we != null) c.withdrawEnabled = Boolean.parseBoolean(we.toString());

        Map<String, Object> h2a = getMap(config, "h2aConfig");
        if (h2a != null) {
            c.h2aTargetAgentId = getStr(h2a, "targetAgentId");
            c.h2aCapabilityId = getStr(h2a, "capabilityId");
            c.h2aTargetActivityId = getStr(h2a, "targetActivityId");
        }
        Map<String, Object> h2h = getMap(config, "h2hConfig");
        if (h2h != null) {
            c.h2hTargetUserId = getStr(h2h, "targetUserId");
            c.h2hTargetGroupId = getStr(h2h, "targetGroupId");
            c.h2hTargetActivityId = getStr(h2h, "targetActivityId");
        }
        Map<String, Object> h2t = getMap(config, "h2tConfig");
        if (h2t != null) {
            c.h2tTargetTaskId = getStr(h2t, "targetTaskId");
            c.h2tTargetActivityId = getStr(h2t, "targetActivityId");
        }

        // 权限表达式（config.right 嵌套 Map，2026-11-08 流程权限窗口）
        Map<String, Object> right = getMap(config, "right");
        if (right != null) {
            c.performerExpression = getStr(right, "performerExpression");
            c.performer = getStr(right, "performer");
            c.operationExpression = getStr(right, "operationExpression");
            Object ccb = right.get("canTakeBack");
            if (ccb != null) c.canTakeBack = Boolean.parseBoolean(ccb.toString());
            Object cdl = right.get("delegatable");
            if (cdl == null) cdl = right.get("canDelegate");
            if (cdl != null) c.delegatable = Boolean.parseBoolean(cdl.toString());
            Object cis = right.get("canInsteadSign");
            if (cis != null) c.canInsteadSign = Boolean.parseBoolean(cis.toString());
            c.rightGroup = getStr(right, "rightGroup", "PERFORMER");
            Object fp = right.get("fieldPerm");
            c.fieldPerm = fp == null ? null : String.valueOf(fp);
        }

        return c;
    }

    public Map<String, Object> toConfig() {
        Map<String, Object> config = new LinkedHashMap<>();

        if (operations != null && !operations.isEmpty()) config.put("operations", operations);
        if (specialSendTargets != null) config.put("specialSendTargets", specialSendTargets);
        // ★ PA-19: 非默认值才写回（保持存量定义不变）
        if (rollbackScope != null && !"participated".equals(rollbackScope)) {
            config.put("rollbackScope", rollbackScope);
        }

        // 自动放行
        config.put("autoPass", autoPass);
        if (autoPassDelayMs != 3000) config.put("autoPassDelayMs", autoPassDelayMs);
        if (skipWhenInputsMissing) config.put("skipWhenInputsMissing", true);

        // CONFIRM（扁平）
        if (!"general_confirm".equals(confirmType)) config.put("confirmType", confirmType);
        if (message != null) config.put("message", message);
        if (timeoutMs != 300000) config.put("timeoutMs", timeoutMs);
        if (!"SKIP".equals(timeoutPolicy)) config.put("timeoutPolicy", timeoutPolicy);

        // FORM（扁平）
        if (formSchema != null) config.put("formSchema", formSchema);
        if (fields != null) config.put("fields", fields);
        if (requiredFields != null) config.put("requiredFields", requiredFields);

        // APPROVAL（扁平）
        if (approvers != null && !approvers.isEmpty()) config.put("approvers", approvers);
        if (!"standard".equals(approvalLevel)) config.put("approvalLevel", approvalLevel);
        if (approvalActions != null && !approvalActions.isEmpty()) config.put("approvalActions", approvalActions);
        if (approvalTimeout != 300000) config.put("approvalTimeout", approvalTimeout);

        // DELEGATE（扁平）
        if (delegateMode != null) config.put("delegateMode", delegateMode);
        if (delegateTargets != null && !delegateTargets.isEmpty()) config.put("delegateTargets", delegateTargets);
        if (withdrawEnabled) config.put("withdrawEnabled", true);

        // 委托操作目标（嵌套 Map，executeDelegate 消费 targetActivityId）
        if (h2aTargetAgentId != null || h2aCapabilityId != null || h2aTargetActivityId != null) {
            Map<String, Object> h2a = new LinkedHashMap<>();
            if (h2aTargetAgentId != null) h2a.put("targetAgentId", h2aTargetAgentId);
            if (h2aCapabilityId != null) h2a.put("capabilityId", h2aCapabilityId);
            if (h2aTargetActivityId != null) h2a.put("targetActivityId", h2aTargetActivityId);
            config.put("h2aConfig", h2a);
        }
        if (h2hTargetUserId != null || h2hTargetGroupId != null || h2hTargetActivityId != null) {
            Map<String, Object> h2h = new LinkedHashMap<>();
            if (h2hTargetUserId != null) h2h.put("targetUserId", h2hTargetUserId);
            if (h2hTargetGroupId != null) h2h.put("targetGroupId", h2hTargetGroupId);
            if (h2hTargetActivityId != null) h2h.put("targetActivityId", h2hTargetActivityId);
            config.put("h2hConfig", h2h);
        }
        if (h2tTargetTaskId != null || h2tTargetActivityId != null) {
            Map<String, Object> h2t = new LinkedHashMap<>();
            if (h2tTargetTaskId != null) h2t.put("targetTaskId", h2tTargetTaskId);
            if (h2tTargetActivityId != null) h2t.put("targetActivityId", h2tTargetActivityId);
            config.put("h2tConfig", h2t);
        }

        // 权限表达式（config.right 嵌套 Map）
        Map<String, Object> right = new LinkedHashMap<>();
        if (performerExpression != null) right.put("performerExpression", performerExpression);
        if (performer != null) right.put("performer", performer);
        if (operationExpression != null) right.put("operationExpression", operationExpression);
        if (!canTakeBack) right.put("canTakeBack", false);
        if (!delegatable) right.put("delegatable", false);
        if (canInsteadSign) right.put("canInsteadSign", true);
        if (rightGroup != null && !"PERFORMER".equals(rightGroup)) right.put("rightGroup", rightGroup);
        if (fieldPerm != null) right.put("fieldPerm", fieldPerm);
        if (!right.isEmpty()) config.put("right", right);

        return config;
    }

    // ===== Getters & Setters =====

    public List<String> getOperations() { return operations; }
    public void setOperations(List<String> operations) { this.operations = operations != null ? operations : new ArrayList<>(); }
    public String getSpecialSendTargets() { return specialSendTargets; }
    public void setSpecialSendTargets(String specialSendTargets) { this.specialSendTargets = specialSendTargets; }
    /** ★ PA-19: 退回/回退目标范围（participated | any） */
    public String getRollbackScope() { return rollbackScope; }
    public void setRollbackScope(String rollbackScope) { this.rollbackScope = rollbackScope; }
    public boolean isAutoPass() { return autoPass; }
    public void setAutoPass(boolean autoPass) { this.autoPass = autoPass; }
    public long getAutoPassDelayMs() { return autoPassDelayMs; }
    public void setAutoPassDelayMs(long autoPassDelayMs) { this.autoPassDelayMs = autoPassDelayMs; }
    public boolean isSkipWhenInputsMissing() { return skipWhenInputsMissing; }
    public void setSkipWhenInputsMissing(boolean skipWhenInputsMissing) { this.skipWhenInputsMissing = skipWhenInputsMissing; }
    public String getConfirmType() { return confirmType; }
    public void setConfirmType(String confirmType) { this.confirmType = confirmType; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public long getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(long timeoutMs) { this.timeoutMs = timeoutMs; }
    public String getTimeoutPolicy() { return timeoutPolicy; }
    public void setTimeoutPolicy(String timeoutPolicy) { this.timeoutPolicy = timeoutPolicy; }
    public String getFormSchema() { return formSchema; }
    public void setFormSchema(String formSchema) { this.formSchema = formSchema; }
    public String getFields() { return fields; }
    public void setFields(String fields) { this.fields = fields; }
    public String getRequiredFields() { return requiredFields; }
    public void setRequiredFields(String requiredFields) { this.requiredFields = requiredFields; }
    public List<String> getApprovers() { return approvers; }
    public void setApprovers(List<String> approvers) { this.approvers = approvers != null ? approvers : new ArrayList<>(); }
    public String getApprovalLevel() { return approvalLevel; }
    public void setApprovalLevel(String approvalLevel) { this.approvalLevel = approvalLevel; }
    public List<String> getApprovalActions() { return approvalActions; }
    public void setApprovalActions(List<String> approvalActions) { this.approvalActions = approvalActions != null ? approvalActions : new ArrayList<>(); }
    public long getApprovalTimeout() { return approvalTimeout; }
    public void setApprovalTimeout(long approvalTimeout) { this.approvalTimeout = approvalTimeout; }
    public String getDelegateMode() { return delegateMode; }
    public void setDelegateMode(String delegateMode) { this.delegateMode = delegateMode; }
    public List<String> getDelegateTargets() { return delegateTargets; }
    public void setDelegateTargets(List<String> delegateTargets) { this.delegateTargets = delegateTargets != null ? delegateTargets : new ArrayList<>(); }
    public boolean isWithdrawEnabled() { return withdrawEnabled; }
    public void setWithdrawEnabled(boolean withdrawEnabled) { this.withdrawEnabled = withdrawEnabled; }
    public String getPerformerExpression() { return performerExpression; }
    public void setPerformerExpression(String performerExpression) { this.performerExpression = performerExpression; }
    public String getPerformer() { return performer; }
    public void setPerformer(String performer) { this.performer = performer; }
    public String getOperationExpression() { return operationExpression; }
    public void setOperationExpression(String operationExpression) { this.operationExpression = operationExpression; }
    public boolean isCanTakeBack() { return canTakeBack; }
    public void setCanTakeBack(boolean canTakeBack) { this.canTakeBack = canTakeBack; }
    public boolean isDelegatable() { return delegatable; }
    public void setDelegatable(boolean delegatable) { this.delegatable = delegatable; }
    public boolean isCanInsteadSign() { return canInsteadSign; }
    public void setCanInsteadSign(boolean canInsteadSign) { this.canInsteadSign = canInsteadSign; }
    public String getRightGroup() { return rightGroup; }
    public void setRightGroup(String rightGroup) { this.rightGroup = rightGroup; }
    public String getFieldPerm() { return fieldPerm; }
    public void setFieldPerm(String fieldPerm) { this.fieldPerm = fieldPerm; }
    public String getH2aTargetAgentId() { return h2aTargetAgentId; }
    public void setH2aTargetAgentId(String h2aTargetAgentId) { this.h2aTargetAgentId = h2aTargetAgentId; }
    public String getH2aCapabilityId() { return h2aCapabilityId; }
    public void setH2aCapabilityId(String h2aCapabilityId) { this.h2aCapabilityId = h2aCapabilityId; }
    public String getH2aTargetActivityId() { return h2aTargetActivityId; }
    public void setH2aTargetActivityId(String h2aTargetActivityId) { this.h2aTargetActivityId = h2aTargetActivityId; }
    public String getH2hTargetUserId() { return h2hTargetUserId; }
    public void setH2hTargetUserId(String h2hTargetUserId) { this.h2hTargetUserId = h2hTargetUserId; }
    public String getH2hTargetGroupId() { return h2hTargetGroupId; }
    public void setH2hTargetGroupId(String h2hTargetGroupId) { this.h2hTargetGroupId = h2hTargetGroupId; }
    public String getH2hTargetActivityId() { return h2hTargetActivityId; }
    public void setH2hTargetActivityId(String h2hTargetActivityId) { this.h2hTargetActivityId = h2hTargetActivityId; }
    public String getH2tTargetTaskId() { return h2tTargetTaskId; }
    public void setH2tTargetTaskId(String h2tTargetTaskId) { this.h2tTargetTaskId = h2tTargetTaskId; }
    public String getH2tTargetActivityId() { return h2tTargetActivityId; }
    public void setH2tTargetActivityId(String h2tTargetActivityId) { this.h2tTargetActivityId = h2tTargetActivityId; }

    // ===== 工具方法 =====
    private static String getStr(Map<String, Object> m, String k) { return getStr(m, k, null); }
    private static String getStr(Map<String, Object> m, String k, String def) {
        Object v = m.get(k); return v != null ? v.toString() : def;
    }
    private static long getLong(Map<String, Object> m, String k, long def) {
        Object v = m.get(k); return v instanceof Number ? ((Number)v).longValue() : def;
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> getMap(Map<String, Object> m, String k) {
        Object v = m.get(k); return v instanceof Map ? (Map<String, Object>) v : null;
    }
}
