package net.ooder.scene.collaboration;

import net.ooder.scene.collaboration.spi.AgentDispatcher;
import net.ooder.scene.collaboration.spi.CollaborationTodoService;
import net.ooder.scene.collaboration.spi.LlmInvoker;
import net.ooder.scene.collaboration.spi.RemoteMachineDispatcher;
import net.ooder.scene.todo.TodoDTO;
import net.ooder.scene.todo.TodoService;
import net.ooder.scene.todo.TodoStatus;
import net.ooder.scene.todo.TodoType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 统一协同服务 — 多机多人多LLM协同方案的核心服务
 *
 * <p>将 USER / AGENT / LLM / REMOTE_MACHINE 四种办理人类型统一纳入 TodoService 管理，
 * 让用户在工作台可见所有类型的协同任务。</p>
 *
 * <h3>核心能力：</h3>
 * <ul>
 *   <li>统一任务创建：支持 USER/AGENT/LLM/REMOTE_MACHINE 四种办理人类型</li>
 *   <li>会签协同：多办理人并行，全部完成才能路由</li>
 *   <li>或签协同：任一办理人完成即路由，其他自动取消</li>
 *   <li>顺序办理：按顺序依次创建任务</li>
 *   <li>候选池认领：开放给候选组，先到先得</li>
 * </ul>
 *
 * <h3>办理人类型语义：</h3>
 * <ul>
 *   <li>USER - 人工用户（本地），待办状态 ASSIGNED → ACCEPTED → IN_PROGRESS → COMPLETED</li>
 *   <li>AGENT - MCP Agent（远程多机），待办状态直接 IN_PROGRESS，等待 AgentEventBridge 事件回调</li>
 *   <li>LLM - LLM 模型，待办状态直接 IN_PROGRESS，等待流式调用完成</li>
 *   <li>REMOTE_MACHINE - 远程工作室，待办状态 ASSIGNED，由远程机器上的用户认领</li>
 * </ul>
 *
 * @author SE Team
 * @version 1.0.0
 * @since 多机多人协同方案 v1.0
 */
public class UnifiedCollaborationService {

    private static final Logger log = LoggerFactory.getLogger(UnifiedCollaborationService.class);

    private final TodoService todoService;

    /** Agent 任务调度器（远程 Agent 派发，空桩时仅记录日志） */
    private AgentDispatcher agentDispatcher;

    /** LLM 调用器（LLM 任务派发，空桩时仅记录日志） */
    private LlmInvoker llmInvoker;

    /** 远程机器任务调度器（跨机派发，空桩时仅记录日志） */
    private RemoteMachineDispatcher remoteMachineDispatcher;

    /** 协同专用 Todo 服务扩展（协同组查询/进度更新，空桩时返回空数据） */
    private CollaborationTodoService collaborationTodoService;

    /** 会签组等待映射：collaborationGroupId → CountDownLatch */
    private final Map<String, SignOffContext> signOffContexts = new ConcurrentHashMap<>();

    /** 或签组完成标记：collaborationGroupId → AtomicBoolean */
    private final Map<String, AtomicBoolean> orSignCompleted = new ConcurrentHashMap<>();

    public UnifiedCollaborationService(TodoService todoService) {
        this.todoService = todoService;
        log.info("[UnifiedCollaborationService] Initialized with TodoService: {}", 
            todoService != null ? todoService.getClass().getSimpleName() : "null");
    }

    /** 注入 AgentDispatcher（Spring @Autowired 或手动注入） */
    public void setAgentDispatcher(AgentDispatcher agentDispatcher) {
        this.agentDispatcher = agentDispatcher;
        log.info("[UnifiedCollaborationService] AgentDispatcher injected: {}",
            agentDispatcher != null ? agentDispatcher.getClass().getSimpleName() : "null");
    }

    /** 注入 LlmInvoker */
    public void setLlmInvoker(LlmInvoker llmInvoker) {
        this.llmInvoker = llmInvoker;
        log.info("[UnifiedCollaborationService] LlmInvoker injected: {}",
            llmInvoker != null ? llmInvoker.getClass().getSimpleName() : "null");
    }

