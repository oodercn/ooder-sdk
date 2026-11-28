package net.ooder.sc.client;

import net.ooder.sc.spi.SkillCenterClient;

/**
 * {@link SkillCenterClient} 构造器（**唯一入口**）。
 *
 * <h3>配置键族（唯一；替代旧的 3 族混用）</h3>
 * <table border="1">
 *   <tr><th>键</th><th>默认</th><th>说明</th></tr>
 *   <tr><td>{@code skill.center.url}</td><td>—</td><td>中心基址（**替代 {@code skillCenterUrl}**）</td></tr>
 *   <tr><td>{@code skill.center.token}</td><td>—</td><td>appClient 共享令牌</td></tr>
 *   <tr><td>{@code skill.center.node-name}</td><td>{@code ooder.cluster.node-name}</td><td>节点规范名 {@code <sysId>-<port>}</td></tr>
 *   <tr><td>{@code skill.center.cache.ttl-ms}</td><td>30000</td><td>正缓存</td></tr>
 *   <tr><td>{@code skill.center.cache.negative-ttl-ms}</td><td>5000</td><td>负缓存</td></tr>
 *   <tr><td>{@code skill.center.cache.local-agent-derivation}</td><td>true</td><td>L0 本地地址运算（agent→节点已知即本地出结果）</td></tr>
 *   <tr><td>{@code skill.center.address.poll-interval-ms}</td><td>5000</td><td>B2 变更拉取周期</td></tr>
 *   <tr><td>{@code skill.center.connect-timeout-ms}</td><td>3000</td><td>连接超时</td></tr>
 *   <tr><td>{@code skill.center.read-timeout-ms}</td><td>10000</td><td>读超时</td></tr>
 * </table>
 *
 * <pre>
 *   SkillCenterClient sc = SkillCenterClientBuilder.fromSystemProperties().buildAndStart();
 *   ResolvedTarget t = sc.directory().resolve(AgentAddress.capabilityOnly("bank-statement"));
 *   // start() 内部：register → activate(bootstrap) → login → 地址快照预热 → 订阅(B2/B3/B4)
 * </pre>
 */
public final class SkillCenterClientBuilder {

    private String endpoint;
    private String token;
    private String nodeName;
    private String role = "END_AGENT";
    /** ★ §附A：节点 {@code peerType}（13 值域）；默认 {@code END_AGENT}（缺失会被中心判 INVALID_PARAM）。 */
    private String peerType = "END_AGENT";
    private String credential;
    /**
     * ★ §32：注册上报的能力串（逗号分隔）。留空 ⇒ 按角色表推导（{@code PeerTypeRoles.capabilities(role)}）。
     *
     * <p><b>为什么必须送值</b>：中心 {@code upsertNode} 对 {@code SC_NODE.CAPABILITIES} 是
     * {@code CAPABILITIES=VALUES(CAPABILITIES)} **无条件覆盖**（不像 {@code SC_SKILL} 有
     * {@code COALESCE} 保护）⇒ 注册不送即**清空**线上能力列。故"留空"的语义是
     * "按角色表推导"，**不是**"什么都不发"。</p>
     */
    private String capabilities;

    /** ★ 2026-11-06：对外可达基址（显式配置；非法/缺 host 时由 {@code AdvertiseUrls} 重建）。 */
    private String advertiseUrl;
    /** ★ 2026-11-06：本节点对外 IP（未配置 ⇒ null，由 {@code AdvertiseUrls.detectHost} 探测）。 */
    private String nodeIp;
    /** ★ 2026-11-06：本节点服务端口（未配置 ⇒ 从 nodeName（{@code <sysId>-<port>}）推导）。 */
    private Integer nodePort;
    /** ★ 2026-11-06：节点归属租户（未配置 ⇒ 不上报）。 */
    private String tenant;

