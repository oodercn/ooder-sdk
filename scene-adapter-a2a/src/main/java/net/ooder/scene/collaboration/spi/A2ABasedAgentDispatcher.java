package net.ooder.scene.collaboration.spi;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2AMessageHandler;
import net.ooder.a2a.A2AMessageType;
import net.ooder.a2a.A2AProtocolService;
import net.ooder.a2a.context.A2aContextPacket;
import net.ooder.scene.collaboration.UnifiedCollaborationService.AssigneeInfo;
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

/**
 * AgentDispatcher 真实实现 — 基于 A2AProtocolService
 *
 * <p>替换 NoOpAgentDispatcher 空桩，通过 A2A 协议派发任务到远程 Agent。</p>
 *
 * <h3>实现策略（严格使用 agent-sdk A2A 接口）：</h3>
 * <ul>
 *   <li>dispatchTask — 构造 A2AMessage(type=TASK_REQUEST, payload=task) 通过 a2aService.sendMessage 派发</li>
 *   <li>checkStatus — 从本地状态映射读取（通过 A2A TASK_STATUS 消息回调更新）</li>
 *   <li>cancelTask — 发送 A2AMessage(type=COMMAND, payload={action:cancel}) 到目标 Agent</li>
 *   <li>getResult — 从本地结果缓存读取（通过 A2A TASK_RESPONSE 消息回调填充）</li>
 * </ul>
 *
 * <p>本类同时实现 A2AMessageHandler 接口，在 @PostConstruct 时注册到 A2AProtocolService，
 * 接收 TASK_RESPONSE / TASK_STATUS 类型的消息回调，更新本地状态映射。</p>
 *
 * <p>使用 @Primary 覆盖 NoOpAgentDispatcher 空桩。</p>
 *
 * @author SE Team
 * @version 1.1.0
 * @since 多机多人协同方案 v1.1（不留技术债版本）
 */
