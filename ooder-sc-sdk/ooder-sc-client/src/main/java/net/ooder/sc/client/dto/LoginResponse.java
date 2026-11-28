package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · login 响应」DTO。
 *
 * <p>{@code {nodeId, sessionId, sessionToken, expiresAt}} —— {@code expiresAt} 为
 * epoch millis（§1.3，字段以 {@code At} 结尾）。</p>
 */
public class LoginResponse {

    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "sessionId")
    private String sessionId;
    @JSONField(name = "sessionToken")
    private String sessionToken;
    @JSONField(name = "expiresAt")
    private Long expiresAt;

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    public Long getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Long expiresAt) {
        this.expiresAt = expiresAt;
    }
}
