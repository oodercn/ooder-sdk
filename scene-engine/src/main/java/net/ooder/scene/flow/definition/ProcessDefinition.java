package net.ooder.scene.flow.definition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import net.ooder.bpm.client.ProcessDef;
import net.ooder.bpm.client.ProcessDefVersion;

import net.ooder.bpm.metadata.annotation.BpmCollectionItem;
import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.enums.ClassificationProfile;
import net.ooder.bpm.metadata.enums.ProcessClassification;
import net.ooder.bpm.metadata.definition.GuardConfig;

/**
 * 流程定义 - SkillFlow的顶层流程编排模型。
 *
 * <p>替代 PipelineWorkflowDefinition，引入泳道(SwimLane)和转换(Transition)概念，
 * 支持更灵活的编排模式（并行、网关、循环等）。</p>
 *
 * <p>双模式对应两个流程定义：</p>
 * <ul>
 *   <li>architect-pipeline - 设计师完整管线（5泳道SUB_PROCESS引用）</li>
 *   <li>business-pipeline - 业务工作管线（2泳道SUB_PROCESS引用）</li>
 * </ul>
 */
public class ProcessDefinition  {

    /** 流程定义唯一ID，如 "architect-pipeline" */
    @BpmField(label = "流程ID", type = "text", section = "基本信息", order = 1,
              description = "流程定义唯一标识")
    private String definitionId;

    /** 显示名称 */
    @BpmField(label = "流程名称", type = "text", section = "基本信息", order = 2,
              description = "流程显示名称")
    private String name;

    /** 描述 */
    @BpmField(label = "描述", type = "textarea", section = "基本信息", order = 3,
              description = "流程描述说明")
    private String description;

    /** 版本号 */
    @BpmField(label = "版本号", type = "text", section = "基本信息", order = 4,
              defaultValue = "1.0",
              description = "流程定义版本号")
    private String version;

    /**
     * 工作模式：<b>architect / business / chat</b>（权威词汇表，与 {@code net.ooder.scene.WorkMode}、
     * 前端 profile、会话粘性一致）。
     *
     * <p>★ T36-④(2026-09-29)：原先默认值与说明用旧词 {@code designer/build/work} —— 面板据此写出的值
     * 与引擎判定用的 {@code architect…} 不是一套词汇，属静默错配（旧值仍在读取侧被
     * {@code WorkMode.from}/{@code fromConfigValue} 吸收，见 {@code JsonProcessDefinitionRepository} 的归一）。</p>
     */
    @BpmField(label = "工作模式", type = "select", section = "基本信息", order = 5,
              defaultValue = "architect",
              enumClass = "net.ooder.bpm.metadata.enums.WorkMode",
              description = "architect=设计/构建模式 / business=业务模式 / chat=对话模式")
    private String workMode;

    /** ★ 支持的多种工作模式 — 允许同一流程在多种模式下使用（如knowledge-init-pipeline在work和chat模式下均可） */
    private java.util.List<String> supportedWorkModes = new java.util.ArrayList<>();

    /** 泳道定义列表 */
    private List<SwimLaneDefinition> swimLanes = new ArrayList<>();

    /** ★ 顶层活动定义列表 — 兼容VFS definition.json中activities在顶层(不在swimLanes内)的格式 */
    private List<ActivityDefinition> activities = new ArrayList<>();

    /** 转换定义列表（连接活动或泳道） */
    private List<Transition> transitions = new ArrayList<>();

    /** 知识绑定列表 */
    @BpmField(label = "知识绑定列表", type = "grid", section = "知识绑定", order = 1,
              description = "流程级知识绑定列表（5级粒度×5层知识×多源声明×读写分离）")
    private List<KnowledgeBinding> knowledgeBindings = new ArrayList<>();

    /** 全局配置 */
    @BpmField(label = "全局配置", type = "keyvalue", section = "流程工具", order = 2,
              description = "流程级全局配置键值对")
    private Map<String, Object> globalConfig = new HashMap<>();