@Component
@Primary
public class A2ABasedAgentDispatcher implements AgentDispatcher, A2AMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(A2ABasedAgentDispatcher.class);

    /** 本地 Agent ID（用于 A2A 消息的 fromAgentId） */
    private static final String LOCAL_AGENT_ID = "collaboration-service";

    /** A2A Handler 注册 ID */
    private static final String HANDLER_ID = "agent-dispatcher";

    /** 任务状态映射：remoteTaskId → 状态（RUNNING / COMPLETED / FAILED / CANCELLED） */
    private final Map<String, String> taskStatus = new ConcurrentHashMap<>();

    /** 任务结果映射：remoteTaskId → 结果数据 */
    private final Map<String, Map<String, Object>> taskResults = new ConcurrentHashMap<>();

    /** 任务元数据映射：remoteTaskId → 目标 Agent ID（用于取消等后续操作） */
    private final Map<String, String> taskTargetAgent = new ConcurrentHashMap<>();

    /** A2A 协议服务（agent-sdk 接口） */
    private final A2AProtocolService a2aService;

    @Autowired
    public A2ABasedAgentDispatcher(
            @org.springframework.beans.factory.annotation.Autowired(required = false) A2AProtocolService a2aService) {
        this.a2aService = a2aService;
        log.info("[A2ABasedAgentDispatcher] Initialized with A2AProtocolService={}",
            a2aService != null ? a2aService.getClass().getSimpleName() : "null");
    }

    @PostConstruct
    public void registerHandler() {
        if (a2aService != null) {
            try {
                a2aService.registerHandler(HANDLER_ID, this);
                log.info("[A2ABasedAgentDispatcher] Registered A2A handler: id={}", HANDLER_ID);
            } catch (Exception e) {
                log.warn("[A2ABasedAgentDispatcher] Failed to register A2A handler: {}", e.getMessage());
            }
        } else {
            log.warn("[A2ABasedAgentDispatcher] A2AProtocolService not available, dispatch will fail");
        }
    }

    @Override
    public String dispatchTask(AssigneeInfo agent, TodoDTO task) {
        if (agent == null || task == null) {
            throw new IllegalArgumentException("agent and task cannot be null");
        }

        String remoteTaskId = "A2A-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        String targetAgentId = agent.getPerformerId();

        // ★ 2026-09-28（智能体发言人气泡断链修复）：会话号必须落到 message.conversationId 与 payload 顶层。
        //   此前 conversationId 只存在于 task.metadata 内层（且未落到 message），而
        //   SseA2AEventPort.persistToConversation / pushWithIndependentEventName 读的是**顶层**
        //   `conversationId` ⇒ 既不落会话也不按会话路由 ⇒ chat 面板收不到该 Agent 的发言人气泡。
        Map<String, Object> taskMeta = task.getMetadata();
        String conversationId = taskMeta != null ? asText(taskMeta.get("conversationId")) : null;
        String processInstId = taskMeta != null ? asText(taskMeta.get("processInstId")) : null;

        try {
            // 构造任务上下文 payload
            Map<String, Object> payload = new HashMap<>();
            payload.put("remoteTaskId", remoteTaskId);
            payload.put("todoId", task.getId());
            payload.put("title", task.getTitle());
            payload.put("description", task.getDescription());
            payload.put("sceneGroupId", task.getSceneGroupId());
            payload.put("assigneeId", agent.getPerformerId());
            payload.put("assigneeName", agent.getPerformerName());
            payload.put("assigneeEndpoint", agent.getEndpoint());
            payload.put("assigneeProtocol", agent.getProtocol());
            payload.put("metadata", task.getMetadata());
            // ★ 2026-11-14（全局感知）：任务元数据里的事实包原样带到 A2A 参数，
            //   执行端（AgentTaskA2aHandler / 场景启动器）可直接消费。
            Object ctxPacket = taskMeta != null ? taskMeta.get(A2aContextPacket.PARAM) : null;
            if (ctxPacket == null && taskMeta != null) {
                ctxPacket = taskMeta.get(A2aContextPacket.CONTEXT_VARIABLE);
            }
            if (ctxPacket != null && !String.valueOf(ctxPacket).trim().isEmpty()) {
                payload.put(A2aContextPacket.PARAM, ctxPacket);
            }
            payload.put("dispatchedAt", System.currentTimeMillis());
            // ★ 2026-09-28：会话/流程锚点提升到 payload 顶层（执行端与事件层均按顶层取用）
            if (conversationId != null) {
                payload.put("conversationId", conversationId);
            }
            if (processInstId != null) {
                payload.put("processInstId", processInstId);
            }

            // 构造 A2A 消息（TASK_REQUEST 类型）
            A2AMessage.Builder mb = A2AMessage.builder()
                .from(LOCAL_AGENT_ID)
                .to(targetAgentId)
                .sceneGroupId(task.getSceneGroupId())
                .conversationId(conversationId)
                .type(A2AMessageType.TASK_REQUEST)
                .payload(payload)
                .header("remoteTaskId", remoteTaskId)
                .header("todoId", task.getId())
                .header("source", "UnifiedCollaborationService")
                .priority(task.getPriority() != null ? 5 : 5);
            // ★ 2026-10-17（域权限 P6）：请求类消息必须可归属（主体 + 操作）；
            //   主体从聊天入口绑定的 A2aAuthzContext 取（本线程），缺失则由接收方默认拒绝。
            // ★ 2026-10-22（SUBJECT_MISSING 兜底）：ThreadLocal **不跨线程继承**（本类派发常发生在
            //   异步/引擎工作线程）⇒ 主体为空时从任务元数据兜底（fromUserId / metadata.userId …），
            //   避免整条 TASK_REQUEST 被接收方域门阀判 SUBJECT_MISSING（用户面「调用方身份缺失」）。
            net.ooder.a2a.A2aAuthzContext.Identity identity = net.ooder.a2a.A2aAuthzContext.get();
            String subject = identity != null ? identity.subject() : null;
            if (subject == null || subject.trim().isEmpty()) {
                subject = fallbackSubject(task);
            }
            if (subject != null && !subject.isEmpty()) {
                mb.header(net.ooder.a2a.A2aAuthzGuard.HDR_SUBJECT, subject);
            }
            mb.header(net.ooder.a2a.A2aAuthzGuard.HDR_OPERATION, "write");
            // ★ 2026-09-28：应答回投头（执行端据此定向回投 TASK_RESPONSE，缺失即 UNDELIVERABLE）
            String localNodeId = a2aService != null ? a2aService.getLocalNodeId() : null;
            if (localNodeId != null && !localNodeId.trim().isEmpty()) {
                mb.header("replyNodeId", localNodeId.trim());
            }
            A2AMessage built = mb.build();

            // 通过 A2A 协议派发
            String messageId = a2aService.sendMessage(built);

            // 维护本地状态
            taskStatus.put(remoteTaskId, "RUNNING");
            taskTargetAgent.put(remoteTaskId, targetAgentId);

            log.info("[A2ABasedAgentDispatcher] Dispatched agent task: todoId={}, targetAgent={}, remoteTaskId={}, messageId={}, convId={}",
                task.getId(), targetAgentId, remoteTaskId, messageId, conversationId);
            return remoteTaskId;

        } catch (Exception e) {
            log.error("[A2ABasedAgentDispatcher] Failed to dispatch task: todoId={}, targetAgent={}",
                task.getId(), targetAgentId, e);
            // 失败时也返回 remoteTaskId，但标记为 FAILED
            taskStatus.put(remoteTaskId, "FAILED");
            taskResults.put(remoteTaskId, Collections.singletonMap("error", e.getMessage()));
            return remoteTaskId;
        }
    }

    /**
     * ★ 2026-10-22：主体兜底（ThreadLocal 在异步线程不继承时使用）。
     *
     * <p>只认「人」字段，不取 agentId / assigneeId 这类执行体标识 —— 把执行体当主体会让域门阀
     * 误判归属。取值顺序：{@code metadata.userId/subject/owner/createdBy} → {@code fromUserId}
     * → {@code createdBy}；空值与 {@code "default"}（未登录占位）一律跳过。</p>
     */
    private static String fallbackSubject(TodoDTO task) {
        if (task == null) {
            return null;
        }
        Map<String, Object> meta = task.getMetadata();
        if (meta != null) {
            String fromMeta = firstNonBlank(meta.get("userId"), meta.get("subject"),
                    meta.get("owner"), meta.get("createdBy"));
            if (fromMeta != null) {
                return fromMeta;
            }
        }
        return firstNonBlank(task.getFromUserId(), task.getCreatedBy());
    }

    /** 返回第一个非空且非 {@code default} 的值；全空返回 null。 */
    private static String firstNonBlank(Object... values) {
        if (values == null) {
            return null;
        }
        for (Object v : values) {
            if (v == null) {
                continue;
            }
            String s = String.valueOf(v).trim();
            if (!s.isEmpty() && !"default".equalsIgnoreCase(s)) {
                return s;
            }
        }
        return null;
    }

    @Override
    public String checkStatus(String remoteTaskId) {
        String status = taskStatus.get(remoteTaskId);
        if (status == null) {
            log.warn("[A2ABasedAgentDispatcher] checkStatus: unknown remoteTaskId={}", remoteTaskId);
            return "UNKNOWN";
        }
        return status;
    }

    @Override
    public boolean cancelTask(String remoteTaskId) {
        if (remoteTaskId == null) return false;
        String targetAgent = taskTargetAgent.get(remoteTaskId);
        if (targetAgent == null) {
            log.warn("[A2ABasedAgentDispatcher] cancelTask: no target agent for remoteTaskId={}", remoteTaskId);
            return false;
        }

        try {
            // 构造取消命令消息
            Map<String, Object> cancelPayload = new HashMap<>();
            cancelPayload.put("action", "cancel");
            cancelPayload.put("remoteTaskId", remoteTaskId);
            cancelPayload.put("cancelledAt", System.currentTimeMillis());

            A2AMessage cancelMsg = A2AMessage.builder()
                .from(LOCAL_AGENT_ID)
                .to(targetAgent)
                .type(A2AMessageType.COMMAND)
                .payload(cancelPayload)
                .header("remoteTaskId", remoteTaskId)
                .header("command", "cancel")
                .build();

            a2aService.sendMessage(cancelMsg);
            taskStatus.put(remoteTaskId, "CANCELLED");

            log.info("[A2ABasedAgentDispatcher] Cancelled agent task: remoteTaskId={}, targetAgent={}",
                remoteTaskId, targetAgent);
            return true;
        } catch (Exception e) {
            log.error("[A2ABasedAgentDispatcher] Failed to cancel task: remoteTaskId={}", remoteTaskId, e);
            return false;
        }
    }

    @Override
    public Map<String, Object> getResult(String remoteTaskId) {
        Map<String, Object> result = taskResults.get(remoteTaskId);
        if (result == null) {
            String status = taskStatus.get(remoteTaskId);
            if (ActivityStatus.FAILED.matches(status)) {
                return Collections.singletonMap("error", "Task failed, no result available");
            }
            return Collections.singletonMap("status", status != null ? status : "UNKNOWN");
        }
        return result;
    }

    // ===== A2AMessageHandler 接口实现 =====

    @Override
    public void handle(A2AMessage message) {
        if (message == null) return;

        try {
            A2AMessageType type = message.getMessageType();
            Object payload = message.getPayload();

            // 提取 remoteTaskId（优先从 header，其次从 payload）
            String remoteTaskId = message.getHeader("remoteTaskId");
            if (remoteTaskId == null && payload instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> payloadMap = (Map<String, Object>) payload;
                Object obj = payloadMap.get("remoteTaskId");
                if (obj != null) remoteTaskId = obj.toString();
            }

            if (remoteTaskId == null) {
                log.debug("[A2ABasedAgentDispatcher] Received A2A message without remoteTaskId: type={}", type);
                return;
            }

            log.info("[A2ABasedAgentDispatcher] Received A2A callback: type={}, remoteTaskId={}, from={}",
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
                    log.debug("[A2ABasedAgentDispatcher] Unhandled A2A message type: {}", type);
            }
        } catch (Exception e) {
            log.error("[A2ABasedAgentDispatcher] Failed to handle A2A message: {}", e.getMessage(), e);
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

    /** 取非空文本（null/空白 → null，避免用空串做路由键）。 */
    private static String asText(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }
}
