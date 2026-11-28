package net.ooder.sc.spi.address;

import java.util.Objects;

/**
 * ★ 统一地址 {@code agentAddress}（契约层一等概念，零依赖）。
 *
 * <h3>文法</h3>
 * <pre>
 *   agentAddress = sc://&lt;nodeId&gt;/&lt;accountId&gt;[/&lt;capability&gt;][?skill=&lt;skillId&gt;&amp;v=&lt;rev&gt;]
 *
 *   sc://studio-8104/fin.bank-statement/bank-statement   // P0 精确
 *   sc://studio-8104/*&#47;bank-statement                  // P2 节点内择一
 *   sc://*&#47;fin.bank-statement/bank-statement           // P3 跨节点择一
 *   sc://*&#47;*&#47;bank-statement                         // P4 组播
 * </pre>
 *
 * <h3>六态运算（显式化，替代隐式 7 级优先级）</h3>
 * <table border="1">
 *   <tr><th>规则</th><th>输入</th><th>语义</th></tr>
 *   <tr><td>P0</td><td>nodeId+accountId+capability</td><td>唯一（<b>未命中不回退</b>）</td></tr>
 *   <tr><td>P1</td><td>nodeId+accountId</td><td>唯一</td></tr>
 *   <tr><td>P2</td><td>nodeId+*+capability</td><td>节点内按 strategy 择一</td></tr>
 *   <tr><td>P3</td><td>*+accountId+capability</td><td>跨节点按负载择一</td></tr>
 *   <tr><td>P4</td><td>*+*+capability</td><td>组播（候选集）</td></tr>
 *   <tr><td>P6</td><td>全空</td><td>UNDELIVERABLE（不静默回退）</td></tr>
 * </table>
 *
 * <p>不变式：本类不可变；{@link #key()} 为缓存键（与 {@link #equals(Object)} 同源）。</p>
 *
 * <p>依据：{@code docs/北向协议-服务端与客户端契约-20261010.md} §13.4。</p>
 */
public final class AgentAddress {

    /** 通配段。 */
    public static final String WILDCARD = "*";

    private static final String SCHEME = "sc://";

    private final String nodeId;
    private final String accountId;
    private final String capability;
    private final String skillId;
    private final long rev;

    private AgentAddress(String nodeId, String accountId, String capability, String skillId, long rev) {
        this.nodeId = norm(nodeId);
        this.accountId = norm(accountId);
        this.capability = norm(capability);
        this.skillId = blankToNull(skillId);
        this.rev = rev < 0L ? 0L : rev;
    }

    // ==================== 工厂 ====================

    /** 全量地址（P0）。 */
    public static AgentAddress of(String nodeId, String accountId, String capability) {
        return new AgentAddress(nodeId, accountId, capability, null, 0L);
    }

    /** 节点内 account 地址（P1）。 */
    public static AgentAddress of(String nodeId, String accountId) {
        return new AgentAddress(nodeId, accountId, WILDCARD, null, 0L);
    }

    /** 仅能力段（P4 组播）。 */
    public static AgentAddress capabilityOnly(String capability) {
        return new AgentAddress(WILDCARD, WILDCARD, capability, null, 0L);
    }

    /** 跨节点 account（P3）。 */
    public static AgentAddress accountWide(String accountId, String capability) {
        return new AgentAddress(WILDCARD, accountId, capability, null, 0L);
    }