    /** 注入 RemoteMachineDispatcher */
    public void setRemoteMachineDispatcher(RemoteMachineDispatcher remoteMachineDispatcher) {
        this.remoteMachineDispatcher = remoteMachineDispatcher;
        log.info("[UnifiedCollaborationService] RemoteMachineDispatcher injected: {}",
            remoteMachineDispatcher != null ? remoteMachineDispatcher.getClass().getSimpleName() : "null");
    }

    /** 注入 CollaborationTodoService */
    public void setCollaborationTodoService(CollaborationTodoService collaborationTodoService) {
        this.collaborationTodoService = collaborationTodoService;
        log.info("[UnifiedCollaborationService] CollaborationTodoService injected: {}",
            collaborationTodoService != null ? collaborationTodoService.getClass().getSimpleName() : "null");
    }

    // ===== 办理人类型枚举 =====

    public enum PerformerType {
        USER("user", "人工用户"),
        AGENT("agent", "MCP Agent"),
        LLM("llm", "LLM 模型"),
        REMOTE_MACHINE("remote_machine", "远程工作室");

        private final String code;
        private final String displayName;

        PerformerType(String code, String displayName) {
            this.code = code;
            this.displayName = displayName;
        }

        public String getCode() { return code; }
        public String getDisplayName() { return displayName; }

        public static PerformerType fromCode(String code) {
            if (code == null) return USER;
            for (PerformerType t : values()) {
                if (t.code.equalsIgnoreCase(code) || t.name().equalsIgnoreCase(code)) {
                    return t;
                }
            }
            return USER;
        }
    }

    // ===== 协同策略枚举 =====

    public enum DelegateStrategy {
        SINGLE("single", "单人办理"),
        SIGN_OFF("sign_off", "会签(全部完成)"),
        OR_SIGN("or_sign", "或签(任一完成)"),
        SEQUENTIAL("sequential", "顺序办理"),
        CANDIDATE_POOL("candidate_pool", "候选池认领");

        private final String code;
        private final String displayName;

        DelegateStrategy(String code, String displayName) {
            this.code = code;
            this.displayName = displayName;
        }

        public String getCode() { return code; }
        public String getDisplayName() { return displayName; }

        public static DelegateStrategy fromCode(String code) {
            if (code == null) return SINGLE;
            for (DelegateStrategy s : values()) {
                if (s.code.equalsIgnoreCase(code) || s.name().equalsIgnoreCase(code)) {
                    return s;
                }
            }
            return SINGLE;
        }
    }

    // ===== 办理人信息模型 =====

    public static class AssigneeInfo {
        private final PerformerType type;
        private final String performerId;
        private final String performerName;
        private final String endpoint;
        private final String protocol;
        private final Map<String, Object> config;
        private final String delegateStrategy;
        private final List<String> candidates;

        public AssigneeInfo(PerformerType type, String performerId, String performerName,
                            String endpoint, String protocol, Map<String, Object> config) {
            this.type = type;
            this.performerId = performerId;
            this.performerName = performerName;
            this.endpoint = endpoint;
            this.protocol = protocol;
            this.config = config != null ? config : new HashMap<>();
            this.delegateStrategy = DelegateStrategy.SINGLE.name();
            this.candidates = new ArrayList<>();
        }

        public PerformerType getType() { return type; }
        public String getPerformerId() { return performerId; }
        public String getPerformerName() { return performerName; }
        public String getEndpoint() { return endpoint; }
        public String getProtocol() { return protocol; }
        public Map<String, Object> getConfig() { return config; }
        public String getDelegateStrategy() { return delegateStrategy; }
        public List<String> getCandidates() { return candidates; }

        public static AssigneeInfo user(String userId, String userName) {
            return new AssigneeInfo(PerformerType.USER, userId, userName, null, "LOCAL", null);
        }

        public static AssigneeInfo agent(String agentId, String agentName, String endpoint) {
            return new AssigneeInfo(PerformerType.AGENT, agentId, agentName, endpoint, "HTTP_REST", null);
        }

        public static AssigneeInfo llm(String modelId, String modelName) {
            return new AssigneeInfo(PerformerType.LLM, modelId, modelName, null, "LLM_API", null);
        }
    }

    // ===== 协同任务创建请求 =====

