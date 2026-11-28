package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 流程活动类型枚举 — 统一权威定义（引擎+设计器共用）。
 *
 * <p>核心设计原则：类型归类型、路由归路由。</p>
 *
 * <h3>精简后的6核心类型 + 2边界类型 + 2子流程类型：</h3>
 * <pre>
 * 边界: START, END
 * 核心: TASK(含SKILLS/SCENE_GROUP子模式), LLM_AGENT(含SINGLE/HARNESS/PROGRESSIVE子模式),
 *       AGENT_EVENT(事件钩子), HUMAN(含CONFIRM/FORM/APPROVAL/DELEGATE子模式)
 * 子流程: SUBPROCESS, CALL_ACTIVITY
 * </pre>
 *
 * <h3>子模式由 ActivityDefinition.config 字段控制：</h3>
 * <ul>
 *   <li>TASK.taskMode: SKILLS | SCENE_GROUP | SERVICE | SCRIPT</li>
 *   <li>LLM_AGENT.llmMode: SINGLE | HARNESS | PROGRESSIVE</li>
 *   <li>HUMAN.humanMode: CONFIRM | FORM | APPROVAL | DELEGATE</li>
 * </ul>
 *
 * <h3>关键区分: TASK(SCENE_GROUP) vs SUBPROCESS</h3>
 * <ul>
 *   <li>SCENE_GROUP: 流程不可调度SG内部节点, SG内HUMAN不阻断, SG自驱动交付</li>
 *   <li>SUBPROCESS: 父流程可调度子流程内部节点, 子流程HUMAN阻断父流程</li>
 * </ul>
 *
 * @version 4.0 — 移除所有冗余兼容类型，直接精简
 */
public enum ActivityType implements TypedEnum {

    // ── 流程边界 ──
    START("START", "开始活动", "流程起始节点"),
    END("END", "结束活动", "流程结束节点"),

    // ── 核心执行类型 ──

    /** 自主驱动任务 — 统一抽象为"技能或场景组"(不是子流程)
     * <ul>
     *   <li>taskMode=SKILLS: 编排Skill执行确定性任务，不依赖LLM上下文</li>
     *   <li>taskMode=SCENE_GROUP: 进入SG由SG自驱动完成交付后返回，流程不可调度SG内部节点</li>
     * </ul>
     */
    TASK("TASK", "任务活动", "自主驱动任务(技能/场景组), 由taskMode区分子模式"),

    /** LLM交互节点 — 具备独立LLM上下文，上下文交换通过processInst完成
     * <ul>
     *   <li>llmMode=SINGLE: 独立LLM调用+FC-Loop</li>
     *   <li>llmMode=HARNESS: 多轮FC-Loop+harness校验循环</li>
     *   <li>llmMode=PROGRESSIVE: 渐进式纰漏自主驱动</li>
     * </ul>
     */
    LLM_AGENT("LLM_AGENT", "LLM代理", "与大模型交互(含FC-Loop), 由llmMode区分子模式"),

    /** 事件钩子 — 自活(self-live), 不需引擎主动激活
     * <ul>
     *   <li>触发方式: 定时/A2A/HUMAN/外部接口</li>
     *   <li>行为: 无论splitMode如何, 遇到时强制分裂产生新的等待分支</li>
     *   <li>事件满足后: 按eventMergeMode(JOIN_BACK/MERGE_JOIN/AUTO_ADVANCE)推进</li>
     * </ul>
     */
    AGENT_EVENT("AGENT_EVENT", "事件钩子", "自活事件钩子, 强制分支分裂, 待条件满足后推进"),

    /** 人工节点 — workflow中的一等公民
     * <ul>
     *   <li>humanMode=CONFIRM: 确认/选择(推送nextRoutes供选择)</li>
     *   <li>humanMode=FORM: 表单补充(补充输入、上传附件、导入资源)</li>
     *   <li>humanMode=APPROVAL: 审批(会签/或签)</li>
     *   <li>humanMode=DELEGATE: 委托(H2H/H2A/H2T分发)</li>
     * </ul>
     * 一等公民能力: 发送/特送(跨步骤)/收回/退回/暂停/恢复/终止
     */
    HUMAN("HUMAN", "人工节点", "人工交互节点(一等公民), 由humanMode区分子模式"),

    // ── 子流程类型 ──

    /** 子流程嵌入 — 父流程可调度子流程内部节点, 子流程HUMAN阻断父流程
     *  ★ 可作为 activitysSet 承载场景组：type=SUBPROCESS + embeddedActivities 非空时
     *    ActivityDefinition.isActivitysSet()=true，运行时路由到 SceneGroupExecutionEngine，
     *    双击在设计器中以子流程方式打开 embeddedActivities 副本编辑（仅当前流程有效）。
     *    对齐 L1(VfsFlowDefinitionLoader) / L3(SceneGroupExecutionEngine/RouteToEngine)。
     */
    SUBPROCESS("SUBPROCESS", "子流程", "嵌套的子流程引用(父流程可调度内部节点)"),

