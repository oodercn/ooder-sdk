package net.ooder.bpm.metadata.annotation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * BPM 面板类型枚举 — 定义面板与实体（activity/route/process）及 ActivityType 的关联关系。
 *
 * <p>★ 2026-08-13 重构：合并<4字段面板到上层，减少面板数量，消减层级。</p>
 * <ul>
 *   <li>timing(1字段) → 合并到 basic</li>
 *   <li>scene(3字段) → 合并到 agent</li>
 *   <li>service(3字段) → 合并到 agent</li>
 *   <li>pipeline(2字段) → 合并到 agent</li>
 *   <li>a2ui(2字段) → 合并到 crud</li>
 *   <li>split-merge(3字段, 与flow-control重复) → 合并到 flow</li>
 *   <li>attachment(3字段) → 合并到 crud</li>
 * </ul>
 *
 * <p>★ 2026-09-06 消费摸底瘦身：依据引擎运行时消费矩阵（见 docs/process-definition-activity-spec-20260905.md 第九节），
 * 删除 knowledge/harness/crud 三面板（其字段全链路零运行时消费）；llm 面板瘦身为 FC 工具与循环。</p>
 *
 * @see BpmPanel
 */
public enum BpmPanelType {

    // ===== Activity 面板 =====

    /** 基础配置面板 — 所有活动类型通用（活动ID/名称/描述/类型/分类/执行时限） */
    ACTIVITY_BASIC("basic", "基础配置", "▣", "activity", new String[]{}, 1),

    /** 流程控制面板 — splitMode/joinMode/noMatchPolicy + routeBranches + 上下文策略活字段（2026-09-06 并入；START/END 不需要）
     *  ★ PA-7(2026-09-11): applicableTypes 补 AGENT_EVENT —— 该类活动依赖 eventMergeMode 回流，
     *  其 splitMode/joinMode/noMatchPolicy 此前无任何面板出口。 */
    ACTIVITY_FLOW_CONTROL("flow", "流程控制", "🔀", "activity", new String[]{"TASK", "LLM_AGENT", "HUMAN", "AGENT_EVENT", "SUBPROCESS", "CALL_ACTIVITY"}, 3),

    /** 子模式配置面板 — taskMode/llmMode/humanMode/eventMergeMode（START/END 不需要） */
    ACTIVITY_SUBMODE("submode", "子模式配置", "⚙", "activity", new String[]{"TASK", "LLM_AGENT", "HUMAN", "AGENT_EVENT", "SUBPROCESS", "CALL_ACTIVITY"}, 2),

    /** FC工具与循环面板 — 仅 LLM_AGENT（fcTools/fcLoopMaxRounds；llmProvider等8参数已被消费摸底证实死配置移除，LLM参数由场景组级配置驱动） */
    ACTIVITY_LLM_CONFIG("llm", "FC工具与循环", "🤖", "activity", new String[]{"LLM_AGENT"}, 10),

    /** 人工操作面板 — 仅 HUMAN（operations/confirm/form/approval/delegate） */
    ACTIVITY_HUMAN_OPERATION("human-op", "人工操作", "👤", "activity", new String[]{"HUMAN"}, 10),

    /** 事件配置面板 — 仅 AGENT_EVENT（eventType/audience/timer/hooks） */
    ACTIVITY_AGENT_EVENT("event", "事件配置", "📡", "activity", new String[]{"AGENT_EVENT"}, 10),

    // ★ 2026-09-06 消费摸底：ACTIVITY_KNOWLEDGE 面板删除（knowledgeScope/knowledgeInjectLayer/knowledgeRefs/knowledgeInjectPriority/autoInjectKnowledge 全链路零运行时消费；真实知识链路走流程级 knowledgeBindings 与 config.knowledgeContext）

    /** 监听器面板 — 监听器配置（START/END 不需要） */
    ACTIVITY_LISTENER("listener", "监听器", "👂", "activity", new String[]{"TASK", "LLM_AGENT", "HUMAN", "AGENT_EVENT", "SUBPROCESS", "CALL_ACTIVITY"}, 20),

    /** 子流程配置面板 — 仅 SUBPROCESS/CALL_ACTIVITY（subFlowDefId/contextInherit） */
    ACTIVITY_SUBPROCESS("subprocess", "子流程配置", "📦", "activity", new String[]{"SUBPROCESS", "CALL_ACTIVITY"}, 10),

    /** Agent/技能配置面板 — skillList/capabilityList/agentEndpoint（2026-09-06 瘦身：agentType/capabilities/mcpTools/skillParams/executorType/maxRetry 及 服务/场景/Pipeline 死字段移除） */
    ACTIVITY_AGENT("agent", "Agent/技能配置", "🦾", "activity", new String[]{"LLM_AGENT", "TASK"}, 11),