    /** ★ 流程级工具ID列表 — ★ T10-6 B7c(2026-09-16) 删除：顶层 flowToolIds 无任何运行时读取方
     * （GetFlowDetailTool 读的是 globalConfig.flowToolIds），原 @BpmField「流程工具ID列表」声明位一并移除，
     * 避免"可编辑但无效"的面板字段误导。 */

    /** ★ 关联的场景ID — 从VFS definition.json中sceneId字段映射 */
    @BpmField(label = "场景ID", type = "text", section = "基本信息", order = 6,
              description = "关联的场景标识")
    private String sceneId;

    /** ★ 跨模式引用白名单 — 声明允许跨模式引用的流程ID列表。
     * <p>默认为空列表（不允许跨模式引用）。使用场景：patent-review-scene引用skill-orchestration时，
     * 需要在此白名单中声明 "skill-orchestration"。</p> */
    @BpmField(label = "跨模式引用白名单", type = "grid", section = "基本信息", order = 9,
              description = "允许跨模式引用的流程ID白名单")
    private List<String> crossModeReferences = new ArrayList<>();

    /** ★ 分类标识 — 从VFS definition.json中classification字段映射 */
    @BpmField(label = "分类标识", type = "text", section = "基本信息", order = 7,
              description = "流程分类标识")
    private String classification;

    /** ★ 领域标识 — 从VFS definition.json中domain字段映射，用于领域级监听器分发 */
    @BpmField(label = "领域标识", type = "text", section = "基本信息", order = 8,
              description = "领域标识，用于领域级监听器分发")
    private String domain;

    /** ★ 2026-08-11：技能分类编码 — 对齐 SkillCategory 枚举（如 knowledge/llm/tool/workflow/data/service/form/comm/ui/other） */
    @BpmField(label = "技能分类", type = "text", section = "基本信息", order = 10,
              description = "技能分类编码，对齐 SkillCategory 枚举")
    private String skillCategory;

    /** ★ 2026-08-11：渐进式披露层级 — 对齐 ToolUnit.DisclosureLevel（ALWAYS/ON_FLOW_SELECTED/ON_ACTIVITY_START/ON_DEMAND） */
    @BpmField(label = "披露层级", type = "text", section = "基本信息", order = 11,
              description = "渐进式披露层级，对齐 ToolUnit.DisclosureLevel 枚举")
    private String disclosureLevel;

    /** ★ 2026-08-11：设计强度 — 对齐 DesignIntensity（FLASH/NORMAL/HEIGHT） */
    @BpmField(label = "设计强度", type = "text", section = "基本信息", order = 12,
              description = "适用设计强度，对齐 DesignIntensity 枚举")
    private String designIntensity;

    /** ★ 2026-08-11：工作模式 — 对齐 ToolMode（CHAT/DESIGNER/BUSINESS） */
    @BpmField(label = "工作模式", type = "text", section = "基本信息", order = 13,
              description = "适用工作模式，对齐 ToolMode 枚举")
    private String toolMode;

    /** ★ 守卫配置 — LLM调用的三级防护体系 */
    private GuardConfig guardConfig = new GuardConfig();

    /** ★ 上下文装载策略 — 对齐DeepSeek缓存优化的分级装载 */
    private ContextLoadPolicy contextLoadPolicy = new ContextLoadPolicy();

    /**
     * ★★★ P1 分阶段架构(2026-07-30): 阶段定义列表
     * <p>阶段(Phase)是流程中一组逻辑内聚活动的集合，是时间轴推进的基本单位。</p>
     * <p>空数组表示单阶段流程(兼容旧流程，所有活动归属默认阶段)。</p>
     * <p>非空时，活动通过 {@link ActivityDefinition#getPhaseRef()} 归属到阶段，
     * 前端按阶段分组渲染，后端按阶段推进(plan作用域/HUMAN作用域隔离)。</p>
     *
     * @see PhaseDefinition
     */
    @BpmField(label = "阶段定义", type = "grid", section = "阶段编排", order = 1,
              description = "阶段是时间轴推进的基本单位，阶段间通过产出物契约衔接。空表示单阶段流程。")
    @BpmCollectionItem(itemLabel = "阶段",
              columns = {"phaseId:阶段ID", "displayName:阶段名", "order:序号",
                         "startActivityId:起始活动", "exitHumanActivityId:出口HUMAN活动",
                         "entryCondition:入口条件", "estimatedDurationMs:预估时长(ms)",
                         "icon:图标", "phaseColor:颜色"})
    private List<PhaseDefinition> phases = new ArrayList<>();