    public static class CollaborationRequest {
        private PerformerType performerType;
        private String performerId;
        private String performerName;
        private String performerRole;
        private String notifyUserId;
        private String title;
        private String description;
        private String sceneGroupId;
        private String priority;
        private String endpoint;
        private String protocol;
        private DelegateStrategy delegateStrategy;
        private List<String> candidateUsers;
        private List<String> candidateGroups;
        private List<AssigneeInfo> multiAssignees;
        private Map<String, Object> metadata;

        // Getters and setters
        public PerformerType getPerformerType() { return performerType; }
        public void setPerformerType(PerformerType performerType) { this.performerType = performerType; }
        public String getPerformerId() { return performerId; }
        public void setPerformerId(String performerId) { this.performerId = performerId; }
        public String getPerformerName() { return performerName; }
        public void setPerformerName(String performerName) { this.performerName = performerName; }
        public String getPerformerRole() { return performerRole; }
        public void setPerformerRole(String performerRole) { this.performerRole = performerRole; }
        public String getNotifyUserId() { return notifyUserId; }
        public void setNotifyUserId(String notifyUserId) { this.notifyUserId = notifyUserId; }
        public String getTitle() { return title; }
        public void setTitle(String title) { this.title = title; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getSceneGroupId() { return sceneGroupId; }
        public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }
        public String getPriority() { return priority; }
        public void setPriority(String priority) { this.priority = priority; }
        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getProtocol() { return protocol; }
        public void setProtocol(String protocol) { this.protocol = protocol; }
        public DelegateStrategy getDelegateStrategy() { return delegateStrategy; }
        public void setDelegateStrategy(DelegateStrategy delegateStrategy) { this.delegateStrategy = delegateStrategy; }
        public List<String> getCandidateUsers() { return candidateUsers; }
        public void setCandidateUsers(List<String> candidateUsers) { this.candidateUsers = candidateUsers; }
        public List<String> getCandidateGroups() { return candidateGroups; }
        public void setCandidateGroups(List<String> candidateGroups) { this.candidateGroups = candidateGroups; }
        public List<AssigneeInfo> getMultiAssignees() { return multiAssignees; }
        public void setMultiAssignees(List<AssigneeInfo> multiAssignees) { this.multiAssignees = multiAssignees; }
        public Map<String, Object> getMetadata() { return metadata; }
        public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
    }

    // ===== 核心方法：统一创建协同任务 =====

    /**
     * 统一创建协同任务（支持 USER/AGENT/LLM/REMOTE_MACHINE）
     *
     * @param request 协同请求
     * @return 创建的 TodoDTO
     */
    public TodoDTO createCollaborationTask(CollaborationRequest request) {
        if (request == null || request.getPerformerType() == null) {
            throw new IllegalArgumentException("CollaborationRequest and performerType are required");
        }

        PerformerType performerType = request.getPerformerType();
        TodoType todoType;
        String assigneeType;
        TodoStatus initialStatus;

        switch (performerType) {
            case USER:
                todoType = TodoType.DELEGATION;
                assigneeType = "USER";
                initialStatus = TodoStatus.ASSIGNED;
                break;
            case AGENT:
                todoType = TodoType.SCENE_NOTIFICATION;
                assigneeType = "AGENT";
                initialStatus = TodoStatus.IN_PROGRESS;
                break;
            case LLM:
                todoType = TodoType.SCENE_NOTIFICATION;
                assigneeType = "LLM";
                initialStatus = TodoStatus.IN_PROGRESS;
                break;
            case REMOTE_MACHINE:
                todoType = TodoType.DELEGATION;
                assigneeType = "REMOTE_MACHINE";
                initialStatus = TodoStatus.ASSIGNED;
                break;
            default:
                todoType = TodoType.SCENE_NOTIFICATION;
                assigneeType = "USER";
                initialStatus = TodoStatus.ASSIGNED;
        }

        TodoDTO todo = TodoDTO.builder()
            .type(todoType)
            .title(request.getTitle())
            .description(request.getDescription() != null ? request.getDescription() : "")
            .sceneGroupId(request.getSceneGroupId())
            .toUserId(request.getNotifyUserId())
            .assigneeId(request.getPerformerId())
            .assigneeType(assigneeType)
            .assigneeRole(request.getPerformerRole() != null ? request.getPerformerRole() : "EMPLOYEE")
            .priority(request.getPriority() != null ? request.getPriority() : "5")
            .status(initialStatus)
            .build();

        // 填充协同扩展字段
        if (request.getDelegateStrategy() != null) {
            todo.setDelegateStrategy(request.getDelegateStrategy().name());
        }
        if (request.getCandidateUsers() != null) {
            todo.setCandidateUsers(request.getCandidateUsers());
        }
        if (request.getCandidateGroups() != null) {
            todo.setCandidateGroups(request.getCandidateGroups());
        }
        if (request.getEndpoint() != null) {
            todo.setAssigneeEndpoint(request.getEndpoint());
        }
        if (request.getProtocol() != null) {
            todo.setAssigneeProtocol(request.getProtocol());
        }
        if (request.getMetadata() != null) {
            todo.setMetadata(request.getMetadata());
        }

        TodoDTO created = todoService.createTodo(todo);

        // ★ P2.5 阶段：根据办理人类型调用对应 SPI 派发任务（空桩时仅记录日志）
        dispatchByPerformerType(performerType, request, created);

        log.info("[UnifiedCollaboration] Created collaboration task: todoId={}, type={}, assignee={}({}), strategy={}",
            created.getId(), performerType, request.getPerformerId(), assigneeType,
            request.getDelegateStrategy());

        return created;
    }