    /** 流程跳转 — 调用外部已发布流程，同类型可跳转 */
    CALL_ACTIVITY("CALL_ACTIVITY", "流程跳转", "引用外部已发布流程，同分类可跳转执行");

    private final String code;
    private final String label;
    private final String description;

    ActivityType(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() {
        return code;
    }

    @Override
    public String getLabel() {
        return label;
    }

    @Override
    public String getDescription() {
        return description;
    }

    /**
     * 判断给定字符串是否匹配此枚举值（大小写不敏感）
     */
    public boolean matches(String value) {
        return this.code.equalsIgnoreCase(value);
    }

    /** 是否为任务类活动(TASK及其子模式) */
    public boolean isTaskType() {
        return this == TASK;
    }

    /** 是否为LLM交互类活动 */
    public boolean isLlmAgentType() {
        return this == LLM_AGENT;
    }

    /** 是否为事件钩子类活动 */
    public boolean isAgentEventType() {
        return this == AGENT_EVENT;
    }

    /** 是否为人工类活动 */
    public boolean isHumanType() {
        return this == HUMAN;
    }

    /** 是否为子流程类活动 */
    public boolean isSubProcessType() {
        return this == SUBPROCESS;
    }

    /** 是否为流程跳转类活动 */
    public boolean isCallActivityType() {
        return this == CALL_ACTIVITY;
    }

    /** 是否为嵌入/跳转类活动（子流程+流程跳转） */
    public boolean isEmbeddedFlowType() {
        return isSubProcessType() || isCallActivityType();
    }

    /** 是否为结束节点 */
    public boolean isEndNode() {
        return this == END;
    }

    /** 是否为流程边界节点(START/END) */
    public boolean isBoundaryNode() {
        return this == START || this == END;
    }

    /** 是否为可执行活动(非边界非跳转) */
    public boolean isExecutable() {
        return this == TASK || this == LLM_AGENT || this == AGENT_EVENT || this == HUMAN;
    }

    @JsonCreator
    public static ActivityType fromCode(String code) {
        if (code == null) return TASK;
        // 直接匹配
        for (ActivityType type : values()) {
            if (type.code.equalsIgnoreCase(code)) {
                return type;
            }
        }
        // 旧类型直接映射到新类型 — 不保留旧枚举值
        switch (code.toUpperCase()) {
            // 旧HUMAN类型 → HUMAN
            case "HUMAN_TASK":
            case "HUMAN_AGENT":
            case "APPROVAL_GATE":
                return HUMAN;
            // 旧Agent类型 → LLM_AGENT
            case "LLM_CALL":
            case "AGENT_LLM":
            case "AGENT_ROUTE":
            case "AGENT_MCP":
            case "AGENT_COORDINATOR":
            case "COORDINATOR":
            case "LLM_FALLBACK":
                return LLM_AGENT;
            // 旧Agent任务类型 → TASK
            case "AGENT_TASK":
            case "SERVICE":
            case "SCRIPT":
                return TASK;
            // 旧网关/循环 → 由splitMode/joinMode/Transition承载
            case "GATEWAY":
            case "LOOP":
            case "DECISION_GATE":
            case "PARALLEL_FORK":
            case "INCLUSIVE_FORK":
            case "MERGE_JOIN":
            case "XOR_GATEWAY":
            case "AND_GATEWAY":
            case "OR_GATEWAY":
            case "QUALITY_GATE":
            case "VALIDATION_GATE":
                return TASK;
            // 旧定时触发 → AGENT_EVENT
            case "SCHEDULED_TRIGGER":
            case "TIMER_EVENT":
                return AGENT_EVENT;
            // 旧子流程别名
            case "SUB_PROCESS":
            case "SUBFLOW":
                return SUBPROCESS;
            // 旧流程跳转别名
            case "FLOW_REF":
            case "EXTERNAL_FLOW":
                return CALL_ACTIVITY;
            // 业务步骤名 → TASK
            case "REQUIREMENT_ANALYSIS": case "INTENT_RECOGNITION":
            case "ENTITY_MODELING": case "ENTITY_RESOLUTION": case "ARCHITECTURE_DESIGN":
            case "FOUR_SEPARATION": case "DESIGN_ASSEMBLY": case "CONFIG_GENERATION":
            case "SKILL_NAVIGATION": case "DESIGN_BRIDGE": case "PROJECT_INTEGRATION":
            case "MODULE_INTEGRATION": case "BUILD_SPI": case "BUILD_VIEW":
            case "BUILD_REPOSITORY": case "BUILD_AGGREGATE": case "BUILD_API":
            case "BUILD_AGGROOT": case "SKILL_EXECUTION": case "CONFIG_MODIFICATION":
            case "PAGE_DEBUG": case "LLM_TASK": case "SCENE": case "EVENT":
            case "BLOCK": case "EXTERNAL":
                return TASK;
            default:
                return TASK;
        }
    }
}