    public ProcessDefinition() {}

    // ===== Getters & Setters =====

    public String getDefinitionId() { return definitionId; }
    public void setDefinitionId(String definitionId) { this.definitionId = definitionId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    /**
     * ★ 构建流程级富化摘要 — 供任务摘要和SSE事件消费。
     * 格式: "{name} — {description}（{laneCount}个阶段{activityCount}个活动）"
     */
    public String buildRichProcessSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append(name != null ? name : definitionId);
        if (description != null && !description.isEmpty()) {
            sb.append(" — ").append(description);
        }
        int laneCount = swimLanes != null ? swimLanes.size() : 0;
        int actCount = getAllActivities().size();
        if (laneCount > 0 || actCount > 0) {
            sb.append("（").append(laneCount).append("个阶段")
              .append(actCount).append("个活动）");
        }
        return sb.toString();
    }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getWorkMode() { return workMode; }
    public void setWorkMode(String workMode) { this.workMode = workMode; }

    /** ★ 获取支持的多种工作模式（包含主workMode） */
    public java.util.List<String> getSupportedWorkModes() { return supportedWorkModes; }
    public void setSupportedWorkModes(java.util.List<String> modes) { this.supportedWorkModes = modes != null ? modes : new java.util.ArrayList<>(); }

    /** ★ 判断流程是否支持指定工作模式（检查supportedWorkModes列表，若无则回退到主workMode） */
    public boolean supportsWorkMode(String mode) {
        if (mode == null) return true;
        if (supportedWorkModes != null && !supportedWorkModes.isEmpty()) {
            return supportedWorkModes.contains(mode);
        }
        return mode.equals(workMode);
    }

    public List<SwimLaneDefinition> getSwimLanes() { return swimLanes; }
    public void setSwimLanes(List<SwimLaneDefinition> swimLanes) { this.swimLanes = swimLanes != null ? swimLanes : new ArrayList<>(); }

    /** ★ 顶层活动列表 — VFS definition.json中activities在顶层时的直接映射 */
    public List<ActivityDefinition> getActivities() { return activities; }
    public void setActivities(List<ActivityDefinition> activities) { this.activities = activities != null ? activities : new ArrayList<>(); }

