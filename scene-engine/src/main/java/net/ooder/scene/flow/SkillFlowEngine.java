package net.ooder.scene.flow;

import com.alibaba.fastjson2.JSON;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.bpm.metadata.definition.GuardConfig;
import net.ooder.bpm.metadata.enums.ActivityType;
import net.ooder.bpm.metadata.enums.JoinMode;
import net.ooder.bpm.metadata.enums.NoMatchPolicy;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.flow.constant.ProcessInstAttr;
import net.ooder.scene.flow.definition.*;
import net.ooder.scene.flow.distributed.McpAgentNode;
import net.ooder.scene.flow.dto.ActivityStatusSummary;
import net.ooder.scene.flow.dto.ExecutionResultDTO;
import net.ooder.scene.flow.dto.ProcessStatusSummary;
import net.ooder.scene.flow.dto.WorklistItem;
import net.ooder.scene.flow.event.AgentEventBridgePort;
import net.ooder.scene.flow.execution.SceneGroupExecutionEngine;
import net.ooder.scene.flow.execution.SkillExecutionContext;
import net.ooder.scene.flow.instance.*;
import net.ooder.scene.flow.internal.SkillFlowEngineInternalApi;
import net.ooder.scene.flow.operation.ActivityAuthorization;
import net.ooder.scene.flow.persistence.*;
import net.ooder.scene.flow.remote.WorkflowBridge;
import net.ooder.scene.skill.conversation.Conversation;
import net.ooder.scene.skill.conversation.ConversationService;
import net.ooder.scene.skill.conversation.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import net.ooder.scene.WorkMode;

/**
 * SkillFlow统一流程引擎 - v3 路由驱动架构。
 *
 * <p>核心职责：</p>
 * <ul>
 *   <li>管理 ProcessDefinition 的注册与查找</li>
 *   <li>创建和执行 ProcessInstance</li>
 *   <li>支持本地执行和委托给其他 FlowExecutionEngine</li>
 *   <li>检查点保存与恢复</li>
 *   <li>活动级别的执行、重试、跳过</li>
 * </ul>
 *
 * <p>v3 核心变更：</p>
 * <ul>
 *   <li>移除 Gateway/Loop 特殊处理 → 控制逻辑全部由 Transition（路由）承载</li>
 *   <li>移除 FailureStrategy → 由 NoMatchPolicy + Transition(BACKWARD) 替代</li>
 *   <li>Activity 执行完后遍历所有 sourceId=currentActivity 的 Transition</li>
 *   <li>按 priority 排序匹配 condition，第一个匹配的→走该路由</li>
 *   <li>无路由匹配→触发 noMatchPolicy</li>
 *   <li>BACKWARD路由：重置目标活动状态为PENDING，检查maxRetry</li>
 *   <li>AND_SPLIT：所有出边同时走（并行执行目标活动）</li>
 *   <li>AND_JOIN：所有入边到达后才触发</li>
 * </ul>
 */
