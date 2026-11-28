package net.ooder.scene.flow.internal;

import net.ooder.bpm.metadata.enums.JoinMode;
import net.ooder.bpm.metadata.enums.SplitMode;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.definition.ActivityDefinition;
import net.ooder.scene.flow.definition.ProcessDefinition;
import net.ooder.scene.flow.definition.Transition;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

/**
 * 分流合流服务 — 阶段6重构(2026-07-25) 从 {@code SkillFlowEngine} 抽取。
 *
 * <p>承担 AND_SPLIT 并行分支的分裂执行与活动输出合并职责：</p>
 * <ul>
 *   <li>{@link #splitActivity} — AND_SPLIT 并行分支分裂执行（上下文复制 + CompletableFuture 并行）</li>
 *   <li>{@link #executeBranch} — 单条并行分支的顺序执行（沿 Transition 推进直到 AND_JOIN 或流程结束）</li>
 *   <li>{@link #mergeActivityOutput} — 活动执行输出合并到流程上下文（含 XOR/COMPLEX_SPLIT _branch 提取）</li>
 *   <li>{@link #getIncomingTransitions} — 获取入边列表（AND_JOIN 汇聚计数用）</li>
 * </ul>
 *
 * <p><b>重构变更</b>：</p>
 * <ul>
 *   <li>原 {@code SkillFlowEngine.handleAndSplit} 中的分裂执行逻辑（上下文复制 + 并行分支启动）
 *       抽取为 {@link #splitActivity}，由 {@link RoutingService#handleAndSplit} 委托调用。</li>
 *   <li>{@code executeBranch} 调用 {@code routeToNext} → 通过 {@link RoutingService} 回调（@Lazy 避免循环依赖）。</li>
 *   <li>{@code executeBranch} 调用 {@code executeActivity} → 通过 {@link SkillFlowEngineInternalApi} 回调。</li>
 *   <li>{@code executeBranch} 调用 {@code findActivityInstance} → 通过 {@link SkillFlowEngineInternalApi} 回调。</li>
 *   <li>{@code mergeActivityOutput} 原 SkillFlowEngine 私有方法，由 {@link ActivityDispatcher#executeSkillsTask} 委托调用。</li>
 * </ul>
 *
 * @author ooder
 * @since 2.3
 * @see SkillFlowEngine
 * @see RoutingService
 * @see ActivityDispatcher
 */
@Component
public class SplitMergeService {

    private static final Logger log = LoggerFactory.getLogger(SplitMergeService.class);

    /** ★ 回调 SkillFlowEngine 核心方法 — 打破反向依赖 */
    @Autowired
    @Lazy
    private SkillFlowEngineInternalApi engineCallback;

    /** ★ 路由服务 — executeBranch 调用 routeToNext 推进分支（@Lazy 避免 RoutingService ↔ SplitMergeService 循环） */
    @Autowired
    @Lazy
    private RoutingService routingService;

    /** 分层上下文管理器 — splitContext / readActivityLayer / writeActivityLayer */
    @Autowired
    private net.ooder.scene.flow.persistence.ContextLayerManager contextLayerManager;

    /** 执行器线程池 — AND_SPLIT 并行分支执行 */
    private final ExecutorService executorService = Executors.newCachedThreadPool();

    /**
     * ★ AND_SPLIT 并行分支分裂执行 — 从 {@code SkillFlowEngine.handleAndSplit} 抽取。
     *
     * <p>对齐bpm-web splitActivityInst：分裂时复制上下文到子活动。</p>
     * <p>★ 优化：并行分支用CompletableFuture并行执行，而非activityQueue顺序执行。</p>
     *
     * <p><b>执行策略</b>：</p>
     * <ol>
     *   <li>分裂时复制上下文到子活动 — {@code contextLayerManager.splitContext}</li>
     *   <li>多分支：每个分支启动独立的 CompletableFuture 并行执行 ({@link #executeBranch})</li>
     *   <li>单分支：直接加入 activityQueue 顺序执行</li>
     * </ol>
     *
     * @param instance       流程实例
     * @param definition     流程定义
     * @param actDef         当前活动定义（AND_SPLIT 源活动）
     * @param forwardTargets 前向目标活动 ID 列表（已排除 BACKWARD 和结束节点）
     * @param activityQueue  活动队列（单分支时加入队列顺序执行）
     */
    public void splitActivity(ProcessInstance instance, ProcessDefinition definition,
                               ActivityDefinition actDef, List<String> forwardTargets,
                               Deque<String> activityQueue) {
        log.info("[SplitMergeService] AND_SPLIT: from={}, branches={}", actDef.getActivityId(), forwardTargets.size());

        // ★ 分裂时复制上下文到子活动 - 对齐bpm-web VFSFileEngine.splitActivityInst
        if (!forwardTargets.isEmpty()) {
            String[] branchLabels = forwardTargets.stream()
                .map(t -> "branch_" + t)
                .toArray(String[]::new);
            contextLayerManager.splitContext(instance.getInstanceId(), actDef.getActivityId(),
                forwardTargets.toArray(new String[0]), branchLabels);

            // ★★★ 真正并行执行：每个分支启动独立的CompletableFuture
            // 不再将分支加入activityQueue（那样是顺序执行），而是并行启动
            if (forwardTargets.size() > 1) {
                log.info("[SplitMergeService] AND_SPLIT parallel execution: branches={}", forwardTargets.size());
                java.util.List<CompletableFuture<Void>> branchFutures = new java.util.ArrayList<>();
                for (String targetId : forwardTargets) {
                    CompletableFuture<Void> branchFuture = CompletableFuture.runAsync(() -> {
                        try {
                            executeBranch(instance, definition, targetId);
                        } catch (Exception e) {
                            log.error("[SplitMergeService] AND_SPLIT branch execution failed: target={}, error={}",
                                targetId, e.getMessage(), e);
                        }
                    }, executorService);
                    branchFutures.add(branchFuture);
                }
                // ★ 等待所有并行分支完成（不阻塞当前线程，由CompletableFuture.allOf处理）
                CompletableFuture.allOf(branchFutures.toArray(new CompletableFuture[0]))
                    .thenRun(() -> {
                        log.info("[SplitMergeService] AND_SPLIT all branches completed: from={}", actDef.getActivityId());
                        // ★ 所有分支完成后，触发AND_JOIN检查（由后续活动自动处理）
                    })
                    .exceptionally(ex -> {
                        log.error("[SplitMergeService] AND_SPLIT branch exception: {}", ex.getMessage());
                        return null;
                    });
            } else {
                // 单分支，不需要并行
                activityQueue.add(forwardTargets.get(0));
            }
        }
    }