    /**
     * 根据办理人类型派发任务到对应的执行通道
     *
     * <p>这是协同方案与外部系统对接的核心扩展点：
     * <ul>
     *   <li>USER — 无需派发，用户在待办列表自行处理</li>
     *   <li>AGENT — 通过 AgentDispatcher 派发到远程 Agent</li>
     *   <li>LLM — 通过 LlmInvoker 触发 LLM 调用</li>
     *   <li>REMOTE_MACHINE — 通过 RemoteMachineDispatcher 跨机派发</li>
     * </ul>
     * 当 SPI 未注入时，跳过派发并记录 WARN 日志（保证主流程不中断）。</p>
     */
    private void dispatchByPerformerType(PerformerType performerType, CollaborationRequest request, TodoDTO todo) {
        try {
            switch (performerType) {
                case AGENT:
                    if (agentDispatcher != null) {
                        String remoteTaskId = agentDispatcher.dispatchTask(
                            buildAssigneeInfo(request), todo);
                        todo.addExtra("remoteTaskId", remoteTaskId);
                        log.info("[UnifiedCollaboration] Agent task dispatched: todoId={}, remoteTaskId={}",
                            todo.getId(), remoteTaskId);
                    } else {
                        log.warn("[UnifiedCollaboration] AgentDispatcher not injected, skip dispatch: todoId={}", todo.getId());
                    }
                    break;
                case LLM:
                    if (llmInvoker != null) {
                        String prompt = request.getDescription() != null ? request.getDescription() : request.getTitle();
                        String llmTaskId = llmInvoker.invoke(
                            buildAssigneeInfo(request), prompt, request.getMetadata());
                        todo.addExtra("llmTaskId", llmTaskId);
                        log.info("[UnifiedCollaboration] LLM task invoked: todoId={}, llmTaskId={}",
                            todo.getId(), llmTaskId);
                    } else {
                        log.warn("[UnifiedCollaboration] LlmInvoker not injected, skip invoke: todoId={}", todo.getId());
                    }
                    break;
                case REMOTE_MACHINE:
                    if (remoteMachineDispatcher != null) {
                        String remoteTaskId = remoteMachineDispatcher.dispatchToRemote(
                            buildAssigneeInfo(request), todo);
                        todo.addExtra("remoteTaskId", remoteTaskId);
                        log.info("[UnifiedCollaboration] Remote machine task dispatched: todoId={}, remoteTaskId={}",
                            todo.getId(), remoteTaskId);
                    } else {
                        log.warn("[UnifiedCollaboration] RemoteMachineDispatcher not injected, skip dispatch: todoId={}", todo.getId());
                    }
                    break;
                case USER:
                default:
                    // USER 类型无需派发，用户在待办列表自行处理
                    break;
            }
        } catch (Exception e) {
            log.error("[UnifiedCollaboration] Failed to dispatch task: todoId={}, type={}",
                todo.getId(), performerType, e);
            // 不抛出异常，保证 Todo 已创建的副作用不丢失
        }
    }