    private long cacheTtlMs = 30_000L;
    private long cacheNegativeTtlMs = 5_000L;
    private boolean localAgentDerivation = true;
    private long addressPollIntervalMs = 5_000L;
    private boolean sseEnabled = true;
    private int connectTimeoutMs = 3_000;
    private int readTimeoutMs = 10_000;

    /** 是否在 {@code start()} 时做地址快照预热（中心未落该端点时 404 静默跳过）。 */
    private boolean primeOnStart = true;

    private SkillCenterClientBuilder() {
    }

    public static SkillCenterClientBuilder builder() {
        return new SkillCenterClientBuilder();
    }

    /** 从系统属性读取（键族见类注释）。 */
    public static SkillCenterClientBuilder fromSystemProperties() {
        SkillCenterClientBuilder b = builder();
        b.endpoint = prop("skill.center.url", null);
        b.token = prop("skill.center.token", null);
        b.nodeName = prop("skill.center.node-name", prop("ooder.cluster.node-name", null));
        // ★ §32：能力串（对齐既有生产者键 ⇒ 无损接管）；未配置 ⇒ 由客户端按角色表推导
        b.capabilities = prop("skill.center.capabilities",
                prop("ooder.cluster.registration.capabilities", null));
        // ★ 2026-11-06：注册报文补齐可达性字段（此前 SDK 路径**完全不上报** advertiseUrl ⇒ 跨节点派发缺地址）
        b.advertiseUrl = prop("skill.center.advertise-url",
                prop("SKILL_CENTER_ADVERTISE_URL", null));
        b.nodeIp = prop("skill.center.advertise-ip",
                prop("skill.center.node-ip", null));
        String portText = prop("skill.center.port", null);
        if (portText != null) {
            try {
                b.nodePort = Integer.valueOf(portText);
            } catch (NumberFormatException ignore) {
                b.nodePort = null;
            }
        }
        b.tenant = prop("skill.center.tenant", null);
        b.cacheTtlMs = longProp("skill.center.cache.ttl-ms", 30_000L);
        b.cacheNegativeTtlMs = longProp("skill.center.cache.negative-ttl-ms", 5_000L);
        b.localAgentDerivation = boolProp("skill.center.cache.local-agent-derivation", true);
        b.addressPollIntervalMs = longProp("skill.center.address.poll-interval-ms", 5_000L);
        b.sseEnabled = boolProp("skill.center.address.sse-enabled", true);
        b.connectTimeoutMs = (int) longProp("skill.center.connect-timeout-ms", 3_000L);
        b.readTimeoutMs = (int) longProp("skill.center.read-timeout-ms", 10_000L);
        return b;
    }

    public SkillCenterClientBuilder endpoint(String v) {
        this.endpoint = v;
        return this;
    }

    public SkillCenterClientBuilder token(String v) {
        this.token = v;
        return this;
    }

    public SkillCenterClientBuilder nodeName(String v) {
        this.nodeName = v;
        return this;
    }

    public SkillCenterClientBuilder role(String v) {
        this.role = v;
        return this;
    }

    public SkillCenterClientBuilder peerType(String v) {
        this.peerType = v;
        return this;
    }

    public SkillCenterClientBuilder credential(String v) {
        this.credential = v;
        return this;
    }

    /** ★ §32：显式能力串（逗号分隔）；留空 ⇒ 按角色表推导（见 {@link #capabilities} 字段注释）。 */
    public SkillCenterClientBuilder capabilities(String v) {
        this.capabilities = v;
        return this;
    }

    public String capabilities() {
        return capabilities;
    }

    public SkillCenterClientBuilder cacheTtlMs(long v) {
        this.cacheTtlMs = v;
        return this;
    }

    public SkillCenterClientBuilder cacheNegativeTtlMs(long v) {
        this.cacheNegativeTtlMs = v;
        return this;
    }

    /** L0 本地地址运算开关（agent→节点已知时本地出结果，省一次回源）。 */
    public SkillCenterClientBuilder localAgentDerivation(boolean v) {
        this.localAgentDerivation = v;
        return this;
    }

