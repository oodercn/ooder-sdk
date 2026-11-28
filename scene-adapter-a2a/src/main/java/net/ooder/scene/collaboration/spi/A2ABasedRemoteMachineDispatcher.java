package net.ooder.scene.collaboration.spi;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2AMessageHandler;
import net.ooder.a2a.A2AMessageType;
import net.ooder.a2a.A2AProtocolService;
import net.ooder.a2a.A2ARequest;
import net.ooder.a2a.A2AResponse;
import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
import net.ooder.scene.flow.distributed.McpAgentNode;
import net.ooder.scene.todo.TodoDTO;
import net.ooder.bpm.enums.ActivityStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * RemoteMachineDispatcher 真实实现 — 基于 A2AProtocolService + McpAgentNode
 *
 * <p>替换 NoOpRemoteMachineDispatcher 空桩，通过 A2A 协议派发任务到远程机器。</p>
 *
 * <h3>实现策略（严格使用 agent-sdk A2A 接口）：</h3>
 * <ul>
 *   <li>dispatchToRemote — a2aService.sendRequest(A2ARequest with action="execute_task") 异步派发</li>
 *   <li>checkStatus — 从 CompletableFuture 状态推导 + A2A TASK_STATUS 回调更新</li>
 *   <li>cancelTask — a2aService.sendRequest(action="cancel_task") 或 A2AMessage(COMMAND) 通知远程</li>
 *   <li>getResult — 从 A2AResponse.result 读取</li>
 *   <li>healthCheck — a2aService.sendRequest(action="health_check") 短超时探测</li>
 * </ul>
 *
 * <p>本类同时实现 A2AMessageHandler 接口，接收 TASK_STATUS / TASK_RESPONSE 类型的异步回调，
 * 与 sendRequest 的 CompletableFuture 形成双重保障（主动查询 + 被动回调）。</p>
 *
 * <p>使用 @Primary 覆盖 NoOpRemoteMachineDispatcher 空桩。</p>
 *
 * @author SE Team
 * @version 1.1.0
 * @since 多机多人协同方案 v1.1（不留技术债版本）
 */