    /**
     * 从 CollaborationRequest 构建 AssigneeInfo
     */
    private AssigneeInfo buildAssigneeInfo(CollaborationRequest request) {
        return new AssigneeInfo(
            request.getPerformerType(),
            request.getPerformerId(),
            request.getPerformerName(),
            request.getEndpoint(),
            request.getProtocol(),
            request.getMetadata() != null ? request.getMetadata() : new HashMap<>()
        );
    }

    // ===== 会签协同 =====

    /**
     * 创建会签任务 — 多办理人并行，全部完成才能路由
     * <p>支持混合类型（1个人 + 1个Agent + 1个LLM）</p>
     *
     * @param collaborationGroupId 协同组ID（通常为 activityInstId）
     * @param assignees 办理人列表
     * @param sceneGroupId 场景组ID
     * @param title 任务标题
     * @return 创建的 TodoDTO 列表
     */
    public List<TodoDTO> createSignOffTask(String collaborationGroupId,
                                            List<AssigneeInfo> assignees,
                                            String sceneGroupId,
                                            String title) {
        if (assignees == null || assignees.isEmpty()) {
            throw new IllegalArgumentException("Sign-off assignees cannot be empty");
        }

        int total = assignees.size();
        CountDownLatch latch = new CountDownLatch(total);
        SignOffContext ctx = new SignOffContext(collaborationGroupId, total, latch);
        signOffContexts.put(collaborationGroupId, ctx);

        List<TodoDTO> createdTodos = new ArrayList<>();
        for (AssigneeInfo assignee : assignees) {
            CollaborationRequest request = buildRequestFromAssignee(assignee, sceneGroupId, title);
            request.setDelegateStrategy(DelegateStrategy.SIGN_OFF);
            request.setMetadata(buildSignOffMetadata(collaborationGroupId, total));

            TodoDTO todo = createCollaborationTask(request);
            todo.setCollaborationGroupId(collaborationGroupId);
            todo.setCollaborationTotal(total);
            todo.setCollaborationCompleted(0);
            todoService.createTodo(todo); // save updated metadata

            createdTodos.add(todo);
        }

        log.info("[UnifiedCollaboration] Created sign-off task: groupId={}, total={}", 
            collaborationGroupId, total);
        return createdTodos;
    }

    /**
     * 等待会签完成（阻塞调用）
     *
     * @param collaborationGroupId 协同组ID
     * @param timeoutMillis 超时毫秒
     * @return true=全部完成，false=超时
     */
    public boolean awaitSignOffCompletion(String collaborationGroupId, long timeoutMillis) {
        SignOffContext ctx = signOffContexts.get(collaborationGroupId);
        if (ctx == null) {
            log.warn("[UnifiedCollaboration] Sign-off context not found: {}", collaborationGroupId);
            return false;
        }

        try {
            boolean completed = ctx.getLatch().await(timeoutMillis, TimeUnit.MILLISECONDS);
            if (completed) {
                log.info("[UnifiedCollaboration] Sign-off completed: groupId={}", collaborationGroupId);
                signOffContexts.remove(collaborationGroupId);
            } else {
                log.warn("[UnifiedCollaboration] Sign-off timeout: groupId={}, remaining={}", 
                    collaborationGroupId, ctx.getLatch().getCount());
            }
            return completed;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("[UnifiedCollaboration] Sign-off await interrupted: {}", collaborationGroupId);
            return false;
        }
    }

