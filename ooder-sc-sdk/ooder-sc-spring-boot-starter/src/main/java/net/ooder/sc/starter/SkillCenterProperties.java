package net.ooder.sc.starter;

import net.ooder.sc.client.SkillCenterClientBuilder;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * ★ S5：skillCenter 客户端 **Spring 配置绑定**（**唯一键族** {@code skill.center.*}）。
 *
 * <p>本类与 {@link SkillCenterClientBuilder} 的键族**逐键一一对应**（含默认值）——
 * 即"声明式配置"与"编程式构造"不会漂移：{@link #toBuilder()} 是二者之间**唯一**的桥。</p>
 *
 * <h3>键表</h3>
 * <table border="1">
 *   <tr><th>键</th><th>默认</th><th>说明</th></tr>
 *   <tr><td>{@code skill.center.enabled}</td><td>true</td><td>总开关（false ⇒ 完全不出 bean）</td></tr>
 *   <tr><td>{@code skill.center.auto-start}</td><td>true</td><td>随上下文启动接入（false ⇒ 需手工 {@code start()}）</td></tr>
 *   <tr><td>{@code skill.center.url}</td><td>—</td><td>中心基址（**缺失则不装配 bean**，避免出坏 bean）</td></tr>
 *   <tr><td>{@code skill.center.token}</td><td>—</td><td>appClient 共享令牌</td></tr>
 *   <tr><td>{@code skill.center.node-name}</td><td>见下</td><td>节点规范名 {@code <sysId>-<port>}</td></tr>
 *   <tr><td>{@code skill.center.role} / {@code peer-type}</td><td>END_AGENT</td><td>§附A 值域</td></tr>
 *   <tr><td>{@code skill.center.credential}</td><td>—</td><td>激活凭据（有激活关键字时）</td></tr>
 *   <tr><td>{@code skill.center.capabilities}</td><td>—</td><td>★ §32：注册上报的能力串（逗号分隔）；
 *       留空 ⇒ 按角色表推导。**无损接管必配**（否则会改写线上 {@code SC_NODE.CAPABILITIES}）</td></tr>
 *   <tr><td>{@code skill.center.cache.ttl-ms}</td><td>30000</td><td>正缓存</td></tr>
 *   <tr><td>{@code skill.center.cache.negative-ttl-ms}</td><td>5000</td><td>负缓存</td></tr>
 *   <tr><td>{@code skill.center.cache.local-agent-derivation}</td><td>true</td><td>L0 本地地址运算</td></tr>
 *   <tr><td>{@code skill.center.address.poll-interval-ms}</td><td>5000</td><td>B2 变更拉取周期</td></tr>
 *   <tr><td>{@code skill.center.address.sse-enabled}</td><td>true</td><td>B1 推送开关</td></tr>
 *   <tr><td>{@code skill.center.connect-timeout-ms} / {@code read-timeout-ms}</td><td>3000 / 10000</td><td>传输超时</td></tr>
 * </table>
 *
 * <p><b>node-name 取值链</b>（由 {@link SkillCenterAutoConfiguration#resolveNodeName} 实现）：
 * {@code skill.center.node-name} → {@code ooder.cluster.node-name} →
 * {@code <spring.application.name>-<server.port>} → {@code null}（由客户端告警并回落）。</p>
 */
@ConfigurationProperties(prefix = "skill.center")
public class SkillCenterProperties {

    /** 总开关。 */
    private boolean enabled = true;

    /** 是否随 Spring 上下文自动接入（false ⇒ 消费端自行调用 {@code start()}）。 */
    private boolean autoStart = true;

    /** 中心基址（缺失 ⇒ 不装配 bean）。 */
    private String url;

    /** appClient 共享令牌。 */
    private String token;

    /** 节点规范名（{@code <sysId>-<port>}）。 */
    private String nodeName;

    /**
     * 角色（§附A 值域）。**缺省 null ⇒ 装配时按取值链解析**
     * （见 {@link SkillCenterAutoConfiguration#resolveRole}；末尾回落 {@code END_AGENT}）。
     */
    private String role;

    /**
     * 节点类型（§附A 13 值域；缺失会被中心判 INVALID_PARAM）。
     * **缺省 null ⇒ 装配时随角色解析**（见 {@link SkillCenterAutoConfiguration#resolvePeerType}）。
     */
    private String peerType;

    /** 激活凭据。 */
    private String credential;

    /**
     * ★ §32：**注册上报的能力串**（逗号分隔）。
     *
     * <p><b>为什么需要显式配置</b>：中心 {@code upsertNode} 对 {@code SC_NODE.CAPABILITIES} 是
     * **无条件覆盖** ⇒ 接管时若送出的能力串与既有生产者不同（例如 {@code ROUTE_AGENT} 在线上由
     * {@code ooder-rad} 插件按 {@code ooder.cluster.registration.capabilities} 配置产出），
     * 就会**改写线上能力列**。故**无损接管**要求：把既有值显式配到这里。</p>
     *
     * <p>未配置 ⇒ 由客户端按角色表推导（{@code PeerTypeRoles.capabilities(role)}，非空）。</p>
     */
    private String capabilities;

    private int connectTimeoutMs = 3_000;

    private int readTimeoutMs = 10_000;

    /** 本地缓存口径。 */
    private final Cache cache = new Cache();

    /** 地址通知口径。 */
    private final Address address = new Address();

    /** 本地缓存（对应 {@code skill.center.cache.*}）。 */
    public static class Cache {
        private long ttlMs = 30_000L;
        private long negativeTtlMs = 5_000L;
        private boolean localAgentDerivation = true;

        public long getTtlMs() {
            return ttlMs;
        }

        public void setTtlMs(long ttlMs) {
            this.ttlMs = ttlMs;
        }

        public long getNegativeTtlMs() {
            return negativeTtlMs;
        }

        public void setNegativeTtlMs(long negativeTtlMs) {
            this.negativeTtlMs = negativeTtlMs;
        }

        public boolean isLocalAgentDerivation() {
            return localAgentDerivation;
        }

        public void setLocalAgentDerivation(boolean localAgentDerivation) {
            this.localAgentDerivation = localAgentDerivation;
        }
    }

    /** 地址通知（对应 {@code skill.center.address.*}）。 */
    public static class Address {
        private long pollIntervalMs = 5_000L;
        private boolean sseEnabled = true;

        public long getPollIntervalMs() {
            return pollIntervalMs;
        }

        public void setPollIntervalMs(long pollIntervalMs) {
            this.pollIntervalMs = pollIntervalMs;
        }

        public boolean isSseEnabled() {
            return sseEnabled;
        }

        public void setSseEnabled(boolean sseEnabled) {
            this.sseEnabled = sseEnabled;
        }
    }

    /**
     * 与 {@link SkillCenterClientBuilder} 的**唯一**映射（保证声明式与编程式零漂移）。
     *
     * <p>{@code nodeName} 为空时不覆盖，交由自动配置的取值链决定。</p>
     */
    public SkillCenterClientBuilder toBuilder() {
        SkillCenterClientBuilder b = SkillCenterClientBuilder.builder()
                .endpoint(this.url)
                .token(this.token)
                .role(this.role)
                .peerType(this.peerType)
                .credential(this.credential)
                .cacheTtlMs(cache.getTtlMs())
                .cacheNegativeTtlMs(cache.getNegativeTtlMs())
                .localAgentDerivation(cache.isLocalAgentDerivation())
                .addressPollIntervalMs(address.getPollIntervalMs())
                .sseEnabled(address.isSseEnabled())
                .connectTimeoutMs(connectTimeoutMs)
                .readTimeoutMs(readTimeoutMs);
        if (nodeName != null && !nodeName.trim().isEmpty()) {
            b.nodeName(nodeName.trim());
        }
        // ★ §32：能力串仅在显式配置时覆盖（空白视同未配置 ⇒ 交客户端按角色表推导）
        if (capabilities != null && !capabilities.trim().isEmpty()) {
            b.capabilities(capabilities.trim());
        }
        return b;
    }

    // ==================== getters / setters ====================

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isAutoStart() {
        return autoStart;
    }

    public void setAutoStart(boolean autoStart) {
        this.autoStart = autoStart;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public String getNodeName() {
        return nodeName;
    }

    public void setNodeName(String nodeName) {
        this.nodeName = nodeName;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getPeerType() {
        return peerType;
    }

    public void setPeerType(String peerType) {
        this.peerType = peerType;
    }

    public String getCredential() {
        return credential;
    }

    public void setCredential(String credential) {
        this.credential = credential;
    }

    public String getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(String capabilities) {
        this.capabilities = capabilities;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public Cache getCache() {
        return cache;
    }

    public Address getAddress() {
        return address;
    }
}