@Component
@Primary
public class A2ABasedRemoteMachineDispatcher implements RemoteMachineDispatcher, A2AMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(A2ABasedRemoteMachineDispatcher.class);

    private static final String LOCAL_AGENT_ID = "collaboration-service";
    private static final String HANDLER_ID = "remote-machine-dispatcher";

    /** 任务状态映射：remoteTaskId → 状态 */
    private final Map<String, String> taskStatus = new ConcurrentHashMap<>();

    /** 任务结果映射：remoteTaskId → 结果数据 */
    private final Map<String, Map<String, Object>> taskResults = new ConcurrentHashMap<>();

    /** 任务目标机器映射：remoteTaskId → 远程机器 ID */
    private final Map<String, String> taskTargetMachine = new ConcurrentHashMap<>();

    /** A2A 协议服务（agent-sdk 接口） */
    private final A2AProtocolService a2aService;

    /** McpAgentNode（本地节点，用于辅助状态查询） */
    private final McpAgentNode mcpAgentNode;

    @Autowired
    public A2ABasedRemoteMachineDispatcher(A2AProtocolService a2aService,
                                            @Autowired(required = false) McpAgentNode mcpAgentNode) {
        this.a2aService = a2aService;
        this.mcpAgentNode = mcpAgentNode;
        log.info("[A2ABasedRemoteMachineDispatcher] Initialized with A2AProtocolService={}, McpAgentNode={}",
            a2aService != null ? a2aService.getClass().getSimpleName() : "null",
            mcpAgentNode != null ? mcpAgentNode.getClass().getSimpleName() : "null");
    }

    @PostConstruct
    public void registerHandler() {
        if (a2aService != null) {
            try {
                a2aService.registerHandler(HANDLER_ID, this);
                log.info("[A2ABasedRemoteMachineDispatcher] Registered A2A handler: id={}", HANDLER_ID);
            } catch (Exception e) {
                log.warn("[A2ABasedRemoteMachineDispatcher] Failed to register A2A handler: {}", e.getMessage());
            }
        }
    }

    @Override
    public String dispatchToRemote(AssigneeInfo machine, TodoDTO task) {
        if (machine == null || task == null) {
            throw new IllegalArgumentException("machine and task cannot be null");
        }

        String remoteTaskId = "RM-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String targetMachineId = machine.getPerformerId();

        try {
            // 构造任务上下文
            Map<String, Object> params = new HashMap<>();
            params.put("remoteTaskId", remoteTaskId);
            params.put("todoId", task.getId());
            params.put("title", task.getTitle());
            params.put("description", task.getDescription());
            params.put("sceneGroupId", task.getSceneGroupId());
            params.put("assigneeId", machine.getPerformerId());
            params.put("assigneeName", machine.getPerformerName());
            params.put("assigneeEndpoint", machine.getEndpoint());
            params.put("assigneeProtocol", machine.getProtocol());
            params.put("metadata", task.getMetadata());
            params.put("dispatchedAt", System.currentTimeMillis());

            // 构造 A2ARequest（request-response 模式）
            A2ARequest request = new A2ARequest(LOCAL_AGENT_ID, targetMachineId, "execute_task");
            request.setSceneGroupId(task.getSceneGroupId());
            request.setParameters(params);
            request.setTimeout(300000);  // 5 分钟超时

            // 异步发送请求（不阻塞主流程），注册回调更新本地状态
            final String finalRemoteTaskId = remoteTaskId;
            a2aService.sendRequest(request).whenComplete((response, ex) -> {
                if (ex != null) {
                    taskStatus.put(finalRemoteTaskId, "FAILED");
                    taskResults.put(finalRemoteTaskId, Collections.singletonMap("error",
                        ex.getCause() != null ? ex.getCause().getMessage() : ex.getMessage()));
                    log.warn("[A2ABasedRemoteMachineDispatcher] sendRequest failed: remoteTaskId={}, error={}",
                        finalRemoteTaskId, ex.getMessage());
                } else if (response != null && response.isSuccess()) {
                    taskStatus.put(finalRemoteTaskId, "COMPLETED");
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("output", response.getResult());
                    resultMap.put("responseTime", response.getResponseTime());
                    taskResults.put(finalRemoteTaskId, resultMap);
                    log.info("[A2ABasedRemoteMachineDispatcher] sendRequest completed: remoteTaskId={}", finalRemoteTaskId);
                } else if (response != null) {
                    taskStatus.put(finalRemoteTaskId, "FAILED");
                    taskResults.put(finalRemoteTaskId, Collections.singletonMap("error",
                        response.getErrorMessage() != null ? response.getErrorMessage() : "Unknown error"));
                }
            });

            // 维护本地状态
            taskStatus.put(remoteTaskId, "RUNNING");
            taskTargetMachine.put(remoteTaskId, targetMachineId);

            log.info("[A2ABasedRemoteMachineDispatcher] Dispatched remote task: todoId={}, targetMachine={}, remoteTaskId={}",
                task.getId(), targetMachineId, remoteTaskId);
            return remoteTaskId;

        } catch (Exception e) {
            log.error("[A2ABasedRemoteMachineDispatcher] Failed to dispatch remote task: todoId={}, target={}",
                task.getId(), targetMachineId, e);
            taskStatus.put(remoteTaskId, "FAILED");
            taskResults.put(remoteTaskId, Collections.singletonMap("error", e.getMessage()));
            return remoteTaskId;
        }
    }

    @Override
    public String checkStatus(String remoteTaskId) {
        String status = taskStatus.get(remoteTaskId);
        if (status == null) {
            log.warn("[A2ABasedRemoteMachineDispatcher] checkStatus: unknown remoteTaskId={}", remoteTaskId);
            return "UNKNOWN";
        }
        return status;
    }

    @Override
    public boolean cancelTask(String remoteTaskId) {
        if (remoteTaskId == null) return false;
        String targetMachine = taskTargetMachine.get(remoteTaskId);
        if (targetMachine == null) {
            log.warn("[A2ABasedRemoteMachineDispatcher] cancelTask: no target machine for remoteTaskId={}", remoteTaskId);
            return false;
        }

        try {
            // 构造取消请求
            A2ARequest cancelReq = new A2ARequest(LOCAL_AGENT_ID, targetMachine, "cancel_task");
            Map<String, Object> params = new HashMap<>();
            params.put("remoteTaskId", remoteTaskId);
            params.put("cancelledAt", System.currentTimeMillis());
            cancelReq.setParameters(params);
            cancelReq.setTimeout(5000);  // 5 秒超时

            // 异步发送取消请求
            a2aService.sendRequest(cancelReq);
            taskStatus.put(remoteTaskId, "CANCELLED");

            log.info("[A2ABasedRemoteMachineDispatcher] Cancelled remote task: remoteTaskId={}, targetMachine={}",
                remoteTaskId, targetMachine);
            return true;
        } catch (Exception e) {
            log.error("[A2ABasedRemoteMachineDispatcher] Failed to cancel remote task: remoteTaskId={}",
                remoteTaskId, e);
            return false;
        }
    }

    @Override
    public Map<String, Object> getResult(String remoteTaskId) {
        Map<String, Object> result = taskResults.get(remoteTaskId);
        if (result == null) {
            String status = taskStatus.get(remoteTaskId);
            if (ActivityStatus.FAILED.matches(status)) {
                return Collections.singletonMap("error", "Remote task failed, no result available");
            }
            return Collections.singletonMap("status", status != null ? status : "UNKNOWN");
        }
        return result;
    }

    @Override
    public boolean healthCheck(AssigneeInfo machine) {
        if (machine == null || a2aService == null) return false;

        String targetMachineId = machine.getPerformerId();
        try {
            // 通过 A2A 协议发送健康检查请求（短超时）
            A2ARequest healthReq = new A2ARequest(LOCAL_AGENT_ID, targetMachineId, "health_check");
            healthReq.setTimeout(3000);  // 3 秒超时

            // 等待响应（阻塞 3 秒）
            A2AResponse response = a2aService.sendRequest(healthReq).get(3, TimeUnit.SECONDS);
            boolean healthy = response != null && response.isSuccess();

            log.debug("[A2ABasedRemoteMachineDispatcher] healthCheck: machine={}, healthy={}",
                targetMachineId, healthy);
            return healthy;
        } catch (Exception e) {
            log.debug("[A2ABasedRemoteMachineDispatcher] healthCheck failed: machine={}, error={}",
                targetMachineId, e.getMessage());
            return false;
        }
    }

    // ===== A2AMessageHandler 接口实现 =====

    @Override
    public void handle(A2AMessage message) {
        if (message == null) return;

        try {
            A2AMessageType type = message.getMessageType();
            Object payload = message.getPayload();

            // 提取 remoteTaskId
            String remoteTaskId = message.getHeader("remoteTaskId");
            if (remoteTaskId == null && payload instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> payloadMap = (Map<String, Object>) payload;
                Object obj = payloadMap.get("remoteTaskId");
                if (obj != null) remoteTaskId = obj.toString();
            }

            if (remoteTaskId == null) {
                log.debug("[A2ABasedRemoteMachineDispatcher] Received A2A message without remoteTaskId: type={}", type);
                return;
            }

            log.info("[A2ABasedRemoteMachineDispatcher] Received A2A callback: type={}, remoteTaskId={}, from={}",
                type, remoteTaskId, message.getFromAgentId());

            switch (type) {
                case TASK_RESPONSE:
                    // 任务完成响应
                    taskStatus.put(remoteTaskId, "COMPLETED");
                    if (payload instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> resultMap = (Map<String, Object>) payload;
                        taskResults.put(remoteTaskId, resultMap);
                    } else if (payload != null) {
                        Map<String, Object> result = new HashMap<>();
                        result.put("output", payload);
                        taskResults.put(remoteTaskId, result);
                    }
                    break;

                case TASK_STATUS:
                    // 任务状态更新
                    if (payload instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> payloadMap = (Map<String, Object>) payload;
                        Object statusObj = payloadMap.get("status");
                        if (statusObj != null) {
                            taskStatus.put(remoteTaskId, statusObj.toString());
                        }
                    }
                    break;

                case ALERT:
                    // 任务失败告警
                    taskStatus.put(remoteTaskId, "FAILED");
                    if (payload instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> payloadMap = (Map<String, Object>) payload;
                        taskResults.put(remoteTaskId, payloadMap);
                    }
                    break;

                default:
                    log.debug("[A2ABasedRemoteMachineDispatcher] Unhandled A2A message type: {}", type);
            }
        } catch (Exception e) {
            log.error("[A2ABasedRemoteMachineDispatcher] Failed to handle A2A message: {}", e.getMessage(), e);
        }
    }

    @Override
    public boolean canHandle(A2AMessage message) {
        if (message == null) return false;
        A2AMessageType type = message.getMessageType();
        return type == A2AMessageType.TASK_RESPONSE
            || type == A2AMessageType.TASK_STATUS
            || type == A2AMessageType.ALERT;
    }

    @Override
    public String getHandlerId() {
        return HANDLER_ID;
    }
}