    /**
     * 通知会签任务完成（由 todo 完成回调调用）
     *
     * @param collaborationGroupId 协同组ID
     * @param todoId 完成的 todo ID
     */
    public void notifySignOffTaskCompleted(String collaborationGroupId, String todoId) {
        SignOffContext ctx = signOffContexts.get(collaborationGroupId);
        if (ctx == null) {
            log.debug("[UnifiedCollaboration] Sign-off context not found (may already completed): {}", 
                collaborationGroupId);
            return;
        }

        ctx.incrementCompleted();
        ctx.getLatch().countDown();

        int completedCount = ctx.getCompleted();
        int totalCount = ctx.getTotal();
        log.info("[UnifiedCollaboration] Sign-off task completed: groupId={}, todoId={}, completed={}/{}", 
            collaborationGroupId, todoId, completedCount, totalCount);

        // ★ v1.1 闭环实现：通过 CollaborationTodoService 持久化进度到所有同组 todo
        if (collaborationTodoService != null) {
            try {
                // 更新当前 todo 的进度
                collaborationTodoService.updateCollaborationProgress(todoId, completedCount, totalCount);

                // 同步更新同组其他 todo 的进度（让用户在工作台看到进度）
                List<TodoDTO> groupTodos = collaborationTodoService.listByCollaborationGroupId(collaborationGroupId);
                for (TodoDTO t : groupTodos) {
                    if (!todoId.equals(t.getId())) {
                        collaborationTodoService.updateCollaborationProgress(t.getId(), completedCount, totalCount);
                    }
                }
            } catch (Exception e) {
                log.warn("[UnifiedCollaboration] Sign-off progress sync failed (non-fatal): {}", e.getMessage());
            }
        }

        if (completedCount >= totalCount) {
            signOffContexts.remove(collaborationGroupId);
        }
    }

    // ===== 或签协同 =====

    /**
     * 创建或签任务 — 任一办理人完成即路由，其他自动取消
     *
     * @param collaborationGroupId 协同组ID
     * @param candidates 候选办理人列表
     * @param sceneGroupId 场景组ID
     * @param title 任务标题
     * @return 创建的 TodoDTO 列表
     */
    public List<TodoDTO> createOrSignTask(String collaborationGroupId,
                                           List<AssigneeInfo> candidates,
                                           String sceneGroupId,
                                           String title) {
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalArgumentException("Or-sign candidates cannot be empty");
        }

        AtomicBoolean completed = new AtomicBoolean(false);
        orSignCompleted.put(collaborationGroupId, completed);

        List<TodoDTO> createdTodos = new ArrayList<>();
        for (AssigneeInfo candidate : candidates) {
            CollaborationRequest request = buildRequestFromAssignee(candidate, sceneGroupId, title);
            request.setDelegateStrategy(DelegateStrategy.OR_SIGN);
            request.setMetadata(buildOrSignMetadata(collaborationGroupId));

            TodoDTO todo = createCollaborationTask(request);
            todo.setCollaborationGroupId(collaborationGroupId);
            todoService.createTodo(todo);

            createdTodos.add(todo);
        }