    /**
     * ★ KB-7(2026-09-11): LLM 增强设置面板 — 此前 {@code LlmEnhancementConfig} 有完整 @BpmField 定义
     * 但无面板出口、无执行器、无存储（整类零消费 = 死定义）。现注册面板并把
     * mode/excludedFields/readonlyFields/maxRecommendedFields 接入设计期「智能填充」。
     */
    ACTIVITY_LLM_ENHANCE("llm-enhance", "LLM增强设置", "✨", "activity",
            new String[]{"TASK", "LLM_AGENT", "HUMAN", "AGENT_EVENT", "SUBPROCESS", "CALL_ACTIVITY"}, 12),

    // ★ 2026-09-06 消费摸底：ACTIVITY_HARNESS、ACTIVITY_CRUD 面板删除（测试配置4字段/CRUD2字段/A2UI2字段零运行时消费；附件配置由 AttachmentParseSkill 自动写入无需手配）

    // ===== Process 面板 =====

    /** 流程基础面板 — definitionId/name/workMode/classification/version */
    PROCESS_BASIC("proc-basic", "流程基础", "📋", "process", null, 1),

    /** 守卫配置面板 — guardConfig（processLevel + activityLevel） */
    PROCESS_GUARD("proc-guard", "守卫配置", "🛡", "process", null, 5),

    /** 上下文策略面板 — contextLoadPolicy（staticLayers/dynamicLayers/loadLevels） */
    PROCESS_CONTEXT("proc-context", "上下文策略", "📦", "process", null, 6),

    /** 知识绑定面板 — knowledgeBindings */
    PROCESS_KNOWLEDGE("proc-knowledge", "知识绑定", "📚", "process", null, 7),

    /** 流程工具面板 — flowToolIds/globalConfig */
    PROCESS_TOOLS("proc-tools", "流程工具", "🔧", "process", null, 8),

    // ===== Route 面板 =====

    /** 路由基础面板 — transitionId/sourceId/targetId/label */
    ROUTE_BASIC("route-basic", "路由基础", "🔗", "route", null, 1),

    /** 条件配置面板 — condition/conditionType/isDefault/priority/direction */
    ROUTE_CONDITION("route-condition", "条件配置", "⚖", "route", null, 2);

    // ===== 字段 =====

    private final String id;
    private final String name;
    private final String icon;
    private final String targetEntity;
    private final String[] applicableTypes; // null=所有类型（process/route专用）
    private final int order;

    BpmPanelType(String id, String name, String icon, String targetEntity, String[] applicableTypes, int order) {
        this.id = id;
        this.name = name;
        this.icon = icon;
        this.targetEntity = targetEntity;
        this.applicableTypes = applicableTypes;
        this.order = order;
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getIcon() { return icon; }
    public String getTargetEntity() { return targetEntity; }
    public String[] getApplicableTypes() { return applicableTypes; }
    public int getOrder() { return order; }

    /**
     * 判断此面板是否适用于指定的 ActivityType。
     *
     * @param activityType ActivityType 名称（如 "TASK"/"LLM_AGENT"），null=不按类型过滤
     * @return true=适用
     */
    public boolean isApplicableFor(String activityType) {
        if (applicableTypes == null) return true; // process/route 面板不按活动类型过滤
        if (applicableTypes.length == 0) return true; // 空数组=所有活动类型适用
        if (activityType == null) return false;
        for (String t : applicableTypes) {
            if (t.equalsIgnoreCase(activityType)) return true;
        }
        return false;
    }

    /**
     * 获取指定实体的所有面板类型（按 order 排序）。
     *
     * @param targetEntity "activity" / "route" / "process"
     * @return 面板类型列表（按 order 升序）
     */
    public static List<BpmPanelType> getPanelsForEntity(String targetEntity) {
        List<BpmPanelType> result = new ArrayList<>();
        for (BpmPanelType p : values()) {
            if (p.targetEntity.equalsIgnoreCase(targetEntity)) {
                result.add(p);
            }
        }
        result.sort((a, b) -> Integer.compare(a.order, b.order));
        return result;
    }

    /**
     * 获取指定 ActivityType 的所有适用活动面板（按 order 排序）。
     *
     * @param activityType ActivityType 名称
     * @return 面板类型列表（按 order 升序）
     */
    public static List<BpmPanelType> getActivityPanelsFor(String activityType) {
        List<BpmPanelType> result = new ArrayList<>();
        for (BpmPanelType p : values()) {
            if ("activity".equalsIgnoreCase(p.targetEntity) && p.isApplicableFor(activityType)) {
                result.add(p);
            }
        }
        result.sort((a, b) -> Integer.compare(a.order, b.order));
        return result;
    }

    @Override
    public String toString() {
        return "BpmPanelType{" + id + ", entity=" + targetEntity +
               (applicableTypes != null && applicableTypes.length > 0 ? ", types=" + Arrays.toString(applicableTypes) : "") +
               ", order=" + order + '}';
    }
}