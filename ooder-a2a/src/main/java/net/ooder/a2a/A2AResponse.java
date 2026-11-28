package net.ooder.a2a;

/**
 * A2A 响应
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
public class A2AResponse {
    
    private String requestId;
    private String fromAgentId;
    private String toAgentId;
    
    private boolean success;
    private Object result;
    private String errorMessage;
    private String errorCode;

    // ★ 2026-10-10（A2A 审计任务 T7）：TASK_RESPONSE 承载分支/人工确认语义 —— 追加**接收侧解析字段**
    //   （保持 success/result/errorMessage 兼容；这些字段存在才填充，缺省 null 不影响既有消费方）。
    //   说明：本组字段仅用于解析/回填（{@code A2AProtocolServiceImpl.completePendingResponse}），
    //   发送侧仍由执行端以 payload 原样构造，{@link #toA2AMessage()} 不序列化它们（避免协议面漂移）。
    /** 执行体语义状态（如 PAUSED / COMPLETED）。 */
    private String status;
    /** 用户所选分支（如 upload_doc / youcheng_sync）。 */
    private String selectedBranch;
    /** 人工确认是否已闭环。 */
    private Boolean humanConfirmed;
    /** 应答来源节点（供精确回投/溯源）。 */
    private String replyNodeId;

    private long responseTime;
    private long createdAt;
    
    public A2AResponse() {
        this.createdAt = System.currentTimeMillis();
    }
    
    public A2AResponse(String requestId, String fromAgentId) {
        this();
        this.requestId = requestId;
        this.fromAgentId = fromAgentId;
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
    
    public boolean isSuccess() {
        return success;
    }
    
    public void setSuccess(boolean success) {
        this.success = success;
    }
    
    public Object getResult() {
        return result;
    }
    
    public void setResult(Object result) {
        this.result = result;
    }
    
    public String getErrorMessage() {
        return errorMessage;
    }
    
    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }
    
    public String getErrorCode() {
        return errorCode;
    }
    
    public void setErrorCode(String errorCode) {
        this.errorCode = errorCode;
    }

    // ★ 2026-10-10（A2A 审计任务 T7）：分支/人工确认语义字段的读写（接收侧解析结果）

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getSelectedBranch() {
        return selectedBranch;
    }

    public void setSelectedBranch(String selectedBranch) {
        this.selectedBranch = selectedBranch;
    }

    public Boolean getHumanConfirmed() {
        return humanConfirmed;
    }

    public void setHumanConfirmed(Boolean humanConfirmed) {
        this.humanConfirmed = humanConfirmed;
    }

    public String getReplyNodeId() {
        return replyNodeId;
    }

    public void setReplyNodeId(String replyNodeId) {
        this.replyNodeId = replyNodeId;
    }

    public long getResponseTime() {
        return responseTime;
    }
    
    public void setResponseTime(long responseTime) {
        this.responseTime = responseTime;
    }
    
    public long getCreatedAt() {
        return createdAt;
    }
    
    public void setCreatedAt(long createdAt) {
        this.createdAt = createdAt;
    }
    
    public static A2AResponse success(String requestId, String fromAgentId, Object result) {
        A2AResponse response = new A2AResponse(requestId, fromAgentId);
        response.setSuccess(true);
        response.setResult(result);
        response.setResponseTime(System.currentTimeMillis());
        return response;
    }
    
    public static A2AResponse failure(String requestId, String fromAgentId, String errorMessage) {
        A2AResponse response = new A2AResponse(requestId, fromAgentId);
        response.setSuccess(false);
        response.setErrorMessage(errorMessage);
        response.setResponseTime(System.currentTimeMillis());
        return response;
    }
    
    public static A2AResponse failure(String requestId, String fromAgentId, String errorCode, String errorMessage) {
        A2AResponse response = failure(requestId, fromAgentId, errorMessage);
        response.setErrorCode(errorCode);
        return response;
    }
    
    public A2AMessage toA2AMessage() {
        A2AMessage message = A2AMessage.builder()
                .messageId(java.util.UUID.randomUUID().toString().replace("-", ""))
                .from(fromAgentId)
                .to(toAgentId)
                .type(A2AMessageType.TASK_RESPONSE)
                .build();
        
        message.setHeader("requestId", requestId);
        message.setPayload(java.util.Map.of(
                "success", success,
                "result", result != null ? result : "",
                "errorMessage", errorMessage != null ? errorMessage : "",
                "responseTime", responseTime
        ));
        
        return message;
    }
    
    @Override
    public String toString() {
        return "A2AResponse{" +
                "requestId='" + requestId + '\'' +
                ", fromAgentId='" + fromAgentId + '\'' +
                ", success=" + success +
                '}';
    }
}