    public List<Transition> getTransitions() { return transitions; }
    public void setTransitions(List<Transition> transitions) { this.transitions = transitions != null ? transitions : new ArrayList<>(); }

    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }

    /** ★ 获取跨模式引用白名单 */
    public List<String> getCrossModeReferences() { return crossModeReferences; }
    public void setCrossModeReferences(List<String> crossModeReferences) { this.crossModeReferences = crossModeReferences != null ? crossModeReferences : new ArrayList<>(); }

    /** ★ 判断指定流程ID是否在跨模式引用白名单中。
     * @param flowDefinitionId 待检查的流程定义ID，null时返回false */
    public boolean isCrossModeReferenceAllowed(String flowDefinitionId) {
        if (flowDefinitionId == null) return false;
        return crossModeReferences != null && crossModeReferences.contains(flowDefinitionId);
    }

    public String getClassification() { return classification; }
    public void setClassification(String classification) {
        this.classification = classification;
        // ★ 自动从ClassificationProfile初始化守卫默认值（仅当流程级守卫为默认值时覆盖）
        if (classification != null) {
            try {
                ProcessClassification pc = ProcessClassification.fromCode(classification);
                ClassificationProfile profile = ClassificationProfile.of(pc);
                GuardConfig defaults = profile.getDefaultGuardConfig();
                // 仅当守卫仍为默认值时覆盖（避免覆盖用户显式配置）
                GuardConfig.ProcessGuard pg = this.guardConfig.getProcessLevel();
                if (pg.getMaxLlmRounds() == 100 && pg.getMaxTotalTokens() == 500000) {
                    this.guardConfig.setProcessLevel(copyProcessGuard(defaults.getProcessLevel()));
                }
                GuardConfig.ActivityGuard ag = this.guardConfig.getActivityLevel();
                if (ag.getMaxLlmLoopCount() == 3 && ag.getFcLoopMaxRounds() == 5) {
                    this.guardConfig.setActivityLevel(copyActivityGuard(defaults.getActivityLevel()));
                }
            } catch (IllegalStateException e) {
                // ★ 2026-08-26 归一动(A4): ClassificationProfile.of() 对未注册分类显式抛错。
                //   setClassification 是通用 setter, 被任何流程(含未注册画像分类)调用;
                //   守卫默认值为可选增强, 缺失不应阻塞流程加载 — 显式 WARN 暴露配置缺口, 不静默也不崩溃。
                org.slf4j.LoggerFactory.getLogger(ProcessDefinition.class)
                    .warn("[ProcessDefinition] 分类未注册画像, 跳过守卫默认值初始化: classification={}, 原因: {}",
                        classification, e.getMessage());
            }
        }
    }

    private static GuardConfig.ProcessGuard copyProcessGuard(GuardConfig.ProcessGuard src) {
        GuardConfig.ProcessGuard dst = new GuardConfig.ProcessGuard();
        dst.setMaxLlmRounds(src.getMaxLlmRounds());
        dst.setLlmRoundWarnAt(src.getLlmRoundWarnAt());
        dst.setMaxTotalTokens(src.getMaxTotalTokens());
        dst.setTokenWarnAt(src.getTokenWarnAt());
        dst.setMaxBackwardCount(src.getMaxBackwardCount());
        dst.setDeepDesignRequired(src.isDeepDesignRequired());
        return dst;
    }

    private static GuardConfig.ActivityGuard copyActivityGuard(GuardConfig.ActivityGuard src) {
        GuardConfig.ActivityGuard dst = new GuardConfig.ActivityGuard();
        dst.setMaxLlmLoopCount(src.getMaxLlmLoopCount());
        dst.setFcLoopMaxRounds(src.getFcLoopMaxRounds());
        dst.setMaxRetry(src.getMaxRetry());
        dst.setMaxTokensPerCall(src.getMaxTokensPerCall());
        dst.setTokenBudgetPerActivity(src.getTokenBudgetPerActivity());
        return dst;
    }

    public String getDomain() { return domain; }
    public void setDomain(String domain) { this.domain = domain; }

    /** ★ 2026-08-11：获取技能分类编码 */
    public String getSkillCategory() { return skillCategory; }
    public void setSkillCategory(String skillCategory) { this.skillCategory = skillCategory; }

    /** ★ 2026-08-11：获取披露层级 */
    public String getDisclosureLevel() { return disclosureLevel; }
    public void setDisclosureLevel(String disclosureLevel) { this.disclosureLevel = disclosureLevel; }

    /** ★ 2026-08-11：获取设计强度 */
    public String getDesignIntensity() { return designIntensity; }
    public void setDesignIntensity(String designIntensity) { this.designIntensity = designIntensity; }

    /** ★ 2026-08-11：获取工作模式 */
    public String getToolMode() { return toolMode; }
    public void setToolMode(String toolMode) { this.toolMode = toolMode; }

    public GuardConfig getGuardConfig() { return guardConfig; }
    public void setGuardConfig(GuardConfig guardConfig) { this.guardConfig = guardConfig != null ? guardConfig : new GuardConfig(); }

    public ContextLoadPolicy getContextLoadPolicy() { return contextLoadPolicy; }
    public void setContextLoadPolicy(ContextLoadPolicy contextLoadPolicy) { this.contextLoadPolicy = contextLoadPolicy != null ? contextLoadPolicy : new ContextLoadPolicy(); }

    /**
     * ★★★ P1 分阶段架构: 获取阶段定义列表
     * <p>空列表表示单阶段流程(兼容旧流程)。</p>
     */
    public List<PhaseDefinition> getPhases() { return phases; }
    public void setPhases(List<PhaseDefinition> phases) { this.phases = phases != null ? phases : new ArrayList<>(); }

    /**
     * ★★★ P1 分阶段架构: 是否启用分阶段(至少有1个阶段定义)
     */
    public boolean hasPhases() { return phases != null && !phases.isEmpty(); }

    /**
     * ★★★ P1 分阶段架构: 按顺序获取阶段列表(按order升序)
     */
    public List<PhaseDefinition> getOrderedPhases() {
        if (!hasPhases()) return new ArrayList<>();
        List<PhaseDefinition> sorted = new ArrayList<>(phases);
        sorted.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        return sorted;
    }

    /**
     * ★★★ P1 分阶段架构: 按ID查找阶段定义
     */
    public Optional<PhaseDefinition> findPhase(String phaseId) {
        if (!hasPhases() || phaseId == null) return Optional.empty();
        for (PhaseDefinition p : phases) {
            if (phaseId.equals(p.getPhaseId())) return Optional.of(p);
        }
        return Optional.empty();
    }

    /**
     * ★★★ P1 分阶段架构: 获取指定阶段的活动列表(按order升序)
     * <p>活动通过 phaseRef 归属到阶段，phaseRef 为空的活动归属到第一个阶段(兼容)。</p>
     * @param phaseId 阶段ID，null时返回空列表
     */
    public List<ActivityDefinition> getActivitiesByPhase(String phaseId) {
        List<ActivityDefinition> result = new ArrayList<>();
        if (phaseId == null) return result;
        List<ActivityDefinition> all = getAllActivities();
        for (ActivityDefinition act : all) {
            String ref = act.getPhaseRef();
            if (phaseId.equals(ref)) {
                result.add(act);
            }
        }
        result.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        return result;
    }

    /** 获取从指定活动出发的所有Transition */
    public List<Transition> getTransitionsFrom(String activityId) {
        List<Transition> result = new ArrayList<>();
        for (Transition t : transitions) {
            if (activityId.equals(t.getSourceId())) {
                result.add(t);
            }
        }
        return result;
    }

    public List<KnowledgeBinding> getKnowledgeBindings() { return knowledgeBindings; }
    public void setKnowledgeBindings(List<KnowledgeBinding> knowledgeBindings) { this.knowledgeBindings = knowledgeBindings != null ? knowledgeBindings : new ArrayList<>(); }

    public Map<String, Object> getGlobalConfig() { return globalConfig; }
    public void setGlobalConfig(Map<String, Object> globalConfig) { this.globalConfig = globalConfig != null ? globalConfig : new HashMap<>(); }

    // ===== 便捷方法 =====

    /**
     * 获取所有活动定义（跨泳道 + 顶层activities + activitysSet内嵌活动副本）
     * ★ 兼容两种VFS definition.json格式:
     *   1. activities嵌套在swimLanes内(pipeline格式)
     *   2. activities在顶层(场景流程格式如patent-review-scene)
     * ★ 递归收集 activitysSet(SUBPROCESS+embeddedActivities) 内嵌活动副本
     */
    public List<ActivityDefinition> getAllActivities() {
        List<ActivityDefinition> all = new ArrayList<>();
        // ★ 优先使用顶层activities（VFS definition.json直接解析）
        if (activities != null && !activities.isEmpty()) {
            all.addAll(activities);
            // ★ 递归收集 activitysSet 内嵌活动副本
            collectEmbeddedActivities(activities, all);
        }
        // 也收集swimLanes内的activities
        for (SwimLaneDefinition lane : swimLanes) {
            if (lane.getActivities() != null) {
                all.addAll(lane.getActivities());
                collectEmbeddedActivities(lane.getActivities(), all);
            }
        }
        return all;
    }

    /**
     * ★ 递归收集 activitysSet 内嵌活动（用于全局活动查找/守卫统计）
     * 限制深度≤3层防止循环引用
     */
    private void collectEmbeddedActivities(List<ActivityDefinition> source, List<ActivityDefinition> sink) {
        collectEmbeddedActivities(source, sink, 0);
    }

    private void collectEmbeddedActivities(List<ActivityDefinition> source, List<ActivityDefinition> sink, int depth) {
        if (source == null || depth > 3) return; // 深度限制防止循环引用
        for (ActivityDefinition act : source) {
            if (act.isActivitysSet() && act.getEmbeddedActivities() != null) {
                sink.addAll(act.getEmbeddedActivities());
                // 递归处理多层嵌套
                collectEmbeddedActivities(act.getEmbeddedActivities(), sink, depth + 1);
            }
        }
    }

    /**
     * 查找指定ID的活动定义（搜索顶层activities + swimLanes内activities + activitysSet内嵌副本）
     */
    public Optional<ActivityDefinition> findActivity(String activityId) {
        // ★ 先搜索顶层activities
        if (activities != null) {
            for (ActivityDefinition act : activities) {
                if (activityId.equals(act.getActivityId())) {
                    return Optional.of(act);
                }
                // ★ 递归搜索 activitysSet 内嵌活动
                if (act.isActivitysSet() && act.getEmbeddedActivities() != null) {
                    Optional<ActivityDefinition> embedded = findInEmbedded(act.getEmbeddedActivities(), activityId, 0);
                    if (embedded.isPresent()) return embedded;
                }
            }
        }
        // 再搜索swimLanes内activities
        for (SwimLaneDefinition lane : swimLanes) {
            ActivityDefinition activity = lane.findActivity(activityId);
            if (activity != null) {
                return Optional.of(activity);
            }
            // ★ 递归搜索泳道内 activitysSet 内嵌活动
            if (lane.getActivities() != null) {
                for (ActivityDefinition act : lane.getActivities()) {
                    if (act.isActivitysSet() && act.getEmbeddedActivities() != null) {
                        Optional<ActivityDefinition> embedded = findInEmbedded(act.getEmbeddedActivities(), activityId, 0);
                        if (embedded.isPresent()) return embedded;
                    }
                }
            }
        }
        return Optional.empty();
    }

    /** ★ 在 activitysSet 内嵌活动中递归查找（深度≤3层） */
    private Optional<ActivityDefinition> findInEmbedded(List<ActivityDefinition> embedded, String activityId, int depth) {
        if (embedded == null || depth > 3) return Optional.empty();
        for (ActivityDefinition act : embedded) {
            if (activityId.equals(act.getActivityId())) {
                return Optional.of(act);
            }
            if (act.isActivitysSet() && act.getEmbeddedActivities() != null) {
                Optional<ActivityDefinition> deeper = findInEmbedded(act.getEmbeddedActivities(), activityId, depth + 1);
                if (deeper.isPresent()) return deeper;
            }
        }
        return Optional.empty();
    }

    /**
     * 获取起始活动列表
     * ★ 兼容两种格式:
     *   1. 顶层activities格式 — 取第一个enabled活动作为起始
     *   2. swimLanes格式 — 泳道按order排序后取第一个泳道的第一个enabled活动
     */
    public List<ActivityDefinition> getStartActivities() {
        List<ActivityDefinition> starts = new ArrayList<>();

        // ★ 优先：顶层activities格式 — 取第一个enabled且order最小的活动
        if (activities != null && !activities.isEmpty()) {
            List<ActivityDefinition> enabled = new ArrayList<>();
            for (ActivityDefinition act : activities) {
                if (act.isEnabled()) {
                    enabled.add(act);
                }
            }
            if (!enabled.isEmpty()) {
                enabled.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
                int minOrder = enabled.get(0).getOrder();
                for (ActivityDefinition act : enabled) {
                    if (act.getOrder() == minOrder) {
                        starts.add(act);
                    }
                }
                return starts;
            }
        }

        // 降级：swimLanes格式
        List<SwimLaneDefinition> sortedLanes = new ArrayList<>(swimLanes);
        sortedLanes.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));

        if (!sortedLanes.isEmpty()) {
            SwimLaneDefinition firstLane = sortedLanes.get(0);
            List<ActivityDefinition> enabled = firstLane.getEnabledActivities();
            if (!enabled.isEmpty()) {
                int minOrder = enabled.stream().mapToInt(ActivityDefinition::getOrder).min().orElse(0);
                for (ActivityDefinition activity : enabled) {
                    if (activity.getOrder() == minOrder) {
                        starts.add(activity);
                    }
                }
            }
        }
        return starts;
    }

    /**
     * 根据活动ID和分支名获取下一组活动
     *
     * @param activityId 当前活动ID
     * @param branchName 网关分支名（可为null）
     * @return 后继活动列表
     */
    public List<ActivityDefinition> getNextActivities(String activityId, String branchName) {
        List<ActivityDefinition> next = new ArrayList<>();

        for (Transition transition : transitions) {
            if (activityId.equals(transition.getSourceId())) {
                // 检查条件匹配
                if (transition.getCondition() == null
                    || branchName == null
                    || branchName.equals(transition.getCondition())) {
                    findActivity(transition.getTargetId()).ifPresent(next::add);
                }
            }
        }

        // 如果没有Transition定义，按泳道内顺序推导
        if (next.isEmpty()) {
            Optional<ActivityDefinition> currentOpt = findActivity(activityId);
            if (currentOpt.isPresent()) {
                ActivityDefinition current = currentOpt.get();
                for (SwimLaneDefinition lane : swimLanes) {
                    if (current.getSwimLaneId().equals(lane.getLaneId())) {
                        List<ActivityDefinition> enabled = lane.getEnabledActivities();
                        for (int i = 0; i < enabled.size(); i++) {
                            if (enabled.get(i).getActivityId().equals(activityId) && i + 1 < enabled.size()) {
                                next.add(enabled.get(i + 1));
                                break;
                            }
                        }
                    }
                }
            }
        }

        return next;
    }

    /**
     * 获取泳道按执行顺序排序
     */
    public List<SwimLaneDefinition> getOrderedSwimLanes() {
        List<SwimLaneDefinition> sorted = new ArrayList<>(swimLanes);
        sorted.sort((a, b) -> Integer.compare(a.getOrder(), b.getOrder()));
        return sorted;
    }

    /**
     * 查找指定ID的泳道定义
     */
    public Optional<SwimLaneDefinition> findSwimLane(String laneId) {
        for (SwimLaneDefinition lane : swimLanes) {
            if (laneId.equals(lane.getLaneId())) {
                return Optional.of(lane);
            }
        }
        return Optional.empty();
    }

    /**
     * ★ 按扩展属性查找活动定义 — 仅限定义信息读取，禁止用于跨节点执行调度。
     * <p>跨节点调度应通过 Transition 路由或 nextRoute/routeBack 接口完成。</p>
     *
     * @param key config中的属性名（如 "domainRole", "tags"）
     * @param value 期望值
     * @return 匹配的活动定义列表
     */
    public List<ActivityDefinition> findActivitiesByExtension(String key, Object value) {
        return getAllActivities().stream()
            .filter(a -> {
                Map<String, Object> config = a.getConfig();
                if (config == null) return false;
                return value.equals(config.get(key));
            })
            .collect(Collectors.toList());
    }

    /**
     * ★ 按活动标签查找定义 — 仅限定义信息读取。
     * <p>⚠️ 流程中一般不允许直接跨节点调度（应通过添加路由线完成），
     * 此方法仅供查询定义元数据（如获取displayName/description供UI展示）</p>
     *
     * @param tag 标签值
     * @return 匹配的活动定义列表
     */
    public List<ActivityDefinition> findActivitiesByTag(String tag) {
        return getAllActivities().stream()
            .filter(a -> {
                Object tags = a.getConfig().get("tags");
                if (tags instanceof List) return ((List<?>)tags).contains(tag);
                return false;
            })
            .collect(Collectors.toList());
    }

    /**
     * ★ 按skillId查找活动定义
     *
     * @param skillId 技能ID
     * @return 匹配的活动定义
     */
    public Optional<ActivityDefinition> findActivityBySkillId(String skillId) {
        return getAllActivities().stream()
            .filter(a -> skillId.equals(a.getSkillId()))
            .findFirst();
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final ProcessDefinition instance = new ProcessDefinition();

        public Builder definitionId(String definitionId) { instance.definitionId = definitionId; return this; }
        public Builder name(String name) { instance.name = name; return this; }
        public Builder description(String description) { instance.description = description; return this; }
        public Builder version(String version) { instance.version = version; return this; }
        public Builder workMode(String workMode) { instance.workMode = workMode; return this; }
        public Builder supportedWorkModes(java.util.List<String> modes) { instance.supportedWorkModes = modes; return this; }
        public Builder swimLanes(List<SwimLaneDefinition> swimLanes) { instance.swimLanes = swimLanes != null ? swimLanes : new ArrayList<>(); return this; }
        public Builder addSwimLane(SwimLaneDefinition swimLane) { if (swimLane != null) instance.swimLanes.add(swimLane); return this; }
        public Builder transitions(List<Transition> transitions) { instance.transitions = transitions != null ? transitions : new ArrayList<>(); return this; }
        public Builder addTransition(Transition transition) { if (transition != null) instance.transitions.add(transition); return this; }
        public Builder knowledgeBindings(List<KnowledgeBinding> knowledgeBindings) { instance.knowledgeBindings = knowledgeBindings != null ? knowledgeBindings : new ArrayList<>(); return this; }
        public Builder addKnowledgeBinding(KnowledgeBinding binding) { if (binding != null) instance.knowledgeBindings.add(binding); return this; }
        public Builder globalConfig(Map<String, Object> globalConfig) { instance.globalConfig = globalConfig != null ? globalConfig : new HashMap<>(); return this; }
        public Builder crossModeReferences(List<String> crossModeReferences) { instance.crossModeReferences = crossModeReferences != null ? crossModeReferences : new ArrayList<>(); return this; }
        public Builder addCrossModeReference(String flowDefinitionId) { if (flowDefinitionId != null) instance.crossModeReferences.add(flowDefinitionId); return this; }

        public ProcessDefinition build() { return instance; }
    }

    // ===== VFS Folder接口 — 流程定义只读 =====

    /**
     * ★ 获取流程定义的VFS根Folder — 只读权限
     * 路径: process-def/{definitionId}
     */
    public net.ooder.scene.flow.persistence.VfsFolder getVfsRoot() {
        return net.ooder.scene.flow.persistence.VfsFolder.processDef(definitionId);
    }

    /**
     * ★ 获取指定活动定义的VFS Folder — 只读权限
     * 路径: process-def/{definitionId}/activities/{activityId}
     */
    public net.ooder.scene.flow.persistence.VfsFolder getActivityDefFolder(String activityId) {
        return net.ooder.scene.flow.persistence.VfsFolder.activityDef(definitionId, activityId);
    }

    @Override
    public String toString() {
        return "ProcessDefinition{" +
                "definitionId='" + definitionId + '\'' +
                ", name='" + name + '\'' +
                ", workMode='" + workMode + '\'' +
                ", supportedWorkModes=" + supportedWorkModes +
                ", version='" + version + '\'' +
                ", swimLanes=" + swimLanes.size() +
                ", activities=" + getAllActivities().size() +
                ", transitions=" + transitions.size() +
                '}';
    }
}
