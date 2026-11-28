package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 流程定义注册器 — 阶段7重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担流程定义与活动执行器的注册、查找、远程同步职责：</p>
 * <ul>
 *   <li>{@link #registerDefinition} — 本地注册 + 远程 BPM 同步</li>
 *   <li>{@link #getDefinition} — 按 ID 查找流程定义</li>
 *   <li>{@link #getAllDefinitions} — 返回所有已注册流程定义的只读视图</li>
 *   <li>{@link #registerActivityExecutor} — 注册活动执行器（skillId → executor）</li>
 *   <li>{@link #convertToBpmWebFormat} — 将 ProcessDefinition 转换为 bpm-web ProcessDefDTO 格式</li>
 * </ul>
 *
 * <p><b>状态迁移</b>：</p>
 * <ul>
 *   <li>{@code definitions} Map（原 SkillFlowEngine L147）→ 迁移至本类</li>
 *   <li>{@code activityExecutors} Map（原 SkillFlowEngine L159）→ 迁移至本类</li>
 * </ul>
 *
 * <p><b>架构原则</b>：本类仅负责定义层的状态管理与远程同步，不涉及流程实例执行。
 * SkillFlowEngine 在后续接线步骤中 @Autowired 本类并委托调用。</p>
 *
 * <p>参见 <code>.trae/documents/skillflow-engine-refactor-plan-20260725.md</code> 阶段7。</p>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 */
@Component
public class ProcessDefinitionRegistry {

    private static final Logger log = LoggerFactory.getLogger(ProcessDefinitionRegistry.class);

    /** 已注册的流程定义 */
    private final Map<String, ProcessDefinition> definitions = new ConcurrentHashMap<>();

    /** 活动执行器注册表（skillId → executor） */
    private final Map<String, SkillFlowEngine.ActivityExecutor> activityExecutors = new ConcurrentHashMap<>();

    /** 远程BPM服务桥接 - 远程优先，本地降级 */
    @Autowired
    private WorkflowBridge workflowBridge;

    /**
     * ★ C(2026-11-11)：**远端注册未完成**的定义 id。
     * <p>门禁命中（client 未就绪）或重试耗尽时入列，注册成功后出列；
     * 补偿线程据此汇总"未注册清单"，避免每次重启静默丢掉一批定义。</p>
     */
    private final Set<String> remoteUnregistered = ConcurrentHashMap.newKeySet();

    // ===== 流程定义管理 =====

    /**
     * 注册流程定义 - 本地注册+远程同步（Phase1: 定义层对齐）
     *
     * <p>将ProcessDefinition映射为bpm-web格式并注册到aiserver：</p>
     * <ul>
     *   <li>Activity → ActivityDef（START/NORMAL/END）</li>
     *   <li>Transition → RouteDef（from→to, condition, direction）</li>
     * </ul>
     */
    public void registerDefinition(ProcessDefinition definition) {
        if (definition != null && definition.getDefinitionId() != null) {
            definitions.put(definition.getDefinitionId(), definition);
            log.info("[ProcessDefinitionRegistry] Registered process definition: id={}, activities={}",
                definition.getDefinitionId(), definition.getAllActivities().size());

            // Phase1: 同步注册到远程BPM
            registerDefinitionToRemoteBPM(definition);
        }
    }

    /**
     * ★ 2026-10-13（C5-b 接线：L3 失效）：按 definitionId 移除**本进程**内存注册项。
     *
     * <p>语义边界：只清本 JVM 注册表，**不动远端 BPM**（远端由保存链路负责）。
     * 注册表是"可达性"来源，直接 remove 会让该定义在本进程不可达 ⇒ 调用方应在变更后
     * **回源重新加载并 registerDefinition 覆盖**（见 {@code ProcessDefChangeNotifier}）。</p>
     *
     * @return true=确有移除
     */
    public boolean remove(String definitionId) {
        if (definitionId == null || definitionId.isEmpty()) {
            return false;
        }
        ProcessDefinition removed = definitions.remove(definitionId);
        if (removed != null) {
            log.info("[ProcessDefinitionRegistry] Unregistered process definition: id={}", definitionId);
            return true;
        }
        return false;
    }

    /** 已注册定义 id 快照（只读；供失效对账与诊断） */
    public java.util.Set<String> registeredIds() {
        return new java.util.LinkedHashSet<>(definitions.keySet());
    }

    /**
     * 远端注册入口（不含本地存储）— ★ 规范归一(2026-09-17)
     *
     * <p>供 {@code SkillFlowEngine#registerDefinition} 复用同一条线格式转换/重试链路。
     * 原 SkillFlowEngine 内另有一份同名转换器副本，两套口径已漂移（旧副本缺
     * SUBPROCESS 子流程透传与空 activityDefId 守卫），副本已删除。</p>
     */
    public void registerToRemoteBpm(ProcessDefinition definition) {
        if (definition == null || definition.getDefinitionId() == null) {
            return;
        }
        registerDefinitionToRemoteBPM(definition);
    }

    /** ★ C(2026-11-11)：当前仍未完成远端注册的定义 id（只读快照），供补偿线程汇总/列清单。 */
    public Set<String> getRemoteUnregisteredIds() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(remoteUnregistered));
    }

    /**
     * 将ProcessDefinition转换为bpm-web格式并注册到远程
     * ★ 架构归一(2026-08-16): 增加重试机制(3次指数退避)，同步失败降级为ERROR日志
     */
    private void registerDefinitionToRemoteBPM(ProcessDefinition definition) {
        if (workflowBridge == null || !workflowBridge.isRemoteAvailable()) {
            // ★ C(2026-11-11)：启动批次里 60+ 个定义会连续命中该门禁，原实现逐个 WARN
            //   （实测每次重启 121 条），把真正的错误淹没。改为：首条 WARN + 其余 DEBUG，
            //   同时记入 remoteUnregistered，由补偿线程汇总/列 id（超时则 ERROR 列出）。
            String defId = definition.getDefinitionId();
            boolean firstSkip = remoteUnregistered.isEmpty();
            remoteUnregistered.add(defId);
            if (firstSkip) {
                log.warn("[ProcessDefinitionRegistry] Remote BPM unavailable, skip registration (首条 id={})"
                        + " — 本批其余跳过静默计数，结束时汇总并列出未注册 id", defId);
            } else {
                log.debug("[ProcessDefinitionRegistry] Remote BPM unavailable, skip registration: {}", defId);
            }
            return;
        }
        Map<String, Object> processDefData = convertToBpmWebFormat(definition);
        int maxRetries = 3;
        long baseDelay = 500;
        for (int attempt = 0; attempt < maxRetries; attempt++) {
            try {
                boolean success = workflowBridge.registerProcessDef(processDefData);
                if (success) {
                    remoteUnregistered.remove(definition.getDefinitionId());
                    log.info("[ProcessDefinitionRegistry] Registered definition to remote BPM: {} (attempt={})",
                        definition.getDefinitionId(), attempt + 1);
                    return;
                } else {
                    log.warn("[ProcessDefinitionRegistry] Failed to register definition to remote BPM: {} (attempt={})",
                        definition.getDefinitionId(), attempt + 1);
                }
            } catch (Exception e) {
                log.error("[ProcessDefinitionRegistry] Error registering definition to remote: {} (attempt={}): {}",
                    definition.getDefinitionId(), attempt + 1, e.getMessage());
            }
            if (attempt < maxRetries - 1) {
                try {
                    Thread.sleep(baseDelay * (1L << attempt));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        remoteUnregistered.add(definition.getDefinitionId());
        log.error("[ProcessDefinitionRegistry] FAILED to register definition to remote BPM after {} retries: {}",
            maxRetries, definition.getDefinitionId());
    }

    /**
     * 将ProcessDefinition转换为bpm-web的ProcessDefDTO格式
     *
     * <p><b>★ 关键修复(2026-07-19):</b> activity/route ID 添加 processDefId 前缀，确保全局唯一。</p>
     * <p><b>根因:</b> AIServer 的 BPM_ACTIVITYDEF 表使用 ACTIVITYDEF_ID 作为单列 PRIMARY KEY，
     * 但 skill-flow 体系下同一 activityId（如 sf_understand）被多个流程定义共享
     * (architect-pipeline、business-pipeline 等)。
     * 不加前缀时，saveProcessDef 的 force-delete 逻辑会跨流程删除共享活动，导致其他流程数据损坏。</p>
     * <p><b>修复:</b> 输出时将 activityDefId 从 "sf_understand" 改为 "architect-pipeline__sf_understand"，
     * route 的 from/to 同样添加前缀，routeDefId 添加 processDefId 前缀。
     * 双下划线 "__" 作为分隔符，避免与 activityId 内部下划线混淆。</p>
     */
    private Map<String, Object> convertToBpmWebFormat(ProcessDefinition definition) {
        Map<String, Object> data = new LinkedHashMap<>();
        String processDefId = definition.getDefinitionId();
        data.put("processDefId", processDefId);
        data.put("name", definition.getName() != null ? definition.getName() : processDefId);
        data.put("description", definition.getDescription() != null ? definition.getDescription() : "");
        data.put("classification", "skill-pipeline");
        data.put("accessLevel", "Public");

        // ★ 架构归一(2026-08-16): 空activities校验 — 拒绝空数据写入DB，避免子流程"空壳"问题
        List<ActivityDefinition> allActivities = definition.getAllActivities();
        if (allActivities == null || allActivities.isEmpty()) {
            throw new IllegalStateException(
                "Cannot convert process definition to BPM format: activities is empty for " + processDefId);
        }

        // ★ 前缀函数: processDefId + "__" + localId → 保证 BPM_ACTIVITYDEF PRIMARY KEY 全局唯一
        //   ★ 方案1(2026-09-12): 幂等 —— 装载器已按同口径加前缀，此处不可重复拼接。
        final String defPrefix = processDefId + "__";
        java.util.function.Function<String, String> prefixId =
                (localId) -> (localId == null || localId.startsWith(defPrefix)) ? localId : defPrefix + localId;

        List<Map<String, Object>> activities = new ArrayList<>();

        // ★ 2026-08-14 修复: 生成 positionCoord + 透传关键属性
        // 根因: 旧代码不生成 positionCoord，且强制第一个活动 type=START，
        // 导致所有活动 positionCoord={0,0} 且 activityType 丢失，
        // 前端画布全堆左上角、activityCategory 全落默认值 HUMAN。
        // 修复: 按 order 生成坐标、使用实际类型、透传 swimLaneId 等属性。

        // 收集泳道分组用于 Y 轴分配
        Map<String, Integer> laneIndexMap = new LinkedHashMap<>();
        for (int i = 0; i < allActivities.size(); i++) {
            ActivityDefinition act = allActivities.get(i);
            String laneId = act.getSwimLaneId();
            if (laneId != null && !laneIndexMap.containsKey(laneId)) {
                laneIndexMap.put(laneId, laneIndexMap.size());
            }
        }

        // ★ D7 根因修复(2026-09-27): 起始活动定位 —— **不得依赖数组下标**
        //   旧实现 `if (i == 0) position = "START"`：一旦活动列表被前置/重排（例如注入 start 边界节点、
        //   activitysSet 内嵌副本、定义顺序变化），START 会落到错误节点或整体丢失 ⇒ 远端
        //   newProcess 报 `processDef def error not found startNode` ⇒ 引擎启动失败并被路由器
        //   **静默降级**为 ChatScene 直执行（用户侧表现为"无流程事件、只有一张上传卡"）。
        //   现口径（强制唯一 START + 告警）：
        //     ① 语义优先：activityType == START 的活动
        //     ② 无 START 语义活动时回退：definition.getStartActivities()（enabled 且 order 最小）
        //     ③ 再回退：index == 0（并告警，便于发现"定义缺显式起始节点"）
        Set<String> declaredStartIds = new LinkedHashSet<>();
        for (int i = 0; i < allActivities.size(); i++) {
            ActivityDefinition act = allActivities.get(i);
            if (act.getType() == ActivityType.START) {
                declaredStartIds.add(act.getActivityId());
            }
        }
        String startActivityId = null;
        String startSource;
        if (!declaredStartIds.isEmpty()) {
            startActivityId = declaredStartIds.iterator().next();
            startSource = "activityType=START";
            if (declaredStartIds.size() > 1) {
                log.warn("[D7-START-NODE] 定义 {} 声明了 {} 个 START 活动 {}，仅首个 {} 标记 POSITION_START，其余降为 NORMAL",
                        processDefId, declaredStartIds.size(), declaredStartIds, startActivityId);
            }
        } else {
            List<ActivityDefinition> starts = definition.getStartActivities();
            if (starts != null && !starts.isEmpty()) {
                startActivityId = starts.get(0).getActivityId();
                startSource = "min(order)";
                log.warn("[D7-START-NODE] 定义 {} 未声明 activityType=START 的活动，回退按 order 最小活动 {} 标记 POSITION_START"
                        + "（建议在 definition.json 补显式起始活动，避免顺序变化导致起始节点漂移）",
                        processDefId, startActivityId);
            } else if (!allActivities.isEmpty()) {
                startActivityId = allActivities.get(0).getActivityId();
                startSource = "index0";
                log.warn("[D7-START-NODE] 定义 {} 既无 START 活动也无 order 可比较，回退取下标 0 活动 {} 标记 POSITION_START",
                        processDefId, startActivityId);
            } else {
                startSource = "none";
            }
        }

        for (int i = 0; i < allActivities.size(); i++) {
            ActivityDefinition act = allActivities.get(i);
            // ★ 规范归一(2026-09-17): 活动 ID 兜底校验 —— 空 ID 会在远端被 ARCH-002 拒绝
            //   （"activities 中存在重复或空的 activityDefId: null"），且在重试3次后只留一句
            //   远端报错。此处提前显式失败，指明定义与下标，便于定位 VFS 定义键名问题。
            if (act.getActivityId() == null || act.getActivityId().isEmpty()) {
                throw new IllegalStateException(
                    "Cannot convert process definition to BPM format: activityId is empty at index " + i
                        + " for " + processDefId + " (检查 VFS definition.json 的活动 ID 键名，规范键为 activityId)");
            }
            Map<String, Object> actMap = new LinkedHashMap<>();
            // ★ 使用带前缀的 activityDefId，确保跨流程不冲突
            actMap.put("activityDefId", prefixId.apply(act.getActivityId()));
            actMap.put("name", act.getDisplayName() != null ? act.getDisplayName() : act.getActivityId());
            actMap.put("description", act.getDescription() != null ? act.getDescription() : "");

            // position 用于 BPM 引擎定位（START/END/NORMAL）—— 按语义定位的起始活动强制 START
            String position;
            if (act.getActivityId().equals(startActivityId)) {
                position = "START";
            } else if (act.getType() == ActivityType.END) {
                position = "END";
            } else {
                position = "NORMAL";
            }
            actMap.put("position", position);

            // ★ 修复: activityType 使用实际类型，不再强制覆盖为 START/END
            // 旧代码: i==0 时将 activityType 强制设为 "START"，导致画布渲染为 START 节点
            // 新代码: position 仍标记 START 供引擎识别，但 activityType 保留实际类型供画布渲染
            String activityType = act.getType() != null ? act.getType().name() : "TASK";
            actMap.put("activityType", activityType);

            // activityCategory 从 ActivityDefinition 推断
            String activityCategory = inferActivityCategory(activityType);
            actMap.put("activityCategory", activityCategory);

            actMap.put("implementation", "No");

            // ★ 生成 positionCoord（按 order 自动布局）
            {
                int laneIdx = 0;
                String laneId = act.getSwimLaneId();
                if (laneId != null && laneIndexMap.containsKey(laneId)) {
                    laneIdx = laneIndexMap.get(laneId);
                }
                // 同一泳道内按 order 排序，计算横向偏移
                int orderVal = act.getOrder();
                int xBase = 100;
                int xSpacing = 200;
                int yBase = 80;
                int ySpacing = 160;
                Map<String, Object> posCoord = new LinkedHashMap<>();
                posCoord.put("x", xBase + (orderVal % 20) * xSpacing);
                posCoord.put("y", yBase + laneIdx * ySpacing);
                actMap.put("positionCoord", posCoord);
            }

            // 执行器skillId作为agentConfig
            if (act.getSkillId() != null) {
                Map<String, Object> agentConfig = new LinkedHashMap<>();
                agentConfig.put("skillId", act.getSkillId());
                agentConfig.put("type", "skill");
                actMap.put("agentConfig", agentConfig);
            }

            // ★ 透传 swimLaneId
            if (act.getSwimLaneId() != null && !act.getSwimLaneId().isEmpty()) {
                actMap.put("swimLaneId", act.getSwimLaneId());
            }

            // ★ 架构归一(2026-08-16): SUBPROCESS 活动设置 subProcessDefId — 从 config.subFlowDefId 读取
            if (act.getType() == ActivityType.SUBPROCESS && act.getConfig() != null) {
                Object subFlowDefId = act.getConfig().get("subFlowDefId");
                if (subFlowDefId != null) {
                    actMap.put("subProcessDefId", subFlowDefId.toString());
                }
            }

            // ★ 透传 requiredInputs / producedOutputs（JSON数组）
            if (act.getRequiredInputs() != null && !act.getRequiredInputs().isEmpty()) {
                actMap.put("requiredInputs", act.getRequiredInputs());
            }
            if (act.getProducedOutputs() != null && !act.getProducedOutputs().isEmpty()) {
                actMap.put("producedOutputs", act.getProducedOutputs());
            }

            // ★ 透传 splitMode / joinMode
            if (act.getSplitMode() != null) {
                actMap.put("splitMode", act.getSplitMode().name());
            }
            if (act.getJoinMode() != null) {
                actMap.put("joinMode", act.getJoinMode().name());
            }

            // ★ 透传 noMatchPolicy
            if (act.getNoMatchPolicy() != null) {
                actMap.put("noMatchPolicy", act.getNoMatchPolicy().name());
            }

            // ★ 透传 config（displayAnnotation 由 config 承载）
            if (act.getConfig() != null && !act.getConfig().isEmpty()) {
                actMap.put("config", act.getConfig());
            }

            // ★ 透传 displayAnnotation
            if (act.getDisplayAnnotation() != null && !act.getDisplayAnnotation().isEmpty()) {
                actMap.put("displayAnnotation", act.getDisplayAnnotation());
            }

            // ★ 透传 humanMode / llmMode
            if (act.getHumanMode() != null) {
                actMap.put("humanMode", act.getHumanMode().name());
            }
            if (act.getLlmMode() != null) {
                actMap.put("llmMode", act.getLlmMode().name());
            }

            // ★ 从 config 中提取 activityToolIds（VFS 标准字段）
            if (act.getConfig() != null && act.getConfig().containsKey("activityToolIds")) {
                Object toolIds = act.getConfig().get("activityToolIds");
                if (toolIds instanceof List && !((List) toolIds).isEmpty()) {
                    actMap.put("activityToolIds", toolIds);
                }
            }

            activities.add(actMap);
        }
        data.put("activities", activities);

        // ★ D7 告警(2026-09-27): 落库前校验起止节点 —— 必须恰有 1 个 START
        //   远端 BPM 引擎按 POSITION='START' 解析起始活动，缺失即 newProcess 失败
        //   （`def error not found startNode`）→ 引擎启动被静默降级。此处提前暴露，避免"跑一次才炸一次"。
        int startCnt = 0, endCnt = 0;
        for (Map<String, Object> m : activities) {
            Object pos = m.get("position");
            if ("START".equals(pos)) startCnt++;
            else if ("END".equals(pos)) endCnt++;
        }
        if (startCnt != 1) {
            String msg = "[D7-START-NODE] 流程定义 " + processDefId + " 组装后 POSITION_START 数量=" + startCnt
                    + "（来源=" + startSource + ", startActivityId=" + startActivityId + "）—— 远端 newProcess 将报 "
                    + "'not found startNode' 并导致引擎启动降级";
            if (startCnt == 0) {
                throw new IllegalStateException(msg);
            }
            log.warn(msg);
        }
        if (endCnt == 0) {
            log.warn("[D7-START-NODE] 流程定义 {} 组装后无 POSITION_END 活动，流程可能无法归档", processDefId);
        }
        if (log.isInfoEnabled()) {
            log.info("[D7-START-NODE] 定义 {} 注册起止节点: activities={}, START={} ({}), END={}",
                    processDefId, activities.size(), startActivityId, startSource, endCnt);
        }

        List<Map<String, Object>> routes = new ArrayList<>();
        // ★ 2026-09-01: 缩减 ROUTEDEF_ID — 原格式 processDefId__route-{from}-{to} 会把流程 ID 重复拼接，
        //   超长超 64 列上限。routeDefId 为不透明主键，路由匹配以 from/to/condition 为准，改用序号保证唯一且短。
        int routeIdx = 0;
        for (Transition trans : definition.getTransitions()) {
            Map<String, Object> routeMap = new LinkedHashMap<>();
            String fromId = trans.getSourceId();
            String toId = trans.getTargetId();
            String uniqueRouteId = "route-" + routeIdx;
            // ★ route ID/activity 引用全部使用带前缀的版本
            routeMap.put("routeDefId", prefixId.apply(uniqueRouteId));
            // ★ 2026-11-03（FDEF-11）：优先使用定义里的业务标签（label），仅缺失时回退技术串。
            //   旧实现无条件写 `from->to`，导致画布/属性面板/导出/外部消费方都只能看到技术 ID。
            String routeLabel = trans.getLabel();
            routeMap.put("name", (routeLabel == null || routeLabel.trim().isEmpty())
                    ? (fromId + "->" + toId) : routeLabel.trim());
            routeMap.put("from", prefixId.apply(fromId));
            routeMap.put("to", prefixId.apply(toId));
            routeMap.put("routeDirection", trans.getDirection() != null ? trans.getDirection().name() : "FORWARD");
            routeMap.put("condition", trans.getCondition());
            routeMap.put("routeConditionType", trans.getCondition() != null ? "CONDITION" : "UNCONDITIONAL");
            routes.add(routeMap);
            routeIdx++;
        }
        data.put("routes", routes);

        return data;
    }

    /**
     * 从 ActivityType 推断 activityCategory（对齐前端 BPMCanvas._getCategoryColor）
     */
    private String inferActivityCategory(String activityType) {
        if (activityType == null) return "AUTOMATIC";
        switch (activityType) {
            case "HUMAN": return "HUMAN";
            case "LLM_AGENT": return "AGENT";
            case "AGENT_EVENT": return "SYSTEM";
            case "SUBPROCESS": return "SUBPROCESS";
            case "CALL_ACTIVITY": return "SYSTEM";
            case "START":
            case "END": return "BOUNDARY";
            default: return "AUTOMATIC";
        }
    }

    /**
     * 获取流程定义
     */
    public ProcessDefinition getDefinition(String definitionId) {
        return definitions.get(definitionId);
    }

    /**
     * 获取所有已注册的流程定义
     */
    public Collection<ProcessDefinition> getAllDefinitions() {
        return Collections.unmodifiableCollection(definitions.values());
    }

    // ===== 活动执行器注册 =====

    /**
     * 注册活动执行器
     */
    public void registerActivityExecutor(String skillId, SkillFlowEngine.ActivityExecutor executor) {
        if (skillId != null && executor != null) {
            activityExecutors.put(skillId, executor);
        }
    }

    /**
     * 获取活动执行器 — 供 SkillFlowEngine 执行 TASK 活动时查找。
     *
     * @param skillId 技能 ID
     * @return 活动执行器；未注册返回 null
     */
    public SkillFlowEngine.ActivityExecutor getActivityExecutor(String skillId) {
        return activityExecutors.get(skillId);
    }
}