    /**
     * 解析地址文本。
     *
     * @throws IllegalArgumentException 段数非法（&gt;3）或协议前缀非 {@code sc://}
     */
    public static AgentAddress parse(String text) {
        if (text == null || text.trim().isEmpty()) {
            throw new IllegalArgumentException("agentAddress 为空");
        }
        String s = text.trim();
        if (s.startsWith(SCHEME)) {
            s = s.substring(SCHEME.length());
        } else if (s.contains("://")) {
            throw new IllegalArgumentException("非 sc:// 协议: " + text);
        }
        String query = null;
        int qi = s.indexOf('?');
        if (qi >= 0) {
            query = s.substring(qi + 1);
            s = s.substring(0, qi);
        }
        String[] seg = s.split("/", -1);
        if (seg.length == 0 || seg.length > 3) {
            throw new IllegalArgumentException("agentAddress 段数非法（应为 1~3 段）: " + text);
        }
        String skill = null;
        long rev = 0L;
        if (query != null && !query.isEmpty()) {
            for (String kv : query.split("&")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) {
                    continue;
                }
                String k = kv.substring(0, eq).trim();
                String v = kv.substring(eq + 1).trim();
                if ("skill".equals(k)) {
                    skill = v;
                } else if ("v".equals(k) || "rev".equals(k)) {
                    try {
                        rev = Long.parseLong(v);
                    } catch (NumberFormatException ignore) {
                        // 保留 0，交由调用方按"未指定"处理
                    }
                }
            }
        }
        return new AgentAddress(
                seg.length > 0 ? seg[0] : WILDCARD,
                seg.length > 1 ? seg[1] : WILDCARD,
                seg.length > 2 ? seg[2] : WILDCARD,
                skill, rev);
    }

    // ==================== 访问器 ====================

    public String getNodeId() {
        return nodeId;
    }

    public String getAccountId() {
        return accountId;
    }

    public String getCapability() {
        return capability;
    }

    public String getSkillId() {
        return skillId;
    }

    public long getRev() {
        return rev;
    }

    public boolean hasNode() {
        return !WILDCARD.equals(nodeId);
    }

    public boolean hasAccount() {
        return !WILDCARD.equals(accountId);
    }

    public boolean hasCapability() {
        return !WILDCARD.equals(capability);
    }

    /** 缓存键（稳定、跨节点可对账）。 */
    public String key() {
        return nodeId + "|" + accountId + "|" + capability;
    }

    /**
     * 归属的运算规则（诊断/可观测用）。
     *
     * <p>口径（与契约 §13.4 一致）：</p>
     * <ul>
     *   <li>有 node + 有 account ⇒ 有 capability 为 <b>P0</b>，否则 <b>P1</b>；</li>
     *   <li>只有 node（±capability）⇒ <b>P2</b>「该节点内择一」（"投到该节点"的合法形态）；</li>
     *   <li>无 node 但有 account + capability ⇒ <b>P3</b>；</li>
     *   <li>只有 capability ⇒ <b>P4</b>（组播）；</li>
     *   <li>全空、或"仅 account（无 capability）" ⇒ <b>P6</b>（UNDELIVERABLE，不静默回退）。</li>
     * </ul>
     */
    public Rule rule() {
        if (hasNode() && hasAccount()) {
            return hasCapability() ? Rule.P0_EXACT : Rule.P1_NODE_ACCOUNT;
        }
        if (hasNode()) {
            return Rule.P2_NODE_CAPABILITY;
        }
        if (hasAccount() && hasCapability()) {
            return Rule.P3_ACCOUNT_CAPABILITY;
        }
        if (hasCapability()) {
            return Rule.P4_CAPABILITY_ONLY;
        }
        return Rule.P6_UNDELIVERABLE;
    }

    /** 本轮可选附加（skill）——不改写本对象，返回新实例。 */
    public AgentAddress withSkill(String skill, long rev) {
        return new AgentAddress(nodeId, accountId, capability, skill, rev);
    }

    /** 回写为地址文本。 */
    public String toUri() {
        StringBuilder sb = new StringBuilder(SCHEME)
                .append(nodeId).append('/').append(accountId);
        if (hasCapability()) {
            sb.append('/').append(capability);
        }
        if (skillId != null || rev > 0L) {
            sb.append('?');
            if (skillId != null) {
                sb.append("skill=").append(skillId);
            }
            if (rev > 0L) {
                if (skillId != null) {
                    sb.append('&');
                }
                sb.append("v=").append(rev);
            }
        }
        return sb.toString();
    }

    // ==================== 六态运算规则 ====================

    /** 地址运算规则（P0–P6；P5 为本地别名归一，不落此枚举）。 */
    public enum Rule {
        P0_EXACT("P0", "nodeId+accountId+capability 精确"),
        P1_NODE_ACCOUNT("P1", "nodeId+accountId（默认能力）"),
        P2_NODE_CAPABILITY("P2", "nodeId+*+capability（节点内择一）"),
        P3_ACCOUNT_CAPABILITY("P3", "*+accountId+capability（跨节点择一）"),
        P4_CAPABILITY_ONLY("P4", "*+*+capability（组播）"),
        P6_UNDELIVERABLE("P6", "全空 ⇒ UNDELIVERABLE（不静默回退）");

        private final String code;
        private final String description;

        Rule(String code, String description) {
            this.code = code;
            this.description = description;
        }

        public String getCode() {
            return code;
        }

        public String getDescription() {
            return description;
        }
    }

    // ==================== Object ====================

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof AgentAddress)) {
            return false;
        }
        AgentAddress that = (AgentAddress) o;
        return nodeId.equals(that.nodeId)
                && accountId.equals(that.accountId)
                && capability.equals(that.capability)
                && Objects.equals(skillId, that.skillId)
                && rev == that.rev;
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeId, accountId, capability, skillId, rev);
    }

    @Override
    public String toString() {
        return toUri();
    }

    // ==================== 内部 ====================

    private static String norm(String s) {
        return (s == null || s.trim().isEmpty()) ? WILDCARD : s.trim();
    }

    private static String blankToNull(String s) {
        return (s == null || s.trim().isEmpty()) ? null : s.trim();
    }
}