    /** B2 变更拉取周期（毫秒）。 */
    public SkillCenterClientBuilder addressPollIntervalMs(long v) {
        this.addressPollIntervalMs = v;
        return this;
    }

    /** B1 SSE 推送开关（默认开；关闭 ⇒ 仅 B2/B3/B4）。 */
    public SkillCenterClientBuilder sseEnabled(boolean v) {
        this.sseEnabled = v;
        return this;
    }

    public SkillCenterClientBuilder connectTimeoutMs(int v) {
        this.connectTimeoutMs = v;
        return this;
    }

    public SkillCenterClientBuilder readTimeoutMs(int v) {
        this.readTimeoutMs = v;
        return this;
    }

    public SkillCenterClientBuilder primeOnStart(boolean v) {
        this.primeOnStart = v;
        return this;
    }

    /** ★ 2026-11-06：对外可达基址（合法 URL 原样使用；非法/缺 host ⇒ 由 {@code AdvertiseUrls} 重建）。 */
    public SkillCenterClientBuilder advertiseUrl(String v) {
        this.advertiseUrl = v == null || v.trim().isEmpty() ? null : v.trim();
        return this;
    }

    /** ★ 2026-11-06：本节点对外 IP（不配置则探测）。 */
    public SkillCenterClientBuilder nodeIp(String v) {
        this.nodeIp = v == null || v.trim().isEmpty() ? null : v.trim();
        return this;
    }

    /** ★ 2026-11-06：本节点服务端口（不配置则从 nodeName 的 {@code -<port>} 后缀推导）。 */
    public SkillCenterClientBuilder nodePort(Integer v) {
        this.nodePort = v;
        return this;
    }

    /** ★ 2026-11-06：节点归属租户（不配置则不上报，避免覆盖中心既有值）。 */
    public SkillCenterClientBuilder tenant(String v) {
        this.tenant = v == null || v.trim().isEmpty() ? null : v.trim();
        return this;
    }

    public SkillCenterClient build() {
        return new DefaultSkillCenterClient(this);
    }

    /** 构造并立即接入（等价 {@code build().start()}）。 */
    public SkillCenterClient buildAndStart() {
        return build().start();
    }

    // ==================== 内部 ====================

    private static String prop(String key, String def) {
        String v = System.getProperty(key);
        return (v == null || v.trim().isEmpty()) ? def : v.trim();
    }

    private static long longProp(String key, long def) {
        String v = System.getProperty(key);
        if (v == null || v.trim().isEmpty()) {
            return def;
        }
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean boolProp(String key, boolean def) {
        String v = System.getProperty(key);
        if (v == null || v.trim().isEmpty()) {
            return def;
        }
        return Boolean.parseBoolean(v.trim());
    }

    // ==================== 包内可见 ====================

    String endpoint() {
        return endpoint;
    }

    String token() {
        return token;
    }

    String nodeName() {
        return nodeName;
    }

    String role() {
        return role;
    }

    String peerType() {
        return peerType;
    }

    String credential() {
        return credential;
    }

    long cacheTtlMs() {
        return cacheTtlMs;
    }

    long cacheNegativeTtlMs() {
        return cacheNegativeTtlMs;
    }

    boolean localAgentDerivation() {
        return localAgentDerivation;
    }

    long addressPollIntervalMs() {
        return addressPollIntervalMs;
    }

    boolean sseEnabled() {
        return sseEnabled;
    }

    int connectTimeoutMs() {
        return connectTimeoutMs;
    }

    int readTimeoutMs() {
        return readTimeoutMs;
    }

    boolean primeOnStart() {
        return primeOnStart;
    }

    String advertiseUrl() {
        return advertiseUrl;
    }

    String nodeIp() {
        return nodeIp;
    }

    Integer nodePort() {
        return nodePort;
    }

    String tenant() {
        return tenant;
    }
}
