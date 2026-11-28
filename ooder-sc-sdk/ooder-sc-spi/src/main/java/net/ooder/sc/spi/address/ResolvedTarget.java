package net.ooder.sc.spi.address;

import java.util.Objects;

/**
 * 寻址结果：把 {@link AgentAddress} 解析为可投递的**执行体坐标**。
 *
 * <p>不可变值对象；索引/缓存/通知均以 {@link #getAddressKey()} 为键。</p>
 *
 * <p>字段语义对齐中心 {@code POST /api/sc/app/resolve} 响应：
 * {@code {matched, nodeId, agentId, matchedBy, webUrl}}；{@link #getStatus()} 来自
 * 地址快照（{@code /address/snapshot}）或解析回填。</p>
 */
public final class ResolvedTarget {

    private final String addressKey;
    private final String nodeId;
    private final String accountId;
    private final String capability;
    private final String webUrl;
    private final String matchedBy;
    private final long rev;
    private final long resolvedAt;
    private final String status;

    private ResolvedTarget(String addressKey, String nodeId, String accountId, String capability,
                           String webUrl, String matchedBy, long rev, long resolvedAt, String status) {
        this.addressKey = addressKey;
        this.nodeId = nodeId;
        this.accountId = accountId;
        this.capability = capability;
        this.webUrl = webUrl;
        this.matchedBy = matchedBy;
        this.rev = rev;
        this.resolvedAt = resolvedAt;
        this.status = status;
    }

    /** 由中心 {@code resolve} 响应构造。 */
    public static ResolvedTarget of(AgentAddress addr, String nodeId, String accountId,
                                    String webUrl, String matchedBy, long rev) {
        return raw(addr.key(), nodeId, accountId,
                addr.hasCapability() ? addr.getCapability() : null, webUrl, matchedBy, rev, null);
    }

    /** 完整构造（快照/本地派生/测试用）。 */
    public static ResolvedTarget raw(String addressKey, String nodeId, String accountId, String capability,
                                     String webUrl, String matchedBy, long rev, String status) {
        return new ResolvedTarget(addressKey, nodeId, accountId, capability,
                webUrl, matchedBy, rev, System.currentTimeMillis(), status);
    }

    /** 缓存键（= 发起解析的地址键，或快照行的 {@code nodeId|accountId|*}）。 */
    public String getAddressKey() {
        return addressKey;
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getAccountId() {
        return accountId;
    }

    public String getCapability() {
        return capability;
    }

    /** 目标节点基址（用于南向下发/直连）；可能为 null（仅解析出 nodeId）。 */
    public String getWebUrl() {
        return webUrl;
    }

    /** 命中依据（{@code agentId}/{@code nodeId}/{@code skills}/{@code role}/ {@code snapshot}/ {@code local-agent}）。 */
    public String getMatchedBy() {
        return matchedBy;
    }

    /** 解析/快照时的中心地址版本号（用于新鲜度判断）。 */
    public long getRev() {
        return rev;
    }

    public long getResolvedAt() {
        return resolvedAt;
    }

    /** 节点状态（{@code ONLINE}/{@code ACTIVE}/{@code REGISTERED}/{@code OFFLINE}；未知 ⇒ null）。 */
    public String getStatus() {
        return status;
    }

    /** 是否具备可投递坐标（至少要有 nodeId）。 */
    public boolean isDeliverable() {
        return nodeId != null && !nodeId.trim().isEmpty();
    }

    /**
     * 是否"可投递且在线"。
     *
     * <p>状态未知（null/空）⇒ 视为**可用**（不因缺状态而阻断路由）；显式 {@code ONLINE}/{@code ACTIVE} ⇒ 可用；
     * 其余（{@code OFFLINE}/{@code REGISTERED} 等）⇒ 不可用（交由调用方回源或降级）。</p>
     */
    public boolean isOnline() {
        if (status == null || status.trim().isEmpty()) {
            return true;
        }
        String s = status.trim().toUpperCase();
        return "ONLINE".equals(s) || "ACTIVE".equals(s);
    }

    /** 派生地址（回到 {@link AgentAddress} 形态）。 */
    public AgentAddress toAddress() {
        return AgentAddress.of(nodeId, accountId, capability);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ResolvedTarget)) {
            return false;
        }
        ResolvedTarget that = (ResolvedTarget) o;
        return Objects.equals(addressKey, that.addressKey)
                && Objects.equals(nodeId, that.nodeId)
                && Objects.equals(accountId, that.accountId)
                && Objects.equals(capability, that.capability);
    }

    @Override
    public int hashCode() {
        return Objects.hash(addressKey, nodeId, accountId, capability);
    }

    @Override
    public String toString() {
        return "ResolvedTarget{addr=" + addressKey + ", node=" + nodeId
                + ", account=" + accountId + ", webUrl=" + webUrl + ", by=" + matchedBy
                + ", rev=" + rev + ", status=" + status + '}';
    }
}
