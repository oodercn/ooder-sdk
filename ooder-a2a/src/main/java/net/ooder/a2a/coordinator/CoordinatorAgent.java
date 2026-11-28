package net.ooder.a2a.coordinator;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2AMessageHandler;
import net.ooder.a2a.A2AMessageRouter;
import net.ooder.a2a.A2AMessageType;
import net.ooder.a2a.RouteResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;

/**
 * 协调Agent — 多Agent协调+审批+冲突解决
 * <p>
 * 对应前端activityType: LLM_AGENT
 * <p>
 * 核心职责：
 * <ul>
 *   <li>SEQUENTIAL: 顺序分配任务给下游Agent</li>
 *   <li>PARALLEL: 并行分配任务，等待全部或部分完成</li>
 *   <li>CONSENSUS: 多Agent协商，达成共识后继续</li>
 *   <li>VOTING: 多Agent投票，按阈值决定</li>
 * </ul>
 * <p>
 * 升级策略：超时后自动升级到上级协调者或人工审批
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class CoordinatorAgent implements A2AMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(CoordinatorAgent.class);

    private final String agentId;
    private CoordinatorAgentConfig config;
    private A2AMessageRouter messageRouter;
    private final Map<String, CoordinationContext> activeCoordinations = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<AgentTaskResult>> pendingResponses = new ConcurrentHashMap<>();

    public CoordinatorAgent(String agentId, CoordinatorAgentConfig config) {
        this.agentId = agentId;
        this.config = config;
    }

    /** 注入A2A消息路由器，用于向下游Agent派发任务 */
    public void setMessageRouter(A2AMessageRouter messageRouter) {
        this.messageRouter = messageRouter;
    }

    public String getAgentId() {
        return agentId;
    }

    public CoordinatorAgentConfig getConfig() {
        return config;
    }

    public void updateConfig(CoordinatorAgentConfig config) {
        this.config = config;
    }

    // ===== A2AMessageHandler =====

    @Override
    public void handle(A2AMessage message) {
        if (message == null) return;

        A2AMessageType msgType = message.getMessageType();
        log.debug("[CoordinatorAgent:{}] 收到消息: type={}, from={}", agentId, msgType, message.getFromAgentId());

        if (msgType == A2AMessageType.TASK_REQUEST) {
            handleCoordinationRequest(message);
        } else if (msgType == A2AMessageType.TASK_RESPONSE) {
            handleTaskResponse(message);
        } else {
            log.debug("[CoordinatorAgent:{}] 忽略消息类型: {}", agentId, msgType);
        }
    }

    // ===== 协调执行 =====

    /**
     * 启动协调流程
     */
    public CoordinationResult coordinate(List<AgentTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return CoordinationResult.empty();
        }

        String strategy = config.getCoordinationStrategy() != null ? config.getCoordinationStrategy() : "SEQUENTIAL";
        String coordinationId = UUID.randomUUID().toString();

        log.info("[CoordinatorAgent:{}] 开始协调: strategy={}, tasks={}", agentId, strategy, tasks.size());

        CoordinationContext ctx = new CoordinationContext();
        ctx.setCoordinationId(coordinationId);
        ctx.setStrategy(strategy);
        ctx.setTasks(tasks);
        ctx.setStartTime(System.currentTimeMillis());
        activeCoordinations.put(coordinationId, ctx);

        try {
            switch (strategy) {
                case "PARALLEL":
                    return executeParallel(ctx);
                case "CONSENSUS":
                    return executeConsensus(ctx);
                case "VOTING":
                    return executeVoting(ctx);
                case "SEQUENTIAL":
                default:
                    return executeSequential(ctx);
            }
        } finally {
            activeCoordinations.remove(coordinationId);
        }
    }

    private CoordinationResult executeSequential(CoordinationContext ctx) {
        List<AgentTaskResult> results = new ArrayList<>();
        for (AgentTask task : ctx.getTasks()) {
            AgentTaskResult result = executeTask(task);
            results.add(result);
            if (!result.isSuccess() && !isContinueOnError()) {
                break;
            }
        }
        return CoordinationResult.completed(ctx.getCoordinationId(), results);
    }

    private CoordinationResult executeParallel(CoordinationContext ctx) {
        List<CompletableFuture<AgentTaskResult>> futures = new ArrayList<>();
        int maxConcurrent = config.getMaxConcurrentTasks();
        Semaphore semaphore = new Semaphore(maxConcurrent);

        for (AgentTask task : ctx.getTasks()) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    semaphore.acquire();
                    return executeTask(task);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return AgentTaskResult.failure(task.getTaskId(), "interrupted");
                } finally {
                    semaphore.release();
                }
            }));
        }

        List<AgentTaskResult> results = new ArrayList<>();
        try {
            CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .get(config.getEscalationTimeoutMs(), TimeUnit.MILLISECONDS);
            for (CompletableFuture<AgentTaskResult> f : futures) {
                results.add(f.get());
            }
        } catch (TimeoutException e) {
            log.warn("[CoordinatorAgent:{}] 并行执行超时", agentId);
            if (config.isEscalationEnabled()) {
                escalate(null, "并行执行超时: " + config.getEscalationTimeoutMs() + "ms");
            }
            return CoordinationResult.timeout(ctx.getCoordinationId(), results);
        } catch (Exception e) {
            log.error("[CoordinatorAgent:{}] 并行执行异常", agentId, e);
            return CoordinationResult.error(ctx.getCoordinationId(), e.getMessage());
        }

        return CoordinationResult.completed(ctx.getCoordinationId(), results);
    }

    private CoordinationResult executeConsensus(CoordinationContext ctx) {
        int maxRounds = 3; // 最多3轮协商
        List<AgentTaskResult> results = new ArrayList<>();
        boolean consensusReached = false;

        for (int round = 1; round <= maxRounds; round++) {
            results.clear();
            int agreeCount = 0;
            int disagreeCount = 0;
            List<AgentTask> disagreeTasks = new ArrayList<>();

            for (AgentTask task : ctx.getTasks()) {
                AgentTaskResult result = executeTask(task);
                results.add(result);
                if (result.isSuccess()) {
                    agreeCount++;
                } else {
                    disagreeCount++;
                    disagreeTasks.add(task);
                }
            }

            // 全部同意→共识达成
            if (disagreeCount == 0) {
                consensusReached = true;
                log.info("[CoordinatorAgent:{}] 共识达成: round={}, unanimous", agentId, round);
                break;
            }

            // 多数同意(>70%)→也视为共识
            double agreeRatio = (double) agreeCount / ctx.getTasks().size();
            if (agreeRatio >= 0.7) {
                consensusReached = true;
                log.info("[CoordinatorAgent:{}] 共识达成(多数): round={}, agree={}/{}, ratio={}",
                    agentId, round, agreeCount, ctx.getTasks().size(), String.format("%.1f%%", agreeRatio * 100));
                break;
            }

            // 非最后轮次：对不同意任务重新执行（协商重试）
            if (round < maxRounds) {
                log.info("[CoordinatorAgent:{}] 共识未达成, round={}, agree={}/{}, 重试{}个任务",
                    agentId, round, agreeCount, ctx.getTasks().size(), disagreeTasks.size());
                try {
                    // ★ 2026-09-11 A2A 跨层重构：协商间隔改为本地阻塞等待。
                    //   原实现经 scene 侧 SceneScheduledExecutorManager.sleep(500)（其内部即
                    //   TimeUnit.MILLISECONDS.sleep），协议层不可依赖 scene，故等价降级为 Thread.sleep。
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }

        if (!consensusReached && config.isEscalationEnabled()) {
            escalate(null, "共识未达成(经" + maxRounds + "轮协商)");
        }

        return CoordinationResult.completed(ctx.getCoordinationId(), results);
    }

    private CoordinationResult executeVoting(CoordinationContext ctx) {
        List<AgentTaskResult> results = new ArrayList<>();
        int approveCount = 0;

        for (AgentTask task : ctx.getTasks()) {
            AgentTaskResult result = executeTask(task);
            results.add(result);
            if (result.isSuccess()) {
                approveCount++;
            }
        }

        double ratio = ctx.getTasks().isEmpty() ? 0 : (double) approveCount / ctx.getTasks().size();
        boolean approved = ratio >= config.getVotingThreshold();

        if (!approved && config.isEscalationEnabled()) {
            escalate(null, "投票未通过: " + approveCount + "/" + ctx.getTasks().size() + " (阈值=" + config.getVotingThreshold() + ")");
        }

        return new CoordinationResult(ctx.getCoordinationId(), approved, results, ratio);
    }

    // ===== 升级处理 =====

    public void escalate(AgentTask task, String reason) {
        log.warn("[CoordinatorAgent:{}] 升级: reason={}, escalationTarget={}", agentId, reason, config.getEscalationTargetId());
    }

    // ===== 消息处理 =====

    private void handleCoordinationRequest(A2AMessage message) {
        log.info("[CoordinatorAgent:{}] 处理协调请求: from={}, msgId={}", agentId, message.getFromAgentId(), message.getMessageId());
        // 从消息payload中提取任务列表，启动协调流程
        Object payload = message.getPayload();
        if (payload instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> payloadMap = (Map<String, Object>) payload;
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> taskMaps = (List<Map<String, Object>>) payloadMap.get("tasks");
            if (taskMaps != null && !taskMaps.isEmpty()) {
                List<AgentTask> tasks = new ArrayList<>();
                for (Map<String, Object> tm : taskMaps) {
                    AgentTask task = new AgentTask();
                    task.setTaskId((String) tm.getOrDefault("taskId", UUID.randomUUID().toString()));
                    task.setAgentId((String) tm.get("agentId"));
                    task.setCapabilityId((String) tm.get("capabilityId"));
                    task.setInput((Map<String, Object>) tm.get("input"));
                    tasks.add(task);
                }
                CoordinationResult result = coordinate(tasks);
                log.info("[CoordinatorAgent:{}] 协调完成: approved={}, results={}", agentId, result.isApproved(),
                    result.getTaskResults() != null ? result.getTaskResults().size() : 0);
            }
        }
    }

    private void handleTaskResponse(A2AMessage message) {
        log.debug("[CoordinatorAgent:{}] 收到任务响应: from={}, msgId={}", agentId, message.getFromAgentId(), message.getMessageId());
        // 从headers中获取correlationId匹配pendingResponses
        String correlationId = message.getHeaders() != null ?
            (String) message.getHeaders().get("correlationId") : null;
        if (correlationId == null) {
            // 降级：用fromAgentId查找最近的pending
            correlationId = pendingResponses.keySet().stream().findFirst().orElse(null);
        }
        if (correlationId != null) {
            CompletableFuture<AgentTaskResult> future = pendingResponses.remove(correlationId);
            if (future != null) {
                AgentTaskResult result = AgentTaskResult.success(correlationId);
                Object payload = message.getPayload();
                if (payload instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> pm = (Map<String, Object>) payload;
                    if (Boolean.FALSE.equals(pm.get("success"))) {
                        result = AgentTaskResult.failure(correlationId, (String) pm.getOrDefault("error", "unknown"));
                    }
                }
                future.complete(result);
            }
        }
    }

    // ===== 内部辅助 =====

    private AgentTaskResult executeTask(AgentTask task) {
        // ★ 通过A2A消息路由器派发任务到目标Agent
        if (messageRouter != null && task.getAgentId() != null) {
            try {
                A2AMessage dispatch = A2AMessage.builder()
                    .messageId(UUID.randomUUID().toString())
                    .from(agentId)
                    .to(task.getAgentId())
                    .type(A2AMessageType.TASK_REQUEST)
                    .payload(java.util.Map.of(
                        "taskId", task.getTaskId(),
                        "capabilityId", task.getCapabilityId() != null ? task.getCapabilityId() : "",
                        "input", task.getInput() != null ? task.getInput() : java.util.Collections.emptyMap()
                    ))
                    .header("correlationId", task.getTaskId())
                    // ★ 2026-10-17（域权限 P6）：协调派发属"执行"操作（写侧），enforce 下必须可判定
                    .header(net.ooder.a2a.A2aAuthzGuard.HDR_OPERATION, "write")
                    .build();

                CompletableFuture<AgentTaskResult> responseFuture = new CompletableFuture<>();
                pendingResponses.put(task.getTaskId(), responseFuture);

                RouteResult routeResult = messageRouter.route(dispatch);
                if (routeResult != null && routeResult.isSuccess()) {
                    String target = routeResult.getTargetAgentId() != null
                            ? routeResult.getTargetAgentId() : task.getAgentId();
                    // ★ 2026-10-10（归一 A3）：接线在办计数 —— 派发即占位、终态由 finally 释放（保证平衡）。
                    //   原 increment/decrementAgentLoad 全仓零调用 ⇒ 负载恒 0 ⇒ 「选负载最低」退化为取第一个。
                    messageRouter.incrementAgentLoad(target);
                    try {
                        log.debug("[CoordinatorAgent:{}] 任务已派发: taskId={}, to={}", agentId, task.getTaskId(), target);
                        // 等待响应（带超时）
                        long timeout = config.getEscalationTimeoutMs() > 0 ? config.getEscalationTimeoutMs() : 30000;
                        return responseFuture.get(timeout, TimeUnit.MILLISECONDS);
                    } finally {
                        messageRouter.decrementAgentLoad(target);
                    }
                } else {
                    pendingResponses.remove(task.getTaskId());
                    log.warn("[CoordinatorAgent:{}] 任务路由失败: taskId={}, to={}", agentId, task.getTaskId(), task.getAgentId());
                    return AgentTaskResult.failure(task.getTaskId(), "route_failed");
                }
            } catch (TimeoutException e) {
                pendingResponses.remove(task.getTaskId());
                log.warn("[CoordinatorAgent:{}] 任务超时: taskId={}", agentId, task.getTaskId());
                return AgentTaskResult.failure(task.getTaskId(), "timeout");
            } catch (Exception e) {
                pendingResponses.remove(task.getTaskId());
                log.error("[CoordinatorAgent:{}] 任务执行异常: taskId={}", agentId, task.getTaskId(), e);
                return AgentTaskResult.failure(task.getTaskId(), e.getMessage());
            }
        }
        // 无路由器时降级为本地直接成功（兼容测试场景）
        log.debug("[CoordinatorAgent:{}] 无路由器，本地执行: taskId={}", agentId, task.getTaskId());
        return AgentTaskResult.success(task.getTaskId());
    }

    private boolean isContinueOnError() {
        return "PARALLEL".equals(config.getCoordinationStrategy()) || "VOTING".equals(config.getCoordinationStrategy());
    }

    // ===== 内部数据类 =====

    private static class CoordinationContext {
        private String coordinationId;
        private String strategy;
        private List<AgentTask> tasks;
        private long startTime;

        public String getCoordinationId() { return coordinationId; }
        public void setCoordinationId(String coordinationId) { this.coordinationId = coordinationId; }
        public String getStrategy() { return strategy; }
        public void setStrategy(String strategy) { this.strategy = strategy; }
        public List<AgentTask> getTasks() { return tasks; }
        public void setTasks(List<AgentTask> tasks) { this.tasks = tasks; }
        public long getStartTime() { return startTime; }
        public void setStartTime(long startTime) { this.startTime = startTime; }
    }

    public static class AgentTask {
        private String taskId;
        private String agentId;
        private String capabilityId;
        private Map<String, Object> input;

        public String getTaskId() { return taskId; }
        public void setTaskId(String taskId) { this.taskId = taskId; }
        public String getAgentId() { return agentId; }
        public void setAgentId(String agentId) { this.agentId = agentId; }
        public String getCapabilityId() { return capabilityId; }
        public void setCapabilityId(String capabilityId) { this.capabilityId = capabilityId; }
        public Map<String, Object> getInput() { return input; }
        public void setInput(Map<String, Object> input) { this.input = input; }
    }

    public static class AgentTaskResult {
        private String taskId;
        private boolean success;
        private String message;
        private Map<String, Object> output;

        public static AgentTaskResult success(String taskId) {
            AgentTaskResult r = new AgentTaskResult();
            r.taskId = taskId;
            r.success = true;
            return r;
        }

        public static AgentTaskResult failure(String taskId, String message) {
            AgentTaskResult r = new AgentTaskResult();
            r.taskId = taskId;
            r.success = false;
            r.message = message;
            return r;
        }

        public String getTaskId() { return taskId; }
        public boolean isSuccess() { return success; }
        public String getMessage() { return message; }
        public Map<String, Object> getOutput() { return output; }
    }

    public static class CoordinationResult {
        private String coordinationId;
        private boolean approved;
        private List<AgentTaskResult> taskResults;
        private double approvalRatio;
        private String error;

        public static CoordinationResult empty() {
            return new CoordinationResult(null, true, Collections.emptyList(), 1.0);
        }

        public static CoordinationResult completed(String id, List<AgentTaskResult> results) {
            boolean approved = results.stream().allMatch(AgentTaskResult::isSuccess);
            return new CoordinationResult(id, approved, results, 1.0);
        }

        public static CoordinationResult timeout(String id, List<AgentTaskResult> results) {
            CoordinationResult r = new CoordinationResult();
            r.coordinationId = id;
            r.approved = false;
            r.taskResults = results;
            r.error = "TIMEOUT";
            return r;
        }

        public static CoordinationResult error(String id, String message) {
            CoordinationResult r = new CoordinationResult();
            r.coordinationId = id;
            r.approved = false;
            r.error = message;
            return r;
        }

        public CoordinationResult() {}

        public CoordinationResult(String coordinationId, boolean approved, List<AgentTaskResult> taskResults, double approvalRatio) {
            this.coordinationId = coordinationId;
            this.approved = approved;
            this.taskResults = taskResults;
            this.approvalRatio = approvalRatio;
        }

        public String getCoordinationId() { return coordinationId; }
        public boolean isApproved() { return approved; }
        public List<AgentTaskResult> getTaskResults() { return taskResults; }
        public double getApprovalRatio() { return approvalRatio; }
        public String getError() { return error; }
    }
}