@Component
public class SkillFlowEngine implements FlowExecutionEngine,
        SkillFlowEngineInternalApi {

    private static final Logger log = LoggerFactory.getLogger(SkillFlowEngine.class);

    /**
     * ★ 子流程最大递归嵌套深度
     */
    private static final int MAX_SUBPROCESS_DEPTH = 3;

    /**
     * ★ 子流程实例去重缓存 — key=parentInstanceId:subProcessDefId, value=CompletableFuture<SubProcessResult>
     * 同一父流程对同一子流程定义的多次调用复用已有实例，避免创建冗余流程实例
     */
    private final ConcurrentHashMap<String, CompletableFuture<LlmAgentDelegate.SubProcessResult>> subProcessInstanceCache = new ConcurrentHashMap<>();

    /**
     * ★ 可选注入的其他 FlowExecutionEngine 实现（如远程BPM引擎）
     */
    @Autowired(required = false)
    private List<FlowExecutionEngine> delegateEngines;

    /**
     * 分层上下文管理器 - 6层上下文模型(SYSTEM/PROCESS/KNOWLEDGE/HISTORY/WORKING/EPHEMERAL)
     */
    @Autowired
    private ContextLayerManager contextLayerManager;

    /**
     * 上下文压缩引擎 - LLM增强的上下文压缩与提取
     */
    @Autowired
    private ContextCompressor contextCompressor;

    /**
     * 知识飞轮引擎 - 生产→入库→消费→反馈 闭环
     */
    @Autowired
    private KnowledgeFlywheel knowledgeFlywheel;

    /**
     * 统一VFS管理器 - 虚拟文件系统读写
     */
    @Autowired
    private UnifiedVFSManager vfsManager;

    /**
     * ★★★ B5（2026-09-13）：流程实例快照服务 — 落盘 + 再水化。
     *
     * <p>修复前 {@code saveCheckpoint()} 只写内存 {@code ProcessInstance.snapshot}，
     * 全仓无落盘点；恢复路径又"仅认内存" → 进程重启/实例淘汰后无法恢复。</p>
     */
    @Autowired(required = false)
    private ProcessInstanceSnapshotService snapshotService;

    /**
     * ★ 2026-10-11（断点强一致落盘）：为 {@code true} 时，断点落盘失败 ⇒ **暂停流程**等待恢复
     * （而不是"记录降级后继续推进"）。缺省 false：仍强制同步 + 重试并**显式标记降级**，
     * 但不改变流程控制（与既有 fail-soft 文化一致）。生产强一致诉求置 true。
     */
    @Value("${scene.flow.checkpoint.fail-fast:false}")
    private boolean checkpointFailFast;

    /**
     * 对话服务 — 可选注入，用于启动流程时将对话数据快照到流程实例VFS
     */
    @Autowired(required = false)
    private ConversationService conversationService;

    /** ★ ARCH-002 Phase 4: DataEngine 已移除（降级兜底由 SceneContextBridgeImpl 内部异常处理） */
    // @Autowired(required = false)
    // private DataEngine dataEngine;

    /**
     * 远程BPM服务桥接 - 远程优先，本地降级
     */
    @Autowired
    private WorkflowBridge workflowBridge;

    /**
     * ★ 统一路由引擎 - 5种Activity类型的routeTo规则，委托给WorkflowBridge
     */
    private final RouteToEngine routeToEngine = new RouteToEngine();

    /**
     * ★ Agent-Event桥接引擎 — AGENT_EVENT活动的事件注册/匹配/resume
     */
    @Autowired(required = false)
    private AgentEventBridgePort agentEventBridge;

    /**
     * 上下文事件总线 - 用于守卫事件通知前端
     */
    @Autowired(required = false)
    private ContextEventBus contextEventBus;

    /**
     * 分布式Agent节点 - 用于Skill调用统计上报
     */
    @Lazy
    @Autowired
    private McpAgentNode mcpAgentNode;

    /**
     * ★ 场景组执行引擎 — SUBPROCESS(activitysSet) 承载场景组的执行入口
     */
    @Autowired(required = false)
    private SceneGroupExecutionEngine sceneGroupExecutionEngine;

    /**
     * ★★★ HUMAN一等公民操作引擎 — 管理人工节点的特殊操作(特送/收回/退回/委托等)
     * 对齐Phase A-1: HUMAN操作的"显示生命"由DESIGNER定义决定
     */
    @Autowired(required = false)
    private net.ooder.scene.flow.operation.HumanOperationEngine humanOperationEngine;

    /**
     * ★ 统一LLM服务 - 注入用于创建LlmProvider适配器
     */
    @Autowired(required = false)
    private net.ooder.sdk.llm.service.UnifiedLlmService unifiedLlmService;

    /**
     * ★ 流程事件发布器 — Spring @Component 单例，确保DBFirstOrchestrator等所有调用方共享同一实例
     * 修复：原先用 new FlowEventPublisher() 创建私有实例，导致DBFirstOrchestrator @Autowired注入的
     * Spring bean 的 listeners 列表为空，flow_dbfirst_*事件无法推送。改为共享同一Spring bean。
     */
    @org.springframework.beans.factory.annotation.Autowired
    private net.ooder.scene.flow.listener.FlowEventPublisher eventPublisher;

    /**
     * ★★★ P1 分阶段架构(2026-07-30): 阶段推进管理器 — 流程启动后注入初始阶段、推送phase_started。
     * 放在执行层(SkillFlowEngine)而非SSE层(SseEventPushListener)，确保阶段状态由流程执行驱动而非展示层驱动。
     * required=false 兼容未启用分阶段的旧流程。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private net.ooder.scene.flow.internal.PhaseManager phaseManager;

    /**
     * ★ Spring自动注册所有FlowEventListener实现
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private java.util.List<net.ooder.scene.flow.listener.FlowEventListener> autoRegisteredListeners;

    @jakarta.annotation.PostConstruct
    public void initFlowEventListeners() {
        if (autoRegisteredListeners != null) {
            for (net.ooder.scene.flow.listener.FlowEventListener listener : autoRegisteredListeners) {
                eventPublisher.addListener(listener);
                log.info("[SkillFlowEngine] Auto-registered FlowEventListener: {} (priority={})",
                        listener.getName(), listener.getPriority());
            }
        }
        // ★ 诊断日志：确认listeners已注册到Spring共享bean
        log.info("[SkillFlowEngine] eventPublisher={}: listenerCount={}",
                System.identityHashCode(eventPublisher), eventPublisher.getListenerCount());
    }

    /**
     * 已注册的流程定义
     */
    private final Map<String, ProcessDefinition> definitions = new ConcurrentHashMap<>();

    /**
     * 运行中的流程实例
     */
    private final Map<String, ProcessInstance> instances = new ConcurrentHashMap<>();

    /**
     * 执行器线程池
     */
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    /**
     * 实例ID计数器
     */
    private final AtomicLong instanceCounter = new AtomicLong(0);

    /**
     * ★ 2026-09-26（路由期进度可见性）：流程**启动阶段**提示，键=conversationId。
     *
     * <p>背景：`startExecution` 的同步段（远端 newProcess + 实例/绑定/不变量落盘）实测 8~13s，
     * 期间对调用方（ooder-pro 路由层）没有任何回调手段 ⇒ 前端只能显示一句泛化的
     * 「正在解析意图并匹配场景…」，感知远慢于实际。</p>
     *
     * <p>故提供一条**极轻的旁路**：引擎在关键节点写入阶段文案，路由层起一个 1s 心跳读取并
     * 在阶段变化时推 `progress`。**纯内存、纯字符串**，不进实例 context、不参与序列化/快照，
     * 因此不会影响上下文快照与恢复语义。</p>
     */
    private final java.util.concurrent.ConcurrentHashMap<String, String> startStageHints =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** ★ 2026-09-26：读取"当前启动阶段"提示（供 ooder-pro 路由期进度展示）；无则 null。 */
    public String getStartStageHint(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) return null;
        return startStageHints.get(conversationId);
    }

    /** ★ 2026-09-26：写入启动阶段提示（仅内存提示，容量超限整体清理，避免长期运行膨胀）。 */
    private void publishStartStageHint(Map<String, Object> context, String label) {
        if (context == null || label == null) return;
        Object conv = context.get("conversationId");
        if (conv == null) return;
        String key = String.valueOf(conv);
        if (key.isEmpty()) return;
        if (startStageHints.size() > 2000) startStageHints.clear();
        startStageHints.put(key, label);
    }

    /**
     * 活动执行器注册表（skillId → executor）
     */
    private final Map<String, ActivityExecutor> activityExecutors = new ConcurrentHashMap<>();

    // ===== 阶段0-8 重构抽取的协作者组件（2026-07-25）=====
    /**
     * ★ 阶段1: 远端持久化委托器
     */
    @Autowired
    private net.ooder.scene.flow.internal.RemotePersistenceDelegator remoteDelegator;
    /**
     * ★ 阶段2: 条件求值器 — Transition路由条件评估已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.ConditionEvaluator conditionEvaluator;
    /**
     * ★ 阶段2: 守卫服务 — 流程级/活动级守卫检查已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.GuardService guardService;
    /**
     * ★ 阶段3: SSE事件发射器 — publishFlowEvent/publishEvent/emitGuardEvent已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.SseEventEmitter sseEventEmitter;
    /**
     * ★ 阶段4: 执行摘要写入器 — writeExecutionSummary已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.ExecutionSummaryWriter executionSummaryWriter;
    /**
     * ★ 阶段4: 历史合并服务 — mergeChildProcessHistoryToParent/generateLocalTaskSummary已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.HistoryMergeService historyMergeService;
    /**
     * ★ 阶段8: LLM委托工厂 — resolveLlmProvider+UnifiedLlmServiceSpiAdapter已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.LlmDelegateFactory llmDelegateFactory;
    /**
     * ★ 阶段5: 人工升级服务 — handleHumanEscalation/checkLoopEscalation/writeHumanModeContext已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.HumanEscalationService humanEscalationService;
    /**
     * ★ 阶段5: 活动恢复服务 — resumeActivity/activateEventBranch/writeActivityPauseContext已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.ResumeService resumeService;
    /**
     * ★ 阶段6: 活动派发器 — 8个execute<Type>Activity已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.ActivityDispatcher activityDispatcher;
    /**
     * ★ 阶段6: 路由服务 — routeToNext/handleXorSplit/handleAndSplit/handleComplexSplit/handleRouteResult已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.RoutingService routingService;
    /**
     * ★ 阶段6: Split/Merge服务 — splitExecution/mergeExecution/hasSplit/checkAndMergeSplit已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.SplitMergeService splitMergeService;
    /**
     * ★ 阶段7: BPM Web查询服务 — getTodoList/getDoneList/getAllProcessInstances/getNextRoutes已迁出
     */
    @Autowired
    private net.ooder.scene.flow.internal.BpmWebQueryService bpmWebQueryService;
    /**
     * ★ 阶段7: 流程定义注册表 — definitions Map + register/get/all 已迁出（Map 本地保留作为兼容）
     */
    @Autowired
    private net.ooder.scene.flow.internal.ProcessDefinitionRegistry definitionRegistry;

    // ===== FlowExecutionEngine 接口实现 =====

    @Override
    public EngineType getEngineType() {
        return EngineType.LOCAL;
    }

    /**
     * ★ 2026-09-26（P1-1 启动分段埋点）：记录"距上一标记"的耗时，并返回当前时刻。
     *
     * <p>纯计时工具、无副作用；调用方在同步段结束时汇总输出一条 {@code [START-PROFILE]}，
     * 用于把"点击 → 意图选择卡"的秒级等待拆到具体步骤（本地准备 vs 逐跳调用）。</p>
     *
     * @param sb   剖面串（追加 {@code name=Nms}）
     * @param name 步骤名
     * @param prev 上一标记时刻（ms）
     * @return 当前时刻（ms），供下一步作为 prev
     */
    private static long profileStage(StringBuilder sb, String name, long prev) {
        long now = System.currentTimeMillis();
        if (sb.length() > 0) sb.append(", ");
        sb.append(name).append('=').append(now - prev).append("ms");
        return now;
    }

    @Override
    public CompletableFuture<String> startExecution(String flowDefinitionId, Map<String, Object> context) {
        ProcessDefinition definition = definitions.get(flowDefinitionId);
        if (definition == null) {
            boolean fromOuter = context != null && Boolean.TRUE.equals(context.get("_sfeEntryFromOuter"));
            if (fromOuter) {
                log.error("[SkillFlowEngine] ★ 检测到死循环: flow={} 在 scene.SkillFlowEngine 定义未加载且由 SkillFlowExecutionEngine 入口调用, 直接失败而非委托回去",
                        flowDefinitionId);
                throw new IllegalArgumentException("Process definition not loaded in scene.SkillFlowEngine (loop prevented): " + flowDefinitionId
                        + " — 请检查 VfsFlowDefinitionLoader 是否成功加载该流程定义 (VFS连接是否正常)");
            }
            // 本地无定义，查找委托引擎
            FlowExecutionEngine delegate = findDelegate(flowDefinitionId);
            if (delegate != null && delegate != this) {
                log.info("[SkillFlowEngine] Delegating execution to {}: flow={}", delegate.getClass().getSimpleName(), flowDefinitionId);
                return delegate.startExecution(flowDefinitionId, context);
            }
            throw new IllegalArgumentException("Process definition not found: " + flowDefinitionId);
        }

        // ★ 2026-08-12 变更: 优先启动远端流程，远端流程ID作为本地ID，归一化本地和远端ID
        // 1. 创建最小临时实例用于远端创建（仅传递必要的上下文）
        String tempId = "pi-temp-" + System.currentTimeMillis() + "-" + instanceCounter.incrementAndGet();
        ProcessInstance tempInstance = ProcessInstance.builder()
                .instanceId(tempId)
                .definitionId(definition.getDefinitionId())
                .status(ProcessStatus.PENDING)
                .context(context != null ? new HashMap<>(context) : new HashMap<>())
                .startTime(System.currentTimeMillis())
                // ★★★ 修复(2026-09-11): 透传流程发起人（真实 personId）。
                //   根因: 此前 ProcessInstance.userId 全仓无写入方 → 恒为 null →
                //   RemoteWorkflowBridge.newProcess 回落 JDSServer 会话用户(app_admin)，
                //   致 RT_ACTIVITY_PERSON 记到服务身份，真实用户在「待办/我的工作」查不到本流程。
                .userId(resolveFlowUserId(context))
                .build();

        // ★★★ 2026-09-26（P1-1 启动分段埋点）：下面这一段是同步阻塞段（实测合计 8~13s，
        //   占"用户点击→意图选择卡"的绝大部分）。此前只能靠外部日志时间戳反推（_deploy/audit/deepstart*.sh），
        //   现就地埋点：每步耗时打一条 [START-PROFILE]，便于直接定位"本地准备"还是"逐跳调用"。
        long __t0 = System.currentTimeMillis();
        long __tPrev = __t0;
        StringBuilder __prof = new StringBuilder();

        // 2. 先创建远端流程实例，获取远端ID
        // ★ 2026-09-26：阶段提示（此步为按 bpm.server.url 的调用，本地实例 实测指向 127.0.0.1:5340）
        publishStartStageHint(context, "正在创建业务流程…");
        net.ooder.bpm.client.ProcessInst remoteProcessInst = remoteDelegator.createRemoteProcessInstance(tempInstance, definition);
        String remoteInstId = remoteProcessInst.getProcessInstId();
        __tPrev = profileStage(__prof, "1.newProcess", __tPrev);

        // 3. 使用远端ID创建本地实例，归一化本地和远端ID
        ProcessInstance instance = createInstance(definition, context, remoteInstId);
        instances.put(remoteInstId, instance);
        __tPrev = profileStage(__prof, "2.createInstance", __tPrev);
        // ★ 2026-09-26：阶段提示（此后进入本地实例/绑定/不变量落盘与首活动执行，实测 6~10s）
        publishStartStageHint(context, "业务流程已就绪，正在启动处理…");

        // 4. 更新远端映射：tempId→remoteInstId → remoteInstId→remoteInstId（自映射，后续操作通过instanceId查找）
        remoteDelegator.updateLocalInstIdMapping(tempId, remoteInstId);

        // ★ 2.5(2026-09-06) 断链修复: 登记起始活动映射（写入正式 instance.context，供 RouteToEngine/delegateRouteToRemote 定位远端起始活动）
        remoteDelegator.registerStartActivityMapping(instance, definition);
        ensureHumanOpBridgeInjected();      // ★ 2026-09-12(③): 运行时补注入（@PostConstruct 期 humanOperationEngine 可能尚未装配）
        __tPrev = profileStage(__prof, "3.registerStartActivityMapping", __tPrev);

        // ★ 2026-08-11: 启动流程时将 conversationId 写入流程扩展属性，
        //   并将完整对话JSON（元数据+历史消息）快照到 process-inst/{pid}/conversation.json
        bindConversationToProcess(instance, context);
        __tPrev = profileStage(__prof, "4.bindConversationToProcess", __tPrev);
        // ★★★ B6 修复(2026-09-13): 流程启动即写入 PROCESS 层（流程级不变量），
        //   补齐"L1 层只有读、没有写"的死层（详见 writeProcessLayerInvariants 注释）。
        writeProcessLayerInvariants(instance, definition);
        __tPrev = profileStage(__prof, "5.writeProcessLayerInvariants", __tPrev);

        log.info("[SkillFlowEngine] Starting local execution: instanceId={}, flow={}, remoteId={}",
                instance.getInstanceId(), flowDefinitionId, remoteInstId);
        log.info("[SkillFlowEngine][START-PROFILE] flow={}, instId={}, syncTotal={}ms | {}",
                flowDefinitionId, remoteInstId, (__tPrev - __t0), __prof);

        return CompletableFuture.supplyAsync(() -> {
            executeProcess(instance);
            // ★ 流程执行失败时抛出异常，让调用方（SwitchSceneFlowTool等）感知
            if (instance.getStatus() == ProcessStatus.FAILED) {
                String errorMsg = instance.getLastError() != null ? instance.getLastError() : "Process execution failed";
                throw new RuntimeException("流程执行失败: " + instance.getInstanceId() + " — " + errorMsg);
            }
            return instance.getInstanceId();
        }, executorService);
    }

    /**
     * ★★★ B6 修复(2026-09-13)：流程启动即写入 PROCESS 层（流程级不变量）。
     *
     * <p><b>为什么需要</b>：审计 B6 要求「SYSTEM/PROCESS 落 L1 源分区」，但实测（本轮真机取证）
     * 流程实例目录 `process-inst/{pid}/` 下**只有** `archive/` + `activities/` + `knowledge/`，
     * **不存在 PROCESS 层落盘**。根因不是"缺载体"，而是<b>两个写入点均不可达</b>：</p>
     * <ol>
     *   <li>{@code SceneGroupExecutionEngine}（第 604 行）只在 {@code activitysSet} 路径写 PROCESS，
     *       而 53 个已注册流程**无一使用 {@code activitysSet}**；</li>
     *   <li>{@code ChatProcessBridge.syncChatToProcess}（"nlp-chat 请求到达时"同步 PROCESS）
     *       全仓**零调用** → 设计好的桥从未接线。</li>
     * </ol>
     * <p>于是 PROCESS 层成为"只有读（LLM 上下文组装会读它）、没有写"的死层。</p>
     *
     * <p><b>写什么</b>：流程级不变量（flowDefId / sceneId / workMode / conversationId / sceneGroupId /
     * pageId / userId）—— 与 {@code ChatProcessBridge} 声明的"PROCESS 层：写入流程级不变量"语义一致，
     * 不引入新的层语义。</p>
     *
     * <p><b>容错</b>：失败仅 WARN，不阻断流程启动（对齐既有持久化容错口径）。</p>
     */
    private void writeProcessLayerInvariants(ProcessInstance instance, ProcessDefinition definition) {
        try {
            if (contextLayerManager == null || instance == null) {
                return;
            }
            Map<String, Object> processLayer = new LinkedHashMap<>();
            processLayer.put("flowDefId",
                    definition != null ? definition.getDefinitionId() : instance.getDefinitionId());
            if (definition != null) {
                if (definition.getSceneId() != null) {
                    processLayer.put("sceneId", definition.getSceneId());
                }
                if (definition.getWorkMode() != null) {
                    processLayer.put("workMode", definition.getWorkMode());
                }
            }
            Map<String, Object> ctx = instance.getContext();
            if (ctx != null) {
                for (String k : new String[]{"conversationId", "sceneGroupId", "pageId"}) {
                    Object v = ctx.get(k);
                    if (v != null) {
                        processLayer.put(k, v);
                    }
                }
            }
            if (instance.getUserId() != null) {
                processLayer.put("userId", instance.getUserId());
            }
            contextLayerManager.writeLayer(instance.getInstanceId(), ContextLayer.PROCESS, processLayer);
            log.info("[SkillFlowEngine] ★ B6: PROCESS 层已写入(流程级不变量): instanceId={}, keys={}",
                    instance.getInstanceId(), processLayer.keySet());
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] B6: PROCESS 层写入失败(非致命): instanceId={}, err={}",
                    instance != null ? instance.getInstanceId() : null, e.getMessage());
        }
    }

    /**
     * ★ 修复(2026-09-10): 启动语义分离 —— 仅等待"实例创建/启动就绪"即返回 instanceId，
     * 流程图执行(executeProcess)转入后台异步进行。
     *
     * <p>动机：{@link #startExecution} 返回的 future 覆盖<b>整条流程执行完成</b>（supplyAsync(executeProcess)），
     * 而调用方（SwitchSceneFlowTool）将其当作"启动确认"并以短硬界 .get() 等待 → LLM 长流程必然被误判"启动超时"。
     * 本方法供"仅需启动确认"的调用方使用；流程进度仍经 SSE/事件流推送。</p>
     */
    public CompletableFuture<String> startExecutionAsync(String flowDefinitionId, Map<String, Object> context) {
        ProcessDefinition definition = definitions.get(flowDefinitionId);
        if (definition == null) {
            boolean fromOuter = context != null && Boolean.TRUE.equals(context.get("_sfeEntryFromOuter"));
            if (fromOuter) {
                throw new IllegalArgumentException("Process definition not loaded in scene.SkillFlowEngine (loop prevented): " + flowDefinitionId);
            }
            FlowExecutionEngine delegate = findDelegate(flowDefinitionId);
            if (delegate != null && delegate != this) {
                log.info("[SkillFlowEngine] startExecutionAsync delegating to {}: flow={}", delegate.getClass().getSimpleName(), flowDefinitionId);
                return delegate.startExecution(flowDefinitionId, context);
            }
            throw new IllegalArgumentException("Process definition not found: " + flowDefinitionId);
        }

        String tempId = "pi-temp-" + System.currentTimeMillis() + "-" + instanceCounter.incrementAndGet();
        ProcessInstance tempInstance = ProcessInstance.builder()
                .instanceId(tempId)
                .definitionId(definition.getDefinitionId())
                .status(ProcessStatus.PENDING)
                .context(context != null ? new HashMap<>(context) : new HashMap<>())
                .startTime(System.currentTimeMillis())
                // ★★★ 修复(2026-09-11): 透传流程发起人（真实 personId）。
                //   根因: 此前 ProcessInstance.userId 全仓无写入方 → 恒为 null →
                //   RemoteWorkflowBridge.newProcess 回落 JDSServer 会话用户(app_admin)，
                //   致 RT_ACTIVITY_PERSON 记到服务身份，真实用户在「待办/我的工作」查不到本流程。
                .userId(resolveFlowUserId(context))
                .build();

        // ★★★ 2026-09-27（P1-1 补齐）：startExecutionAsync 与 startExecution 是平行实现（B 组 REST 入口走本方法），
        //   此前只有 startExecution 有 [START-PROFILE] 分段埋点与阶段提示，导致 REST 直启路径测不到分段耗时。
        //   现将同款埋点/提示补齐到本方法，口径与 startExecution 完全一致。
        long __t0 = System.currentTimeMillis();
        long __tPrev = __t0;
        StringBuilder __prof = new StringBuilder();

        publishStartStageHint(context, "正在创建业务流程…");
        net.ooder.bpm.client.ProcessInst remoteProcessInst = remoteDelegator.createRemoteProcessInstance(tempInstance, definition);
        String remoteInstId = remoteProcessInst.getProcessInstId();
        __tPrev = profileStage(__prof, "1.newProcess", __tPrev);

        ProcessInstance instance = createInstance(definition, context, remoteInstId);
        instances.put(remoteInstId, instance);
        __tPrev = profileStage(__prof, "2.createInstance", __tPrev);
        publishStartStageHint(context, "业务流程已就绪，正在启动处理…");

        remoteDelegator.updateLocalInstIdMapping(tempId, remoteInstId);
        remoteDelegator.registerStartActivityMapping(instance, definition);
        ensureHumanOpBridgeInjected();      // ★ 2026-09-12(③): 运行时补注入（@PostConstruct 期 humanOperationEngine 可能尚未装配）
        __tPrev = profileStage(__prof, "3.registerStartActivityMapping", __tPrev);
        bindConversationToProcess(instance, context);
        __tPrev = profileStage(__prof, "4.bindConversationToProcess", __tPrev);
        // ★★★ B6 修复(2026-09-13): 同上 —— 启动即写 PROCESS 层（流程级不变量）
        writeProcessLayerInvariants(instance, definition);
        __tPrev = profileStage(__prof, "5.writeProcessLayerInvariants", __tPrev);

        log.info("[SkillFlowEngine] startExecutionAsync: instanceId={}, flow={}, remoteId={}", instance.getInstanceId(), flowDefinitionId, remoteInstId);
        log.info("[SkillFlowEngine][START-PROFILE] entry=async flow={}, instId={}, syncTotal={}ms | {}",
                flowDefinitionId, remoteInstId, (__tPrev - __t0), __prof);

        // 后台执行，不阻塞"启动确认"调用方；异常仅记录（流程状态置 FAILED 由 executeProcess 内部处理）
        CompletableFuture.runAsync(() -> {
            try {
                executeProcess(instance);
            } catch (Throwable t) {
                log.error("[SkillFlowEngine] startExecutionAsync executeProcess failed: instanceId={}", instance.getInstanceId(), t);
            }
        }, executorService);

        return CompletableFuture.completedFuture(instance.getInstanceId());
    }

    @Override
    public ExecutionStatus getStatus(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance == null) return null;
        return mapStatus(instance.getStatus());
    }

    @Override
    public boolean pause(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance != null && instance.getStatus() == ProcessStatus.RUNNING) {
            instance.setStatus(ProcessStatus.PAUSED);
            instance.saveCheckpoint();
            // ★ B5(2026-09-13): 内存检查点 + 持久化快照（此前只有内存，进程重启即丢）
            saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_PAUSE);
            log.info("[SkillFlowEngine] Process paused: {}", executionId);
            return true;
        }
        return false;
    }

    @Override
    public boolean resume(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance != null && instance.getStatus() == ProcessStatus.PAUSED) {
            instance.setStatus(ProcessStatus.RUNNING);
            log.info("[SkillFlowEngine] Process resumed: {}", executionId);
            // 异步继续执行
            CompletableFuture.runAsync(() -> executeProcess(instance), executorService);
            return true;
        }
        return false;
    }

    @Override
    public boolean stop(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance != null && instance.getStatus() == ProcessStatus.RUNNING) {
            instance.setStatus(ProcessStatus.CANCELLED);
            instance.setEndTime(System.currentTimeMillis());
            log.info("[SkillFlowEngine] Process stopped: {}", executionId);
            return true;
        }
        return false;
    }

    /**
     * ★ 端到端 TERMINATE（2026-09-27）：人为显式终止流程实例。
     *
     * <p>与 {@link #stop(String)} 的区别：stop 仅覆盖 RUNNING 且只改内存状态（EngineExecutionPort
     * 弱语义遗留）；本方法补齐完整终止链路 ——</p>
     * <ol>
     *   <li>状态闸：RUNNING / PAUSED 可终止，终态（COMPLETED/FAILED/CANCELLED/ARCHIVED 等）拒绝；</li>
     *   <li>在飞活动实例（RUNNING/PAUSED）置 CANCELLED，避免残留"活动挂着但实例已终"的中间态；</li>
     *   <li>实例置 CANCELLED + endTime（引擎主循环对 CANCELLED 天然短路，无覆写竞态）；</li>
     *   <li>checkpoint + 终态快照（{@code REASON_TERMINATE}），重启后恢复链路可识别终态语义；</li>
     *   <li>{@code fireProcessTerminated} → SseEventPushListener 推 flow_terminated SSE、
     *       回写 im 壳、并按实例收敛未决 HUMAN 门（resolveGatesByProcess）。</li>
     * </ol>
     *
     * <p><b>范围说明</b>：远端 BPM 镜像（RemotePersistenceDelegator）的 WorkflowBridge 暂无
     * abort 能力，终止后远端实例停留在终态前快照，由既有定期清运的 DB 手段覆盖；
     * 本方法不因远端缺席而失败（本地终止为权威语义）。</p>
     *
     * @param executionId 流程实例 ID
     * @param reason      终止原因（可空；随 flow_terminated 事件与日志留痕）
     * @return true=已终止；false=实例不存在或已处终态
     */
    public boolean terminate(String executionId, String reason) {
        ProcessInstance instance = instances.get(executionId);
        if (instance == null) {
            log.warn("[SkillFlowEngine] terminate: instance not found: {}", executionId);
            return false;
        }
        ProcessStatus st = instance.getStatus();
        if (st != ProcessStatus.RUNNING && st != ProcessStatus.PAUSED) {
            log.warn("[SkillFlowEngine] terminate: instance {} not terminable, status={}", executionId, st);
            return false;
        }
        // 在飞活动实例收敛为 CANCELLED（PAUSED 的 HUMAN 门活动 / RUNNING 的执行中活动）
        int cancelledActs = 0;
        for (net.ooder.scene.flow.instance.SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance act : lane.getActivities()) {
                if (act.getStatus() == ActivityStatus.RUNNING || act.getStatus() == ActivityStatus.PAUSED) {
                    act.setStatus(ActivityStatus.CANCELLED);
                    cancelledActs++;
                }
            }
        }
        instance.setStatus(ProcessStatus.CANCELLED);
        instance.setEndTime(System.currentTimeMillis());
        instance.saveCheckpoint();
        saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_TERMINATE);
        ProcessDefinition definition = definitions.get(instance.getDefinitionId());
        eventPublisher.fireProcessTerminated(instance, definition, reason);
        log.info("[SkillFlowEngine] Process terminated: instance={}, cancelledActivities={}, reason={}",
                executionId, cancelledActs, reason);
        return true;
    }

    @Override
    public double getProgress(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance == null) return 0;

        ProcessDefinition definition = definitions.get(instance.getDefinitionId());
        if (definition == null) return 0;

        int totalActivities = definition.getAllActivities().size();
        if (totalActivities == 0) return 0;

        long completedActivities = instance.getSwimLaneInstances().stream()
                .flatMap(lane -> lane.getActivities().stream())
                .filter(a -> a.getStatus() == ActivityStatus.COMPLETED
                        || a.getStatus() == ActivityStatus.SKIPPED)
                .count();

        return (double) completedActivities / totalActivities;
    }

    @Override
    public String getCurrentStep(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        return instance != null ? instance.getCurrentActivityId() : null;
    }

    @Override
    public ExecutionResultDTO getResult(String executionId) {
        ProcessInstance instance = instances.get(executionId);
        if (instance == null) return null;
        return ExecutionResultDTO.fromInstance(
                instance.getInstanceId(),
                instance.getDefinitionId(),
                instance.getStatus() != null ? instance.getStatus().name() : null,
                instance.getCurrentActivityId(),
                instance.getContext(),
                instance.getDuration(),
                instance.getLastError()
        );
    }

    @Override
    public boolean supports(String flowDefinitionId) {
        // 本地引擎支持所有已注册的非BPM流程
        if (definitions.containsKey(flowDefinitionId)) {
            return true;
        }
        // 默认支持本地流程ID模式
        return flowDefinitionId != null
                && !flowDefinitionId.startsWith("bpm-")
                && (flowDefinitionId.endsWith("-pipeline") || flowDefinitionId.contains("-pipeline-"));
    }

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
            log.info("[SkillFlowEngine] Registered process definition: id={}, activities={}",
                    definition.getDefinitionId(), definition.getAllActivities().size());
            // ★ 2026-11-15（config 被削定位）：注册时对账 HUMAN/CHOICE 门的 config 键集 + 调用方。
            logRegisterConfigAudit(definition);

            // Phase1: 同步注册到远程BPM
            registerDefinitionToRemoteBPM(definition);
        }
    }

    /**
     * ★ 2026-11-15（意图门 config 被削的根因定位）：注册瞬间打印人工门的 config 键集与**注册调用方**。
     *
     * <p><b>要解决的问题</b>：客户 本地实例 环境实测运行态 {@code ActivityDefinition.config} 只剩
     * {@code [domainRole, stage, tags]}，而 VFS 权威 {@code definition.json} 里
     * {@code message/confirmType/options/timeoutSeconds} 齐全 ⇒ 引擎只能下发
     * 「确认使用 / 重新选择」的通用兜底卡。同一 JVM 内既有完整 config（1 次）又有被裁 config（70 次），
     * 说明是**某个注册源**用精简副本覆盖了定义；本日志把「谁注册的 / 注册进来时 config 长什么样」固定下来，
     * 一次复现即可锁定来源（例如 BPM 设计器投影、port/FS 定义、远端回放）。</p>
     *
     * <p>输出一行：{@code id / caller / thinHumanGates / detail(活动=键数:键集)}。
     * {@code thinHumanGates} 只统计「人工门且缺 options 或 config ≤ 3 键」的数量 —— 为 0 说明本次注册是健康的。
     * 异常一律吞掉（诊断日志不得影响注册）。</p>
     */
    private void logRegisterConfigAudit(ProcessDefinition definition) {
        try {
            List<ActivityDefinition> acts = definition.getAllActivities();
            if (acts == null || acts.isEmpty()) return;
            StringBuilder detail = new StringBuilder();
            int thin = 0;
            for (ActivityDefinition a : acts) {
                if (a == null) continue;
                boolean humanGate = a.getType() == ActivityType.HUMAN || a.isHumanConfirmRequired();
                if (!humanGate) continue;
                Map<String, Object> cfg = a.getConfig();
                int n = cfg == null ? 0 : cfg.size();
                boolean missingOptions = cfg == null || !cfg.containsKey("options");
                if (missingOptions || n <= 3) thin++;
                detail.append(a.getActivityId()).append('=').append(n).append(':')
                      .append(cfg == null ? "-" : cfg.keySet()).append("  ");
            }
            if (detail.length() == 0) return;
            log.info("[FlowDefRegister][config-audit] id={}, caller={}, thinHumanGates={}, detail={}",
                    definition.getDefinitionId(), registerCaller(), thin, detail.toString().trim());
        } catch (Exception e) {
            log.debug("[FlowDefRegister][config-audit] 诊断失败(非致命): {}", e.getMessage());
        }
    }

    /** 本次注册的**第一个外部调用方**（跳过 SkillFlowEngine 自身栈帧），用于定位覆盖来源。 */
    private String registerCaller() {
        try {
            StackTraceElement[] st = Thread.currentThread().getStackTrace();
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn == null || cn.startsWith("java.") || cn.startsWith("jdk.")
                        || cn.startsWith("sun.") || cn.equals(SkillFlowEngine.class.getName())) {
                    continue;
                }
                return cn + "#" + e.getMethodName() + ":" + e.getLineNumber();
            }
        } catch (Exception ignore) {
            // 诊断用，取不到就算了
        }
        return "unknown";
    }

    /**
     * 将ProcessDefinition转换为bpm-web格式并注册到远程
     *
     * <p>★ 规范归一(2026-09-17)：原实现内嵌了 {@code convertToBpmWebFormat} 副本，
     * 与 {@link net.ooder.scene.flow.internal.ProcessDefinitionRegistry} 的唯一实现
     * 已经漂移（旧副本缺 SUBPROCESS 子流程透传与空 activityDefId 守卫），
     * 现已删除副本，统一委托注册器，保证线格式与远端校验口径单一。</p>
     */
    private void registerDefinitionToRemoteBPM(ProcessDefinition definition) {
        if (definitionRegistry == null) {
            log.warn("[SkillFlowEngine] ProcessDefinitionRegistry 未注入, 跳过远端注册: {}",
                    definition != null ? definition.getDefinitionId() : null);
            return;
        }
        definitionRegistry.registerToRemoteBpm(definition);
    }

    /**
     * 获取流程定义
     */
    public ProcessDefinition getDefinition(String definitionId) {
        return definitions.get(definitionId);
    }

    /**
     * ★ 2026-10-13（C5-b 接线：L3 失效）：注销本地流程定义（引擎内存 Map + {@link ProcessDefinitionRegistry}）。
     *
     * <p>用于流程定义"保存/变更"后清除旧定义，避免后续执行仍走旧图。调用方（变更通知器）
     * 负责在同一动作里完成"注销 → 按需回源重新注册"，避免出现"定义不可达"的中间态。</p>
     *
     * @return true=至少清掉一处（引擎内存 或 注册器）
     */
    public boolean unregisterDefinition(String definitionId) {
        if (definitionId == null || definitionId.isEmpty()) {
            return false;
        }
        boolean removed = definitions.remove(definitionId) != null;
        try {
            if (definitionRegistry != null && definitionRegistry.remove(definitionId)) {
                removed = true;
            }
        } catch (Throwable t) {
            log.warn("[SkillFlowEngine] registry remove failed: id={}, msg={}", definitionId, t.getMessage());
        }
        if (removed) {
            log.info("[SkillFlowEngine] Unregistered process definition: id={}", definitionId);
        }
        return removed;
    }

    /** 已注册定义 id 快照（只读；供失效对账与诊断） */
    public java.util.Set<String> registeredDefinitionIds() {
        return new java.util.LinkedHashSet<>(definitions.keySet());
    }

    /**
     * ★ 获取流程实例 — 供BaseChatScene等消费端读取守卫状态
     */
    public net.ooder.scene.flow.instance.ProcessInstance getInstance(String instanceId) {
        return instances.get(instanceId);
    }

    /**
     * 获取所有已注册的流程定义
     */
    public Collection<ProcessDefinition> getAllDefinitions() {
        return Collections.unmodifiableCollection(definitions.values());
    }

    // ===== 流程实例管理 =====

    /**
     * 获取流程实例
     */
    public ProcessInstance getProcessInstance(String instanceId) {
        return instances.get(instanceId);
    }

    /**
     * ★★★ B5（2026-09-13）：注册（回填）再水化出的流程实例 —
     * 实现 {@link SkillFlowEngineInternalApi#registerProcessInstance}。
     *
     * <p>审计 B5 的恢复路径"仅认内存"：{@code instances.get(id) == null} 即失败，
     * 持久化快照从不回填。本方法提供**显式**回填入口，只由
     * {@code ResumeService.resumeActivity} 在"内存缺失 + 持久化快照存在"时调用，
     * 避免任何自动接管。</p>
     *
     * @return true=已注册
     */
    @Override
    public boolean registerProcessInstance(ProcessInstance instance) {
        if (instance == null || instance.getInstanceId() == null) {
            return false;
        }
        ProcessInstance existing = instances.get(instance.getInstanceId());
        if (existing != null && existing != instance) {
            // 只读用途约束：绝不覆盖活跃实例
            log.warn("[B5] 拒绝回填：运行实例表已有同名实例, 不做覆盖: instId={}", instance.getInstanceId());
            return false;
        }
        instances.put(instance.getInstanceId(), instance);
        log.info("[B5] ★ 实例已回填引擎运行表: instId={}, definitionId={}, status={}, activity={}",
            instance.getInstanceId(), instance.getDefinitionId(), instance.getStatus(),
            instance.getCurrentActivityId());
        return true;
    }

    /**
     * ★★★ B5（2026-09-13）：落盘实例快照（fail-soft 包装）。
     *
     * <p>与 {@code saveCheckpoint()}（只写内存）配对调用，使检查点真正**可跨进程恢复**。</p>
     */
    private void saveInstanceSnapshot(ProcessInstance instance, String reason) {
        if (snapshotService == null || instance == null) {
            return;
        }
        boolean ok;
        try {
            ok = snapshotService.saveSnapshotStrict(instance, reason);
        } catch (Exception e) {
            ok = false;
            log.error("[B5-durable] 断点落盘异常: instId={}, reason={}, err={}",
                instance.getInstanceId(), reason, e.getMessage());
        }
        if (ok) {
            return;
        }
        // ★ 2026-10-11（断点强一致）：落盘失败 ⇒ 显式标记降级（可观测），必要时暂停等待恢复。
        markCheckpointDegraded(instance, reason);
        if (checkpointFailFast) {
            instance.setStatus(ProcessStatus.PAUSED);
            if (instance.getContext() != null) {
                instance.getContext().put("_guard_paused_reason", "断点落盘失败(强一致): " + reason);
            }
            log.error("[B5-durable] ★ 强一致模式：断点落盘失败 ⇒ 流程暂停等待恢复: instId={}, reason={}",
                instance.getInstanceId(), reason);
        }
    }

    /** ★ 2026-10-11：标记实例"断点落盘已降级"（供恢复/审计观测，不静默）。 */
    private void markCheckpointDegraded(ProcessInstance instance, String reason) {
        try {
            Map<String, Object> ctx = instance.getContext();
            if (ctx != null) {
                ctx.put("_checkpointDegraded", Boolean.TRUE);
                ctx.put("_checkpointFailReason", reason);
                ctx.put("_checkpointFailAt", System.currentTimeMillis());
            }
        } catch (Exception ignore) {
            // 标记失败不影响主链
        }
    }

    /**
     * ★★★ B5（2026-09-13）：从持久化快照再水化实例并**显式**回填引擎运行表。
     *
     * <p>回填遵守只读用途约束（见 {@link #registerProcessInstance}）：若运行表已有同名实例则不覆盖。</p>
     *
     * @return 回填后的实例；无快照/回填失败返回 null
     */
    private ProcessInstance rehydrateAndRegister(String instanceId) {
        if (snapshotService == null || instanceId == null) {
            return null;
        }
        ProcessInstance rehydrated = snapshotService.rehydrate(instanceId);
        if (rehydrated == null) {
            log.warn("[B5] 实例不在内存且无持久化快照可再水化: instId={}", instanceId);
            return null;
        }
        if (!registerProcessInstance(rehydrated)) {
            // 已有活跃实例（不覆盖）→ 复用现有实例，避免出现"两个同 ID 实例"
            ProcessInstance existing = instances.get(instanceId);
            if (existing != null) {
                log.info("[B5] 再水化实例未回填(已有活跃实例)，改用现有实例: instId={}", instanceId);
                return existing;
            }
            return null;
        }
        // ★★★ #16（2026-09-13）：远端本地→远端实例映射是**进程内内存表**，随重启丢失。
        //   再水化后若不同步恢复，后续 delegate*（如 delegateVfsSave）会抛
        //   "远程实例不存在…请先调用createRemoteProcessInstance"，使恢复止步于起步阶段。
        //   恢复策略：**存在性探测优先**（命中即恢复自映射，零远端写）；未命中绝不补建（防重复远端实例）。
        try {
            String remoteId = remoteDelegator.ensureRemoteMappingForRehydrated(
                rehydrated, getDefinition(rehydrated.getDefinitionId()));
            log.info("[#16] 再水化实例远端映射恢复结果: instId={}, remoteId={}",
                instanceId, remoteId != null ? remoteId : "(未确认, 将按远端不可用降级)");
        } catch (Exception e) {
            log.warn("[#16] 再水化实例远端映射恢复失败(非致命): instId={}, err={}", instanceId, e.getMessage());
        }
        return rehydrated;
    }

    /**
     * ★★★ B5（2026-09-13）：读取持久化快照中保存的检查点 Map。
     *
     * <p>用于"内存检查点为空"（如再水化实例）时让 {@code resumeFromCheckpoint} 仍可工作。</p>
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> loadPersistedCheckpoint(String instanceId) {
        if (snapshotService == null) {
            return null;
        }
        Map<String, Object> snapshot = snapshotService.loadSnapshot(instanceId);
        if (snapshot == null) {
            return null;
        }
        Object core = snapshot.get("instance");
        if (core instanceof Map) {
            Object ckpt = ((Map<String, Object>) core).get("checkpoint");
            if (ckpt instanceof Map) {
                return new java.util.LinkedHashMap<>((Map<String, Object>) ckpt);
            }
        }
        return null;
    }

    /**
     * ★ 阶段7重构(2026-07-25): 实现 {@link SkillFlowEngineInternalApi#getAllInstances} 回调接口。
     *
     * <p>供 {@code BpmWebQueryService} / {@code RoutingService} 等抽取出的服务回调，
     * 遍历所有运行中的流程实例用于待办/已办/全量查询。</p>
     *
     * @return 所有流程实例的不可变集合视图
     */
    @Override
    public java.util.Collection<ProcessInstance> getAllInstances() {
        return Collections.unmodifiableCollection(instances.values());
    }

    /**
     * ★ 查找指定流程定义下PAUSED状态的流程实例（用于loop复用）
     *
     * @param flowDefinitionId 流程定义ID（如rad-scene）
     * @param conversationId   可选，对话ID过滤
     * @return PAUSED实例ID，未找到返回null
     */
    public String findPausedInstance(String flowDefinitionId, String conversationId) {
        for (Map.Entry<String, ProcessInstance> entry : instances.entrySet()) {
            ProcessInstance inst = entry.getValue();
            if (inst.getStatus() == ProcessStatus.PAUSED
                    && flowDefinitionId.equals(inst.getDefinitionId())) {
                // 如果指定了conversationId，检查匹配
                if (conversationId != null) {
                    Object instConvId = inst.getContext() != null ? inst.getContext().get("conversationId") : null;
                    if (instConvId != null && conversationId.equals(instConvId.toString())) {
                        return entry.getKey();
                    }
                } else {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /**
     * ★ 修复(2026-09-11): 按会话反查「暂停中的流程实例」（不限流程定义）。
     *
     * <p>用途：会话续跑守卫 —— 同会话存在 PAUSED 流程时，应把用户的下一条消息交回该流程继续，
     * 而不是重新做意图路由（否则「继续」会被路由成新流程，把上一阶段的流程搁置；实测「继续」
     * 被路由到 architect-pipeline 并新建实例，原实例始终 PAUSED 未被 resume）。</p>
     *
     * <p>★ 口径收敛(2026-09-11)：已被用户显式「不再续跑」的实例（{@code guardDismissed}）不参与匹配，
     * 否则用户在 HUMAN 确认里选了「新启动流程」后，守卫会在后续每一条消息上重复命中。</p>
     *
     * @param conversationId 对话 ID
     * @return 最近一个匹配的 PAUSED 实例 ID；无则返回 null
     */
    public String findPausedInstanceByConversation(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, ProcessInstance> entry : instances.entrySet()) {
            ProcessInstance inst = entry.getValue();
            if (inst == null || inst.getStatus() != ProcessStatus.PAUSED || inst.getContext() == null) {
                continue;
            }
            if (isGuardDismissed(inst)) {
                continue;
            }
            Object instConvId = inst.getContext().get("conversationId");
            if (instConvId != null && conversationId.equals(instConvId.toString())) {
                return entry.getKey();
            }
        }
        return null;
    }

    /** 守卫解绑标记 key（扩展位，随实例持久化）。 */
    private static final String GUARD_DISMISSED_KEY = "guardDismissed";

    /**
     * ★ 2026-09-22：按会话反查**最近的流程实例**（**不限状态**）。
     *
     * <p><b>为什么需要</b>：{@link #findPausedInstanceByConversation} 只认 {@code PAUSED}
     * —— 那是"会话续跑守卫"的语义，必须收窄；但"附件归属/两渠道归一"这类需求要在实例
     * 已 COMPLETED/**ARCHIVED** 之后仍能找到归属。实测财务场景存在「PAUSED 后约 3 秒即归档」的
     * 短流程（08:45:22.8 `flow_paused` → 08:45:25.5 `flow_archived`），PAUSED-only 必然落空，
     * 表现为"用户从对话框上传的文件无法归到刚跑过的那个流程"。</p>
     *
     * <p>匹配键与 PAUSED 版一致：实例 context 的 {@code conversationId}；兼容实例扩展属性
     * {@link ProcessInstAttr#CONVERSATION_ID}（{@code bindConversationToProcess} 双写两者）。</p>
     *
     * @param conversationId 对话 ID
     * @return 最近（{@code startTime} 最大）的实例 ID；无则返回 null
     */
    public String findLatestInstanceIdByConversation(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return null;
        }
        String hit = null;
        long hitStart = Long.MIN_VALUE;
        for (Map.Entry<String, ProcessInstance> entry : instances.entrySet()) {
            ProcessInstance inst = entry.getValue();
            if (inst == null) {
                continue;
            }
            String instConvId = null;
            if (inst.getContext() != null) {
                Object c = inst.getContext().get("conversationId");
                if (c != null) {
                    instConvId = c.toString();
                }
            }
            if (instConvId == null || instConvId.isEmpty()) {
                Object c = inst.getExtension(ProcessInstAttr.CONVERSATION_ID.key());
                if (c != null) {
                    instConvId = c.toString();
                }
            }
            if (!conversationId.equals(instConvId)) {
                continue;
            }
            long st = inst.getStartTimeMillis();
            if (st >= hitStart) {
                hitStart = st;
                hit = entry.getKey();
            }
        }
        return hit;
    }

    /** 该实例是否已被用户显式解绑「会话续跑守卫」。 */
    public boolean isGuardDismissed(String instanceId) {
        ProcessInstance inst = instanceId != null ? instances.get(instanceId) : null;
        return inst != null && isGuardDismissed(inst);
    }

    private boolean isGuardDismissed(ProcessInstance inst) {
        try {
            Object v = inst.getExtension(GUARD_DISMISSED_KEY);
            return v != null && Boolean.parseBoolean(String.valueOf(v));
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * ★ 修复(2026-09-11): 解绑某会话的「续跑守卫」。
     *
     * <p>用于用户在 HUMAN 确认中选择「新启动流程」时——把该实例从守卫匹配中摘除，
     * 让用户下一次消息正常走意图路由（实例本身保持 PAUSED，可经工作台继续）。</p>
     */
    public void dismissConversationGuard(String instanceId) {
        ProcessInstance inst = instanceId != null ? instances.get(instanceId) : null;
        if (inst == null) {
            return;
        }
        inst.setExtension(GUARD_DISMISSED_KEY, Boolean.TRUE);
        log.info("[SkillFlowEngine] 会话续跑守卫已解绑(用户选择新启动流程): instanceId={}, activity={}",
                instanceId, inst.getCurrentActivityId());
    }

    /**
     * 保存检查点 — 供 SgSnapshotService 调用做 SG 级快照。
     *
     * @param instanceId 流程实例 ID
     */
    public void checkpoint(String instanceId) {
        ProcessInstance instance = instances.get(instanceId);
        if (instance != null) {
            instance.saveCheckpoint();
            // ★ B5(2026-09-13): SG 级快照调用点同样落盘实例快照，保证"检查点"语义跨进程成立
            saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_MANUAL);
            log.info("[SkillFlowEngine] Checkpoint saved: instanceId={}, activityId={}",
                    instanceId, instance.getCurrentActivityId());
        }
    }

    /**
     * 从检查点恢复
     *
     * @return 恢复是否成功
     */
    public boolean resumeFromCheckpoint(String instanceId) {
        ProcessInstance instance = instances.get(instanceId);
        // ★★★ B5(2026-09-13)：内存缺失时先尝试**从持久化快照再水化并回填**（此前直接 return false）。
        if (instance == null) {
            instance = rehydrateAndRegister(instanceId);
            if (instance == null) {
                return false;
            }
        }
        if (instance.getSnapshot() == null || instance.getSnapshot().isEmpty()) {
            // ★ B5: 内存检查点为空（如再水化实例）→ 回退到持久化快照中保存的 checkpoint
            Map<String, Object> persisted = loadPersistedCheckpoint(instanceId);
            if (persisted == null || persisted.isEmpty()) {
                return false;
            }
            instance.setSnapshot(persisted);
        }

        Map<String, Object> snapshot = instance.getSnapshot();
        String savedStatus = (String) snapshot.get("status");
        String savedActivityId = (String) snapshot.get("currentActivityId");

        if (savedStatus != null) {
            instance.setStatus(ProcessStatus.valueOf(savedStatus));
        }
        if (savedActivityId != null) {
            instance.setCurrentActivityId(savedActivityId);
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> savedContext = (Map<String, Object>) snapshot.get("context");
        if (savedContext != null) {
            instance.setContext(new HashMap<>(savedContext));
        }

        log.info("[SkillFlowEngine] Resumed from checkpoint: instanceId={}, activityId={}", instanceId, savedActivityId);
        return true;
    }

    /**
     * 从持久化上下文恢复 - 中断恢复入口（对齐bpm-web的流程恢复机制）
     *
     * <p>根据ProcessInstance/ActivityInstance的extensions中存储的VFS路径，
     * 快速重建完整的流程上下文，然后从当前活动继续执行。</p>
     *
     * @param instanceId 流程实例ID
     * @return 恢复是否成功
     */
    public boolean resumeFromPersisted(String instanceId) {
        ProcessInstance current = instances.get(instanceId);
        if (current == null) {
            // ★★★ B5(2026-09-13)：修复前此处直接 return false —— "仅认内存"的核心症状。
            //   现在先尝试从持久化快照再水化并回填（只读用途约束：已有活跃实例则不覆盖）。
            ProcessInstance rehydrated = rehydrateAndRegister(instanceId);
            if (rehydrated == null) {
                log.warn("[SkillFlowEngine] Cannot resume: instance not found and no usable snapshot: {}", instanceId);
                return false;
            }
            log.info("[B5] ★ 中断恢复：实例由持久化快照再水化后继续: instId={}, status={}, activity={}",
                instanceId, rehydrated.getStatus(), rehydrated.getCurrentActivityId());
            return resumeFromPersistedWithInstance(instanceId, rehydrated);
        }
        return resumeFromPersistedWithInstance(instanceId, current);
    }

    /**
     * {@link #resumeFromPersisted(String)} 的实现体 —— 接收**已就绪**的实例
     * （本次运行期的，或刚由持久化快照再水化回填的）。
     *
     * <p>拆分的唯一目的：让 {@code instance} 作为方法参数保持 effectively final，
     * 以供方法尾部 {@code CompletableFuture.runAsync(() -> executeProcess(instance), ...)} 捕获。</p>
     */
    private boolean resumeFromPersistedWithInstance(String instanceId, ProcessInstance instance) {
        // 已归档的流程不允许恢复
        if (instance.isArchived()) {
            log.warn("[SkillFlowEngine] Cannot resume archived process: {}", instanceId);
            return false;
        }

        String currentActivityId = instance.getCurrentActivityId();
        if (currentActivityId == null) {
            log.warn("[SkillFlowEngine] Cannot resume: no current activity for instance: {}", instanceId);
            return false;
        }

        // ★ 从VFS持久化上下文恢复（通过ContextLayerManager分层恢复）
        // 按优先级组装：SYSTEM→PROCESS→KNOWLEDGE→HISTORY→WORKING
        Map<String, Object> restoredContext = new HashMap<>();
        for (ContextLayer layer : ContextLayer.values()) {
            if (layer == ContextLayer.EPHEMERAL) continue; // 临时层不持久化
            Map<String, Object> layerData = contextLayerManager.readLayer(instance.getInstanceId(), layer);
            if (layerData != null) restoredContext.putAll(layerData);
            // 叠加活动级WORKING层
            if (layer == ContextLayer.WORKING) {
                Map<String, Object> actData = contextLayerManager.readActivityLayer(instance.getInstanceId(), currentActivityId, layer);
                if (actData != null) restoredContext.putAll(actData);
            }
        }
        if (restoredContext != null) {
            instance.setContext(restoredContext);
            instance.setStatus(ProcessStatus.RUNNING);

            log.info("[SkillFlowEngine] Resumed from persisted context: instanceId={}, activity={}, keys={}",
                    instanceId, currentActivityId, restoredContext.keySet().size());

            // 异步继续执行
            CompletableFuture.runAsync(() -> executeProcess(instance), executorService);
            return true;
        }

        // 降级：从检查点恢复
        log.info("[SkillFlowEngine] VFS restore failed, falling back to checkpoint: {}", instanceId);
        return resumeFromCheckpoint(instanceId);
    }

    /**
     * ★ 2026-10-11（冷启动恢复）：对**已再水化并回填**的实例直接重调度执行。
     *
     * <p>与 {@link #resumeFromPersisted(String)} 的差别：**不重读 VFS 层覆盖 context** ——
     * 再水化快照已含完整 context，若 VFS 层缺失，{@code resumeFromPersisted} 会把上下文清空。
     * 本入口直接复用再水化出的实例图，从 {@code currentActivityId} 幂等重放（已完成活动跳过）。</p>
     *
     * @return true=已提交异步执行
     */
    public boolean scheduleRecoveredExecution(String instanceId) {
        ProcessInstance instance = instances.get(instanceId);
        if (instance == null) {
            return false;
        }
        if (instance.isArchived()) {
            log.warn("[Recovery] 已归档实例不再重调度: instId={}", instanceId);
            return false;
        }
        if (instance.getCurrentActivityId() == null) {
            log.warn("[Recovery] 实例无 currentActivityId，无法重调度: instId={}", instanceId);
            return false;
        }
        // ★★★ 2026-11-06（D-W17）：恢复不得把终态实例翻回 RUNNING。
        //   此前这里无条件置 RUNNING 并落盘，等于把熔断写下的 FAILED "洗白"，重启后无限复现。
        if (instance.getStatus() == ProcessStatus.FAILED
                || instance.getStatus() == ProcessStatus.COMPLETED
                || instance.getStatus() == ProcessStatus.CANCELLED) {
            log.warn("[Recovery] ★ 终态实例不再重调度: instId={}, status={}, lastError={}",
                    instanceId, instance.getStatus(), instance.getLastError());
            return false;
        }
        instance.setStatus(ProcessStatus.RUNNING);
        instance.saveCheckpoint();
        saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_MANUAL);
        log.info("[Recovery] ★ 已重调度再水化实例: instId={}, activity={}",
            instanceId, instance.getCurrentActivityId());
        CompletableFuture.runAsync(() -> executeProcess(instance), executorService);
        return true;
    }

    /**
     * 获取流程实例状态查询 - 对齐bpm-web WorkflowClientServiceImpl.getNextRoutes
     *
     * <p>返回流程实例的完整状态信息，包括各活动的执行状态和扩展属性。</p>
     */
    public ProcessStatusSummary getProcessInstanceStatus(String instanceId) {
        ProcessInstance instance = instances.get(instanceId);
        if (instance == null) return null;
        return buildProcessStatus(instance);
    }

    // ===== 对齐bpm-web WorkflowClientService 查询接口 =====
    // 架构原则：本地运算优先 + 远程持久化同步 + dataSource标注
    //
    // 对齐bpm-web客户端/服务端职责划分：
    //   客户端(本地): 运算、条件计算、状态查询、缓存管理 — 响应更快，可访问本地数据
    //   服务端(远程): 持久化、跨节点调度、数据一致性 — 保证数据安全
    //
    // 查询：本地优先（本地内存有完整运行时状态），远程补充（查历史归档数据）
    // 写入：本地运算 + 远程持久化（routeTo/newProcess/completeProcessInst走远程落盘）

    /**
     * 获取待办列表 - 本地优先，远程补充
     *
     * <p>对齐CtBPMCacheManager设计：客户端本地从缓存(ActivityInst)查询待办，
     * 无需远程调用。本地内存有完整的ActivityInstance状态。</p>
     */
    public List<WorklistItem> getTodoList(String userId) {
        // ★ 2026-11-09（闭环接线）：阶段7 抽取的 BpmWebQueryService 是待办过滤唯一实现，
        //   这里只注入本类持有的 definitions，消除两套 getTodoList 的判定口径漂移。
        if (bpmWebQueryService != null) {
            return bpmWebQueryService.getTodoList(userId, definitions);
        }
        // 无 Spring 容器（POJO/单测）时的兜底实现，同样消费 ActivityAuthorization。
        // ★ 本地优先：本地内存有完整运行时状态，响应更快
        List<WorklistItem> todoList = new ArrayList<>();
        for (ProcessInstance instance : instances.values()) {
            if (instance.getStatus() == ProcessStatus.RUNNING
                    || instance.getStatus() == ProcessStatus.PAUSED) {
                ProcessDefinition definition = definitions.get(instance.getDefinitionId());
                for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                    for (ActivityInstance act : lane.getActivities()) {
                        if (act.getStatus() == ActivityStatus.PENDING
                                || act.getStatus() == ActivityStatus.RUNNING) {
                            // ★ 2026-11-08（流程权限窗口）：待办按节点办理人过滤。
                            //   此前只按状态收集，任何用户都能在待办页看到全部 HUMAN 节点。
                            // ★ 2026-11-09：定义/活动不可达时无法判定办理人，fail-closed 跳过。
                            if (definition == null) {
                                continue;
                            }
                            ActivityDefinition actDef = definition.findActivity(act.getActivityId()).orElse(null);
                            if (actDef == null
                                    || !ActivityAuthorization.resolve(actDef, userId, instance.getContext())
                                            .isPerformerAllowed()) {
                                continue;
                            }
                            WorklistItem item = buildActivityItem(instance, act, userId);
                            item.setDataSource("LOCAL");
                            todoList.add(item);
                        }
                    }
                }
            }
        }

        // 远程补充：查远程BPM中非本实例的待办（其他节点创建的流程）
        if (workflowBridge.isRemoteAvailable() && todoList.isEmpty()) {
            List<WorklistItem> remoteResult = workflowBridge.getTodoList(userId);
            if (remoteResult != null && !remoteResult.isEmpty()) {
                remoteResult.forEach(item -> item.setDataSource("REMOTE"));
                log.debug("[SkillFlowEngine] getTodoList from REMOTE (supplement): count={}", remoteResult.size());
                return remoteResult;
            }
        }

        log.debug("[SkillFlowEngine] getTodoList from LOCAL: count={}", todoList.size());
        return todoList;
    }

    /**
     * 获取已办列表 - 本地优先，远程补充
     */
    public List<WorklistItem> getDoneList(String userId) {
        // ★ 本地优先：本地内存有完整历史数据
        List<WorklistItem> doneList = new ArrayList<>();
        for (ProcessInstance instance : instances.values()) {
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                for (ActivityInstance act : lane.getActivities()) {
                    if (act.getStatus() == ActivityStatus.COMPLETED
                            || act.getStatus() == ActivityStatus.SKIPPED) {
                        WorklistItem item = buildActivityItem(instance, act, userId);
                        item.setDataSource("LOCAL");
                        doneList.add(item);
                    }
                }
            }
        }

        // 远程补充：本地无数据时查远程历史
        if (workflowBridge.isRemoteAvailable() && doneList.isEmpty()) {
            List<WorklistItem> remoteResults = new ArrayList<>();
            for (ProcessInstance instance : instances.values()) {
                List<WorklistItem> remoteHistory =
                        workflowBridge.getDoneList(instance.getInstanceId());
                if (remoteHistory != null) {
                    remoteHistory.forEach(item -> item.setDataSource("REMOTE"));
                    remoteResults.addAll(remoteHistory);
                }
            }
            if (!remoteResults.isEmpty()) {
                return remoteResults;
            }
        }

        return doneList;
    }

    /**
     * 获取所有流程实例 - 本地优先，远程补充
     */
    public List<ProcessStatusSummary> getAllProcessInstances(String userId) {
        // ★ 本地优先：本地instances有完整流程实例数据
        List<ProcessStatusSummary> result = new ArrayList<>();
        for (ProcessInstance instance : instances.values()) {
            ProcessStatusSummary status = buildProcessStatus(instance);
            status.setUserId(userId);
            status.setDataSource("LOCAL");
            result.add(status);
        }

        // 远程补充：本地无实例时查远程
        if (workflowBridge.isRemoteAvailable() && result.isEmpty()) {
            List<WorklistItem> remoteResult = workflowBridge.getAllProcessInstances();
            if (remoteResult != null && !remoteResult.isEmpty()) {
                List<ProcessStatusSummary> remoteSummary = new ArrayList<>();
                for (WorklistItem item : remoteResult) {
                    ProcessStatusSummary ps = new ProcessStatusSummary();
                    ps.setInstanceId(item.getProcessInstId());
                    ps.setDefinitionId(item.getProcessDefId());
                    ps.setStatus(item.getState());
                    ps.setStartTime(item.getStartTime());
                    ps.setEndTime(item.getEndTime());
                    ps.setDataSource("REMOTE");
                    remoteSummary.add(ps);
                }
                return remoteSummary;
            }
        }

        return result;
    }

    /**
     * 获取可用路由 - 对齐getNextRoutes
     */
    public java.util.List<Map<String, Object>> getNextRoutes(String instanceId, String currentActivityId) {
        ProcessInstance instance = instances.get(instanceId);
        ProcessDefinition definition = definitions.get(instance != null ? instance.getDefinitionId() : null);
        if (instance == null || definition == null) return java.util.Collections.emptyList();

        java.util.List<Map<String, Object>> routes = new java.util.ArrayList<>();
        List<Transition> outEdges = definition.getTransitionsFrom(currentActivityId);
        for (Transition edge : outEdges) {
            Map<String, Object> route = new HashMap<>();
            route.put("transitionId", edge.getTransitionId());
            route.put("from", edge.getSourceId());
            route.put("to", edge.getTargetId());
            route.put("condition", edge.getCondition());
            route.put("direction", edge.getDirection() != null ? edge.getDirection().name() : "FORWARD");
            route.put("priority", edge.getPriority());
            route.put("matched", evaluateCondition(edge, instance.getContext()));
            routes.add(route);
        }
        return routes;
    }

    private WorklistItem buildActivityItem(ProcessInstance instance, ActivityInstance act, String userId) {
        WorklistItem item = new WorklistItem();
        item.setActivityDefId(act.getActivityId());
        item.setActivityInstId(act.getInstanceId());
        item.setProcessInstId(instance.getInstanceId());
        item.setProcessDefId(instance.getDefinitionId());
        item.setState(act.getStatus() != null ? act.getStatus().name() : null);
        item.setInitiator(userId);
        return item;
    }

    // ===== 活动执行器注册 =====

    /**
     * ★ 默认执行器键（2026-09-29 codeAgent 闭环修复）：按 skillId 精确注册之外的**兜底执行器**。
     *
     * <p>用途：闭合"流程定义里声明的 skillId 是一族前缀"的场景 —— 例如 codeAgent 的沙箱活动
     * {@code sandbox_compile}/{@code sandbox_read_logs}/… 有十几个，逐个精确注册会漏；注册一个
     * {@code "*"} 执行器即可让整族活动进入同一个桥接器（由桥接器内部再按 skillId 分派）。
     * 未注册 {@code "*"} 时行为与从前完全一致（返回 null）。</p>
     */
    public static final String DEFAULT_EXECUTOR_KEY = "*";

    /**
     * 注册活动执行器
     */
    public void registerActivityExecutor(String skillId, ActivityExecutor executor) {
        if (skillId != null && executor != null) {
            activityExecutors.put(skillId, executor);
        }
    }

    /**
     * ★★★ Loop修复 (2026-07-27): 获取活动执行器 — 实现 SkillFlowEngineInternalApi.getActivityExecutor。
     *
     * <p>根因：阶段6重构将 executeSkillsTask 迁移到 ActivityDispatcher，但 ActivityDispatcher
     * 使用自己的空 activityExecutors map，导致所有 NLP 技能执行时 "No executor registered"。
     * 此方法让 ActivityDispatcher 通过 engineCallback 从 SkillFlowEngine.activityExecutors
     * 获取已注册的执行器。</p>
     *
     * <p>★ 2026-09-29：精确匹配未命中时回退到 {@link #DEFAULT_EXECUTOR_KEY}（若注册过）。</p>
     *
     * @param skillId 技能 ID
     * @return 活动执行器；未找到返回 null
     */
    @Override
    public ActivityExecutor getActivityExecutor(String skillId) {
        ActivityExecutor exact = skillId != null ? activityExecutors.get(skillId) : null;
        if (exact != null) {
            return exact;
        }
        return activityExecutors.get(DEFAULT_EXECUTOR_KEY);
    }

    // ===== 内部执行逻辑 =====

    /**
     * ★ 修复(2026-09-11): 解析流程发起人（真实 personId）—— 从启动上下文提取，供
     * {@link ProcessInstance#setUserId} 使用；远端 {@code newProcess} 据此把流程归属
     * （RT_ACTIVITY_PERSON 的 SPONSOR/PERFORMER）记到真实用户，而非服务身份 app_admin。
     *
     * <p>取值优先级：{@code userId} → {@code _userId} → {@code ownerUserId}；均无则返回 null
     * （保持既有行为，由远端回落系统身份并打印告警）。</p>
     */
    private static String resolveFlowUserId(Map<String, Object> context) {
        if (context == null) {
            return null;
        }
        for (String key : new String[]{"userId", "_userId", "ownerUserId"}) {
            Object v = context.get(key);
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        }
        return null;
    }

    /**
     * 创建流程实例（自动生成ID）
     */
    private ProcessInstance createInstance(ProcessDefinition definition, Map<String, Object> context) {
        String instanceId = "pi-" + System.currentTimeMillis() + "-" + instanceCounter.incrementAndGet();
        return createInstance(definition, context, instanceId);
    }

    /**
     * 创建流程实例（指定实例ID — 用于远程优先启动，远端ID作为本地ID归一化）
     */
    private ProcessInstance createInstance(ProcessDefinition definition, Map<String, Object> context, String instanceId) {
        ProcessInstance instance = ProcessInstance.builder()
                .instanceId(instanceId)
                .definitionId(definition.getDefinitionId())
                .status(ProcessStatus.PENDING)
                .context(context != null ? new HashMap<>(context) : new HashMap<>())
                .startTime(System.currentTimeMillis())
                // ★ 修复(2026-09-11): 本地实例同步记录发起人（与 tempInstance 同源），供 status/查询面消费
                .userId(resolveFlowUserId(context))
                .build();

        // 为每个泳道和活动创建实例
        for (SwimLaneDefinition laneDef : definition.getOrderedSwimLanes()) {
            SwimLaneInstance laneInstance = SwimLaneInstance.builder()
                    .instanceId("li-" + laneDef.getLaneId() + "-" + instanceCounter.incrementAndGet())
                    .laneId(laneDef.getLaneId())
                    .processInstanceId(instanceId)
                    .status(SwimLaneInstance.LaneStatus.PENDING)
                    .build();

            for (ActivityDefinition actDef : laneDef.getEnabledActivities()) {
                ActivityInstance actInstance = ActivityInstance.builder()
                        .instanceId("ai-" + actDef.getActivityId() + "-" + instanceCounter.incrementAndGet())
                        .activityId(actDef.getActivityId())
                        .processInstanceId(instanceId)
                        .swimLaneInstanceId(laneInstance.getInstanceId())
                        .status(ActivityStatus.PENDING)
                        .build();
                laneInstance.addActivity(actInstance);
            }

            instance.getSwimLaneInstances().add(laneInstance);
        }

        // 创建初始Token
        Token initialToken = Token.builder()
                .tokenId("tk-" + instanceCounter.incrementAndGet())
                .processInstanceId(instanceId)
                .build();
        instance.getTokens().add(initialToken);

        return instance;
    }

    /**
     * ★ 2026-08-11: 启动流程时绑定对话到流程实例。
     *
     * <p>执行两件事：</p>
     * <ol>
     *   <li>从context提取 conversationId（兼容 {@code conversationId}/{@code _conversationId}），
     *       写入 {@link ProcessInstance#setExtension} 扩展属性，并归一化到 context 供 findPausedInstance 匹配</li>
     *   <li>将完整对话JSON（元数据+历史消息）写入 {@code process-inst/{processInstId}/conversation.json}，
     *       作为 processInst 下对话数据的唯一主数据源</li>
     * </ol>
     *
     * <p>失败不阻塞流程启动（非致命）。</p>
     */
    private void bindConversationToProcess(ProcessInstance instance, Map<String, Object> context) {
        String processInstId = instance.getInstanceId();
        try {
            String conversationId = extractConversationId(context);
            if (conversationId == null || conversationId.isEmpty()) {
                return;
            }
            // 1. 扩展属性 + context归一化
            instance.setExtension(ProcessInstAttr.CONVERSATION_ID.key(), conversationId);
            // ★ 修复(2026-09-11): 同时记录 sceneId，供「会话续跑守卫」(StudioChatRouter.resolveScene) 把消息交回原场景
            Object sceneIdForExt = context != null ? context.get("sceneId") : null;
            if (sceneIdForExt != null && !String.valueOf(sceneIdForExt).isEmpty()) {
                instance.setExtension(ProcessInstAttr.SCENE_ID.key(), String.valueOf(sceneIdForExt));
            }
            if (instance.getContext() != null && instance.getContext().get("conversationId") == null) {
                instance.getContext().put("conversationId", conversationId);
            }
            log.info("[SkillFlowEngine] 对话绑定流程实例: conversationId={}, processInstId={}",
                    conversationId, processInstId);

            // 2. 组装完整对话JSON并写入流程实例VFS目录
            Map<String, Object> convData = new LinkedHashMap<>();
            convData.put("conversationId", conversationId);
            convData.put("processInstId", processInstId);
            convData.put("createdAt", System.currentTimeMillis());
            convData.put("updatedAt", System.currentTimeMillis());
            convData.put("messageCount", 0);
            List<Map<String, Object>> messages = new ArrayList<>();

            if (context != null) {
                copyIfPresent(context, convData, "title");
                copyIfPresent(context, convData, "workMode");
                copyIfPresent(context, convData, "sceneId");
                copyIfPresent(context, convData, "pageId");
                copyIfPresent(context, convData, "processDefId");
            }

            if (conversationService != null) {
                try {
                    Conversation conv = conversationService.getConversation(conversationId);
                    if (conv != null) {
                        convData.put("title", nvl(conv.getTitle()));
                        convData.put("workMode", nvl(conv.getWorkMode()));
                        convData.put("sceneId", nvl(conv.getSceneId()));
                        convData.put("pageId", nvl(conv.getPageId()));
                        convData.put("processDefId", nvl(conv.getProcessDefId()));
                        convData.put("taskStatus", nvl(conv.getTaskStatus()));
                        convData.put("taskSummary", nvl(conv.getTaskSummary()));
                        convData.put("userId", nvl(conv.getUserId()));
                        convData.put("status", nvl(conv.getStatus()));
                        convData.put("lastMessageAt", conv.getLastMessageAt());
                        convData.put("completedAt", conv.getCompletedAt());
                        convData.put("createdAt", conv.getCreatedAt());
                        convData.put("updatedAt", conv.getUpdatedAt());
                        List<Message> history = conversationService.getHistory(conversationId, 1000);
                        if (history != null) {
                            for (Message m : history) {
                                if (m == null) continue;
                                Map<String, Object> msg = new LinkedHashMap<>();
                                msg.put("messageId", m.getMessageId());
                                msg.put("role", m.getRole());
                                msg.put("content", m.getContent());
                                msg.put("timestamp", m.getCreatedAt());
                                // ★ 归一 P0(2026-09-06): 快照信封补写 userId/channel/status（对齐 §6.2）
                                msg.put("conversationId", conversationId);
                                msg.put("userId", nvl(conv.getUserId()));
                                msg.put("channel", "chat");
                                msg.put("status", "completed");
                                if (m.getTokenCount() > 0) {
                                    msg.put("tokenCount", m.getTokenCount());
                                }
                                messages.add(msg);
                            }
                            convData.put("messageCount", messages.size());
                        }
                    }
                } catch (Exception e) {
                    log.warn("[SkillFlowEngine] 加载对话数据失败(降级为空快照): conversationId={}, err={}",
                            conversationId, e.getMessage());
                }
            }
            convData.put("messages", messages);

            VfsFolder folder = VfsFolder.processInst(processInstId);
            vfsManager.ensureFolderExists(folder);
            vfsManager.writeFileString(folder, VfsPathDef.CONVERSATION.getFileName(), JSON.toJSONString(convData));

            // ★ 2026-08-12: 写入VFS路径到扩展属性，消费方通过此路径读取对话数据
            String conversationVfsPath = VfsPathDef.CONVERSATION.vfsPath(processInstId);
            instance.setExtension(ProcessInstAttr.CONVERSATION_VFS_PATH.key(), conversationVfsPath);
            log.info("[SkillFlowEngine] 对话VFS路径已写入扩展属性: processInstId={}, vfsPath={}, messages={}",
                    processInstId, conversationVfsPath, messages.size());
        } catch (Exception e) {
            // 对话快照失败不阻塞流程启动
            log.warn("[SkillFlowEngine] 对话绑定到流程实例VFS失败(非致命): processInstId={}, err={}",
                    processInstId, e.getMessage());
        }
    }

    /**
     * 从context提取conversationId — 兼容 conversationId/_conversationId 两个key
     */
    private String extractConversationId(Map<String, Object> context) {
        if (context == null) return null;
        Object id = context.get("conversationId");
        if (id == null) {
            id = context.get("_conversationId");
        }
        return id != null ? id.toString() : null;
    }

    /**
     * 拷贝非null的字符串值到目标Map
     */
    private void copyIfPresent(Map<String, Object> source, Map<String, Object> target, String key) {
        Object value = source.get(key);
        if (value != null) {
            target.put(key, value.toString());
        }
    }

    /**
     * null安全字符串
     */
    private String nvl(String value) {
        return value != null ? value : "";
    }

    /**
     * 执行流程 - v3 路由驱动执行循环
     *
     * <p>不再按泳道顺序硬编码执行，而是：</p>
     * <ol>
     *   <li>从起始活动开始执行</li>
     *   <li>Activity执行完后，遍历所有 sourceId=currentActivity 的 Transition</li>
     *   <li>按 priority 排序匹配 condition，走匹配的路由</li>
     *   <li>无路由匹配→触发 noMatchPolicy</li>
     * </ol>
     */
    private void executeProcess(ProcessInstance instance) {
        ProcessDefinition definition = definitions.get(instance.getDefinitionId());
        if (definition == null) {
            instance.setStatus(ProcessStatus.FAILED);
            instance.setLastError("Definition not found: " + instance.getDefinitionId());
            return;
        }

        // ★★★ 2026-11-06（D-W17）：终态实例不得被重跑。
        //   此前这里无条件 setStatus(RUNNING)，会把上一次熔断写下的 FAILED 覆盖掉，
        //   导致 FlowRecoveryService 每次重启都重新拉起"已判死"的实例（实测 12 个实例各被拉起 64 次）。
        if (instance.getStatus() == ProcessStatus.FAILED
                || instance.getStatus() == ProcessStatus.COMPLETED
                || instance.getStatus() == ProcessStatus.CANCELLED) {
            log.warn("[SkillFlowEngine] ★ 终态实例拒绝重跑: instId={}, status={}, lastError={}",
                    instance.getInstanceId(), instance.getStatus(), instance.getLastError());
            return;
        }

        instance.setStatus(ProcessStatus.RUNNING);

        // ★ 流程开始事件
        eventPublisher.fireProcessStarted(instance, definition);

        // ★★★ P1 分阶段架构(2026-07-30): 流程启动后注入初始阶段 + 推送phase_started事件
        // 放在执行层确保阶段状态由流程执行驱动；未启用分阶段的流程(phases为空)自动跳过
        if (phaseManager != null) {
            try {
                phaseManager.onProcessStarted(instance, definition);
            } catch (Exception pe) {
                log.warn("[SkillFlowEngine] PhaseManager.onProcessStarted failed (non-fatal): {}", pe.getMessage());
            }
        }

        // ★ 2026-08-07 Loop修复: 移除重复的createRemoteProcessInstance(startExecution L256已创建)
        // remoteDelegator.createRemoteProcessInstance(instance, definition);

        try {
            // 获取起始活动列表
            List<ActivityDefinition> startActivities = definition.getStartActivities();

            // ★★★ 2026-11-06（D-W17 续跑语义）：恢复的实例按"未完成活动集合"续跑，
            //   不再从 definition.getStartActivities() 重跑整个流程。
            //   新实例（currentActivityId == null）走原路径，行为与改前完全一致。
            Deque<String> activityQueue = new ArrayDeque<>();
            if (instance.getCurrentActivityId() != null) {
                List<String> resumeIds = instance.getActiveActivityIds();
                if (resumeIds.isEmpty()) {
                    instance.setStatus(ProcessStatus.FAILED);
                    instance.setLastError("NO_RESUMABLE_ACTIVITY");
                    log.error("[SkillFlowEngine] ★ 续跑失败：无未完成活动 instId={}, currentActivityId={}",
                            instance.getInstanceId(), instance.getCurrentActivityId());
                    return;
                }
                for (String rid : resumeIds) {
                    activityQueue.add(rid);
                }
                log.info("[SkillFlowEngine] ★ 续跑(resume-by-active-set): instId={}, current={}, queue={}",
                        instance.getInstanceId(), instance.getCurrentActivityId(), resumeIds);
                logResumeEventBranches(instance, definition, resumeIds);
            } else {
                if (startActivities.isEmpty()) {
                    instance.setStatus(ProcessStatus.FAILED);
                    instance.setLastError("No start activities found");
                    return;
                }
                for (ActivityDefinition startAct : startActivities) {
                    activityQueue.add(startAct.getActivityId());
                }
            }

            // 已到达的入边计数器（activityId → 已到达的入边数）
            Map<String, Integer> arrivedInEdges = new HashMap<>();

            while (!activityQueue.isEmpty()) {
                // 检查是否已暂停或取消
                // ★ B1修复(2026-09-13): FAILED 也须停止执行 —— 此前仅检查 PAUSED/CANCELLED，
                //   SUB_PROCESS 子流程失败传播（ActivityDispatcher 置 FAILED）后主循环仍继续推进至 END 归档。
                if (instance.getStatus() == ProcessStatus.PAUSED
                        || instance.getStatus() == ProcessStatus.CANCELLED
                        || instance.getStatus() == ProcessStatus.FAILED) {
                    return;
                }

                String currentActivityId = activityQueue.poll();
                ActivityDefinition actDef = definition.findActivity(currentActivityId).orElse(null);
                if (actDef == null) {
                    log.warn("[SkillFlowEngine] Activity definition not found: {}", currentActivityId);
                    continue;
                }

                ActivityInstance actInstance = findActivityInstance(instance, currentActivityId);
                if (actInstance == null) {
                    log.warn("[SkillFlowEngine] Activity instance not found: {}", currentActivityId);
                    continue;
                }

                // AND_JOIN 检查：所有入边到达后才触发
                if (actDef.getJoinMode() == JoinMode.AND_JOIN) {
                    List<Transition> inEdges = getIncomingTransitions(definition, currentActivityId);
                    int arrived = arrivedInEdges.getOrDefault(currentActivityId, 0) + 1;
                    arrivedInEdges.put(currentActivityId, arrived);
                    if (arrived < inEdges.size()) {
                        log.info("[SkillFlowEngine] AND_JOIN not satisfied: activity={}, arrived={}/{}",
                                currentActivityId, arrived, inEdges.size());
                        continue; // 入边未全部到达，暂不执行
                    }
                    // ★ AND_JOIN 满足：合并各分支上下文到汇聚活动
                    String[] sourceActIds = inEdges.stream()
                            .map(Transition::getSourceId)
                            .toArray(String[]::new);
                    contextLayerManager.mergeContexts(instance.getInstanceId(), sourceActIds, currentActivityId);
                }

                // 跳过已完成的活动（恢复/回退场景可能已COMPLETED）
                if (actInstance.getStatus() == ActivityStatus.COMPLETED
                        || actInstance.getStatus() == ActivityStatus.SKIPPED) {
                    // 仍需沿出边继续推进
                    boolean archived = routeToNext(instance, definition, actDef, actInstance, activityQueue);
                    if (archived) {
                        return;
                    }
                    continue;
                }

                // ★ END节点不执行，直接归档
                if (actDef.isEndNode()) {
                    archiveProcess(instance);
                    return;
                }

                // ★ 知识注入：活动执行前从知识飞轮注入KNOWLEDGE层
                // ★ 2026-09-08 接线: 追加流程定义声明式知识绑定（knowledgeBindings，按流程/泳道/活动层级过滤）
                SwimLaneInstance laneForAct = findSwimLaneForActivity(instance, currentActivityId);
                String laneIdForAct = laneForAct != null ? laneForAct.getLaneId() : null;
                knowledgeFlywheel.injectKnowledgeToContext(instance.getInstanceId(), currentActivityId, laneIdForAct,
                        definition.getKnowledgeBindings());

                // ★ 流程级守卫检查：LLM轮次计数 + Token累计守卫
                if (!checkProcessGuard(instance, definition, currentActivityId)) {
                    return; // 守卫触发，流程暂停
                }

                // ★ 活动级守卫检查：活动LLM循环守卫
                if (!checkActivityGuard(instance, actDef, currentActivityId)) {
                    actInstance.setStatus(ActivityStatus.PAUSED);
                    instance.setStatus(ProcessStatus.PAUSED);
                    // ★★★ 2026-11-06（D-W19·活动级守卫）：与流程级暂停分支**共用**同一落盘方法
                    //   （saveInstanceSnapshot → saveSnapshotStrict → writeSnapshot 的同一 stateVersion 机制），
                    //   仅 reason 区分（PAUSE_ACTIVITY_GUARD）。此前这里同样只置内存状态不落盘，
                    //   重启后会被旧的 RUNNING 快照覆盖 ⇒ 守卫暂停丢失。currentActivityId 必须先指向被暂停的活动，
                    //   否则再水化会回到上一个活动。
                    instance.setCurrentActivityId(currentActivityId);
                    saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_PAUSE_ACTIVITY_GUARD);
                    log.info("[SkillFlowEngine] Process paused by activity guard: activity={}", currentActivityId);
                    // ★ 流程暂停事件
                    eventPublisher.fireProcessPaused(instance, definition);
                    return;
                }

                // ★ 2026-10-11（强一致断点）：活动开始前先落盘（currentActivityId 已指向本活动），
                //   崩溃/被杀后可从此活动再水化恢复；已完成活动在重放时被跳过（见上方 COMPLETED 短路）。
                instance.setCurrentActivityId(currentActivityId);
                saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_ACTIVITY_STARTED);

                // 执行活动
                executeActivity(instance, actInstance, actDef);

                // ★★★ 2026-11-06（D-W20·a）：START 是边界节点，离开时必须以 COMPLETED 留痕（本地终态）。
                //   ActivityDispatcher 已在 START 分支置 COMPLETED；此处为**幂等兜底**（旧快照/异常路径
                //   可能留下 PENDING），只提升 PENDING/RUNNING，不覆盖 FAILED/PAUSED 等真实结果。
                if (actDef != null && actDef.getType() == ActivityType.START
                        && (actInstance.getStatus() == ActivityStatus.PENDING
                            || actInstance.getStatus() == ActivityStatus.RUNNING)) {
                    actInstance.setStatus(ActivityStatus.COMPLETED);
                    log.info("[SkillFlowEngine] ★ D-W20 START 活动离开时置 COMPLETED: instance={}, activity={}",
                            instance.getInstanceId(), currentActivityId);
                }

                // 更新当前活动
                instance.setCurrentActivityId(currentActivityId);

                // ★ 持久化活动上下文 - 对齐bpm-web saveActivityHistoryInst
                if (actInstance.getStatus() == ActivityStatus.COMPLETED) {
                    // ★ ARCH-002 Phase 6: DataEngine 委托已移除（降级兜底由 SceneContextBridgeImpl 内部异常处理）
                    // dataEngine.writeSceneContext(instance.getInstanceId(), "activity", currentActivityId, instance.getContext());
                    // dataEngine.compressActivityContext(instance.getInstanceId(), currentActivityId, instance.getContext());
                    // dataEngine.extractKnowledge(instance.getInstanceId(), currentActivityId, instance.getContext());

                    // ★ writeExecutionSummary已在executeActivity FINALLY块中调用（时序：先写HISTORY再fireActivityCompleted）
                    // 此处不再重复调用，避免二次覆盖
                }

                // ★ PAUSED = LLM_AGENT/HUMAN节点暂停，停止执行循环
                // ★★★ 区分: EVENT_WAITING = AGENT_EVENT自活埋点，主流程继续推进
                if (actInstance.getStatus() == ActivityStatus.PAUSED) {
                    // ★★★ D15 修复（2026-09-26）：**终态守卫** —— 实例已终态时不得再被回写成 PAUSED。
                    //   实测（ASYNC 远端分支竞态）：看护器已回填并完成路由归档
                    //   （`[RoutingService] Process archived: instanceId=…`），随后引擎主循环才走到本分支
                    //   （日志 `Process paused at async node: activity=…, type=LLM_AGENT`）把实例**回写**成 PAUSED。
                    //   对外表现为"流程卡住/需人工介入"，但实例其实已归档（归档后不允许回退）→ 人工推进也无效。
                    //   本守卫只拦截"已终态"这一正常路径下不可能出现的状态，对存量 HUMAN/LLM_AGENT 暂停零影响。
                    ProcessStatus nowStatus = instance.getStatus();
                    if (nowStatus == ProcessStatus.ARCHIVED || nowStatus == ProcessStatus.COMPLETED
                            || nowStatus == ProcessStatus.FAILED || nowStatus == ProcessStatus.CANCELLED) {
                        log.warn("[SkillFlowEngine] 实例已处于终态({}) → 不覆盖为 PAUSED（D15 守卫，ASYNC 回填竞态）: "
                                        + "instanceId={}, activity={}",
                                nowStatus, instance.getInstanceId(), currentActivityId);
                        return;
                    }
                    // ★★★ Loop修复#20(2026-07-21): PAUSED状态也需先写入WORKING层再调用writeExecutionSummary
                    try {
                        if (contextLayerManager != null) {
                            contextLayerManager.writeActivityLayer(
                                    instance.getInstanceId(), actDef.getActivityId(),
                                    ContextLayer.WORKING, instance.getContext());
                        }
                    } catch (Exception wex) {
                        log.debug("[SkillFlowEngine] PAUSED pre-write WORKING layer failed: {}", wex.getMessage());
                    }
                    writeExecutionSummary(instance, actInstance, actDef, "PAUSED",
                            "活动 " + actDef.getDisplayName() + " 暂停等待");

                    // ★★★ D15 二次校验（TOCTOU，2026-09-26）：上方守卫与本次回写之间隔着
                    //   `writeActivityLayer` + `writeExecutionSummary`（含 VFS 写盘，实测数百 ms ~ 秒级），
                    //   并发的看护器回填线程可能**已在此窗口内完成归档**（instance.setStatus(ARCHIVED)）。
                    //   若不复查，本行仍会把实例回写成 PAUSED（实测复现：归档 23:10:47.944 →
                    //   paused 23:10:48.110 → 对外查询显示 PAUSED，而实例其实已归档、不允许回退）。
                    ProcessStatus finalStatus = instance.getStatus();
                    if (finalStatus == ProcessStatus.ARCHIVED || finalStatus == ProcessStatus.COMPLETED
                            || finalStatus == ProcessStatus.FAILED || finalStatus == ProcessStatus.CANCELLED) {
                        log.warn("[SkillFlowEngine] 回写前复查发现实例已终态({}) → 放弃 PAUSED 回写（D15 守卫·二次校验）: "
                                        + "instanceId={}, activity={}",
                                finalStatus, instance.getInstanceId(), currentActivityId);
                        return;
                    }
                    instance.setStatus(ProcessStatus.PAUSED);
                    // ★★★ 2026-11-06（D-W19 修复）：挂起态必须**同步落盘**，且发生在 status 定为 PAUSED 之后。
                    //   此前本分支只置内存状态、不落快照 ⇒ 持久化快照停留在活动开始前的
                    //   `ACTIVITY_STARTED`（status=RUNNING），重启后按 RUNNING 再水化，人工门被跳过，
                    //   `_humanConfirmRequired/_pausedHumanActivityId` 一并丢失（实测 3/68，08:19–08:31 同批）。
                    //   与 continueExecution 的暂停分支（setStatus(PAUSED) → REASON_PAUSE 落盘）对齐，消除两处不对称。
                    //   写盘自带单调 stateVersion 保护（见 ProcessInstanceSnapshotService），旧状态不会覆盖新状态。
                    saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_PAUSE);
                    log.info("[SkillFlowEngine] Process paused at async node: activity={}, type={}",
                            currentActivityId, actDef.getType());
                    eventPublisher.fireActivityPaused(instance, actInstance, actDef, definition);
                    eventPublisher.fireProcessPaused(instance, definition);
                    return;
                }

                // ★★★ EVENT_WAITING = AGENT_EVENT自活埋点，主流程继续推进
                // 区别于PAUSED: EVENT_WAITING不阻断主流程执行循环
                if (actInstance.getStatus() == ActivityStatus.EVENT_WAITING) {
                    log.info("[SkillFlowEngine] AGENT_EVENT埋点(主流程继续): activity={}, type={}",
                            currentActivityId, actDef.getType());
                    // 不return — 主流程继续处理后续路由
                }

                // ★ 新模型：RouteToEngine已在executeActivity的finally中处理路由
                // 仅在RouteToEngine未处理时（旧逻辑兜底），才调用routeToNext
                String lastRouteAction = (String) instance.getContext().get("_lastRouteAction");
                boolean routeHandledByEngine = lastRouteAction != null;

                if (!routeHandledByEngine) {
                    // 旧逻辑兜底：沿路由推进到下一个活动
                    boolean archived = routeToNext(instance, definition, actDef, actInstance, activityQueue);

                    // Phase2+3: 委托远程routeTo（在本地路由推进后同步推送）
                    if (!archived) {
                        List<Transition> outEdges = getOutgoingTransitions(definition, currentActivityId);
                        for (Transition trans : outEdges) {
                            String nextActId = trans.getTargetId();
                            remoteDelegator.delegateRouteToRemote(instance, currentActivityId, nextActId, instance.getContext());
                        }
                    }
                    if (archived) {
                        return; // 已归档，直接返回
                    }
                } else {
                    // ★ RouteToEngine已处理路由 — 清除标记
                    instance.getContext().remove("_lastRouteAction");
                    // 如果是ARCHIVE，直接返回
                    if ("ARCHIVE".equals(lastRouteAction)) {
                        return;
                    }
                    // PAUSED状态直接返回
                    if (instance.getStatus() == ProcessStatus.PAUSED) {
                        return;
                    }
                }
            }

            // 队列空了 → 检查是否已归档，否则设置COMPLETED
            // ★ B1修复(2026-09-13): 不得用 COMPLETED 覆盖 FAILED/CANCELLED（失败静默根源之二）。
            // ★ 2026-09-26: 同上口径，PAUSED 也不得被覆盖（与 continueExecution 对齐）。
            if (instance.getStatus() != ProcessStatus.ARCHIVED
                    && instance.getStatus() != ProcessStatus.PAUSED
                    && instance.getStatus() != ProcessStatus.FAILED
                    && instance.getStatus() != ProcessStatus.CANCELLED) {
                // ★★★ 2026-09-26（假完工收口）：见 canMarkProcessCompleted 注释
                if (!canMarkProcessCompleted(instance, getDefinition(instance.getDefinitionId()))) {
                    log.warn("[SkillFlowEngine] ★ 队列耗尽但当前活动未完成 → 不判 COMPLETED, 保持 PAUSED 待驱动: instId={}, activity={}",
                        instance.getInstanceId(), instance.getCurrentActivityId());
                    instance.setStatus(ProcessStatus.PAUSED);
                } else {
                instance.setStatus(ProcessStatus.COMPLETED);
                instance.setEndTime(System.currentTimeMillis());
                log.info("[SkillFlowEngine] Process completed: instanceId={}, duration={}ms",
                        instance.getInstanceId(), instance.getDuration());

                // ★ 远程持久化：委托远程completeProcessInst（对齐WorkflowEngine.completeProcessInst）
                // ★ 2026-11-06（D-W21）：BPM 终态收口失败 ⇒ ERROR 留痕，但**不得**把本地已完成改判 FAILED。
                try {
                    remoteDelegator.delegateCompleteToRemote(instance);
                } catch (Exception e) {
                    log.error("[SkillFlowEngine] ★ D-W21 远端completeProcessInst失败(本地已COMPLETED, BPM终态未收口): "
                            + "instanceId={}, err={}", instance.getInstanceId(), e.getMessage(), e);
                }

                // ★ 流程完成事件
                eventPublisher.fireProcessCompleted(instance, definition);
                }
            }

        } catch (Exception e) {
            instance.setStatus(ProcessStatus.FAILED);
            instance.setLastError(e.getMessage());
            instance.setEndTime(System.currentTimeMillis());
            log.error("[SkillFlowEngine] Process execution failed: instanceId={}", instance.getInstanceId(), e);

            // ★ 流程失败事件
            eventPublisher.fireProcessFailed(instance, definition,
                    e.getMessage() != null ? e.getMessage() : e.toString());
        } finally {
            // ★★★ 2026-11-06（D-W17）：终态必须落盘。
            //   此前路由预算熔断只 setStatus(FAILED)，快照仍停在 RUNNING，
            //   FlowRecoveryService 重启后照旧拉起，形成"每次重启复现一次"的循环。
            ProcessStatus finalStatus = instance.getStatus();
            if (finalStatus == ProcessStatus.FAILED || finalStatus == ProcessStatus.COMPLETED) {
                try {
                    saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_TERMINATE);
                } catch (Exception se) {
                    log.warn("[SkillFlowEngine] 终态快照保存失败(非致命): instId={}, err={}",
                            instance.getInstanceId(), se.getMessage());
                }
            }
        }
    }

    /**
     * ★ 2026-11-06（D-W17 补1）：续跑时显式核对事件旁支（AGENT_EVENT 自活）。
     *
     * <p>要求：事件分支不能丢也不能重复激活。处于 {@code EVENT_WAITING} 的旁支会被
     * {@link ProcessInstance#getActiveActivityIds()} 一并入队（恢复）；不在集合里的打"跳过"日志。
     * 若事件触发依赖一次性信号、恢复后无法重放，记录 {@code EVENT_NOT_REPLAYABLE} 并留待人工，
     * <b>不静默丢弃</b>。</p>
     */
    private void logResumeEventBranches(ProcessInstance instance, ProcessDefinition definition,
                                        List<String> resumeIds) {
        int restored = 0;
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai == null || ai.getActivityId() == null || ai.getStatus() != ActivityStatus.EVENT_WAITING) {
                    continue;
                }
                if (resumeIds.contains(ai.getActivityId())) {
                    restored++;
                    log.info("[SkillFlowEngine] ★ 事件旁支恢复: instId={}, activity={}",
                            instance.getInstanceId(), ai.getActivityId());
                } else {
                    log.warn("[SkillFlowEngine] ★ 事件旁支被跳过: instId={}, activity={}, status={}",
                            instance.getInstanceId(), ai.getActivityId(), ai.getStatus());
                }
            }
        }
        for (String rid : resumeIds) {
            ActivityDefinition ad = definition.findActivity(rid).orElse(null);
            if (ad == null || ad.getType() != ActivityType.AGENT_EVENT) {
                continue;
            }
            ActivityInstance ai = instance.findActivityInstance(rid);
            if (ai != null && ai.getStatus() != ActivityStatus.EVENT_WAITING
                    && ai.getStatus() != ActivityStatus.RUNNING
                    && ai.getStatus() != ActivityStatus.PAUSED) {
                instance.setExtension("EVENT_NOT_REPLAYABLE:" + rid, "需人工确认");
                log.warn("[SkillFlowEngine] ★ 事件不可重放: instId={}, activity={}, status={}, 已标记 EVENT_NOT_REPLAYABLE 待人工",
                        instance.getInstanceId(), rid, ai.getStatus());
            }
        }
        log.info("[SkillFlowEngine] ★ 续跑事件旁支核对完成: instId={}, 恢复={}", instance.getInstanceId(), restored);
    }

    /**
     * 路由推进 - Activity执行完后，遍历所有 sourceId=currentActivity 的 Transition
     *
     * <p>按 priority 排序匹配 condition：</p>
     * <ul>
     *   <li>XOR_SPLIT：第一个匹配的→走该路由</li>
     *   <li>AND_SPLIT：所有出边同时走</li>
     *   <li>无路由匹配→触发 noMatchPolicy</li>
     * </ul>
     *
     * @return true=流程已归档（发现虚拟结束节点）
     */
    public boolean routeToNext(ProcessInstance instance, ProcessDefinition definition,
                               ActivityDefinition actDef, ActivityInstance actInstance,
                               Deque<String> activityQueue) {
        // ★★★ 修复(2026-10-15)：**失败即停 —— 已 FAILED 的活动/实例不得再路由推进**（唯一路由入口守卫）。
        //   根因（教育版外网实测）：SUBPROCESS 活动失败后，ActivityDispatcher 依 B1 口径已把父活动与
        //   父实例同时置 FAILED（并写下 `_subProcessFailed`），其设计意图是"executeProcess 分支循环检测到
        //   FAILED 即停止，不再路由推进"；但**同一次迭代内的 routeToNext 未被拦截** —— 实测紧接着仍
        //   `[RoutingService] XOR_SPLIT matched: from=architect-pipeline__sf_understand → human_intent_confirm`，
        //   于是父实例带着 FAILED 继续执行，后续 resumeActivity 进入 FAILED 重启分支 → 状态被改成伪 PAUSED
        //   → RadChatScene 抛 IllegalStateException（误报），真因（子流程失败）被掩盖。
        //   修法：在**所有调用路（executeProcess/continueExecution/executeBranch* 等 6 处）共用的**本入口处拦截，
        //   保证语义单点、不再逐循环补守卫。仅拦 FAILED（不影响 COMPLETED/PAUSED 的正常路由与 HUMAN 续跑）。
        if (actInstance != null && actInstance.getStatus() == ActivityStatus.FAILED) {
            log.warn("[SkillFlowEngine] ★ 失败即停：活动已 FAILED，跳过路由推进: instanceId={}, activity={}, err={}",
                    instance != null ? instance.getInstanceId() : null,
                    actDef != null ? actDef.getActivityId() : null,
                    actInstance.getError());
            return false;
        }
        if (instance != null && instance.getStatus() == ProcessStatus.FAILED) {
            log.warn("[SkillFlowEngine] ★ 失败即停：实例已 FAILED，跳过路由推进: instanceId={}, activity={}, err={}",
                    instance.getInstanceId(),
                    actDef != null ? actDef.getActivityId() : null,
                    instance.getLastError());
            return false;
        }
        return routingService.routeToNext(instance, definition, actDef, actInstance, activityQueue);
    }

    /**
     * ★ 执行AND_SPLIT的并行分支 — 从指定活动开始，沿Transition推进直到AND_JOIN或流程结束
     */
    private void executeBranch(ProcessInstance instance, ProcessDefinition definition, String startActivityId) {
        Deque<String> branchQueue = new ArrayDeque<>();
        branchQueue.add(startActivityId);

        while (!branchQueue.isEmpty()) {
            // 检查是否已暂停或取消
            if (instance.getStatus() == ProcessStatus.PAUSED
                    || instance.getStatus() == ProcessStatus.CANCELLED
                    || instance.getStatus() == ProcessStatus.FAILED) {
                return;
            }

            String currentActivityId = branchQueue.poll();
            ActivityDefinition actDef = definition.findActivity(currentActivityId).orElse(null);
            if (actDef == null) continue;

            ActivityInstance actInstance = findActivityInstance(instance, currentActivityId);
            if (actInstance == null) continue;

            // AND_JOIN 检查：所有入边到达后才触发（使用synchronized保护计数器）
            if (actDef.getJoinMode() == JoinMode.AND_JOIN) {
                synchronized (instance) {
                    List<Transition> inEdges = getIncomingTransitions(definition, currentActivityId);
                    // ★ 使用原子计数器跟踪到达的入边数
                    String counterKey = "_and_join_arrived_" + currentActivityId;
                    int arrived = (int) instance.getContext().getOrDefault(counterKey, 0) + 1;
                    instance.getContext().put(counterKey, arrived);
                    if (arrived < inEdges.size()) {
                        log.info("[SkillFlowEngine] AND_JOIN waiting: activity={}, arrived={}/{}",
                                currentActivityId, arrived, inEdges.size());
                        return; // 还有入边未到达，等待
                    }
                    log.info("[SkillFlowEngine] AND_JOIN all arrived: activity={}", currentActivityId);
                }
            }

            // 执行当前活动
            if (actInstance.getStatus() == ActivityStatus.PENDING) {
                actInstance.setStatus(ActivityStatus.RUNNING);
                actInstance.setStartTime(System.currentTimeMillis());
                try {
                    executeActivity(instance, actInstance, actDef);
                } catch (Exception e) {
                    log.error("[SkillFlowEngine] Branch activity execution failed: {}", currentActivityId, e);
                    actInstance.setStatus(ActivityStatus.FAILED);
                    return;
                }
            }

            // 路由到下一个活动
            routeToNext(instance, definition, actDef, actInstance, branchQueue);
        }
    }

    /**
     * 无路由匹配 → 触发 noMatchPolicy
     */
    private void handleNoMatch(ProcessInstance instance, ActivityDefinition actDef,
                               Deque<String> activityQueue) {
        NoMatchPolicy policy = actDef.getNoMatchPolicy();
        if (policy == null) {
            policy = NoMatchPolicy.SKIP;
        }

        log.info("[SkillFlowEngine] No route matched for activity={}, triggering noMatchPolicy={}",
                actDef.getActivityId(), policy);

        switch (policy) {
            case FAIL:
                instance.setStatus(ProcessStatus.FAILED);
                instance.setLastError("No route matched for activity " + actDef.getActivityId() + " with FAIL policy");
                break;
            case RETRY_LAST:
                // RETRY_LAST 在 routeToNext 层面由 BACKWARD transition 处理
                // 如果到这里说明没有 BACKWARD 出边，等同于SKIP
                log.info("[SkillFlowEngine] RETRY_LAST but no BACKWARD edge, skipping: {}", actDef.getActivityId());
                break;
            case WAIT:
                log.info("[SkillFlowEngine] WAIT policy: waiting for new input at {}", actDef.getActivityId());
                break;
            case ESCALATE_HUMAN:
                // ★★★ Phase B-2: 升级到HUMAN例外介入 — 挂起流程, 由用户决策
                // 适用于: loop>3 BACKWARD重试耗尽 / 全局BACKWARD次数超限 / 无路由匹配
                log.warn("[SkillFlowEngine] ESCALATE_HUMAN: backward retry exhausted or no route, escalating: activity={}",
                        actDef.getActivityId());
                handleHumanEscalation(instance, actDef, "no_route_matched");
                break;
            case SKIP:
            default:
                // SKIP: 不入队，该分支自然结束
                break;
        }
    }

    /**
     * ★★★ Phase B-2: HUMAN例外介入处理 — 创建合成HUMAN EXCEPTION_INTERVENTION活动并挂起流程
     *
     * <p><b>触发场景：</b></p>
     * <ul>
     *   <li>BACKWARD重试次数超限（loop &gt; 3）</li>
     *   <li>全局BACKWARD次数超限（默认3次）</li>
     *   <li>无路由匹配 + noMatchPolicy=ESCALATE_HUMAN</li>
     *   <li>自活事件超时未触发（可选）</li>
     * </ul>
     *
     * <p><b>处理流程：</b></p>
     * <ol>
     *   <li>创建合成 ActivityInstance, 状态=PAUSED, humanMode=EXCEPTION_INTERVENTION</li>
     *   <li>注入 _interventionRequired + _exceptionContext + _exceptionReason 上下文</li>
     *   <li>挂起流程实例 (instance.setStatus=PAUSED, 设置 _interventionActivityId)</li>
     *   <li>通过 emitGuardEvent 推送 guard_escalation SSE事件, 前端渲染HUMAN操作栏</li>
     *   <li>用户决策(RESUME_FORCE_RETRY / TERMINATE / MODIFY_CONTEXT / ESCALATE)后通过 resumeActivity 恢复</li>
     * </ol>
     *
     * @param instance     流程实例
     * @param failedActDef 失败的活动定义
     * @param reasonCode   介入原因代码（"backward_exhausted" / "global_backward_exceeded" / "no_route_matched"）
     */
    private void handleHumanEscalation(ProcessInstance instance, ActivityDefinition failedActDef, String reasonCode) {
        String failedActivityId = failedActDef.getActivityId();
        String interventionActivityId = "intervene-" + failedActivityId + "-" + System.currentTimeMillis();

        // ★ Step 1: 创建合成的HUMAN EXCEPTION_INTERVENTION活动实例
        ActivityInstance interventionAct = new ActivityInstance();
        interventionAct.setInstanceId(interventionActivityId);
        interventionAct.setActivityId(failedActivityId + "_intervene");
        interventionAct.setProcessInstanceId(instance.getInstanceId());
        interventionAct.setStatus(ActivityStatus.PAUSED);
        interventionAct.setStartTime(System.currentTimeMillis());
        interventionAct.setExtension("interventionFor", failedActivityId);
        interventionAct.setExtension("humanMode", "EXCEPTION_INTERVENTION");
        interventionAct.setExtension("interventionReason", reasonCode);

        // ★ Step 2: 注入介入操作上下文
        Map<String, Object> exceptionContext = new LinkedHashMap<>();
        exceptionContext.put("failedActivityId", failedActivityId);
        exceptionContext.put("reasonCode", reasonCode);
        exceptionContext.put("occurredAt", System.currentTimeMillis());

        // 收集重试统计信息(供SSE推送展示给用户)
        int globalBackwardCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String retryKey = "_retry_exceeded";
        Object retryExceeded = instance.getContext().get(retryKey);
        exceptionContext.put("globalBackwardCount", globalBackwardCount);
        exceptionContext.put("retryExceeded", retryExceeded);

        // 可用介入操作(默认全部可用, 无需DESIGNER定义)
        List<String> availableOps = Arrays.asList(
                "INTERVENE_EXCEPTION",  // 例外介入主操作(显示介入面板)
                "RESUME",                // 强制重试(忽略重试限制)
                "TERMINATE",             // 终止流程
                "SEND"                   // 跳过当前节点继续推进
        );
        exceptionContext.put("availableOperations", availableOps);

        instance.getContext().put("_interventionRequired", true);
        instance.getContext().put("_interventionActivityId", interventionActivityId);
        // ★★★ P2-3 修复(2026-07-27): 存储真实 failedActivityId, 供 executeInterveneException 反查 (详见 HumanEscalationService 同名修复)
        instance.getContext().put("_intervenedFailedActivityId", failedActivityId);
        instance.getContext().put("_exceptionContext_" + failedActivityId, exceptionContext);
        instance.getContext().put("_exceptionReason_" + failedActivityId, reasonCode);
        instance.getContext().put("_availableOperations_" + failedActivityId, availableOps);

        // ★ Step 3: 挂起流程实例
        instance.setStatus(ProcessStatus.PAUSED);
        instance.setCurrentActivityId(failedActivityId);
        instance.getContext().put("_guard_paused_reason", "HUMAN_ESCALATION");
        instance.getContext().put("_guard_paused_detail",
                "Activity " + failedActivityId + " escalated to HUMAN intervention: " + reasonCode);

        // ★ Step 4: 通过SSE推送介入事件
        String message = String.format("活动[%s]触发HUMAN介入: %s (全局回退次数=%d/3)",
                failedActDef.getDisplayName() != null ? failedActDef.getDisplayName() : failedActivityId,
                reasonCode, globalBackwardCount);
        emitGuardEvent(instance, "guard_escalation", message);

        // ★★★ Phase B-2 SSE推送: 通过FlowEventListener链触发SseEventPushListener.onGuardEscalation
        // emitGuardEvent仅推送到ContextEventBus(面向StudioChatRouter/ChatContextManager),
        // SseEventPushListener无法感知, 故需独立调用eventPublisher.fireGuardEscalation
        // 将interventionRequired/exceptionContext/availableOperations推送到前端SSE通道
        if (eventPublisher != null) {
            try {
                eventPublisher.fireGuardEscalation(instance, failedActDef, interventionAct, reasonCode, message);
            } catch (Exception e) {
                log.warn("[SkillFlowEngine] fireGuardEscalation failed (non-fatal): {}", e.getMessage());
            }
        }

        log.warn("[SkillFlowEngine] HUMAN escalation triggered: activity={}, reason={}, interventionActId={}, globalBackward={}/3",
                failedActivityId, reasonCode, interventionActivityId, globalBackwardCount);
    }

    /**
     * ★★★ Phase B-3: loop >3 反向重试耗尽 → ESCALATE_HUMAN 触发 HUMAN 例外介入
     *
     * <p><b>调用契约：</b>当 canRetry() 返回 false 时（单边 maxRetry 耗尽 或 全局 BACKWARD 次数超限），
     * 调用本方法检查活动是否配置了 noMatchPolicy=ESCALATE_HUMAN。若是，调用 handleHumanEscalation
     * 让用户决策；若否，返回 false 让调用方继续执行原有 _retry_exceeded 逻辑。</p>
     *
     * <p><b>reason 区分：</b></p>
     * <ul>
     *   <li>global_backward_exceeded — 全局 BACKWARD 次数超限（_global_backward_count &gt;= maxBackwardCount）</li>
     *   <li>backward_exhausted       — 单条 BACKWARD 边 maxRetry 耗尽</li>
     * </ul>
     *
     * @param instance 流程实例
     * @param actDef   失败的活动定义（必须包含 noMatchPolicy）
     * @param edge     触发耗尽的 BACKWARD 转换（用于判断是 per-edge 还是 global）
     * @return true=已升级到HUMAN介入（调用方应停止后续路由）；false=未升级（调用方继续现有逻辑）
     */
    private boolean checkLoopEscalation(ProcessInstance instance, ActivityDefinition actDef, Transition edge) {
        if (actDef == null) return false;
        NoMatchPolicy policy = actDef.getNoMatchPolicy();
        if (policy != NoMatchPolicy.ESCALATE_HUMAN) {
            // 未配置 ESCALATE_HUMAN — 不触发例外介入, 保持原有行为
            return false;
        }
        // 区分 reason: 全局次数超限 vs 单边耗尽
        int maxBackward = getGuardConfig(instance).getEffectiveMaxBackwardCount();
        int globalRetryCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        String reasonCode = (globalRetryCount >= maxBackward)
                ? "global_backward_exceeded"
                : "backward_exhausted";
        log.warn("[SkillFlowEngine] ★★★ Phase B-3 loop>3 escalation: activity={}, policy={}, reason={}, globalBackward={}/{}, edgeRetry={}",
                actDef.getActivityId(), policy, reasonCode, globalRetryCount, maxBackward,
                edge != null ? edge.getMaxRetry() : -1);
        handleHumanEscalation(instance, actDef, reasonCode);
        return true;
    }

    // ===== ★ T28/T29: 流程分裂/合并执行 — 表单数据深拷贝与冲突检测 =====

    /**
     * ★ T28: splitExecution — 表单数据深拷贝分裂
     *
     * <p>在流程分裂时(AND_SPLIT/XOR_SPLIT)根据 SplitBehavior 处理表单数据：</p>
     * <ul>
     *   <li>DEEP_COPY_WITH_BRANCH: 深拷贝表单数据到每个分支的 WORKING 层，并记录分裂元数据</li>
     *   <li>REFERENCE_SHARE:       PROCESS 层共享，不拷贝</li>
     *   <li>INHERIT:               KNOWLEDGE 层继承，子流程可读不可写</li>
     * </ul>
     *
     * <p>深拷贝使用 fastjson2 序列化/反序列化，确保各分支表单数据互不影响。</p>
     *
     * @param instance  流程实例
     * @param actDef    源活动定义(用于读取 ActivityExtensionConfig.SplitBehavior)
     * @param branchIds 分支目标活动ID列表
     */
    private void splitExecution(ProcessInstance instance, ActivityDefinition actDef,
                                List<String> branchIds) {
        if (branchIds == null || branchIds.isEmpty() || actDef == null) {
            return;
        }
        ActivityExtensionConfig config = ActivityExtensionConfig.fromConfig(actDef.getConfig());
        ActivityExtensionConfig.SplitBehavior splitBehavior = config.getSplitBehavior();
        if (splitBehavior == null) {
            splitBehavior = ActivityExtensionConfig.SplitBehavior.DEEP_COPY_WITH_BRANCH;
        }
        String instId = instance.getInstanceId();
        String sourceActId = actDef.getActivityId();

        log.info("[SkillFlowEngine] splitExecution: activity={}, splitBehavior={}, branches={}",
                sourceActId, splitBehavior, branchIds.size());

        switch (splitBehavior) {
            case DEEP_COPY_WITH_BRANCH: {
                // 深拷贝表单数据到每个分支的 WORKING 层
                Map<String, Object> sourceWorking = contextLayerManager.readActivityLayer(
                        instId, sourceActId, ContextLayer.WORKING);
                Object formData = sourceWorking != null ? sourceWorking.get("formData") : null;
                for (String branchId : branchIds) {
                    // 以源 WORKING 层为基底，深拷贝 formData 后写入分支 WORKING 层
                    Map<String, Object> branchWorking = sourceWorking != null
                            ? new HashMap<>(sourceWorking) : new HashMap<>();
                    if (formData != null) {
                        branchWorking.put("formData", deepCopy(formData));
                    }
                    branchWorking.put("_splitFrom", sourceActId);
                    branchWorking.put("_splitAt", System.currentTimeMillis());
                    contextLayerManager.writeActivityLayer(instId, branchId, ContextLayer.WORKING, branchWorking);
                    // EPHEMERAL 层记录分裂元数据(不持久化，仅活动间传递)
                    Map<String, Object> ephemeral = new HashMap<>();
                    ephemeral.put("_splitFrom", sourceActId);
                    ephemeral.put("_splitAt", System.currentTimeMillis());
                    contextLayerManager.writeActivityLayer(instId, branchId, ContextLayer.EPHEMERAL, ephemeral);
                }
                break;
            }
            case REFERENCE_SHARE:
                // PROCESS 层共享，不拷贝
                log.info("[SkillFlowEngine] REFERENCE_SHARE: formData shared via PROCESS layer, no copy");
                break;
            case INHERIT:
                // KNOWLEDGE 层继承，子流程可读不可写
                log.info("[SkillFlowEngine] INHERIT: formData inherited via KNOWLEDGE layer (read-only)");
                break;
        }
    }

    /**
     * ★ T28: 深拷贝工具 — 使用 fastjson2 序列化/反序列化实现对象独立副本
     *
     * @param data 待拷贝对象(Map/List/POJO)
     * @return 与原对象无引用关系的独立副本(失败时返回原对象)
     */
    private Object deepCopy(Object data) {
        if (data == null) return null;
        try {
            String json = com.alibaba.fastjson2.JSON.toJSONString(data);
            return com.alibaba.fastjson2.JSON.parse(json);
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] deepCopy failed, returning original: {}", e.getMessage());
            return data;
        }
    }

    /**
     * ★ T29: mergeExecution — 表单数据冲突检测合并
     *
     * <p>在分支合并时(AND_JOIN)根据 MergeBehavior 处理表单数据：</p>
     * <ul>
     *   <li>MERGE_WITH_CONFLICT_DETECT: 合并各分支 formData，按字段检测冲突，冲突写入 _mergedConflicts 并发布事件</li>
     *   <li>LAST_WRITE_WINS:            取最后一个分支的 formData 覆盖目标</li>
     *   <li>PRESERVE_ALL_BRANCHES:      保留所有分支输出到 _branchOutputs</li>
     * </ul>
     *
     * @param instance         流程实例
     * @param actDef           汇聚活动定义(用于读取 ActivityExtensionConfig.MergeBehavior)
     * @param branchIds        分支源活动ID列表
     * @param targetActivityId 合并目标活动ID
     */
    private void mergeExecution(ProcessInstance instance, ActivityDefinition actDef,
                                List<String> branchIds, String targetActivityId) {
        if (branchIds == null || branchIds.isEmpty() || actDef == null) {
            return;
        }
        ActivityExtensionConfig config = ActivityExtensionConfig.fromConfig(actDef.getConfig());
        ActivityExtensionConfig.MergeBehavior mergeBehavior = config.getMergeBehavior();
        if (mergeBehavior == null) {
            mergeBehavior = ActivityExtensionConfig.MergeBehavior.MERGE_WITH_CONFLICT_DETECT;
        }
        String instId = instance.getInstanceId();

        // 收集各分支 WORKING 层的 formData
        List<Map<String, Object>> branchFormData = collectBranchData(
                instId, branchIds, ContextLayer.WORKING, "formData");

        log.info("[SkillFlowEngine] mergeExecution: activity={}, mergeBehavior={}, branches={}, collected={}",
                actDef.getActivityId(), mergeBehavior, branchIds.size(), branchFormData.size());

        switch (mergeBehavior) {
            case MERGE_WITH_CONFLICT_DETECT: {
                Map<String, Object> merged = new HashMap<>();
                Map<String, Object> conflicts = new HashMap<>();
                for (Map<String, Object> branchData : branchFormData) {
                    if (branchData == null) continue;
                    for (Map.Entry<String, Object> entry : branchData.entrySet()) {
                        String field = entry.getKey();
                        Object value = entry.getValue();
                        if (merged.containsKey(field) && !Objects.equals(merged.get(field), value)) {
                            @SuppressWarnings("unchecked")
                            List<Object> conflictList = (List<Object>) conflicts.computeIfAbsent(field, k -> new ArrayList<>());
                            conflictList.add(value);
                        } else {
                            merged.put(field, value);
                        }
                    }
                }
                Map<String, Object> targetWorking = contextLayerManager.readActivityLayer(
                        instId, targetActivityId, ContextLayer.WORKING);
                if (targetWorking == null) {
                    targetWorking = new HashMap<>();
                }
                if (!conflicts.isEmpty()) {
                    targetWorking.put("_mergedConflicts", conflicts);
                    publishFlowEvent("FLOW_CRUD_MERGE_CONFLICT", conflicts);
                    log.warn("[SkillFlowEngine] Merge conflicts detected: activity={}, fields={}",
                            actDef.getActivityId(), conflicts.keySet());
                }
                targetWorking.put("formData", merged);
                contextLayerManager.writeActivityLayer(instId, targetActivityId, ContextLayer.WORKING, targetWorking);
                break;
            }
            case LAST_WRITE_WINS: {
                Map<String, Object> lastData = branchFormData.isEmpty()
                        ? new HashMap<>() : branchFormData.get(branchFormData.size() - 1);
                Map<String, Object> targetWorking = contextLayerManager.readActivityLayer(
                        instId, targetActivityId, ContextLayer.WORKING);
                if (targetWorking == null) {
                    targetWorking = new HashMap<>();
                }
                targetWorking.put("formData", lastData);
                contextLayerManager.writeActivityLayer(instId, targetActivityId, ContextLayer.WORKING, targetWorking);
                break;
            }
            case PRESERVE_ALL_BRANCHES: {
                Map<String, Object> targetWorking = contextLayerManager.readActivityLayer(
                        instId, targetActivityId, ContextLayer.WORKING);
                if (targetWorking == null) {
                    targetWorking = new HashMap<>();
                }
                targetWorking.put("_branchOutputs", branchFormData);
                contextLayerManager.writeActivityLayer(instId, targetActivityId, ContextLayer.WORKING, targetWorking);
                break;
            }
        }
    }

    /**
     * ★ T29: 收集各分支指定层指定字段的数据
     *
     * @param instId    流程实例ID
     * @param branchIds 分支活动ID列表
     * @param layer     上下文层
     * @param fieldKey  字段键名(如 "formData")
     * @return 各分支该字段对应的 Map 数据列表
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> collectBranchData(String instId, List<String> branchIds,
                                                        ContextLayer layer, String fieldKey) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (String branchId : branchIds) {
            Map<String, Object> layerData = contextLayerManager.readActivityLayer(instId, branchId, layer);
            if (layerData != null) {
                Object fieldValue = layerData.get(fieldKey);
                if (fieldValue instanceof Map) {
                    result.add((Map<String, Object>) fieldValue);
                }
            }
        }
        return result;
    }

    /**
     * ★ T29: 发布流程事件 — 复用 FlowEventPublisher 的技能进度通道分发通用流程事件
     *
     * @param eventType 事件类型标识(如 FLOW_CRUD_MERGE_CONFLICT)
     * @param data      事件数据
     */
    public void publishFlowEvent(String eventType, Map<String, Object> data) {
        sseEventEmitter.publishFlowEvent(eventType, data);
    }

    /**
     * ★ 发布事件 — Agent产出物完成时调用，触发AGENT_EVENT活动的resume
     *
     * @param processInstId 发布者流程实例ID
     * @param eventType     事件类型标识
     * @param eventData     事件数据
     */
    public void publishEvent(String processInstId, String eventType, Map<String, Object> eventData) {
        sseEventEmitter.publishEvent(processInstId, eventType, eventData);
    }

    /**
     * 归档流程 - 对应bpm-web WorkflowClientServiceImpl.completeProcessInst()
     * 归档后不允许回退（BACKWARD路由被拒绝）
     */
    private void archiveProcess(ProcessInstance instance) {
        // ★★★ P0 防御性检查 (2026-07-25): 防止重复归档导致 NPE
        // 根因: AGENT_EVENT路由未解析时返回 PARALLEL_TRIGGER(next=null), 触发 legacy
        // routeToNext 循环重处理活动, 导致同一实例被多次 archiveProcess。
        // 虽然 RouteToEngine 已修复 AGENT_EVENT 本地降级, 此处仍加防御性幂等检查,
        // 避免任何其他路径导致的重复归档抛出 NullPointerException。
        if (instance == null) {
            log.warn("[SkillFlowEngine] archiveProcess called with null instance, skipping");
            return;
        }
        if (instance.getStatus() == ProcessStatus.ARCHIVED) {
            log.warn("[SkillFlowEngine] Process already archived, skipping duplicate archive: instanceId={}",
                    instance.getInstanceId());
            return;
        }

        instance.setStatus(ProcessStatus.ARCHIVED);
        instance.setEndTime(System.currentTimeMillis());

        // ★ 2026-11-02（远端状态同步）：本地归档必须同步远端 completeProcessInst，
        //   否则远端流程永远停留在 RUNNING，与本地 ARCHIVED 不一致（实测 fin-tool-audit-expense）。
        //   非致命：远端不可用/已归档只 WARN，不阻断本地归档。
        if (remoteDelegator != null) {
            try {
                remoteDelegator.delegateCompleteToRemote(instance);
            } catch (Exception e) {
                log.error("[SkillFlowEngine] ★ D-W21 远端completeProcessInst失败(本地已归档, BPM终态未收口): instanceId={}, err={}",
                        instance.getInstanceId(), e.getMessage(), e);
            }
        }

        String instanceId = instance.getInstanceId();
        String currentActivityId = instance.getCurrentActivityId();

        // ★ Archive context — 通过VfsFolder归档
        Map<String, Object> archiveContext = contextCompressor.buildFullContext(instanceId, currentActivityId);
        VfsFolder archiveFolder = instance.getArchiveFolder();
        if (archiveFolder == null) {
            log.warn("[SkillFlowEngine] archiveFolder is null for instance {}, skipping VFS archive",
                    instanceId);
        } else {
            vfsManager.archiveProcess(archiveFolder, archiveContext, null);
        }

        // ★ 清理AgentEventBridge订阅
        if (agentEventBridge != null) {
            agentEventBridge.cleanupProcessSubscriptions(instanceId);
        }

        // ★★★ 修复(2026-08-25): 流程归档时, 将仍处于 EVENT_WAITING(AGENT_EVENT自活埋点) 的活动补发终态。
        //   根因: ae_compile_verify 等待 compile_completed 事件, 但 BPM 场景无真实编译, 事件永不触发,
        //   活动永久 EVENT_WAITING → 前端 timeline 显示"未完结步骤"(阶段进度 2/3 等), 只能依赖
        //   flow_complete 前端归一兜底, 事件流不完整。
        //   此时主流程已归档(订阅已清理, 事件不会再被消费) → 置 SKIPPED + 补发 flow_step 终态,
        //   让前端收到真实的 completed/skipped 事件(与 _finalizePhaseTimeline 兜底双保险)。
        ProcessDefinition archiveDef = definitions.get(instance.getDefinitionId());
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai.getStatus() == ActivityStatus.EVENT_WAITING) {
                    ai.setStatus(ActivityStatus.SKIPPED);
                    ActivityDefinition actDef = archiveDef != null
                        ? archiveDef.findActivity(ai.getActivityId()).orElse(null) : null;
                    if (actDef != null) {
                        writeExecutionSummary(instance, ai, actDef, "SKIPPED",
                            "事件未触发，流程已归档，活动跳过");
                        eventPublisher.fireActivityCompleted(instance, ai, actDef,
                            archiveDef != null ? archiveDef : new ProcessDefinition());
                        log.info("[SkillFlowEngine] ★ AGENT_EVENT 归档补发终态: activity={}, status=SKIPPED(事件未触发)",
                            ai.getActivityId());
                    } else {
                        log.warn("[SkillFlowEngine] AGENT_EVENT 归档补发终态: 活动定义未找到 activity={}",
                            ai.getActivityId());
                    }
                }
            }
        }

        // ★ Archive knowledge
        List<String> activityIds = instance.getSwimLaneInstances().stream()
                .flatMap(lane -> lane.getActivities().stream())
                .map(ActivityInstance::getActivityId)
                .collect(Collectors.toList());
        knowledgeFlywheel.archiveKnowledgeToBase(instanceId, instance.getDefinitionId(), activityIds);

        // ★ D-W15 B 批（2026-11-06）：归档终态必须落一笔 reason=ARCHIVED 的快照。
        //   归档前磁盘上最后一笔是 PAUSE（reason=PAUSE），归档后若不落盘，磁盘快照永远停留在
        //   "归档前最后一次暂停"，无法证明流程已收口。严格写入复用 ProcessInstanceSnapshotService
        //   的单调 stateVersion 保护：本篇版本必然大于旧 PAUSE，旧快照不会覆盖回去。
        if (snapshotService != null) {
            snapshotService.saveSnapshotStrict(instance, ProcessInstanceSnapshotService.REASON_ARCHIVED);
        }

        // ★ 流程归档事件
        ProcessDefinition definition = definitions.get(instance.getDefinitionId());
        eventPublisher.fireProcessArchived(instance, definition != null ? definition : new ProcessDefinition());

        log.info("[SkillFlowEngine] Process archived: instanceId={}, duration={}ms (归档后不允许回退)",
                instance.getInstanceId(), instance.getDuration());
    }

    /**
     * ★ W1-2 接线（2026-09-07，spec 第十节）：活动产出写回层。
     * 默认 WORKING（存量行为）；仅当活动定义显式配置 config.contextWriteLayer 且目标层
     * 为活动级层（WORKING/HISTORY/KNOWLEDGE）时生效，非法层回退 WORKING 并告警。
     */
    private ContextLayer resolveActivityWriteLayer(ActivityDefinition actDef) {
        try {
            if (actDef != null && actDef.getConfig() != null
                    && actDef.getConfig().containsKey("contextWriteLayer")) {
                ActivityExtensionConfig ext = actDef.getExtensionConfig();
                ContextLayer layer = ext != null ? ext.getContextWriteLayer() : null;
                if (layer != null && layer.isActivityScoped()) {
                    return layer;
                }
                log.warn("[SkillFlowEngine] contextWriteLayer={} 非活动级层, 回退WORKING: activity={}",
                        layer, actDef.getActivityId());
            }
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] 解析contextWriteLayer失败, 回退WORKING: {}", e.getMessage());
        }
        return ContextLayer.WORKING;
    }

    /**
     * ★ W1-3 接线（2026-09-07，spec 第十节）：当前活动是否自动保存历史快照。
     * 默认 true（存量行为）；仅当活动定义显式配置 config.autoSaveSnapshot 时读取。
     */
    private boolean isAutoSaveSnapshotEnabled(ProcessInstance instance) {
        try {
            ProcessDefinition def = definitions.get(instance.getDefinitionId());
            ActivityDefinition curDef = def != null
                    ? def.findActivity(instance.getCurrentActivityId()).orElse(null) : null;
            if (curDef != null && curDef.getConfig() != null
                    && curDef.getConfig().containsKey("autoSaveSnapshot")) {
                ActivityExtensionConfig ext = curDef.getExtensionConfig();
                return ext == null || ext.isAutoSaveSnapshot();
            }
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] 解析autoSaveSnapshot失败, 默认保存快照: {}", e.getMessage());
        }
        return true;
    }

    /**
     * 处理 BACKWARD 路由：重置目标活动状态为PENDING
     *
     * <p>对齐bpm-web routeBack逻辑：</p>
     * <ul>
     *   <li>保存当前活动上下文为历史（对应saveActivityHistoryInst）</li>
     *   <li>恢复目标活动的上下文（从VFS历史中恢复）</li>
     *   <li>重置目标活动状态为PENDING</li>
     * </ul>
     */
    private void handleBackwardTransition(ProcessInstance instance, Transition edge,
                                          Deque<String> activityQueue) {
        String targetId = edge.getTargetId();

        // ★ 保存当前活动上下文为历史 - 对齐bpm-web saveActivityHistoryInst
        // ★ W1-3 接线（2026-09-07，spec 第十节）：当前活动显式配置 config.autoSaveSnapshot=false 时跳过快照（默认true，存量零影响）
        //   （historyId 无条件生成：下方 restoreContext 恢复目标活动时需要引用该ID）
        String historyId = "h-" + instance.getCurrentActivityId() + "-" + System.currentTimeMillis();
        if (isAutoSaveSnapshotEnabled(instance)) {
            ActivityInstance currentActInst = findActivityInstance(instance, instance.getCurrentActivityId());
            if (currentActInst != null) {
                // Save history snapshot
                contextLayerManager.saveHistorySnapshot(instance.getInstanceId(), currentActInst.getActivityId(), historyId, instance.getContext(),
                        contextLayerManager.readActivityLayer(instance.getInstanceId(), currentActInst.getActivityId(), ContextLayer.KNOWLEDGE));
            }
        }

        // 记录重试次数
        String retryKey = "_retry_" + edge.getTransitionId();
        int currentRetry = (int) instance.getContext().getOrDefault(retryKey, 0);
        currentRetry++;
        instance.getContext().put(retryKey, currentRetry);

        // ★ 递增全局BACKWARD计数器
        int globalBackwardCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        globalBackwardCount++;
        instance.getContext().put("_global_backward_count", globalBackwardCount);

        // 重置目标活动状态为PENDING
        ActivityInstance targetActInstance = findActivityInstance(instance, targetId);
        if (targetActInstance != null) {
            targetActInstance.setStatus(ActivityStatus.PENDING);
            targetActInstance.setRetryCount(targetActInstance.getRetryCount() + 1);

            // ★ 清除目标活动的WORKING和HISTORY层，防止陈旧数据导致LLM循环
            // 先保存当前活动的WORKING到历史（作为回退上下文），再清空目标活动的旧数据
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.WORKING, new HashMap<>());
            contextLayerManager.writeActivityLayer(instance.getInstanceId(), targetId, ContextLayer.HISTORY, new HashMap<>());
            log.info("[SkillFlowEngine] BACKWARD: cleared WORKING/HISTORY layers for target={}", targetId);

            // ★ 从历史上下文恢复目标活动的PROCESS/KNOWLEDGE层（只读层，不覆盖）
            // 这些层由流程定义决定，不需要清除
            // Restore from history — 只恢复流程级上下文（非活动级）
            contextLayerManager.restoreContext(instance.getInstanceId(), historyId, targetId);
            Map<String, Object> restoredWorking = contextLayerManager.readActivityLayer(instance.getInstanceId(), targetId, ContextLayer.WORKING);
            if (restoredWorking != null && !restoredWorking.isEmpty()) {
                // 保留当前重试计数等运行时变量，覆盖业务上下文
                for (Map.Entry<String, Object> entry : restoredWorking.entrySet()) {
                    if (!entry.getKey().startsWith("_retry_")) {
                        instance.getContext().put(entry.getKey(), entry.getValue());
                    }
                }
                log.info("[SkillFlowEngine] BACKWARD: restored context from history for target={}", targetId);
            }

            log.info("[SkillFlowEngine] BACKWARD: resetting target={} to PENDING, retry={}/{}",
                    targetId, currentRetry, edge.getMaxRetry());

            // 将目标活动加入队列重新执行
            activityQueue.addFirst(targetId); // 优先执行回退目标
        } else {
            log.warn("[SkillFlowEngine] BACKWARD target not found: {}", targetId);
        }
    }

    /**
     * 检查BACKWARD路由是否可以重试
     * 归档后不允许回退（对应bpm-web归档后routeBack被拒绝）
     *
     * <p>防护机制：</p>
     * <ul>
     *   <li>1. 归档后不允许回退</li>
     *   <li>2. 单条BACKWARD边的maxRetry限制</li>
     *   <li>3. ★ 全局BACKWARD次数限制（同一流程实例总BACKWARD不超过3次），防止跨活动循环</li>
     * </ul>
     */
    private boolean canRetry(ProcessInstance instance, Transition edge, String currentActivityId) {
        // ★ 归档后不允许回退
        if (instance.isArchived()) {
            log.info("[SkillFlowEngine] Cannot retry: process is archived, BACKWARD rejected for {}", currentActivityId);
            return false;
        }
        if (edge.getMaxRetry() <= 0) {
            return false; // maxRetry=0表示不重试
        }

        String retryKey = "_retry_" + edge.getTransitionId();
        int currentRetry = (int) instance.getContext().getOrDefault(retryKey, 0);
        if (currentRetry >= edge.getMaxRetry()) {
            return false;
        }

        // ★ 全局BACKWARD次数限制：从GuardConfig读取，默认3次
        int maxBackward = getGuardConfig(instance).getEffectiveMaxBackwardCount();
        int globalRetryCount = (int) instance.getContext().getOrDefault("_global_backward_count", 0);
        if (globalRetryCount >= maxBackward) {
            log.warn("[SkillFlowEngine] Cannot retry: global BACKWARD limit reached ({}/{}) for instance={}",
                    globalRetryCount, maxBackward, instance.getInstanceId());
            return false;
        }

        return true;
    }

    /**
     * 查找从指定活动出发的BACKWARD路由
     */
    private Transition findBackwardTransition(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
                .filter(t -> activityId.equals(t.getSourceId()) && t.getDirection() == Transition.Direction.BACKWARD)
                .findFirst()
                .orElse(null);
    }

    // ===== 三级守卫体系 =====

    /**
     * ★ 流程级守卫检查 — LLM轮次计数 + Token累计守卫
     *
     * <p>每次活动执行前递增_llm_round_count，检查：</p>
     * <ul>
     *   <li>llmRoundWarnAt: 发出警告SSE事件</li>
     *   <li>maxLlmRounds(默认100): 暂停流程，用户选择继续或终止</li>
     *   <li>tokenWarnAt: 发出Token警告</li>
     *   <li>maxTotalTokens: 暂停流程</li>
     * </ul>
     */
    private boolean checkProcessGuard(ProcessInstance instance, ProcessDefinition definition, String activityId) {
        return guardService.checkProcessGuard(instance, definition, activityId);
    }

    /**
     * ★ 活动级守卫检查 — 活动LLM循环守卫(默认3次)
     *
     * <p>同一活动内LLM调用次数超过maxLlmLoopCount时暂停。</p>
     */
    private boolean checkActivityGuard(ProcessInstance instance, ActivityDefinition actDef, String activityId) {
        ActivityInstance actInstance = findActivityInstance(instance, activityId);
        return guardService.checkActivityGuard(instance, actDef, activityId, actInstance);
    }

    /**
     * ★ 获取流程的GuardConfig — 从流程定义中读取，兼容旧流程
     */
    private GuardConfig getGuardConfig(ProcessInstance instance) {
        ProcessDefinition def = definitions.get(instance.getDefinitionId());
        return guardService.getGuardConfig(def);
    }

    /**
     * ★ 记录LLM调用Token消耗 — 由FC-Loop调用后回调
     */
    public void recordTokenUsage(String processInstanceId, int promptTokens, int completionTokens) {
        ProcessInstance instance = instances.get(processInstanceId);
        if (instance == null) return;

        int totalUsed = (int) instance.getContext().getOrDefault("_total_tokens_used", 0);
        totalUsed += promptTokens + completionTokens;
        instance.getContext().put("_total_tokens_used", totalUsed);

        // 记录到活动实例
        String activityId = instance.getCurrentActivityId();
        if (activityId != null) {
            ActivityInstance actInstance = findActivityInstance(instance, activityId);
            if (actInstance != null) {
                if (actInstance.getExtensions() == null) {
                    actInstance.setExtensions(new java.util.HashMap<>());
                }
                int actTokens = (int) actInstance.getExtensions().getOrDefault("_activity_tokens_used", 0);
                actTokens += promptTokens + completionTokens;
                actInstance.getExtensions().put("_activity_tokens_used", actTokens);
                // ★★★ P0-3修复(2026-07-29): 同时写入 _llm_prompt_tokens 和 _llm_completion_tokens
                // 根因: ExecutionSummaryWriter 和 getTokenUsageStats 读取这两个字段，
                // 但 recordTokenUsage 从未写入，导致统计中 Token: 0。
                int existingPrompt = (int) actInstance.getExtensions().getOrDefault("_llm_prompt_tokens", 0);
                int existingCompletion = (int) actInstance.getExtensions().getOrDefault("_llm_completion_tokens", 0);
                actInstance.getExtensions().put("_llm_prompt_tokens", existingPrompt + promptTokens);
                actInstance.getExtensions().put("_llm_completion_tokens", existingCompletion + completionTokens);
            }
        }
    }

    /**
     * ★ 获取流程实例的 Token 使用统计 — 供 StudioChatController 构建 SSE metadata.tokenUsage。
     *
     * <p>聚合所有活动实例 extensions 中的 _llm_prompt_tokens / _llm_completion_tokens，
     * 以及流程上下文中的 _total_tokens_used。</p>
     *
     * @param processInstanceId 流程实例 ID
     * @return Map 含 promptTokens / completionTokens / totalTokens 三个 key
     */
    public Map<String, Object> getTokenUsageStats(String processInstanceId) {
        Map<String, Object> stats = new java.util.HashMap<>();
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;

        ProcessInstance instance = instances.get(processInstanceId);
        if (instance != null) {
            // 1. 从流程上下文获取累计总 token
            totalTokens = (int) instance.getContext().getOrDefault("_total_tokens_used", 0);

            // 2. 聚合所有活动实例的 prompt/completion token
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                if (lane == null || lane.getActivities() == null) continue;
                for (ActivityInstance actInst : lane.getActivities()) {
                    if (actInst == null || actInst.getExtensions() == null) continue;
                    Object p = actInst.getExtensions().get("_llm_prompt_tokens");
                    Object c = actInst.getExtensions().get("_llm_completion_tokens");
                    if (p instanceof Number) promptTokens += ((Number) p).intValue();
                    if (c instanceof Number) completionTokens += ((Number) c).intValue();
                }
            }
        }

        stats.put("promptTokens", promptTokens);
        stats.put("completionTokens", completionTokens);
        stats.put("totalTokens", totalTokens);
        return stats;
    }

    /**
     * ★ 发出守卫事件 — 通过ContextEventBus通知前端
     */
    public void emitGuardEvent(ProcessInstance instance, String eventType, String message) {
        sseEventEmitter.emitGuardEvent(instance, eventType, message);
    }

    /**
     * 评估Transition条件 - 本地运算（对齐CtBPMCacheManager.getNextRoutes设计）
     * ★ 阶段2重构(2026-07-25): 委托给 {@link net.ooder.scene.flow.internal.ConditionEvaluator#evaluate}
     */
    private boolean evaluateCondition(Transition edge, Map<String, Object> context) {
        return conditionEvaluator.evaluate(edge, context);
    }

    /**
     * ★ T04: 带源活动定义的条件评估 — 支持 CRUD_ATTACHMENT_TEMPLATE 编排模式路由
     * ★ 阶段2重构(2026-07-25): 委托给 {@link net.ooder.scene.flow.internal.ConditionEvaluator#evaluate(Transition, ActivityDefinition, Map)}
     */
    private boolean evaluateCondition(Transition edge, ActivityDefinition sourceActDef,
                                      Map<String, Object> context) {
        return conditionEvaluator.evaluate(edge, sourceActDef, context);
    }

    /**
     * 获取所有 sourceId=currentActivity 的出边，按priority排序
     */
    private List<Transition> getOutgoingTransitions(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
                .filter(t -> activityId.equals(t.getSourceId()))
                .sorted(Comparator.comparingInt(Transition::getPriority))
                .collect(Collectors.toList());
    }

    /**
     * 获取所有 targetId=currentActivity 的入边
     */
    private List<Transition> getIncomingTransitions(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
                .filter(t -> activityId.equals(t.getTargetId()))
                .collect(Collectors.toList());
    }

    /**
     * 执行单个活动 — ★ v3.1 按ActivityType分派执行策略
     *
     * <p>节点类型执行策略：</p>
     * <ul>
     *   <li>TASK: 直接调用ActivityExecutor执行技能（taskMode=SCENE_GROUP时使用SceneGroupExecutionEngine），完成后主动routeToNext</li>
     *   <li>LLM_AGENT: 暂停流程等待LLM交互（由ChatScene驱动FC-Loop），LLM结束后调用resumeActivity</li>
     *   <li>HUMAN: 暂停流程等待人工交互，前端确认后调用resumeActivity</li>
     *   <li>SUBPROCESS: 启动子流程，等待子流程完成后routeToNext</li>
     *   <li>END: 直接归档流程</li>
     * </ul>
     */
    public void executeActivity(ProcessInstance instance, ActivityInstance actInstance,
                                ActivityDefinition actDef) {
        // ★ 阶段6重构(2026-07-25): 委托给 ActivityDispatcher.executeActivity（原 ~150 行方法体含 try/catch/finally +
        //   switch(nodeType) 派发 + writeExecutionSummary + RouteToEngine 路由解析 已完整迁出至 ActivityDispatcher）
        activityDispatcher.executeActivity(instance, actInstance, actDef);
    }

    /**
     * ★ 处理路由结果 — 根据RouteAction类型决定后续行为
     *
     * <p>5种路由动作：</p>
     * <ul>
     *   <li>AUTO_ADVANCE: TASK完成 → 自动推进到nextActivity</li>
     *   <li>LLM_DISPATCH: LLM指定 → 推进到LLM指定的活动</li>
     *   <li>HUMAN_CHOICE: 人工选择 → 暂停等待用户选择</li>
     *   <li>EVENT_WAIT: 事件等待 → 暂停等待外部事件</li>
     *   <li>TASK_COMPLETE: HUMAN完成 → 获取规则推进</li>
     *   <li>ARCHIVE: 到达END → 归档流程</li>
     * </ul>
     */
    public void handleRouteResult(ProcessInstance instance, ActivityDefinition actDef,
                                  ActivityInstance actInstance, ActivityRouteResult routeResult) {
        // ★ 阶段6重构(2026-07-25): 委托给 RoutingService.handleRouteResult（原 ~175 行方法体含
        //   11 种 RouteAction case 处理：AUTO_ADVANCE/LLM_DISPATCH/HUMAN_CHOICE/EVENT_WAIT/ARCHIVE/
        //   NO_MATCH/SPECIAL_SEND/DELEGATED/RETURNED/WITHDRAWN/PARALLEL_TRIGGER 已完整迁出至 RoutingService）
        routingService.handleRouteResult(instance, actDef, actInstance, routeResult);
    }

    /**
     * ★ 发射HUMAN_CONFIRM_REQUIRED事件 — 供SSE桥接转发human_confirm
     * ★ 阶段3重构(2026-07-25): 委托给 {@link net.ooder.scene.flow.internal.SseEventEmitter#emitHumanConfirmRequiredEvent}
     * copyIfPresent / resolveHumanModeUiType 辅助方法已一并迁出。
     */
    public void emitHumanConfirmRequiredEvent(ProcessInstance instance, ActivityInstance actInstance,
                                              ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode) {
        sseEventEmitter.emitHumanConfirmRequiredEvent(instance, actInstance, actDef, humanMode);
    }

    /**
     * ★★★ HUMAN自动放行事件 (2026-07-29) — 委托给 {@link SseEventEmitter#emitHumanAutoPassedEvent}
     * 当config.autoPass=true时，HUMAN节点不暂停流程，直接发射此事件。
     */
    public void emitHumanAutoPassedEvent(ProcessInstance instance, ActivityInstance actInstance,
                                         ActivityDefinition actDef, ActivityDefinition.HumanMode humanMode) {
        sseEventEmitter.emitHumanAutoPassedEvent(instance, actInstance, actDef, humanMode);
    }

    /**
     * ★★★ A-2 修复 (2026-07-23): 检查实例是否存在分裂
     *
     * <p>分裂定义：除指定活动外，还有其他 RUNNING/PAUSED/EVENT_WAITING/WAITING_MERGE 活动实例。
     * 用于 SUBPROCESS 完成时判断是否需要等待汇聚。</p>
     *
     * @param instance          流程实例
     * @param excludeActivityId 排除的活动ID（通常是刚完成的SUBPROCESS活动）
     * @return true=存在分裂（有其他活跃活动）
     */
    private boolean hasSplit(ProcessInstance instance, String excludeActivityId) {
        int activeCount = 0;
        for (net.ooder.scene.flow.instance.SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai.getActivityId().equals(excludeActivityId)) continue;
                ActivityStatus st = ai.getStatus();
                if (st == ActivityStatus.RUNNING
                        || st == ActivityStatus.PAUSED
                        || st == ActivityStatus.EVENT_WAITING
                        || st == ActivityStatus.WAITING_MERGE) {
                    activeCount++;
                }
            }
        }
        return activeCount > 0;
    }

    /**
     * ★★★ A-2 修复 (2026-07-23): 检查并合并分裂 — 分裂分支完成时恢复 SUSPENDED 活动
     *
     * <p>在活动完成（COMPLETED/EVENT_WAITING）后调用，检查是否有 SUSPENDED 活动可恢复。
     * 当所有分裂分支都完成时（hasSplit=false），将 SUSPENDED 活动恢复为 COMPLETED 并触发路由。</p>
     *
     * @param instance            流程实例
     * @param completedActivityId 刚完成的活动ID（触发合并检查）
     */
    private void checkAndMergeSplit(ProcessInstance instance, String completedActivityId) {
        for (net.ooder.scene.flow.instance.SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            for (ActivityInstance ai : lane.getActivities()) {
                if (ai.getStatus() == ActivityStatus.SUSPENDED) {
                    String suspendedActId = ai.getActivityId();
                    if (!hasSplit(instance, suspendedActId)) {
                        ai.setStatus(ActivityStatus.COMPLETED);
                        instance.getContext().remove("_splitPending_" + suspendedActId);
                        log.info("[SkillFlowEngine] ★ Split merged: activity={} resumed to COMPLETED (triggered by {})",
                                suspendedActId, completedActivityId);
                        ActivityDefinition suspendedDef = definitions.get(instance.getDefinitionId())
                                .findActivity(suspendedActId).orElse(null);
                        if (suspendedDef != null) {
                            ProcessDefinition def = definitions.get(instance.getDefinitionId());
                            ActivityRouteResult routeResult = routeToEngine.resolveRoute(instance, def, suspendedDef, ai);
                            handleRouteResult(instance, suspendedDef, ai, routeResult);
                        }
                    }
                }
            }
        }
    }

    /**
     * ★★★ AGENT_EVENT自活激活 — 事件触发后创建一级图层ActivityInstance
     *
     * <p>由AgentEventBridge.handleEventForSubscription()在事件匹配后调用。
     * 创建与主流程平级的全新ActivityInstance，后续工具调用/产出物
     * 安全渲染到该activityInstId下。</p>
     *
     * @param instance   流程实例
     * @param activityId 触发事件的AGENT_EVENT活动ID
     * @param eventData  事件数据
     * @return 新创建的一级图层ActivityInstance
     */
    public ActivityInstance activateEventBranch(ProcessInstance instance, String activityId,
                                                Map<String, Object> eventData) {
        // ★ 阶段5重构(2026-07-25): 委托给 ResumeService.activateEventBranch
        return resumeService.activateEventBranch(instance, activityId, eventData);
    }

    /**
     * ★ 恢复暂停的活动 — 外部事件（用户消息/人工确认/子流程完成）触发
     *
     * <p>恢复流程：</p>
     * <ol>
     *   <li>将外部输入合并到流程上下文</li>
     *   <li>完成当前活动（COMPLETED）</li>
     *   <li>沿路由推进到下一个活动</li>
     * </ol>
     *
     * @param instanceId  流程实例ID
     * @param resumeInput 恢复时的输入数据（如LLM输出、人工确认结果等）
     * @return true=恢复成功并已推进到下一活动
     */
    public boolean resumeActivity(String instanceId, Map<String, Object> resumeInput) {
        // ★ 阶段5重构(2026-07-25): 委托给 ResumeService.resumeActivity
        return resumeService.resumeActivity(instanceId, resumeInput);
    }

    /**
     * ★★★ 闭环修复(2026-07-31): 安全完成活动 — 推送 completed 事件 + 阶段推进检测, 但不推进流程
     *
     * <p>使用场景: 当 ChatScene 检测到子流程(如 designerfirst)替代父流程的当前活动时,
     * 父流程的 LLM_AGENT 活动永久 PAUSED, 导致前端无法收到 completed 事件、
     * PhaseManager 无法检测阶段推进。</p>
     *
     * <p>此方法:</p>
     * <ol>
     *   <li>将活动状态设为 COMPLETED</li>
     *   <li>触发 fireActivityCompleted → SseEventPushListener 推送 flow_step(completed) 事件</li>
     *   <li>调用 phaseManager.onActivityCompleted → 检测阶段推进</li>
     *   <li>不调用 routeToNext/continueExecution — 不推进到下一活动</li>
     * </ol>
     *
     * @param instanceId 流程实例ID
     * @param activityId 要完成的活动ID (null 则取当前活动)
     * @param summary    完成摘要
     * @return true=完成事件已推送
     */
    public boolean completeActivitySafely(String instanceId, String activityId, String summary) {
        ProcessInstance instance = getProcessInstance(instanceId);
        if (instance == null) {
            log.warn("[SkillFlowEngine] completeActivitySafely: instance not found: {}", instanceId);
            return false;
        }
        ProcessDefinition definition = getDefinition(instance.getDefinitionId());
        if (definition == null) {
            log.warn("[SkillFlowEngine] completeActivitySafely: definition not found: {}", instance.getDefinitionId());
            return false;
        }
        // 确定目标活动ID — 优先使用传入的 activityId, 否则搜索 PAUSED 活动
        // ★ 不使用 getActiveActivityId(): 跨线程时 currentActivityId 可能有可见性问题,
        // 且 getActiveActivityId 可能返回已 COMPLETED 的旧活动 (如 sf_understand)
        String targetActivityId = activityId;
        if (targetActivityId == null || targetActivityId.isEmpty()) {
            // 遍历泳道查找 PAUSED 状态的活动 (与 ResumeService B-5 兜底逻辑一致)
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                for (ActivityInstance ai : lane.getActivities()) {
                    if (ai.getStatus() == ActivityStatus.PAUSED) {
                        targetActivityId = ai.getActivityId();
                        break;
                    }
                }
                if (targetActivityId != null) break;
            }
            // 兜底: 若无 PAUSED 活动, 回退到 currentActivityId
            if (targetActivityId == null) {
                targetActivityId = instance.getCurrentActivityId();
            }
        }
        if (targetActivityId == null) {
            log.warn("[SkillFlowEngine] completeActivitySafely: no current activity: instId={}", instanceId);
            return false;
        }
        ActivityInstance actInstance = findActivityInstance(instance, targetActivityId);
        if (actInstance == null) {
            log.warn("[SkillFlowEngine] completeActivitySafely: activity instance not found: instId={}, activity={}",
                    instanceId, targetActivityId);
            return false;
        }
        ActivityDefinition actDef = definition.findActivity(targetActivityId).orElse(null);
        if (actDef == null) {
            log.warn("[SkillFlowEngine] completeActivitySafely: activity definition not found: {}", targetActivityId);
            return false;
        }
        // 仅对 PAUSED 状态的活动执行安全完成 (已 COMPLETED 的不重复处理)
        if (actInstance.getStatus() != ActivityStatus.PAUSED) {
            log.info("[SkillFlowEngine] completeActivitySafely: activity not PAUSED (status={}), skip: instId={}, activity={}",
                    actInstance.getStatus(), instanceId, targetActivityId);
            return false;
        }
        // 1. 设置活动状态为 COMPLETED
        actInstance.setStatus(ActivityStatus.COMPLETED);
        actInstance.setEndTime(System.currentTimeMillis());
        String completionSummary = summary != null ? summary
                : "活动 " + actDef.getDisplayName() + " 已被子流程替代完成";
        log.info("[SkillFlowEngine] ★ completeActivitySafely: instId={}, activity={}, summary={}",
                instanceId, targetActivityId, completionSummary);
        // 2. 触发 fireActivityCompleted → SseEventPushListener 推送 flow_step(completed) 事件
        try {
            eventPublisher.fireActivityCompleted(instance, actInstance, actDef, definition);
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] completeActivitySafely: fireActivityCompleted failed: {}", e.getMessage());
        }
        // 3. 调用 phaseManager.onActivityCompleted → 检测阶段推进
        if (phaseManager != null && definition.hasPhases()) {
            try {
                boolean advanced = phaseManager.onActivityCompleted(instance, actDef, definition);
                if (advanced) {
                    log.info("[SkillFlowEngine] ★ completeActivitySafely: 阶段已推进: instId={}, activity={}",
                            instanceId, targetActivityId);
                }
            } catch (Exception pce) {
                log.warn("[SkillFlowEngine] completeActivitySafely: phaseManager.onActivityCompleted failed: {}",
                        pce.getMessage());
            }
        }
        // 4. 不调用 routeToNext/continueExecution — 保持流程实例 PAUSED 状态
        return true;
    }

    /**
     * 继续执行流程中的后续活动（从给定的活动队列开始）
     */
    public void continueExecution(ProcessInstance instance, ProcessDefinition definition,
                                  Deque<String> activityQueue) {
        Map<String, Integer> arrivedInEdges = new HashMap<>();

        while (!activityQueue.isEmpty()) {
            // ★ B1修复(2026-09-13): FAILED 也须停止执行（与 executeProcess 主循环对齐）
            if (instance.getStatus() == ProcessStatus.PAUSED
                    || instance.getStatus() == ProcessStatus.CANCELLED
                    || instance.getStatus() == ProcessStatus.FAILED) {
                return;
            }

            String currentActivityId = activityQueue.poll();
            ActivityDefinition actDef = definition.findActivity(currentActivityId).orElse(null);
            if (actDef == null) {
                log.warn("[SkillFlowEngine] Activity definition not found: {}", currentActivityId);
                continue;
            }

            ActivityInstance actInstance = findActivityInstance(instance, currentActivityId);
            if (actInstance == null) {
                log.warn("[SkillFlowEngine] Activity instance not found: {}", currentActivityId);
                continue;
            }

            // AND_JOIN检查
            if (actDef.getJoinMode() == JoinMode.AND_JOIN) {
                List<Transition> inEdges = getIncomingTransitions(definition, currentActivityId);
                // ★★★ 2026-09-26（AND_JOIN 误挂起根因 · 业务报表链路最后一道拦路虎）：
                //   到达计数必须按**不同来源活动**去重，不能用入边条数。
                //   实测（inst=227405fc 等）：`bs_convert_merge` 声明 joinMode=AND_JOIN，却有 **2 条入边且
                //   sourceId 相同**（`t_validate_to_merge` 条件 validationPassed==true，与
                //   `bs_validate_default_1` 空条件兜底，均来自 `bs_validate`）；XOR 只会走其中一条
                //   ⇒ arrived=1 < inEdges.size()=2 ⇒ 命中本分支 `continue`，**把该活动从队列里丢弃、永不执行**；
                //   随后队列耗尽被误判 COMPLETED（假完工）。这正是"路由已命中 bs_convert_merge 8 次却
                //   从未出现 Executing activity: bs_convert_merge"的原因。
                //   语义订正：AND_JOIN 等的是"每条**来源分支**各到达一次"，同一来源的多条边只计 1 次。
                long requiredBranches = inEdges.stream()
                        .map(Transition::getSourceId)
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .count();
                if (requiredBranches <= 0) requiredBranches = inEdges.size();
                int arrived = arrivedInEdges.getOrDefault(currentActivityId, 0) + 1;
                arrivedInEdges.put(currentActivityId, arrived);
                if (arrived < requiredBranches) {
                    log.info("[SkillFlowEngine] AND_JOIN 等待其它来源分支: activity={}, arrived={}, requiredBranches={}",
                        currentActivityId, arrived, requiredBranches);
                    continue;
                }
                String[] sourceActIds = inEdges.stream()
                        .map(Transition::getSourceId)
                        .distinct()
                        .toArray(String[]::new);
                contextLayerManager.mergeContexts(instance.getInstanceId(), sourceActIds, currentActivityId);
            }

            // ★ 新模型：如果活动已被RouteToEngine处理（_lastRouteAction存在），跳过旧routeToNext
            String lastRouteAction = (String) instance.getContext().get("_lastRouteAction");
            boolean routeHandledByEngine = lastRouteAction != null;

            if (actInstance.getStatus() == ActivityStatus.COMPLETED
                    || actInstance.getStatus() == ActivityStatus.SKIPPED) {
                if (routeHandledByEngine) {
                    // RouteToEngine已处理路由，清除标记并跳过旧逻辑
                    instance.getContext().remove("_lastRouteAction");
                    if ("ARCHIVE".equals(lastRouteAction)) return;
                    if (instance.getStatus() == ProcessStatus.PAUSED) return;
                    continue;
                }
                boolean archived = routeToNext(instance, definition, actDef, actInstance, activityQueue);
                if (archived) return;
                continue;
            }

            if (actDef.isEndNode()) {
                archiveProcess(instance);
                return;
            }

            // ★ 2026-09-08 接线: 追加流程定义声明式知识绑定（knowledgeBindings）
            knowledgeFlywheel.injectKnowledgeToContext(instance.getInstanceId(), currentActivityId, null,
                    definition.getKnowledgeBindings());
            executeActivity(instance, actInstance, actDef);
            // ★★★ P0 根因修复 (2026-07-23): 仅在实例未因递归调用而 PAUSED 时更新 currentActivityId
            // 根因: executeActivity 内部递归 continueExecution(AUTO_ADVANCE) 已将 currentActivityId
            // 设为 HUMAN PAUSED 活动（如 human_intent_confirm），外层循环此处会覆盖回原活动（如 sf_understand），
            // 导致后续 resumeActivity 进入 B-5 兜底路径误恢复 HUMAN 活动
            if (instance.getStatus() != ProcessStatus.PAUSED) {
                instance.setCurrentActivityId(currentActivityId);
            }

            if (actInstance.getStatus() == ActivityStatus.COMPLETED) {
                // ★ W1-2 接线（2026-09-07，spec 第十节）：写回层由 config.contextWriteLayer 决定（默认WORKING，存量零影响）
                contextLayerManager.writeActivityLayer(instance.getInstanceId(), currentActivityId,
                    resolveActivityWriteLayer(actDef), instance.getContext());
                remoteDelegator.delegateVfsSave(instance, currentActivityId, instance.getContext());
                contextCompressor.compressActivityContext(instance.getInstanceId(), currentActivityId, instance.getContext());
                knowledgeFlywheel.extractKnowledgeFromOutput(instance.getInstanceId(), currentActivityId, instance.getContext());
            }

            instance.saveCheckpoint();

            // PAUSED = LLM_AGENT/HUMAN/AGENT_EVENT节点暂停，不再继续
            if (actInstance.getStatus() == ActivityStatus.PAUSED) {
                // ★★★ 2026-09-26（用户确认"在途"竞态 · 业务报表卡死第二根因）：
                //   本活动正处于 /confirm 的恢复处理窗口（ResumeService 置入
                //   `_humanResumeInFlight=<活动ID>@<ts>`，实测恢复段约 2s：30.972 → 33.062）。
                //   此窗口内**并发**的本方法会按"活动仍是 PAUSED"把整个实例置 PAUSED
                //   （本地实例 取证：`Process paused at async node: activity=…bs_intent_disambiguate`，无 type= 字段即本分支），
                //   从而**覆盖紧随其后的 XOR 路由推进** → 目标活动 bs_parse 永不派发，流程永久停在歧义门。
                //   口径：确认在途时不置 PAUSED、不落暂停快照，直接交出控制权给恢复线程（由其路由+continueExecution 推进）。
                //   TTL 20s 自清，不依赖清理路径，避免标记残留导致后续异步节点永不暂停。
                Object inFlight = instance.getContext() != null
                    ? instance.getContext().get("_humanResumeInFlight") : null;
                boolean resumeInFlight = false;
                if (inFlight != null) {
                    String s = String.valueOf(inFlight);
                    int at = s.lastIndexOf('@');
                    if (at > 0 && currentActivityId != null && currentActivityId.equals(s.substring(0, at))) {
                        try {
                            resumeInFlight = (System.currentTimeMillis() - Long.parseLong(s.substring(at + 1))) < 20_000L;
                        } catch (NumberFormatException ignore) {
                            resumeInFlight = false;
                        }
                    }
                }
                if (resumeInFlight) {
                    log.info("[SkillFlowEngine] 用户确认在途(恢复窗口内) → 不按 async 节点暂停, 交由恢复路径推进: activity={}",
                        currentActivityId);
                    return;
                }
                instance.setStatus(ProcessStatus.PAUSED);
                // ★ B5 修复(2026-09-13, #17)：快照必须**在状态落定为 PAUSED 之后**才落盘。
                //   此前统一在暂停分支之前落盘，导致持久化快照里 status 恒为 RUNNING（过期状态），
                //   再水化出来的实例状态与事实不符（虽仍可恢复，但语义错误、审计误导）。
                saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_PAUSE);
                log.info("[SkillFlowEngine] Process paused at async node: activity={}", currentActivityId);
                return;
            }

            // ★ B5(2026-09-13): 非暂停路径（继续推进/失败）每步活动后落盘实例快照 ——
            //   中断（崩溃/被 kill）时，持久化快照即为唯一可再水化的恢复源（此前只有内存检查点）
            saveInstanceSnapshot(instance, ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED);

            if (actInstance.getStatus() == ActivityStatus.FAILED) {
                NoMatchPolicy policy = actDef.getNoMatchPolicy();
                if (policy == null) policy = NoMatchPolicy.SKIP;

                switch (policy) {
                    case FAIL:
                        instance.setStatus(ProcessStatus.FAILED);
                        instance.setLastError("Activity " + currentActivityId + " failed with FAIL policy");
                        return;
                    case SKIP:
                        actInstance.setStatus(ActivityStatus.SKIPPED);
                        // ★★★ Loop修复: SKIPPED活动也写入HISTORY层，避免taskSummary遗漏步骤
                        writeExecutionSummary(instance, actInstance, actDef, "SKIPPED",
                                "活动 " + actDef.getDisplayName() + " 被跳过 (SKIP策略)");
                        break;
                    case RETRY_LAST:
                        Transition backwardTransition = findBackwardTransition(definition, currentActivityId);
                        if (backwardTransition != null && canRetry(instance, backwardTransition, currentActivityId)) {
                            handleBackwardTransition(instance, backwardTransition, activityQueue);
                        } else {
                            // ★★★ Phase B-3: RETRY_LAST 无法重试 (loop>3 耗尽) → 检查 ESCALATE_HUMAN
                            if (checkLoopEscalation(instance, actDef, backwardTransition)) {
                                return; // 已升级到 HUMAN 例外介入, 流程已 PAUSED, 停止执行
                            }
                            actInstance.setStatus(ActivityStatus.SKIPPED);
                            // ★★★ Loop修复: RETRY_LAST无法重试时也写入HISTORY层
                            writeExecutionSummary(instance, actInstance, actDef, "SKIPPED",
                                    "活动 " + actDef.getDisplayName() + " 被跳过 (RETRY_LAST无法重试)");
                        }
                        break;
                    case WAIT:
                        actInstance.setStatus(ActivityStatus.PAUSED);
                        continue;
                    default:
                        break;
                }
            }

            // ★ 新模型：如果RouteToEngine已处理路由，跳过旧routeToNext
            String postRouteAction = (String) instance.getContext().get("_lastRouteAction");
            if (postRouteAction != null) {
                instance.getContext().remove("_lastRouteAction");
                if ("ARCHIVE".equals(postRouteAction)) return;
                if (instance.getStatus() == ProcessStatus.PAUSED) return;
                // RouteToEngine已处理，跳过旧routeToNext
                continue;
            }

            boolean archived = routeToNext(instance, definition, actDef, actInstance, activityQueue);
            if (!archived) {
                List<Transition> outEdges = getOutgoingTransitions(definition, currentActivityId);
                for (Transition trans : outEdges) {
                    String nextActId = trans.getTargetId();
                    remoteDelegator.delegateRouteToRemote(instance, currentActivityId, nextActId, instance.getContext());
                }
            }
            if (archived) return;
        }

        // 队列空了
        // ★ B1修复(2026-09-13): 不得用 COMPLETED 覆盖 FAILED/CANCELLED（与 executeProcess 主循环对齐）
        if (instance.getStatus() != ProcessStatus.ARCHIVED
                && instance.getStatus() != ProcessStatus.PAUSED
                && instance.getStatus() != ProcessStatus.FAILED
                && instance.getStatus() != ProcessStatus.CANCELLED) {
            // ★★★ 2026-09-26（假完工收口）：见 canMarkProcessCompleted 注释
            if (!canMarkProcessCompleted(instance, definition)) {
                log.warn("[SkillFlowEngine] ★ 队列耗尽但当前活动未完成 → 不判 COMPLETED, 保持 PAUSED 待驱动: instId={}, activity={}",
                    instance.getInstanceId(), instance.getCurrentActivityId());
                instance.setStatus(ProcessStatus.PAUSED);
            } else {
            instance.setStatus(ProcessStatus.COMPLETED);
            instance.setEndTime(System.currentTimeMillis());
            log.info("[SkillFlowEngine] Process completed: instanceId={}, duration={}ms",
                    instance.getInstanceId(), instance.getDuration());
            // ★ 2026-11-06（D-W21）：BPM 终态收口 —— 失败必须 ERROR，且不得从 continueExecution 抛出。
            try {
                remoteDelegator.delegateCompleteToRemote(instance);
            } catch (Exception e) {
                log.error("[SkillFlowEngine] ★ D-W21 远端completeProcessInst失败(本地已COMPLETED, BPM终态未收口): "
                        + "instanceId={}, err={}", instance.getInstanceId(), e.getMessage(), e);
            }
            }
        }
    }

    /**
     * ★★★ 2026-09-26：「队列耗尽」时判定是否**真的**可以判 COMPLETED（"假完工"收口）。
     *
     * <p>实测（本地实例 业务报表稳定性验证 5/5）：`bs_validate` 完成后驱动预算耗尽 → 队列空 →
     * 实例被置 COMPLETED，而 `bs_convert_merge`/`bs_finance_audit`/`bs_human_confirm`/`bs_report`
     * 仍为 PENDING ⇒ 前端显示"已完工"，链路其实未跑完（与审计 G5/B1 的"失败静默"同类，方向相反）。</p>
     *
     * <p>口径：仅当"当前活动已完成/已跳过，或已是 END 节点，或无当前活动"才允许判 COMPLETED；
     * 否则视为**待外部驱动**，保持 PAUSED 并 WARN 留痕，绝不冒充完工。</p>
     *
     * @return true = 允许判 COMPLETED
     */
    private boolean canMarkProcessCompleted(ProcessInstance instance, ProcessDefinition definition) {
        try {
            if (instance == null || definition == null) return true;
            String curId = instance.getCurrentActivityId();
            if (curId == null || curId.isEmpty()) return true;
            ActivityDefinition curDef = definition.findActivity(curId).orElse(null);
            if (curDef == null) return true;
            if (curDef.isEndNode()) return true;
            ActivityInstance curInst = findActivityInstance(instance, curId);
            // ★ 判据一：当前活动本身必须已终态（未完成 → 明显不该判完成）
            if (curInst != null && curInst.getStatus() != ActivityStatus.COMPLETED
                    && curInst.getStatus() != ActivityStatus.SKIPPED) {
                return false;
            }
            // ★★★ 判据二（2026-09-26 补，实测命中形态）：当前活动虽已 COMPLETED，但**泳道里仍有
            //   PENDING 活动** ⇒ 说明路由未走到后续节点（如 bs_validate 完成后
            //   bs_convert_merge/…/bs_report 全为 PENDING），此时判 COMPLETED 即"假完工"。
            //   现口径：只要还有未派发的后续活动，就不得判完成（保持 PAUSED 待驱动/待排障）。
            if (instance.getSwimLaneInstances() != null) {
                for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                    if (lane == null || lane.getActivities() == null) continue;
                    for (ActivityInstance ai : lane.getActivities()) {
                        if (ai == null || ai.getActivityId() == null) continue;
                        if (ai.getActivityId().equals(curId)) continue;
                        if (ai.getStatus() == null || ai.getStatus() == ActivityStatus.PENDING) {
                            return false;
                        }
                    }
                }
            }
            return true;
        } catch (Exception e) {
            return true;   // 判定异常时保持原语义，不改变既有行为
        }
    }

    /**
     * 将暂停的活动信息写入VFS，供ChatScene读取
     */
    private void writeActivityPauseContext(ProcessInstance instance, ActivityDefinition actDef, String activityType) {
        try {
            String instId = instance.getInstanceId();
            Map<String, Object> pauseInfo = new LinkedHashMap<>();
            pauseInfo.put("activityId", actDef.getActivityId());
            pauseInfo.put("activityType", activityType);
            pauseInfo.put("displayName", actDef.getDisplayName());
            pauseInfo.put("description", actDef.getDescription());
            pauseInfo.put("skillId", actDef.getSkillId());
            pauseInfo.put("llmPluginRef", actDef.getLlmPluginRef());
            pauseInfo.put("capabilityRefs", actDef.getCapabilityRefs());
            pauseInfo.put("humanConfirmRequired", actDef.isHumanConfirmRequired());
            pauseInfo.put("config", actDef.getConfig());
            pauseInfo.put("requiredInputs", actDef.getRequiredInputs());
            pauseInfo.put("producedOutputs", actDef.getProducedOutputs());

            // ★ 通过VfsFolder写入当前活动上下文
            VfsFolder knowledgeFolder = instance.getKnowledgeFolder();
            String json = com.alibaba.fastjson2.JSON.toJSONString(pauseInfo);
            vfsManager.writeFileString(knowledgeFolder, "flow/current-activity.json", json);

            log.info("[SkillFlowEngine] Activity pause context written to VFS: inst={}, activity={}", instId, actDef.getActivityId());
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] Failed to write activity pause context: {}", e.getMessage());
        }
    }

    // ===== 技能执行摘要 & 本地任务总结 =====

    /**
     * ★ 读取活动历史数据 — 从HISTORY层读取SkillExecutionSummary
     *
     * <p>供REST端点查询活动执行详情，包括状态、耗时、产出物、工具调用记录等。</p>
     *
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @return HISTORY层数据Map，包含SkillExecutionSummary的所有字段；无数据时返回null
     */
    public Map<String, Object> readActivityHistory(String processInstId, String activityId) {
        if (contextLayerManager == null) {
            log.warn("[SkillFlowEngine] ContextLayerManager not available, cannot read activity history");
            return null;
        }
        try {
            Map<String, Object> histData = contextLayerManager.readActivityLayer(processInstId, activityId, ContextLayer.HISTORY);
            if (histData != null && !histData.isEmpty()) {
                // 追加 historyVfsPath 便于前端定位VFS文件
                String vfsPath = contextLayerManager.getVfsManager().getActivityHistoryPath(processInstId, activityId);
                histData.put("historyVfsPath", vfsPath);
            }
            return histData;
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] Failed to read activity history: inst={}, activity={}, error={}",
                    processInstId, activityId, e.getMessage());
            return null;
        }
    }

    /**
     * ★ 写入技能执行摘要到HISTORY层
     * ★ 阶段4重构(2026-07-25): 委托给 {@link net.ooder.scene.flow.internal.ExecutionSummaryWriter#writeExecutionSummary}
     * collectKnowledgeCalls / addKnowledgeCallRecord 辅助方法已一并迁出。
     */
    public void writeExecutionSummary(ProcessInstance instance, ActivityInstance actInstance,
                                      ActivityDefinition actDef, String status, String summary) {
        executionSummaryWriter.writeExecutionSummary(instance, actInstance, actDef, status, summary);
    }

    /**
     * ★ 2026-11-15（收尾链优化）：快速骨架同步 + 全量摘要异步补全（见 ExecutionSummaryWriter）。
     */
    @Override
    public void writeExecutionSummaryAsync(ProcessInstance instance, ActivityInstance actInstance,
                                           ActivityDefinition actDef, String status, String summary) {
        executionSummaryWriter.writeExecutionSummaryFastAsync(instance, actInstance, actDef, status, summary);
    }

    /**
     * ★ 收集知识库调用记录 — 读取该活动相关的知识层(LAYER_OUTPUT/CONTEXT/FEEDBACK)
     *
     * <p>从活动级、流程级、泳道级知识中读取已注入的知识摘要，记录调用轨迹。</p>
     */
    private void collectKnowledgeCalls(SkillExecutionSummary execSummary, String processInstId, String activityId) {
        if (vfsManager == null) return;
        try {
            // 1. 活动级知识（output层，由extractKnowledgeFromOutput写入）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_ACTIVITY,
                    KnowledgeFlywheel.LAYER_OUTPUT, activityId);
            // 2. 活动级反馈知识（feedback层）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_ACTIVITY,
                    KnowledgeFlywheel.LAYER_FEEDBACK, activityId);
            // 3. 流程级知识（context层）
            addKnowledgeCallRecord(execSummary, processInstId, KnowledgeFlywheel.SCOPE_FLOW,
                    KnowledgeFlywheel.LAYER_CONTEXT, "");
        } catch (Exception e) {
            log.debug("[SkillFlowEngine] Failed to collect knowledge calls for {}: {}", activityId, e.getMessage());
        }
    }

    /**
     * 读取一个知识层的Map数据，转换为KnowledgeCallRecord
     */
    private void addKnowledgeCallRecord(SkillExecutionSummary execSummary, String processInstId,
                                        String scope, String layer, String scopeId) {
        try {
            Map<String, Object> kData = vfsManager.readKnowledge(processInstId, scope, scopeId, layer);
            if (kData == null || kData.isEmpty()) return;
            // 过滤内部元数据键
            List<String> keyNames = new ArrayList<>();
            for (Map.Entry<String, Object> e : kData.entrySet()) {
                if (e.getKey() == null || e.getKey().startsWith("_")) continue;
                keyNames.add(e.getKey());
            }
            if (keyNames.isEmpty()) return;
            String scopeLabel = scope + (scopeId != null && !scopeId.isEmpty() ? "/" + scopeId : "");
            String keysJoined = String.join(", ", keyNames);
            execSummary.getKnowledgeCalls().add(
                    new SkillExecutionSummary.KnowledgeCallRecord(scope, layer, scopeId, keyNames.size(), keysJoined));
            log.debug("[SkillFlowEngine] Knowledge call recorded: activity={}, scope={}, layer={}, keys={}",
                    scopeLabel, scope, layer, keyNames.size());
        } catch (Exception e) {
            log.debug("[SkillFlowEngine] Skip knowledge layer read: scope={}, layer={}, err={}",
                    scope, layer, e.getMessage());
        }
    }

    /**
     * ★ 2026-09-26：收集"已派发过"的活动ID（= 泳道里 ActivityInstance 状态非 PENDING）。
     *
     * <p>用途：{@link #generateLocalTaskSummary} 据此裁剪 HISTORY 读次数（未派发活动的 HISTORY
     * 必为空，读了也白读，却每次都付一次 VFS 往返）。</p>
     *
     * <p>语义依据：{@code createInstance} 会为定义中**全部**已启用活动预建 ActivityInstance 且
     * 置 {@code PENDING}，只有真正被派发执行时才改状态。返回空集合表示形态异常，调用方应回退全量遍历。</p>
     */
    private java.util.Set<String> collectExecutedActivityIds(ProcessInstance instance) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        if (instance == null || instance.getSwimLaneInstances() == null) return ids;
        try {
            for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
                if (lane == null || lane.getActivities() == null) continue;
                for (ActivityInstance ai : lane.getActivities()) {
                    if (ai == null || ai.getActivityId() == null) continue;
                    if (ai.getStatus() == null || ai.getStatus() == ActivityStatus.PENDING) continue;
                    ids.add(ai.getActivityId());
                }
            }
        } catch (Exception e) {
            log.debug("[SkillFlowEngine] collectExecutedActivityIds failed: {}", e.getMessage());
            return new java.util.HashSet<>();
        }
        return ids;
    }

    /**
     * ★ 本地生成taskSummary — 从HISTORY层读取所有SkillExecutionSummary
     *
     * <p>替代LLM生成taskSummary，完全基于结构化数据本地组装MD文本。</p>
     *
     * <p>★ 长期方案重构：MD结构包含 任务摘要/任务分析/LLM上下文/工具调用/知识库调用/产出物/执行步骤/资源消耗 共8段。
     * 仅在数据存在时渲染对应段落，避免空段落污染。</p>
     */
    public String generateLocalTaskSummary(ProcessInstance instance) {
        try {
            ProcessDefinition definition = definitions.get(instance.getDefinitionId());
            if (definition == null) return "流程定义未找到";

            List<SkillExecutionSummary> summaries = new ArrayList<>();
            int totalLlmCalls = 0;
            int totalTokensUsed = 0;
            int totalToolCalls = 0;
            int totalKnowledgeCalls = 0;
            List<SkillExecutionSummary.ArtifactInfo> allArtifacts = new ArrayList<>();
            StringBuilder taskAnalysisBuf = new StringBuilder();
            StringBuilder llmContextBuf = new StringBuilder();
            StringBuilder toolCallsBuf = new StringBuilder();
            StringBuilder knowledgeCallsBuf = new StringBuilder();

            // ★★★ 2026-09-26（启动/暂停提速）：只对**已派发过**的活动读 HISTORY。
            //   根因：本循环按定义遍历全部活动，逐个 `readActivitySummary`（= 一次 VFS 读，
            //   本地实例 实测 150~250ms/次）。业务报表共 11 个活动，首次暂停时只有 1 个执行过，
            //   却仍做满 11 次读 ⇒ 白付 ≈1.8s，且这段串在暂停汇总（flow_paused_summary）之前。
            //   未执行活动的 HISTORY 恒为空、本就由 `if (summary != null)` 丢弃 ⇒ 跳过不改变输出。
            //   判据：实例创建时为**全部**已启用活动预建 ActivityInstance（status=PENDING，
            //   见 createInstance），实际派发后才改状态 ⇒ `status != PENDING` 即"跑过"。
            //   兜底：集合为空（异常形态/老实例）时按原口径全量遍历，避免摘要变空。
            java.util.Set<String> executedIds = collectExecutedActivityIds(instance);
            boolean onlyExecuted = !executedIds.isEmpty();
            if (onlyExecuted) {
                log.info("[SkillFlowEngine-AUDIT.generateLocalTaskSummary] HISTORY 读裁剪: executed={}/{}"
                        + "（跳过未派发活动，省 VFS 读）",
                        executedIds.size(), definition.getAllActivities().size());
            }
            // 从所有活动的HISTORY层读取执行摘要
            for (ActivityDefinition actDef : definition.getAllActivities()) {
                if (onlyExecuted && !executedIds.contains(actDef.getActivityId())) {
                    continue;
                }
                try {
                    // ★★★ 重构(2026-08-09): 使用 readActivitySummary 替代 readActivityLayer + fromMap
                    SkillExecutionSummary summary = contextLayerManager.readActivitySummary(
                            instance.getInstanceId(), actDef.getActivityId());
                    // ★★★ Loop修复#21审计日志(2026-07-21): 戳入HISTORY层读取审计
                    int histDataSize = summary != null ? 1 : -1;
                    int histToolCallsSize = summary != null ? summary.getToolCalls().size() : 0;
                    int histArtifactsSize = summary != null ? summary.getArtifacts().size() : 0;
                    String histStatus = summary != null ? summary.getStatus() : "null";
                    int histLlmCalls = summary != null ? summary.getLlmCalls() : 0;
                    int histTokensUsed = summary != null ? summary.getTokensUsed() : 0;
                    log.info("[SkillFlowEngine-AUDIT.generateLocalTaskSummary] activity={} displayName={} | "
                                    + "HISTORY.size={} HISTORY.status={} HISTORY.toolCalls.size={} HISTORY.artifacts.size={} "
                                    + "HISTORY.llmCalls={} HISTORY.tokensUsed={}",
                            actDef.getActivityId(), actDef.getDisplayName(),
                            histDataSize, histStatus, histToolCallsSize, histArtifactsSize,
                            histLlmCalls, histTokensUsed);
                    if (summary != null) {
                        summaries.add(summary);
                        totalLlmCalls += summary.getLlmCalls();
                        totalTokensUsed += summary.getTokensUsed();
                        totalToolCalls += summary.getToolCalls().size();
                        totalKnowledgeCalls += summary.getKnowledgeCalls().size();
                        allArtifacts.addAll(summary.getArtifacts());

                        String actLabel = summary.getActivityRichDescription() != null && !summary.getActivityRichDescription().isEmpty()
                                ? summary.getActivityRichDescription()
                                : (summary.getActivityDisplayName() != null
                                ? summary.getActivityDisplayName() : summary.getActivityId());

                        // 任务分析聚合
                        if (summary.getTaskAnalysis() != null && !summary.getTaskAnalysis().isEmpty()) {
                            if (taskAnalysisBuf.length() > 0) taskAnalysisBuf.append("\n");
                            taskAnalysisBuf.append("**").append(actLabel).append(":** ")
                                    .append(summary.getTaskAnalysis()).append("\n");
                        }
                        // LLM上下文聚合
                        if (summary.getLlmContextSummary() != null && !summary.getLlmContextSummary().isEmpty()) {
                            if (llmContextBuf.length() > 0) llmContextBuf.append("\n");
                            llmContextBuf.append("**").append(actLabel).append(":** ")
                                    .append(summary.getLlmContextSummary()).append("\n");
                        }
                        // 工具调用聚合
                        if (!summary.getToolCalls().isEmpty()) {
                            toolCallsBuf.append("**").append(actLabel).append(":**\n");
                            for (SkillExecutionSummary.ToolCallRecord tc : summary.getToolCalls()) {
                                String icon = tc.isSuccess() ? "✅" : "❌";
                                toolCallsBuf.append("- ").append(icon).append(" `").append(tc.getToolName())
                                        .append("`");
                                if (tc.getDurationMs() > 0) {
                                    toolCallsBuf.append(" (").append(tc.getDurationMs()).append("ms)");
                                }
                                if (tc.getError() != null && !tc.getError().isEmpty()) {
                                    toolCallsBuf.append(" — ").append(tc.getError());
                                }
                                toolCallsBuf.append("\n");
                            }
                        }
                        // 知识库调用聚合
                        if (!summary.getKnowledgeCalls().isEmpty()) {
                            knowledgeCallsBuf.append("**").append(actLabel).append(":**\n");
                            for (SkillExecutionSummary.KnowledgeCallRecord kc : summary.getKnowledgeCalls()) {
                                String scopeLabel = kc.getScope() +
                                        (kc.getScopeId() != null && !kc.getScopeId().isEmpty()
                                                ? "/" + kc.getScopeId() : "");
                                knowledgeCallsBuf.append("- 📚 ").append(scopeLabel)
                                        .append(" [").append(kc.getLayer()).append("]")
                                        .append(" (").append(kc.getKeyCount()).append("条)");
                                if (kc.getKeyNames() != null && !kc.getKeyNames().isEmpty()) {
                                    knowledgeCallsBuf.append(" — ").append(kc.getKeyNames());
                                }
                                knowledgeCallsBuf.append("\n");
                            }
                        }
                    }
                } catch (Exception e) {
                    log.debug("[SkillFlowEngine] Skip activity summary: {}", actDef.getActivityId());
                }
            }

            // ★ 重构：长期方案MD结构 — 任务摘要 / 任务分析 / LLM上下文 / 工具调用 / 知识库调用 / 交付成果 / 资源消耗
            StringBuilder sb = new StringBuilder();

            // ★ A-05: 空摘要防御 — 当所有活动的HISTORY层为空时，生成默认摘要而非空字符串
            if (summaries.isEmpty()) {
                // ★ 2026-11-08（SSE 审计 E-1 / 顺带 4）：不把"没有记录"说成"流程执行完成"，
                //   也不留一个永远为 0 的装饰性资源数字。
                sb.append("## 本次执行记录\n\n");
                sb.append("⚠️ 没有可展示的执行摘要（活动执行摘要未写入存储层）\n\n");
                sb.append("### 活动列表\n\n");
                sb.append("| 活动 | 状态 | 耗时 |\n");
                sb.append("|------|------|------|\n");
                for (ActivityDefinition ad : definition.getAllActivities()) {
                    String displayName = ad.getDisplayName() != null ? ad.getDisplayName() : ad.getActivityId();
                    // 从 ProcessInstance 的活动实例获取运行时状态作为降级数据源
                    String actStatus = "—";
                    long actDuration = 0;
                    try {
                        ActivityInstance ai = instance.findActivityInstance(ad.getActivityId());
                        if (ai != null) {
                            actStatus = ai.getStatus() != null ? ai.getStatus().name() : "—";
                            if (ai.getEndTimeMillis() > 0 && ai.getStartTimeMillis() > 0) {
                                actDuration = ai.getEndTimeMillis() - ai.getStartTimeMillis();
                            }
                        }
                    } catch (Exception ignored) {
                    }
                    sb.append("| ").append(displayName).append(" | ").append(actStatus)
                            .append(" | ").append(actDuration > 0 ? (actDuration / 1000) + "s" : "—").append(" |\n");
                }
                sb.append("\n### 资源消耗\n");
                sb.append("- 未统计（缺少活动执行摘要，无法汇总 LLM 调用次数 / Token / 步骤数）\n");
                log.warn("[SkillFlowEngine-AUDIT.generateLocalTaskSummary] summaries为空，使用默认模板（processInstId={}）", instance.getInstanceId());
                return sb.toString();
            }

            // 0. 任务摘要（流程级，综合描述）
            sb.append("## 任务摘要\n\n");
            String flowTaskSummary = buildFlowLevelTaskSummary(instance, definition, summaries);
            sb.append(flowTaskSummary).append("\n\n");

            // 1. 任务分析（每活动的分析结论）
            if (taskAnalysisBuf.length() > 0) {
                sb.append("## 任务分析\n\n").append(taskAnalysisBuf).append("\n");
            }

            // 2. LLM 上下文情况
            if (llmContextBuf.length() > 0) {
                sb.append("## LLM 上下文情况\n\n").append(llmContextBuf).append("\n");
            }

            // 3. 工具调用情况（Skills/FC-Loop结果）
            if (toolCallsBuf.length() > 0) {
                sb.append("## 工具调用情况\n\n").append(toolCallsBuf).append("\n");
            }

            // 4. 知识库调用情况总结
            if (knowledgeCallsBuf.length() > 0) {
                sb.append("## 知识库调用情况\n\n").append(knowledgeCallsBuf).append("\n");
            }

            // 5. 交付成果（产出物清单 + 执行步骤）
            sb.append("## 交付成果\n\n");

            // 5.1 产出物清单
            // ★★★ P0/audit(2026-08-14): 过滤设计数据(genJson/className) — 对齐 HistoryMergeService
            //   根因: 此前 generateLocalTaskSummary 直接遍历 allArtifacts 未过滤,
            //   导致 genJson/className 设计数据出现在 mdContent 产出物清单中,
            //   前端展示 "genJson.cls (genJson)" 虚假交付物。
            if (!allArtifacts.isEmpty()) {
                sb.append("### 产出物清单\n");
                Map<String, List<SkillExecutionSummary.ArtifactInfo>> grouped = new LinkedHashMap<>();
                for (SkillExecutionSummary.ArtifactInfo a : allArtifacts) {
                    if (SkillExecutionSummary.isDesignDataArtifact(a)) {
                        log.debug("[SkillFlowEngine] 过滤设计数据产出物: type={}, path={}", a.getType(), a.getPath());
                        continue;
                    }
                    if (a.getPath() == null || a.getPath().isEmpty()) continue;
                    String actionLabel = "created".equals(a.getAction()) ? "新建" :
                            "updated".equals(a.getAction()) ? "更新" : "删除";
                    grouped.computeIfAbsent(actionLabel, k -> new ArrayList<>()).add(a);
                }
                for (Map.Entry<String, List<SkillExecutionSummary.ArtifactInfo>> entry : grouped.entrySet()) {
                    sb.append("**").append(entry.getKey()).append(":**\n");
                    for (SkillExecutionSummary.ArtifactInfo a : entry.getValue()) {
                        sb.append("- `").append(a.getPath()).append("`");
                        if (a.getType() != null && !a.getType().isEmpty()) {
                            sb.append(" (").append(a.getType()).append(")");
                        }
                        sb.append("\n");
                    }
                }
                sb.append("\n");
            }

            // 5.2 执行步骤
            sb.append("### 执行步骤\n");
            for (SkillExecutionSummary s : summaries) {
                // 修正(2026-08-25): 同 buildProcessPausedSummary, 枚举.equals(String) 恒为 false,
                // 原逻辑所有状态都落入兜底 "⏭️"。改用 .matches() 大小写不敏感匹配。
                String statusIcon = ActivityStatus.COMPLETED.matches(s.getStatus()) ? "✅" :
                        ActivityStatus.FAILED.matches(s.getStatus()) ? "❌" :
                                ActivityStatus.PAUSED.matches(s.getStatus()) ? "⏸️" : "⏭️";
                sb.append("- ").append(statusIcon).append(" **").append(
                        s.getActivityDisplayName() != null ? s.getActivityDisplayName() : s.getActivityId()).append("**");
                if (s.getDurationMs() > 0) sb.append(" (").append(s.getDurationMs() / 1000).append("s)");
                if (s.getSummary() != null && !s.getSummary().isEmpty()) {
                    sb.append(" — ").append(s.getSummary());
                }
                sb.append("\n");
            }

            // 6. 资源消耗（综合统计）
            // ★★★ Q8修复(2026-07-30): Token统计统一出口 — 当 HISTORY 层 tokensUsed=0 时,
            //   回退到 instance.context._total_tokens_used(由 recordTokenUsage 写入,即使
            //   currentActivityId 为 null 也会写入 context)。
            //   根因: recordTokenUsage 在 currentActivityId 为 null 时只写 context._total_tokens_used,
            //         不写 per-activity _activity_tokens_used,导致 ExecutionSummaryWriter 读到 0,
            //         而 real-time stats(getTokenUsageStats)读 context 有值 → 两条出口不一致。
            //   修复: 摘要构建时增加 context 级回退,统一两条数据出口。
            int effectiveTokensUsed = totalTokensUsed;
            if (effectiveTokensUsed == 0) {
                Object ctxTokens = instance.getContext().get("_total_tokens_used");
                if (ctxTokens instanceof Number) {
                    effectiveTokensUsed = ((Number) ctxTokens).intValue();
                    log.info("[SkillFlowEngine-AUDIT.generateLocalTaskSummary] Q8 Token fallback: " +
                            "HISTORY tokensUsed=0, 使用 context._total_tokens_used={}", effectiveTokensUsed);
                }
            }
            sb.append("\n### 资源消耗\n");
            sb.append("- LLM调用: ").append(totalLlmCalls).append("次 | ");
            sb.append("Token: ").append(String.format("%,d", effectiveTokensUsed)).append(" | ");
            sb.append("步骤数: ").append(summaries.size()).append(" | ");
            sb.append("工具调用: ").append(totalToolCalls).append("次 | ");
            sb.append("知识库调用: ").append(totalKnowledgeCalls).append("次\n");

            // ★★★ Loop修复#21审计日志(2026-07-21): 输出最终汇总审计
            log.info("[SkillFlowEngine-AUDIT.generateLocalTaskSummary.SUMMARY] inst={} def={} | "
                            + "summaries.size={} totalLlmCalls={} totalTokensUsed={} totalToolCalls={} "
                            + "totalKnowledgeCalls={} allArtifacts.size={}",
                    instance.getInstanceId(), instance.getDefinitionId(),
                    summaries.size(), totalLlmCalls, totalTokensUsed, totalToolCalls,
                    totalKnowledgeCalls, allArtifacts.size());

            return sb.toString();
        } catch (Exception e) {
            log.warn("[SkillFlowEngine] Failed to generate local task summary: {}", e.getMessage());
            return "任务总结生成失败";
        }
    }

    /**
     * ★ 构建流程级任务摘要 — 综合描述本次流程执行的目标/输入/输出/结果
     *
     * <p>结构：流程名称 + 步骤数 + 总体状态 + 产出物数量 + 关键活动列表</p>
     */
    private String buildFlowLevelTaskSummary(ProcessInstance instance, ProcessDefinition definition,
                                             List<SkillExecutionSummary> summaries) {
        StringBuilder sb = new StringBuilder();
        // 流程名称
        String flowName = definition.getName() != null ? definition.getName() :
                definition.getDefinitionId();
        sb.append("**流程:** ").append(flowName).append("\n");
        // 实例ID（截短显示）
        String instId = instance.getInstanceId();
        if (instId != null && instId.length() > 12) {
            instId = instId.substring(0, 12) + "...";
        }
        sb.append("**实例:** `").append(instId).append("`\n");

        // 步骤数 + 完成状态分布
        int completed = 0, failed = 0, paused = 0, skipped = 0;
        for (SkillExecutionSummary s : summaries) {
            // 修正(2026-08-25): 原用 ActivityStatus.X.equals(s.getStatus()) 因枚举.equals(String) 恒为 false,
            // 导致暂停摘要状态计数永远为 0 (✅0 ❌0 ⏸️0 ⏭️0)。改用 .matches() 做大小写不敏感匹配。
            if (ActivityStatus.COMPLETED.matches(s.getStatus())) completed++;
            else if (ActivityStatus.FAILED.matches(s.getStatus())) failed++;
            else if (ActivityStatus.PAUSED.matches(s.getStatus())) paused++;
            else if (ActivityStatus.SKIPPED.matches(s.getStatus())) skipped++;
        }
        sb.append("**步骤执行情况:** 共 ").append(summaries.size()).append(" 步 — ");
        sb.append("✅").append(completed).append(" ❌").append(failed)
                .append(" ⏸️").append(paused).append(" ⏭️").append(skipped).append("\n");

        // 关键活动清单
        if (!summaries.isEmpty()) {
            sb.append("**关键活动:** ");
            int shown = 0;
            for (SkillExecutionSummary s : summaries) {
                if (shown >= 5) {
                    sb.append("...");
                    break;
                }
                if (shown > 0) sb.append(" → ");
                sb.append(s.getActivityDisplayName() != null ? s.getActivityDisplayName() : s.getActivityId());
                shown++;
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    /**
     * ★ 2026-08-07 Loop修复: 改为 @PostConstruct 一次性初始化（原在startExecution每次调用）
     * 确保 WorkflowBridge 已注入到 RouteToEngine
     *
     * <p>★ ARCH-003: WorkflowBridge 的初始化（setWorkflowClient等）由 ooder-pro 的
     * NlpGenerateController @PostConstruct 负责，scene-engine 不再直接初始化。</p>
     */
    @PostConstruct
    public void ensureBridgeInitialized() {
        if (workflowBridge == null) return;
        // ★ 注入WorkflowBridge到RouteToEngine
        routeToEngine.setWorkflowBridge(workflowBridge);
        // ★ O2-a(2026-11-06): 失败态必须落盘 —— 注入快照服务（未装配时 RouteToEngine 仅记 ERROR 内存态并告警）
        if (snapshotService != null) {
            routeToEngine.setSnapshotService(snapshotService);
        }
        // ★ M3 活动级委托(2026-09-08): 注入 HumanOperationEngine（H2H 转办 transferActivity / WITHDRAW 收回 takeBack 远端镜像）
        if (humanOperationEngine != null) {
            humanOperationEngine.setWorkflowBridge(workflowBridge);
            // ★ 2026-09-12（③）: 同步注入远端持久化委托 —— H2H 转办前可**惰性补登**本地活动→远端活动实例映射
            if (remoteDelegator != null) {
                humanOperationEngine.setRemotePersistenceDelegator(remoteDelegator);
            }
        }
        // ★ 健康检查 — WorkflowClientService由ooder-pro注入，此处仅检查可用性
        if (!workflowBridge.isRemoteAvailable()) {
            workflowBridge.checkHealth();
        }
    }

    /**
     * ★ 2026-09-12（③）：运行时**补注入** HumanOperationEngine 的两座桥（WorkflowBridge + RemotePersistenceDelegator）。
     *
     * <p>为什么需要：{@code @PostConstruct ensureBridgeInitialized()} 执行时 `humanOperationEngine` 可能尚未被 Spring 注入，
     * 该分支被跳过 → H2H 转办拿不到 delegator → `ensureRemoteActivityMapping`（远端活动映射惰性补登 / 主动镜像创建）**从未被调用**
     * （实测：日志中 0 条相关记录，而远端活动实例确实不存在）。本方法在**每次启动流程**时幂等调用，确保运行期已装配。</p>
     */
    private void ensureHumanOpBridgeInjected() {
        if (humanOperationEngine == null) {
            log.debug("[SkillFlowEngine] ensureHumanOpBridgeInjected: humanOperationEngine 尚未装配，跳过");
            return;
        }
        if (workflowBridge != null) {
            humanOperationEngine.setWorkflowBridge(workflowBridge);
        }
        if (remoteDelegator != null) {
            humanOperationEngine.setRemotePersistenceDelegator(remoteDelegator);
        }
    }

    // ===== 远程持久化委托 — 已迁出至 RemotePersistenceDelegator =====

    /**
     * 查找委托引擎
     */
    private FlowExecutionEngine findDelegate(String flowDefinitionId) {
        if (delegateEngines == null) return null;
        return delegateEngines.stream()
                .filter(e -> e != this && e.supports(flowDefinitionId))
                .findFirst().orElse(null);
    }

    /**
     * 查找活动实例（跨泳道）
     */
    public ActivityInstance findActivityInstance(ProcessInstance instance, String activityId) {
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            ActivityInstance actInstance = lane.findActivityInstance(activityId);
            if (actInstance != null) {
                return actInstance;
            }
        }
        return null;
    }

    /**
     * 查找活动所属的泳道实例
     */
    private SwimLaneInstance findSwimLaneForActivity(ProcessInstance instance, String activityId) {
        for (SwimLaneInstance lane : instance.getSwimLaneInstances()) {
            ActivityInstance actInstance = lane.findActivityInstance(activityId);
            if (actInstance != null) {
                return lane;
            }
        }
        return null;
    }

    /**
     * 构建流程实例状态Map - 本地运算，不依赖ContextPersistenceService
     */
    private ProcessStatusSummary buildProcessStatus(ProcessInstance instance) {
        ProcessStatusSummary status = new ProcessStatusSummary();
        status.setInstanceId(instance.getInstanceId());
        status.setDefinitionId(instance.getDefinitionId());
        status.setStatus(instance.getStatus() != null ? instance.getStatus().name() : null);
        status.setCurrentActivityId(instance.getCurrentActivityId());
        status.setSceneGroupId(instance.getSceneGroupId());
        status.setProjectId(instance.getProjectId());
        status.setUserId(instance.getUserId());
        status.setStartTime(instance.getStartTimeMillis());
        status.setEndTime(instance.getEndTimeMillis());
        status.setDuration(instance.getDuration());
        status.setExtensions(new HashMap<>(instance.getExtensions()));

        List<ActivityStatusSummary> activities = new ArrayList<>();
        for (var lane : instance.getSwimLaneInstances()) {
            for (var act : lane.getActivities()) {
                ActivityStatusSummary actSummary = new ActivityStatusSummary();
                actSummary.setActivityId(act.getActivityId());
                actSummary.setStatus(act.getStatus() != null ? act.getStatus().name() : null);
                actSummary.setRetryCount(act.getRetryCount());
                actSummary.setDuration(act.getDuration());
                actSummary.setExtensions(new HashMap<>(act.getExtensions()));
                activities.add(actSummary);
            }
        }
        status.setActivities(activities);
        return status;
    }

    /**
     * 映射 ProcessStatus 到 ExecutionStatus
     */
    private ExecutionStatus mapStatus(ProcessStatus status) {
        if (status == null) return ExecutionStatus.PENDING;
        switch (status) {
            case PENDING:
                return ExecutionStatus.PENDING;
            case RUNNING:
                return ExecutionStatus.RUNNING;
            case PAUSED:
                return ExecutionStatus.PAUSED;
            case COMPLETED:
                return ExecutionStatus.COMPLETED;
            case FAILED:
                return ExecutionStatus.FAILED;
            case CANCELLED:
                return ExecutionStatus.CANCELLED;
            case ARCHIVED:
                return ExecutionStatus.ARCHIVED;
            default:
                return ExecutionStatus.PENDING;
        }
    }

    // ===== AGENT-LLM 委托创建 =====

    /**
     * ★ UnifiedLlmService → net.ooder.scene.spi.LlmProvider 适配器
     *
     * <p>将agent-sdk的UnifiedLlmService接口适配为scene-engine SPI的LlmProvider接口，
     * 让LlmAgentDelegateImpl可以通过统一通道调用LLM。</p>
     */
    private static class UnifiedLlmServiceSpiAdapter implements net.ooder.scene.spi.LlmProvider {
        private final net.ooder.sdk.llm.service.UnifiedLlmService delegate;

        UnifiedLlmServiceSpiAdapter(net.ooder.sdk.llm.service.UnifiedLlmService delegate) {
            this.delegate = delegate;
        }

        @Override
        public String chat(String prompt, Map<String, Object> params) {
            try {
                net.ooder.sdk.llm.service.LlmService.LlmResponse resp = delegate.chat(prompt);
                return resp != null ? resp.getContent() : null;
            } catch (Exception e) {
                log.error("[UnifiedLlmServiceSpiAdapter] chat failed: {}", e.getMessage());
                return null;
            }
        }

        @Override
        public java.util.concurrent.CompletableFuture<String> chatAsync(String prompt, Map<String, Object> params) {
            return java.util.concurrent.CompletableFuture.supplyAsync(() -> chat(prompt, params));
        }

        @Override
        public void chatStream(String prompt, Map<String, Object> params, StreamCallback callback) {
            try {
                net.ooder.sdk.llm.model.ChatMessage msg = net.ooder.sdk.llm.model.ChatMessage.user(prompt);
                net.ooder.sdk.llm.service.LlmService.ChatRequest req = net.ooder.sdk.llm.service.LlmService.ChatRequest.builder()
                        .model(delegate.getActiveModel())
                        .messages(java.util.Collections.singletonList(msg))
                        .build();
                delegate.chatStream(req, new net.ooder.sdk.llm.service.LlmService.StreamResponseHandler() {
                    @Override
                    public void onContent(String content) {
                        callback.onNext(content);
                    }

                    @Override
                    public void onReasoning(String reasoning) {
                    }

                    @Override
                    public void onToolCall(net.ooder.sdk.llm.model.ToolCall toolCall) {
                    }

                    @Override
                    public void onComplete(net.ooder.sdk.llm.service.LlmService.LlmResponse response) {
                        callback.onComplete(response != null ? response.getContent() : "");
                    }

                    @Override
                    public void onError(Throwable error) {
                        callback.onError(error);
                    }
                });
            } catch (Exception e) {
                callback.onError(e);
            }
        }

        @Override
        public String chatWithContext(String prompt, List<Map<String, String>> context, Map<String, Object> params) {
            try {
                List<net.ooder.sdk.llm.model.ChatMessage> msgs = new java.util.ArrayList<>();
                if (context != null) {
                    for (Map<String, String> ctxMsg : context) {
                        String role = ctxMsg.getOrDefault("role", "user");
                        String content = ctxMsg.getOrDefault("content", "");
                        switch (role) {
                            case "system":
                                msgs.add(net.ooder.sdk.llm.model.ChatMessage.system(content));
                                break;
                            case "assistant":
                                msgs.add(net.ooder.sdk.llm.model.ChatMessage.assistant(content));
                                break;
                            default:
                                msgs.add(net.ooder.sdk.llm.model.ChatMessage.user(content));
                        }
                    }
                }
                msgs.add(net.ooder.sdk.llm.model.ChatMessage.user(prompt));
                net.ooder.sdk.llm.service.LlmService.ChatRequest req = net.ooder.sdk.llm.service.LlmService.ChatRequest.builder()
                        .model(delegate.getActiveModel())
                        .messages(msgs)
                        .build();
                net.ooder.sdk.llm.service.LlmService.LlmResponse resp = delegate.chat(req);
                return resp != null ? resp.getContent() : null;
            } catch (Exception e) {
                log.error("[UnifiedLlmServiceSpiAdapter] chatWithContext failed: {}", e.getMessage());
                return null;
            }
        }

        @Override
        public String getModelName() {
            return delegate.getActiveModel();
        }

        @Override
        public String getProviderType() {
            return "unified-llm-spi-adapter";
        }

        @Override
        public boolean isAvailable() {
            return delegate.isAvailable();
        }
    }

    /**
     * ★ 启动子流程 — Level 3: Step触发SUBPROCESS
     *
     * <p>在当前流程实例下启动一个子流程，等待子流程完成后返回结果。</p>
     *
     * <p>★ 去重机制：同一父流程对同一子流程定义的多次调用复用已有实例。
     * 通过 {@link #subProcessInstanceCache} 缓存 key=parentInstanceId:subProcessDefId，
     * 避免 FC-Loop 中同一工具多次调用触发冗余子流程实例。</p>
     */
    public LlmAgentDelegate.SubProcessResult startSubProcess(String subProcessDefId,
                                                             Map<String, Object> inputContext,
                                                             String parentInstanceId) {
        ProcessDefinition subDef = definitions.get(subProcessDefId);
        if (subDef == null) {
            log.warn("[SkillFlowEngine] 子流程定义不存在: {}", subProcessDefId);
            return LlmAgentDelegate.SubProcessResult.fail("子流程定义不存在: " + subProcessDefId);
        }

        // ★ 子流程递归深度检查 — 防止无限嵌套
        int depth = computeSubProcessDepth(parentInstanceId);
        if (depth >= MAX_SUBPROCESS_DEPTH) {
            log.error("[SkillFlowEngine] SubProcess nesting depth exceeded: depth={}, max={}, parentInstanceId={}",
                    depth, MAX_SUBPROCESS_DEPTH, parentInstanceId);
            throw new IllegalStateException("SubProcess nesting depth exceeded: " + depth);
        }

        // ★ 去重：检查是否已有同一父流程+同一子流程定义的实例在运行
        String cacheKey = (parentInstanceId != null ? parentInstanceId : "") + ":" + subProcessDefId;
        CompletableFuture<LlmAgentDelegate.SubProcessResult> existingFuture = subProcessInstanceCache.get(cacheKey);
        if (existingFuture != null && !existingFuture.isDone()) {
            log.info("[SkillFlowEngine] ★ 复用子流程实例: cacheKey={}, 等待现有实例完成", cacheKey);
            try {
                return existingFuture.get(30, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException te) {
                log.warn("[SkillFlowEngine] 子流程实例等待超时: cacheKey={}, 创建新实例", cacheKey);
                // 超时后移除缓存，允许创建新实例
                subProcessInstanceCache.remove(cacheKey, existingFuture);
            } catch (Exception e) {
                log.warn("[SkillFlowEngine] 子流程实例等待失败: cacheKey={}, err={}, 创建新实例", cacheKey, e.getMessage());
                subProcessInstanceCache.remove(cacheKey, existingFuture);
            }
        }

        // ★ 创建子流程实例的 CompletableFuture（同步执行，在 supplyAsync 中执行）
        CompletableFuture<LlmAgentDelegate.SubProcessResult> future = new CompletableFuture<>();
        CompletableFuture<LlmAgentDelegate.SubProcessResult> existing = subProcessInstanceCache.putIfAbsent(cacheKey, future);
        if (existing != null && !existing.isDone()) {
            // 并发场景：另一个线程刚注册了同 key 的实例，等待它完成
            log.info("[SkillFlowEngine] ★ 并发复用子流程实例: cacheKey={}", cacheKey);
            try {
                return existing.get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                log.warn("[SkillFlowEngine] 并发子流程实例等待失败: cacheKey={}, err={}", cacheKey, e.getMessage());
            }
        }

        try {
            // 创建子流程实例
            ProcessInstance subInstance = createInstance(subDef, inputContext);
            subInstance.getExtensions().put("_parentInstanceId", parentInstanceId);
            subInstance.getContext().put("_parentProcessInstId", parentInstanceId);  // ★ P2-1: 统一存储位置，与 executeSubProcessActivity 对齐
            subInstance.getExtensions().put("_isSubProcess", true);
            subInstance.getExtensions().put("_subProcessDepth", depth + 1);

            // ★ 传播对话ID到子流程：从父流程的extensions中获取conversationId
            // 确保子流程中的对话消息能同步到父流程的VFS conversation.json
            ProcessInstance parentInstance = instances.get(parentInstanceId);
            if (parentInstance != null) {
                Object parentConvId = parentInstance.getExtensions().get("_conversationId");
                if (parentConvId != null) {
                    subInstance.getExtensions().put("_conversationId", parentConvId);
                }
                // 写入predecessor-ref.json到子流程VFS目录，供VfsDataEngine同步对话消息时使用
                try {
                    if (vfsManager != null) {
                        com.alibaba.fastjson2.JSONObject ref = new com.alibaba.fastjson2.JSONObject();
                        ref.put("predecessorProcessInstId", parentInstanceId);
                        ref.put("predecessorProcessDefId", subDef.getDefinitionId());
                        ref.put("currentProcessDefId", subDef.getDefinitionId());
                        ref.put("createdAt", System.currentTimeMillis());
                        ref.put("conversationId", parentConvId != null ? parentConvId.toString() : "");
                        vfsManager.writeFileString(VfsPathDef.PREDECESSOR_REF.vfsPath(subInstance.getInstanceId()), ref.toJSONString());
                        log.debug("[SkillFlowEngine] 子流程predecessor-ref已写入: sub={}, parent={}", subInstance.getInstanceId(), parentInstanceId);
                    }
                } catch (Exception e) {
                    log.warn("[SkillFlowEngine] 写入子流程predecessor-ref失败(非致命): {}", e.getMessage());
                }
            }

            // 同步执行子流程
            executeProcess(subInstance);

            LlmAgentDelegate.SubProcessResult result;
            if (subInstance.getStatus() == ProcessStatus.COMPLETED) {
                result = LlmAgentDelegate.SubProcessResult.ok(new HashMap<>(subInstance.getContext()));
            } else {
                result = LlmAgentDelegate.SubProcessResult.fail(
                        "子流程执行失败: status=" + subInstance.getStatus() +
                                ", error=" + subInstance.getLastError());
            }
            future.complete(result);
            return result;
        } catch (Exception e) {
            LlmAgentDelegate.SubProcessResult failResult = LlmAgentDelegate.SubProcessResult.fail(e.getMessage());
            future.complete(failResult);
            log.error("[SkillFlowEngine] 子流程执行异常: subProcessDefId={}", subProcessDefId, e);
            return failResult;
        } finally {
            // ★ 清理缓存：移除已完成的实例条目
            subProcessInstanceCache.remove(cacheKey, future);
            log.info("[SkillFlowEngine] ★ 子流程实例缓存已清理: cacheKey={}", cacheKey);
        }
    }

    /**
     * ★ 计算子流程嵌套深度 — 沿 _parentInstanceId 链向上追溯。
     * <p>顶层流程深度为0，每嵌套一层+1。</p>
     *
     * @param instanceId 当前流程实例ID
     * @return 嵌套深度（0=顶层）
     */
    private int computeSubProcessDepth(String instanceId) {
        if (instanceId == null) return 0;
        ProcessInstance instance = instances.get(instanceId);
        if (instance == null) return 0;

        // 优先从extensions中读取缓存深度
        Object cachedDepth = instance.getExtensions().get("_subProcessDepth");
        if (cachedDepth instanceof Number) {
            return ((Number) cachedDepth).intValue();
        }

        // 未缓存时沿parent链回溯计算（限制最大遍历深度防止循环引用）
        int depth = 0;
        int maxTraversal = MAX_SUBPROCESS_DEPTH + 2; // 冗余保护，最多遍历 MAX+2 层
        String parentId = (String) instance.getExtensions().get("_parentInstanceId");
        while (parentId != null && depth < maxTraversal) {
            depth++;
            ProcessInstance parent = instances.get(parentId);
            if (parent == null) break;
            Object parentDepth = parent.getExtensions().get("_subProcessDepth");
            if (parentDepth instanceof Number) {
                depth += ((Number) parentDepth).intValue();
                break;
            }
            parentId = (String) parent.getExtensions().get("_parentInstanceId");
        }
        return depth;
    }

    // ===== 活动执行器接口 =====

    /**
     * 活动执行器接口 - 每个Skill需要实现此接口以接入SkillFlow引擎。
     */
    @FunctionalInterface
    public interface ActivityExecutor {
        /**
         * 执行器标识 — 用于注册到 SkillFlowEngine 的 activityExecutors 映射。
         * NlpSkill 子类必须覆盖此方法返回唯一的 skillId。
         * 非 NlpSkill 的 ActivityExecutor 实现（如 lambda）返回 null 即可。
         */
        default String getSkillId() {
            return null;
        }

        /**
         * 执行活动 — 使用完整执行上下文
         *
         * @param execContext 技能执行上下文（含ActivityDefinition/ProcessDefinition/ActivityInstance/ProcessInstance/rawContext）
         */
        Map<String, Object> execute(SkillExecutionContext execContext);
    }
}
