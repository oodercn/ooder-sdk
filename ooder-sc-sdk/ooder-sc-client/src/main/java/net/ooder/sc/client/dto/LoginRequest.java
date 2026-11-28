package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · {@code POST /api/sc/node/{id}/login}」请求 DTO。
 *
 * <p>登录主体为 <b>agentAccount</b>：{@code accountId}（取值 = {@code nodeId}）+ {@code credential}
 * （由 {@code activate} 下发）；必填见 §附B。</p>
 */
public class LoginRequest {

    private static final int LEN_128 = 128;

    @JSONField(name = "accountId")
    private String accountId;
    @JSONField(name = "credential")
    private String credential;

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public String getCredential() {
        return credential;
    }

    public void setCredential(String credential) {
        this.credential = credential;
    }

    /** D5：收全错误（§附B：{@code accountId}/{@code credential} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "accountId", accountId, LEN_128);
        DtoValidators.required(errs, "credential", credential, LEN_128);
        return errs;
    }
}