        log.info("[UnifiedCollaboration] Created or-sign task: groupId={}, candidates={}", 
            collaborationGroupId, candidates.size());
        return createdTodos;
    }

    /**
     * 通知或签任务完成 — 第一个完成者胜出，其他自动取消
     *
     * @param collaborationGroupId 协同组ID
     * @param winnerTodoId 胜出的 todo ID
     * @param winnerAssigneeId 胜出办理人ID
     * @return 是否为第一个完成者（true=胜出，false=已被其他人抢先）
     */
    public boolean notifyOrSignTaskCompleted(String collaborationGroupId,
                                              String winnerTodoId,
                                              String winnerAssigneeId) {
        AtomicBoolean completed = orSignCompleted.get(collaborationGroupId);
        if (completed == null) {
            log.debug("[UnifiedCollaboration] Or-sign context not found: {}", collaborationGroupId);
            return false;
        }

        boolean isWinner = completed.compareAndSet(false, true);
        if (isWinner) {
            log.info("[UnifiedCollaboration] Or-sign winner: groupId={}, todoId={}, assignee={}",
                collaborationGroupId, winnerTodoId, winnerAssigneeId);

            // ★ v1.1 闭环实现：取消同组其他 todo（通过 CollaborationTodoService）
            if (collaborationTodoService != null) {
                try {
                    int cancelled = collaborationTodoService.cancelPendingInCollaborationGroup(
                        collaborationGroupId, winnerTodoId);
                    log.info("[UnifiedCollaboration] Or-sign cancelled {} peer todos in group {}",
                        cancelled, collaborationGroupId);
                } catch (Exception e) {
                    log.warn("[UnifiedCollaboration] Or-sign cancel peers failed (non-fatal): {}", e.getMessage());
                }
            } else {
                log.warn("[UnifiedCollaboration] CollaborationTodoService not injected, skip cancel peers: group={}",
                    collaborationGroupId);
            }

            // ★ v1.1 闭环实现：触发 routeTo 下一节点（由调用方根据 TodoDTO.metadata 决定路由目标）
            // 这里只清理本地状态，实际 routeTo 由 RouteToEngine 在 TodoService.completeTodo 回调中触发
            orSignCompleted.remove(collaborationGroupId);
        } else {
            log.info("[UnifiedCollaboration] Or-sign loser (already completed): groupId={}, todoId={}",
                collaborationGroupId, winnerTodoId);

            // 非胜出者，标记为 CANCELLED（如果 CollaborationTodoService 可用）
            if (collaborationTodoService != null && winnerTodoId != null) {
                try {
                    collaborationTodoService.completeCollaborationTask(winnerTodoId,
                        "Or-sign loser: task already completed by peer");
                } catch (Exception e) {
                    log.debug("[UnifiedCollaboration] Or-sign loser mark failed: {}", e.getMessage());
                }
            }
        }

        return isWinner;
    }

    // ===== 顺序办理 =====

    /**
     * 创建顺序办理任务 — 按顺序依次创建任务
     * <p>第一个办理人收到任务，完成后自动创建下一个办理人的任务</p>
     *
     * @param collaborationGroupId 协同组ID
     * @param sequenceAssignees 顺序办理人列表（按顺序）
     * @param sceneGroupId 场景组ID
     * @param title 任务标题
     * @return 第一个办理人的 TodoDTO
     */
    public TodoDTO createSequentialTask(String collaborationGroupId,
                                         List<AssigneeInfo> sequenceAssignees,
                                         String sceneGroupId,
                                         String title) {
        if (sequenceAssignees == null || sequenceAssignees.isEmpty()) {
            throw new IllegalArgumentException("Sequential assignees cannot be empty");
        }

        // 只创建第一个任务
        AssigneeInfo firstAssignee = sequenceAssignees.get(0);
        CollaborationRequest request = buildRequestFromAssignee(firstAssignee, sceneGroupId, title);
        request.setDelegateStrategy(DelegateStrategy.SEQUENTIAL);
        
        Map<String, Object> metadata = buildSequentialMetadata(
            collaborationGroupId, sequenceAssignees, 0);
        request.setMetadata(metadata);

        TodoDTO firstTodo = createCollaborationTask(request);
        firstTodo.setCollaborationGroupId(collaborationGroupId);
        firstTodo.setCollaborationTotal(sequenceAssignees.size());
        firstTodo.setCollaborationCompleted(0);
        todoService.createTodo(firstTodo);

        log.info("[UnifiedCollaboration] Created sequential task: groupId={}, firstAssignee={}, total={}", 
            collaborationGroupId, firstAssignee.getPerformerId(), sequenceAssignees.size());

        return firstTodo;
    }

    /**
     * 推进顺序办理到下一步
     *
     * @param collaborationGroupId 协同组ID
     * @param completedTodoId 完成的 todo ID
     * @param sceneGroupId 场景组ID
     * @param title 任务标题
     * @return 下一个办理人的 TodoDTO，null 表示全部完成
     */
    public TodoDTO advanceSequentialTask(String collaborationGroupId,
                                          String completedTodoId,
                                          String sceneGroupId,
                                          String title) {
        log.info("[UnifiedCollaboration] Advancing sequential task: groupId={}, completedTodoId={}",
            collaborationGroupId, completedTodoId);

        // ★ v1.1 闭环实现：委托给 CollaborationTodoService 激活下一个任务
        if (collaborationTodoService == null) {
            log.warn("[UnifiedCollaboration] CollaborationTodoService not injected, cannot advance sequential task: group={}",
                collaborationGroupId);
            return null;
        }

        try {
            TodoDTO nextTodo = collaborationTodoService.activateNextInSequence(collaborationGroupId, completedTodoId);
            if (nextTodo == null) {
                log.info("[UnifiedCollaboration] Sequential task exhausted: group={}, routeTo next node",
                    collaborationGroupId);
                // 顺序任务全部完成，由调用方根据 TodoDTO.metadata 决定 routeTo 下一节点
                return null;
            }

            log.info("[UnifiedCollaboration] Sequential task advanced: group={}, nextTodoId={}, assignee={}({})",
                collaborationGroupId, nextTodo.getId(), nextTodo.getAssigneeId(), nextTodo.getAssigneeType());
            return nextTodo;
        } catch (Exception e) {
            log.error("[UnifiedCollaboration] advanceSequentialTask failed: group={}", collaborationGroupId, e);
            return null;
        }
    }

    // ===== 候选池认领 =====

    /**
     * 创建候选池认领任务 — 开放给候选组，先到先得
     *
     * @param candidateUsers 候选用户列表
     * @param candidateGroups 候选组列表
     * @param sceneGroupId 场景组ID
     * @param title 任务标题
     * @return 创建的 TodoDTO
     */
    public TodoDTO createCandidatePoolTask(List<String> candidateUsers,
                                            List<String> candidateGroups,
                                            String sceneGroupId,
                                            String title) {
        CollaborationRequest request = new CollaborationRequest();
        request.setPerformerType(PerformerType.USER);
        request.setPerformerId(null);  // 未指定办理人
        request.setPerformerName("候选池");
        request.setNotifyUserId(null);
        request.setTitle(title);
        request.setSceneGroupId(sceneGroupId);
        request.setDelegateStrategy(DelegateStrategy.CANDIDATE_POOL);
        request.setCandidateUsers(candidateUsers);
        request.setCandidateGroups(candidateGroups);

        TodoDTO todo = createCollaborationTask(request);
        // 候选池任务状态为 CREATED，等待认领
        todo.setStatus(TodoStatus.CREATED);
        todoService.createTodo(todo);

        log.info("[UnifiedCollaboration] Created candidate pool task: todoId={}, candidates={}", 
            todo.getId(), candidateUsers != null ? candidateUsers.size() : 0);

        return todo;
    }

    // ===== 辅助方法 =====

    private CollaborationRequest buildRequestFromAssignee(AssigneeInfo assignee, 
                                                           String sceneGroupId, 
                                                           String title) {
        CollaborationRequest request = new CollaborationRequest();
        request.setPerformerType(assignee.getType());
        request.setPerformerId(assignee.getPerformerId());
        request.setPerformerName(assignee.getPerformerName());
        request.setTitle(title);
        request.setSceneGroupId(sceneGroupId);
        request.setEndpoint(assignee.getEndpoint());
        request.setProtocol(assignee.getProtocol());
        return request;
    }

    private Map<String, Object> buildSignOffMetadata(String groupId, int total) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("collaborationType", "SIGN_OFF");
        metadata.put("collaborationGroupId", groupId);
        metadata.put("collaborationTotal", total);
        metadata.put("collaborationCompleted", 0);
        return metadata;
    }

    private Map<String, Object> buildOrSignMetadata(String groupId) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("collaborationType", "OR_SIGN");
        metadata.put("collaborationGroupId", groupId);
        return metadata;
    }

    private Map<String, Object> buildSequentialMetadata(String groupId, 
                                                         List<AssigneeInfo> sequence,
                                                         int currentIndex) {
        Map<String, Object> metadata = new HashMap<>();
        metadata.put("collaborationType", "SEQUENTIAL");
        metadata.put("collaborationGroupId", groupId);
        metadata.put("currentIndex", currentIndex);
        metadata.put("totalSteps", sequence.size());

        List<Map<String, Object>> sequenceList = new ArrayList<>();
        for (AssigneeInfo a : sequence) {
            Map<String, Object> m = new HashMap<>();
            m.put("type", a.getType().getCode());
            m.put("id", a.getPerformerId());
            m.put("name", a.getPerformerName());
            sequenceList.add(m);
        }
        metadata.put("sequence", sequenceList);
        return metadata;
    }

    // ===== 内部类 =====

    private static class SignOffContext {
        private final String groupId;
        private final int total;
        private final CountDownLatch latch;
        private final java.util.concurrent.atomic.AtomicInteger completedCount = new java.util.concurrent.atomic.AtomicInteger(0);

        public SignOffContext(String groupId, int total, CountDownLatch latch) {
            this.groupId = groupId;
            this.total = total;
            this.latch = latch;
        }

        public String getGroupId() { return groupId; }
        public int getTotal() { return total; }
        public CountDownLatch getLatch() { return latch; }

        public int getCompleted() {
            return completedCount.get();
        }

        public void incrementCompleted() {
            completedCount.incrementAndGet();
        }
    }
}
