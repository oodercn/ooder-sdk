package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · session/renew 响应」DTO。
 *
 * <p>{@code {sessionToken, expiresAt}} —— {@code expiresAt} 为 epoch millis（§1.3）。</p>
 */
public class SessionRenewResponse {

    @JSONField(name = "sessionToken")
    private String sessionToken;
    @JSONField(name = "expiresAt")
    private Long expiresAt;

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
