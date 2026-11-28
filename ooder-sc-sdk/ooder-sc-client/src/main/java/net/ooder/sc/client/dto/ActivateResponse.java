package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · activate 响应」DTO。
 *
 * <p>{@code {nodeId, status:"ACTIVE", bootstrap(→§2.1.3), agentAccount:{…}}}
 * —— 口令校验通过后**正式下发身份**。{@code bootstrap} 与 clone 共用同一构造（§2.1.3 / T1.9）。</p>
 */
public class ActivateResponse {

    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "status")
    private String status;
    @JSONField(name = "bootstrap")
    private Bootstrap bootstrap;
    @JSONField(name = "agentAccount")
    private AgentAccount agentAccount;

    /** §2.1.3：节点自举参数（activate 与 clone 共用；缺失字段省略）。 */
    public static class Bootstrap {
        @JSONField(name = "heartbeatIntervalMs")
        private Long heartbeatIntervalMs;
        @JSONField(name = "nodeOfflineTtlMs")
        private Long nodeOfflineTtlMs;
        @JSONField(name = "skillReportPath")
        private String skillReportPath;
        @JSONField(name = "kbAddressPath")
        private String kbAddressPath;
        @JSONField(name = "clonePath")
        private String clonePath;

        // ==================== ★ 2026-10-12（S2a）：地址面（接入自描述） ====================
        // ⚠️ 必须在此**显式声明**：中心以 `ProtocolJson.convert(map, ActivateResponse.class)`
        //    **投影**响应，DTO 未声明的字段会被**静默丢弃**（实测踩过：bootstrap 只回 5 字段，
        //    客户端读不到 addressRev/addressStreamPath ⇒ B1/B2 订阅无从建立）。
        @JSONField(name = "addressResolvePath")
        private String addressResolvePath;
        @JSONField(name = "addressSnapshotPath")
        private String addressSnapshotPath;
        @JSONField(name = "addressVersionPath")
        private String addressVersionPath;
        @JSONField(name = "addressChangesPath")
        private String addressChangesPath;
        @JSONField(name = "addressStreamPath")
        private String addressStreamPath;
        @JSONField(name = "addressRev")
        private Long addressRev;
        @JSONField(name = "addressTtlMs")
        private Long addressTtlMs;
        @JSONField(name = "notifyChannels")
        private List<String> notifyChannels;
        @JSONField(name = "protocolVersion")
        private String protocolVersion;

        public Long getHeartbeatIntervalMs() {
            return heartbeatIntervalMs;
        }

        public void setHeartbeatIntervalMs(Long heartbeatIntervalMs) {
            this.heartbeatIntervalMs = heartbeatIntervalMs;
        }

        public Long getNodeOfflineTtlMs() {
            return nodeOfflineTtlMs;
        }

        public void setNodeOfflineTtlMs(Long nodeOfflineTtlMs) {
            this.nodeOfflineTtlMs = nodeOfflineTtlMs;
        }

        public String getSkillReportPath() {
            return skillReportPath;
        }

        public void setSkillReportPath(String skillReportPath) {
            this.skillReportPath = skillReportPath;
        }

        public String getKbAddressPath() {
            return kbAddressPath;
        }

        public void setKbAddressPath(String kbAddressPath) {
            this.kbAddressPath = kbAddressPath;
        }

        public String getClonePath() {
            return clonePath;
        }

        public void setClonePath(String clonePath) {
            this.clonePath = clonePath;
        }

        // ==================== ★ S2a 地址面访问器 ====================

        public String getAddressResolvePath() {
            return addressResolvePath;
        }

        public void setAddressResolvePath(String addressResolvePath) {
            this.addressResolvePath = addressResolvePath;
        }

        public String getAddressSnapshotPath() {
            return addressSnapshotPath;
        }

        public void setAddressSnapshotPath(String addressSnapshotPath) {
            this.addressSnapshotPath = addressSnapshotPath;
        }

        public String getAddressVersionPath() {
            return addressVersionPath;
        }

        public void setAddressVersionPath(String addressVersionPath) {
            this.addressVersionPath = addressVersionPath;
        }

        public String getAddressChangesPath() {
            return addressChangesPath;
        }

        public void setAddressChangesPath(String addressChangesPath) {
            this.addressChangesPath = addressChangesPath;
        }

        public String getAddressStreamPath() {
            return addressStreamPath;
        }

        public void setAddressStreamPath(String addressStreamPath) {
            this.addressStreamPath = addressStreamPath;
        }

        public Long getAddressRev() {
            return addressRev;
        }

        public void setAddressRev(Long addressRev) {
            this.addressRev = addressRev;
        }

        public Long getAddressTtlMs() {
            return addressTtlMs;
        }

        public void setAddressTtlMs(Long addressTtlMs) {
            this.addressTtlMs = addressTtlMs;
        }

        public List<String> getNotifyChannels() {
            return notifyChannels;
        }

        public void setNotifyChannels(List<String> notifyChannels) {
            this.notifyChannels = notifyChannels;
        }

        public String getProtocolVersion() {
            return protocolVersion;
        }

        public void setProtocolVersion(String protocolVersion) {
            this.protocolVersion = protocolVersion;
        }
    }

    /** §2.1：正式下发的 agentAccount（含凭据）。 */
    public static class AgentAccount {
        @JSONField(name = "accountId")
        private String accountId;
        @JSONField(name = "nodeId")
        private String nodeId;
        @JSONField(name = "roleId")
        private String roleId;
        @JSONField(name = "orgId")
        private String orgId;
        @JSONField(name = "strategy")
        private String strategy;
        @JSONField(name = "skillIds")
        private List<String> skillIds;
        @JSONField(name = "credential")
        private String credential;

        public String getAccountId() {
            return accountId;
        }

        public void setAccountId(String accountId) {
            this.accountId = accountId;
        }

        public String getNodeId() {
            return nodeId;
        }

        public void setNodeId(String nodeId) {
            this.nodeId = nodeId;
        }

        public String getRoleId() {
            return roleId;
        }

        public void setRoleId(String roleId) {
            this.roleId = roleId;
        }

        public String getOrgId() {
            return orgId;
        }

        public void setOrgId(String orgId) {
            this.orgId = orgId;
        }

        public String getStrategy() {
            return strategy;
        }

        public void setStrategy(String strategy) {
            this.strategy = strategy;
        }

        public List<String> getSkillIds() {
            return skillIds;
        }

        public void setSkillIds(List<String> skillIds) {
            this.skillIds = skillIds;
        }

        public String getCredential() {
            return credential;
        }

        public void setCredential(String credential) {
            this.credential = credential;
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

    public Bootstrap getBootstrap() {
        return bootstrap;
    }

    public void setBootstrap(Bootstrap bootstrap) {
        this.bootstrap = bootstrap;
    }

    public AgentAccount getAgentAccount() {
        return agentAccount;
    }

    public void setAgentAccount(AgentAccount agentAccount) {
        this.agentAccount = agentAccount;
    }
}
