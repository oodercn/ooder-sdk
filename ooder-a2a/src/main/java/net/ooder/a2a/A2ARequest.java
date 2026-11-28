package net.ooder.a2a;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A2A 请求
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class A2ARequest {
    
    private String requestId;
    private String fromAgentId;
    private String toAgentId;
    private String sceneGroupId;

    /**
     * ★ P4(2026-10-01) 显式目标节点（寻址接线）：请求方可先经统一寻址（{@code AgentDirectoryService.resolve}）
     * 解析出承载节点 nodeId 后显式声明，{@link #toA2AMessage()} 透传到
     * {@link A2AMessage#getTargetNodeId()}；协议栈据此优先定向（取代"仅靠目录反查"的隐式路径）。
     * 为空时保持既有行为（协议栈按目录反查 nodeId）。
     */
    private String targetNodeId;

    private String action;
    private Map<String, Object> parameters = new HashMap<>();

    /**
     * ★ 2026-09-27（P2A 跨节点闭环）：请求头（随 {@link #toA2AMessage()} 透传到 {@link A2AMessage#getHeaders()}）。
     *
     * <p><b>为什么需要</b>：跨节点请求必须在 {@code headers.replyNodeId} 声明发起节点，
     * 执行端（{@code FinanceTaskRequestHandler#sendResponse}）据此把 {@code TASK_RESPONSE}
     * 定向回投到发起节点；缺失时响应无法解析目标节点 → UNDELIVERABLE → 发起端 pending future 必超时。</p>
     */
    private Map<String, Object> headers = new HashMap<>();
    
    private long timeout = 30000;

    /**
     * ★ 2026-11-07（G5 投递确认快速失败）：**受理回执等待上限**（毫秒），0 = 不启用（旧行为）。
     *
     * <p>语义：发出请求后，若在该窗口内**既没有收到执行端 {@code TASK_STATUS(ACCEPTED)} 回执，
     * 也没有收到 {@code TASK_RESPONSE}**，立即以 {@code UNDELIVERABLE} 失败完成 future，
     * 不再空等到 {@link #timeout}。收到受理回执则继续按 {@link #timeout} 等最终结果
     * （远端节点存活但任务本身耗时长的场景不受影响）。</p>
     */
    private long deliveryTimeout = 0;

    private long createdAt;
    
    public A2ARequest() {
        this.requestId = java.util.UUID.randomUUID().toString().replace("-", "");
        this.createdAt = System.currentTimeMillis();
    }
    
    public A2ARequest(String fromAgentId, String toAgentId, String action) {
        this();
        this.fromAgentId = fromAgentId;
        this.toAgentId = toAgentId;
        this.action = action;
    }
    
    public String getRequestId() {
        return requestId;
    }
    
    public void setRequestId(String requestId) {
        this.requestId = requestId;
    }
    
    public String getFromAgentId() {
        return fromAgentId;
    }
    
    public void setFromAgentId(String fromAgentId) {
        this.fromAgentId = fromAgentId;
    }
    
    public String getToAgentId() {
        return toAgentId;
    }
    
    public void setToAgentId(String toAgentId) {
        this.toAgentId = toAgentId;
    }
    
    public String getSceneGroupId() {
        return sceneGroupId;
    }
    
    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public String getTargetNodeId() {
        return targetNodeId;
    }

    public void setTargetNodeId(String targetNodeId) {
        this.targetNodeId = targetNodeId;
    }
    
    public String getAction() {
        return action;
    }
    
    public void setAction(String action) {
        this.action = action;
    }
    
    public Map<String, Object> getParameters() {
        return parameters;
    }
    
    public void setParameters(Map<String, Object> parameters) {
        this.parameters = parameters;
    }
    
    public void setParameter(String key, Object value) {
        this.parameters.put(key, value);
    }
    
    @SuppressWarnings("unchecked")
    public <T> T getParameter(String key) {
        return (T) this.parameters.get(key);
    }
    
    public long getTimeout() {
        return timeout;
    }
    
    public void setTimeout(long timeout) {
        this.timeout = timeout;
    }

    public long getDeliveryTimeout() {
        return deliveryTimeout;
    }

    public void setDeliveryTimeout(long deliveryTimeout) {
        this.deliveryTimeout = deliveryTimeout;
    }
    
    public long getCreatedAt() {
        return createdAt;
    }
    
    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }

    public Map<String, Object> getHeaders() {
        return headers;
    }

    public void setHeaders(Map<String, Object> headers) {
        this.headers = headers != null ? headers : new HashMap<>();
    }

    public void setHeader(String key, Object value) {
        if (key != null) {
            this.headers.put(key, value);
        }
    }

    @SuppressWarnings("unchecked")
    public <T> T getHeader(String key) {
        return (T) this.headers.get(key);
    }

    public A2AMessage toA2AMessage() {
        A2AMessage message = A2AMessage.builder()
                .messageId(requestId)
                .from(fromAgentId)
                .to(toAgentId)
                .sceneGroupId(sceneGroupId)
                // ★ 2026-09-28（智能体发言人气泡断链修复）：**会话号必须落到 message.conversationId**。
                //   此前仅作为 parameters.conversationId 放进 payload，而事件装配 buildEventData 读的是
                //   `m.getConversationId()` ⇒ 恒 null ⇒ SseA2AEventPort 既不落会话（persistToConversation）
                //   也不按会话路由（pushWithIndependentEventName）⇒ chat 面板永远收不到 agent 发言人气泡。
                //   合成号（`a2a:{agentId}:{ts}`，无真实会话时的兜底）不参与路由，避免产生幽灵会话记录。
                .conversationId(realConversationId())
                .type(A2AMessageType.TASK_REQUEST)
                .payload(buildPayload())
                .build();
        // ★ 2026-09-27（P2A 跨节点闭环）：请求头透传（如 replyNodeId → 执行端定向回投）
        if (headers != null) {
            for (Map.Entry<String, Object> e : headers.entrySet()) {
                message.setHeader(e.getKey(), e.getValue());
            }
        }
        // ★ P4(2026-10-01) 显式目标节点（寻址接线）：有值时透传，协议栈 resolveTargetNodeId 优先采纳；
        //   为空时保持既有行为（协议栈按目录反查 nodeId）。
        if (targetNodeId != null && !targetNodeId.trim().isEmpty()) {
            message.setTargetNodeId(targetNodeId.trim());
        }
        return message;
    }

    /**
     * ★ 2026-10-07：构造请求 payload（{@code {action, parameters}}）。
     *
     * <p><b>为什么不再用 {@code Map.of}</b>：{@code Map.of} 的键值**都不允许 null**，
     * 而 {@code action} 完全可能是缺省的（例：REST 侧 {@code POST /api/studio/a2a/request}
     * 只给 {@code parameters:{op:...}}，op 才是业务语义，{@code action} 只是标签）。
     * 一旦为 null，{@code Map.of} 抛 {@code NullPointerException}，且异常 message 为 null ——
     * 调用方只能看到一个没有原因的 {@code REQUEST_FAILED}，极难定位。
     * 故改用 {@link LinkedHashMap}：允许 action 为 null，消费者按需回退到 {@code parameters.op}
     * （{@code BrowserTaskRequestHandler#normalizePayload} 正是这么做的）。</p>
     */
    private Map<String, Object> buildPayload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("action", action);
        payload.put("parameters", parameters != null ? parameters : new HashMap<String, Object>());
        return payload;
    }

    /** 合成会话号前缀（{@code A2aSendTool}/{@code FinanceTaskRequestHandler} 在无真实会话时的兜底形态）。 */
    private static final String SYNTHETIC_CONV_PREFIX = "a2a:";

    /**
     * 取**真实**会话号：{@code parameters.conversationId} 且非合成兜底号。
     *
     * <p>合成号只用于执行端实例绑定记账，不应作为 SSE 路由键/会话归属 —— 否则会在
     * {@code chat_message} 写入不可达会话的幽灵记录。</p>
     */
    private String realConversationId() {
        if (parameters == null) {
            return null;
        }
        Object v = parameters.get("conversationId");
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty() || s.startsWith(SYNTHETIC_CONV_PREFIX)) {
            return null;
        }
        return s;
    }
    
    public static A2ARequest fromA2AMessage(A2AMessage message) {
        A2ARequest request = new A2ARequest();
        request.setRequestId(message.getMessageId());
        request.setFromAgentId(message.getFromAgentId());
        request.setToAgentId(message.getToAgentId());
        request.setSceneGroupId(message.getSceneGroupId());
        
        if (message.getPayload() instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) message.getPayload();
            request.setAction((String) payload.get("action"));
            @SuppressWarnings("unchecked")
            Map<String, Object> params = (Map<String, Object>) payload.get("parameters");
            if (params != null) {
                request.setParameters(params);
            }
        }
        
        return request;
    }
    
    @Override
    public String toString() {
        return "A2ARequest{" +
                "requestId='" + requestId + '\'' +
                ", fromAgentId='" + fromAgentId + '\'' +
                ", toAgentId='" + toAgentId + '\'' +
                ", action='" + action + '\'' +
                '}';
    }
}