    /**
     * ★ 执行AND_SPLIT的并行分支 — 从指定活动开始，沿Transition推进直到AND_JOIN或流程结束。
     *
     * <p><b>AND_JOIN 汇聚逻辑</b>：所有入边到达后才触发（使用synchronized保护计数器）。
     * 通过 {@code _and_join_arrived_<activityId>} 上下文键跟踪到达的入边数，
     * 所有入边到达后才执行该活动。</p>
     *
     * @param instance        流程实例
     * @param definition      流程定义
     * @param startActivityId 分支起始活动 ID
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

            ActivityInstance actInstance = engineCallback.findActivityInstance(instance, currentActivityId);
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
                        log.info("[SplitMergeService] AND_JOIN waiting: activity={}, arrived={}/{}",
                            currentActivityId, arrived, inEdges.size());
                        return; // 还有入边未到达，等待
                    }
                    log.info("[SplitMergeService] AND_JOIN all arrived: activity={}", currentActivityId);
                }
            }

            // 执行当前活动
            if (actInstance.getStatus() == ActivityStatus.PENDING) {
                actInstance.setStatus(ActivityStatus.RUNNING);
                actInstance.setStartTime(System.currentTimeMillis());
                try {
                    engineCallback.executeActivity(instance, actInstance, actDef);
                } catch (Exception e) {
                    log.error("[SplitMergeService] Branch activity execution failed: {}", currentActivityId, e);
                    actInstance.setStatus(ActivityStatus.FAILED);
                    return;
                }
            }

            // 路由到下一个活动
            routingService.routeToNext(instance, definition, actDef, actInstance, branchQueue);
        }
    }

    /**
     * ★ 合并活动输出到流程上下文 — 从 {@code SkillFlowEngine.mergeActivityOutput} 完整复制。
     *
     * <p>处理逻辑：</p>
     * <ul>
     *   <li>将 output 写入 actInstance.outputContext</li>
     *   <li>将 output 中非保留键（排除 nodeResult/activityId）合并到 instance.context</li>
     *   <li>XOR_SPLIT/COMPLEX_SPLIT: 将 output.branch 同步到 _branch 上下文键</li>
     *   <li>检查 NodeResult 是否失败，失败则标记活动 FAILED</li>
     * </ul>
     *
     * @param instance    流程实例
     * @param actInstance 活动实例
     * @param actDef      活动定义
     * @param output      活动执行输出
     */
    public void mergeActivityOutput(ProcessInstance instance, ActivityInstance actInstance,
                                     ActivityDefinition actDef, Map<String, Object> output) {
        if (output != null) {
            actInstance.setOutputContext(output);
            for (Map.Entry<String, Object> entry : output.entrySet()) {
                String key = entry.getKey();
                if (!"nodeResult".equals(key) && !"activityId".equals(key)) {
                    instance.getContext().put(key, entry.getValue());
                }
            }
            // XOR_SPLIT/COMPLEX_SPLIT: 将branch同步到_branch
            if (actDef.getSplitMode() == SplitMode.XOR_SPLIT
                || actDef.getSplitMode() == SplitMode.COMPLEX_SPLIT) {
                Object branchVal = output.get("branch");
                if (branchVal != null) {
                    instance.getContext().put("_branch", branchVal.toString());
                    log.info("[SplitMergeService] Branch extracted: activity={}, _branch={}",
                        actDef.getActivityId(), branchVal);
                }
            }
            // 检查NodeResult是否失败
            Object nodeResultObj = output.get("nodeResult");
            if (nodeResultObj instanceof NodeResult) {
                NodeResult nr = (NodeResult) nodeResultObj;
                if (!nr.isSuccess()) {
                    actInstance.setStatus(ActivityStatus.FAILED);
                    actInstance.setError(nr.getError());
                    log.error("[SplitMergeService] Activity skill returned failure: activity={}, skillId={}, error={}",
                        actDef.getActivityId(), actDef.getSkillId(), nr.getError());
                }
            }
        } else {
            log.warn("[SplitMergeService] Executor returned null output: activity={}", actDef.getActivityId());
        }
    }

    /**
     * 获取所有 targetId=currentActivity 的入边 — 从 {@code SkillFlowEngine.getIncomingTransitions} 复制。
     *
     * <p>用于 AND_JOIN 汇聚计数（检查入边数）。</p>
     *
     * @param definition 流程定义
     * @param activityId 活动 ID
     * @return 入边列表
     */
    private List<Transition> getIncomingTransitions(ProcessDefinition definition, String activityId) {
        return definition.getTransitions().stream()
            .filter(t -> activityId.equals(t.getTargetId()))
            .collect(Collectors.toList());
    }
}
