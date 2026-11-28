package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · {@code POST /api/sc/node/{id}/session/renew}」请求 DTO。
 *
 * <p>续期会话：携带当前 {@code sessionToken}（由 login 签发）。必填见 §2.1。</p>
 */
public class SessionRenewRequest {

    private static final int LEN_128 = 128;

    @JSONField(name = "sessionToken")
    private String sessionToken;

    public String getSessionToken() {
        return sessionToken;
    }

    public void setSessionToken(String sessionToken) {
        this.sessionToken = sessionToken;
    }

    /** D5：{@code sessionToken} 必填。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "sessionToken", sessionToken, LEN_128);
        return errs;
    }
}
