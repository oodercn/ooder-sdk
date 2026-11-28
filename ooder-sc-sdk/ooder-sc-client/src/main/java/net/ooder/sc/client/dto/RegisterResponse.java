package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · register 响应」DTO。
 *
 * <p>{@code {nodeId, status:"REGISTERED", accountRef:{accountId, state:"PENDING"}}}
 * —— 注册即得身份**引用**（凭据待 {@code activate} 下发）。</p>
 */
public class RegisterResponse {

    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "status")
    private String status;
    @JSONField(name = "accountRef")
    private AccountRef accountRef;

    /** §2.1：账户引用（不含凭据）。 */
    public static class AccountRef {
        @JSONField(name = "accountId")
        private String accountId;
        @JSONField(name = "state")
        private String state;

        public String getAccountId() {
            return accountId;
        }

        public void setAccountId(String accountId) {
            this.accountId = accountId;
        }

        public String getState() {
            return state;
        }

        public void setState(String state) {
            this.state = state;
        }
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public AccountRef getAccountRef() {
        return accountRef;
    }

    public void setAccountRef(AccountRef accountRef) {
        this.accountRef = accountRef;
    }
}
