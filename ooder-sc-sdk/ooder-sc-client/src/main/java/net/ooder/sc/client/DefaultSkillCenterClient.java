package net.ooder.sc.client;

import net.ooder.sc.client.internal.AddressSubscriber;
import net.ooder.sc.client.internal.AgentAddressCache;
import net.ooder.sc.client.internal.ScHttp;
import net.ooder.sc.client.internal.ScResponse;
import net.ooder.sc.client.internal.ScTransport;
import net.ooder.sc.client.dto.RegisterRequest;
import net.ooder.sc.spi.ScException;
import net.ooder.sc.spi.SkillCenterClient;
import net.ooder.sc.spi.address.AddressChangeListener;
import net.ooder.sc.spi.address.AddressNotifyPort;
import net.ooder.sc.spi.address.AddressResolverPort;
import net.ooder.sc.spi.address.AgentAddress;
import net.ooder.sc.spi.address.ResolvedTarget;
import net.ooder.sc.spi.catalog.CatalogPort;
import net.ooder.sc.spi.catalog.ReadResult;
import net.ooder.sc.spi.node.NodeSnapshotPort;
import net.ooder.sc.spi.uplink.Uplink;
import net.ooder.sc.client.skillcenter.AdvertiseUrls;
import net.ooder.sc.client.skillcenter.PeerTypeRoles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link SkillCenterClient} 默认实现。
 *
 * <h3>落地状态</h3>
 * <ul>
 *   <li>✅ <b>Access</b>：register / activate / login / heartbeat（真实 HTTP）</li>
 *   <li>✅ <b>Directory</b>：L0 本地运算 → L1 缓存 → 负缓存 → 回源 {@code POST /api/sc/app/resolve}</li>
 *   <li>✅ <b>Address</b>：**B2 拉取 + B3 心跳捎带 + B4 TTL 兜底**（B1 SSE 待中心 S2c）；
 *       快照预热 {@code /address/snapshot}</li>
 *   <li>✅ 精准失效（{@code AddressKeys} 口径）与接入自检（{@code diagnostics()}）</li>
 *   <li>⏳ <b>Uplink</b>（skills/scene/kb/roster/summary）：门面暴露列 S2c</li>
 * </ul>
 */
public final class DefaultSkillCenterClient implements SkillCenterClient {

    private static final Logger log = LoggerFactory.getLogger(DefaultSkillCenterClient.class);

    /** 兜底路径（S2 起优先取 bootstrap 下发值）。 */
    private static final String P_REGISTER = "/api/sc/node/register";
    private static final String P_ACTIVATE = "/api/sc/node/%s/activate";
    private static final String P_LOGIN = "/api/sc/node/%s/login";
    private static final String P_HEARTBEAT = "/api/sc/node/%s/heartbeat";
    private static final String P_RESOLVE = "/api/sc/app/resolve";
    private static final String P_SNAPSHOT = "/api/sc/app/address/snapshot";
    private static final String P_VERSION = "/api/sc/app/address/version";
    private static final String P_CHANGES = "/api/sc/app/address/changes";
    private static final String P_STREAM = "/api/sc/app/address/stream";
    /** ★ §29：appClient 读面探活端点（{@code GET /api/sc/app/nodes}，最轻的读面）。 */
    private static final String P_NODES = "/api/sc/app/nodes";
    /** ★ S3 目录读面（运营/诊断 · 状态保全）：驻留层清单。 */
    private static final String P_SKILLS = "/api/sc/app/skills";
    /** 目录层归一视图（每 skillId 一行）。 */
    private static final String P_CATALOG = "/api/sc/app/catalog";
    /** agent 名册镜像。 */
    private static final String P_AGENTS = "/api/sc/app/agents";
    /** REV 增量变更流（含墓碑）。 */
    private static final String P_SKILL_CHANGES = "/api/sc/app/skills/changes";
    /** 技能分类（协议面，覆盖 /api/v1/categories）。 */
    private static final String P_CATEGORIES = "/api/sc/app/categories";
    /** 场景目录（SDK 兼容面；协议面暂无等价端点）。 */
    private static final String P_V1_SCENES = "/api/v1/scenes";
    /** 管理统计聚合（admin 层，需 X-Cluster-Admin-Token）。 */
    private static final String P_ADMIN_STATS = "/api/sc/admin/stats";

    private final ScHttp http;
    private final AgentAddressCache cache;
    private final String nodeName;
    private final String role;
    private final String peerType;
    private final String credential;
    /** ★ §32：显式能力串（逗号分隔）；空 ⇒ 由 {@link PeerTypeRoles#capabilities(String)} 推导。 */
    private final String capabilities;
    /** ★ 2026-11-06：注册报文的可达性字段（此前**完全不上报** ⇒ 中心按地址跨节点派发时缺 host/port）。 */
    private final String advertiseUrl;
    private final String nodeIp;
    private final Integer nodePort;
    private final String tenant;
    private final boolean primeOnStart;
    private final long addressPollIntervalMs;
    private final boolean sseEnabled;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private volatile AddressSubscriber subscriber;

    private volatile String nodeId;
    private volatile String accountId;
    /** ★ 激活下发的账户凭据（**唯一铸权时机**；实测：login 必须回传 accountId+credential）。 */
    private volatile String accountCredential;
    private volatile String sessionToken;
    private volatile long rev;
    /** ★ §29：是否配置了 appClient 静态令牌（决定读面探活是否有意义）。 */
    private final boolean appTokenConfigured;
    /** ★ §29：appClient 读面探活结论（供 {@link #diagnostics()}/运维端点；未探活为 {@code NOT_PROBED}）。 */
    private volatile String appReadFace = "NOT_PROBED";
    private volatile Map<String, Object> bootstrap = Collections.emptyMap();

    DefaultSkillCenterClient(SkillCenterClientBuilder b) {
        this(b, new ScTransport(b.endpoint(), b.token(), b.connectTimeoutMs(), b.readTimeoutMs()));
    }

    /** 测试/高级用途：注入 HTTP 实现（内存桩）。 */
    DefaultSkillCenterClient(SkillCenterClientBuilder b, ScHttp http) {
        this.http = http;
        this.cache = new AgentAddressCache(b.cacheTtlMs(), b.cacheNegativeTtlMs(), b.localAgentDerivation());
        String nn = b.nodeName();
        if (nn == null) {
            nn = "sc-node";
            log.warn("[sc] skill.center.node-name 未配置（亦无 ooder.cluster.node-name）⇒ 回落 {}；"
                    + "注册后中心将以此为准，多实例会重名", nn);
        }
        this.nodeName = nn;
        this.nodeId = nn;
        this.role = b.role();
        this.peerType = canonicalPeerType(b.peerType());
        this.credential = b.credential();
        this.capabilities = b.capabilities();
        this.advertiseUrl = b.advertiseUrl();
        this.nodeIp = b.nodeIp();
        this.nodePort = b.nodePort() != null ? b.nodePort() : derivePort(this.nodeName);
        this.tenant = b.tenant();
        this.primeOnStart = b.primeOnStart();
        this.addressPollIntervalMs = b.addressPollIntervalMs();
        this.sseEnabled = b.sseEnabled();
        String appToken = b.token();
        this.appTokenConfigured = appToken != null && !appToken.trim().isEmpty();
    }

    // ==================== 生命周期 ====================

    /**
     * ★ 2026-11-11（start 假接入修复）：{@code peerType} 必须落在中心值域 ——
     * 中心 {@code POST /api/sc/node/register} 边界对 peerType 做 {@code oneOf}
     * （{@link RegisterRequest#PEER_TYPES}），旧别名 {@code STUDIO_AGENT}/{@code SCENE_AGENT}
     * 会被 400 {@code INVALID_PARAM} 拒绝（实测：studio-8399 首次接入即败于此，见 SC 日志
     * "peerType 非法"）。此处按 {@link PeerTypeRoles#canonicalBusinessRole} 归一
     * （与中心 {@code NodeRegistrationEngine.normalizeRoles} 同源）；仍非法 ⇒ 回落 {@code END_AGENT}。
     */
    private static String canonicalPeerType(String v) {
        String c = PeerTypeRoles.canonicalBusinessRole(v);
        c = c == null ? null : c.trim().toUpperCase(java.util.Locale.ROOT);
        if (c != null && RegisterRequest.PEER_TYPES.contains(c)) {
            return c;
        }
        log.warn("[sc] peerType 非法({}) ⇒ 回落 END_AGENT（中心值域：{}）", v, RegisterRequest.PEER_TYPES);
        return "END_AGENT";
    }

    @Override
    public SkillCenterClient start() {
        if (!started.compareAndSet(false, true)) {
            return this;
        }
        try {
            access().register();
            access().activate();
            access().login();
        } catch (RuntimeException e) {
            // ★ 2026-11-11（实测缺陷 · start 假接入）：闸门**必须回滚** ——
            //   否则首次接入失败（如中心 400 INVALID_PARAM）后 started 恒为 true，
            //   此后每次 start() 都在上一行直接 return：调用方拿到 ok=true 却从未注册。
            started.set(false);
            throw e;
        }
        if (primeOnStart) {
            primeSnapshot();
        }
        // ★ §29：appClient 读面探活 —— 把"best-effort 静默归一为空"变成**可见信号**。
        //   绝不阻断启动（全部吞异常、只记 WARN），仅暴露结论。
        probeAppReadFace();
        // ★ S2b/S2c：订阅（B1 推送 → B2 拉取 → B3 心跳捎带 → B4 TTL 兜底）
        AddressSubscriber s = new AddressSubscriber(http, cache, changesPath(), streamPath(),
                addressPollIntervalMs, sseEnabled);
        subscriber = s;
        s.start(rev, null);
        log.info("[sc] 接入完成: node={}, account={}, rev={}, channels={}, agents={}, {}",
                nodeId, accountId, s.currentRev(), s.activeChannels(), cache.agentCount(), cache.statsEx());
        return this;
    }

    @Override
    public void close() {
        // ★ 2026-11-11：放开接入闸门 ⇒ /stop 之后再次 start() 能真正重连（原先被 CAS 永久挡住）。
        started.set(false);
        try {
            AddressSubscriber s = subscriber;
            if (s != null) {
                s.stop();
            }
            log.info("[sc] 已关闭: node={}, {}", nodeId, cache.statsEx());
        } catch (Throwable t) {
            log.debug("[sc] 关闭异常（忽略）: {}", t.toString());
        }
    }

    @Override
    public Map<String, Object> bootstrap() {
        return bootstrap;
    }

    /** ★ 接入自检（供启动日志/运维端点打印）：身份 + 配置 + 订阅 + 缓存。 */
    public Map<String, Object> diagnostics() {
        AddressSubscriber s = subscriber;
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        m.put("nodeId", nodeId);
        m.put("accountId", accountId);
        m.put("loggedIn", sessionToken != null && !sessionToken.isEmpty());
        m.put("bootstrapFields", bootstrap.size());
        m.put("addressRev", rev);
        m.put("channels", s == null ? "[ttl]" : s.activeChannels());
        m.put("pushEnabled", s != null && s.isPushEnabled());
        m.put("polls", s == null ? 0L : s.pollCount());
        m.put("appliedChanges", s == null ? 0L : s.appliedCount());
        m.put("cache", cache.statsEx().toString());
        m.put("agents", cache.agentCount());
        m.put("appReadFace", appReadFace);
        return m;
    }

    /**
     * ★ §29（2026-10-13）：**appClient 读面探活** —— §28 缺陷的**通用解法**。
     *
     * <p>为什么需要：读面（{@code /api/sc/app/**}）一律 **best-effort**（失败 ⇒ 空表、不外抛），
     * 这是对的（负载不可用不得阻断路由），但代价是**令牌用错 / 认证未装配**这类故障
     * 会**完全静默**（表现为"中心没数据"，而非报错）。§28 的 sessionToken 误用正是如此：
     * 单测与开发态中心**都**发现不了。</p>
     *
     * <p>故在接入末尾做一次**最轻的读面探活**，失败即 WARN 并给出可执行提示，
     * 结论写入 {@link #diagnostics()} 的 {@code appReadFace}（运维端点可见）。
     * <b>绝不外抛、绝不阻断启动</b>；未配置 app 令牌 ⇒ 跳过（避免噪声）。</p>
     */
    private void probeAppReadFace() {
        if (!appTokenConfigured) {
            appReadFace = "SKIPPED(no app token)";
            log.info("[sc] appClient 读面探活跳过：未配置 app 令牌（skill.center.token）");
            return;
        }
        try {
            ScResponse r = http.get(P_NODES);
            if (r.is2xx()) {
                appReadFace = "OK";
                log.info("[sc] appClient 读面探活 OK（{}）", P_NODES);
                return;
            }
            String code = errCode(r);
            appReadFace = "FAILED:" + r.getStatus() + (code == null ? "" : ":" + code);
            log.warn("[sc] ⚠ appClient 读面探活失败: status={}, errorCode={} ⇒ 节点快照/负载类读面将"
                    + "**静默归一为空**（不报错）。请核：① skill.center.token 是否为**集群/应用令牌**"
                    + "（**不是** nodeClient 的 sessionToken，见 §28）；② 中心 JDSServer 认证是否已装配",
                    r.getStatus(), code);
        } catch (ScException e) {
            // ★ 关键（**本地测试实测踩过**）：中心的错误信封 {ok:false,errorCode,…} 会被 ScTransport
            //   **转成 ScException 抛出**（**不是**返回非 2xx 响应）⇒ 必须在此归类；
            //   否则"鉴权失败"会被误报成"中心不可达"，**恰好丢掉本探活的诊断价值**（§36）。
            //   仅 LOCAL_*（连接/超时/解析）才算不可达。
            String code = e.getErrorCode() == null ? "SC_ERROR" : e.getErrorCode();
            if (code.startsWith("LOCAL_")) {
                appReadFace = "UNREACHABLE";
                log.warn("[sc] ⚠ appClient 读面探活不可达（读面将静默为空）: {}", e.getMessage());
            } else {
                appReadFace = "FAILED:" + (e.getHttpStatus() > 0 ? e.getHttpStatus() : "?") + ":" + code;
                log.warn("[sc] ⚠ appClient 读面探活失败: status={}, errorCode={} ⇒ 节点快照/负载类读面将"
                        + "**静默归一为空**（不报错）。请核：① skill.center.token 是否为**集群/应用令牌**"
                        + "（**不是** nodeClient 的 sessionToken，见 §28）；② 中心 JDSServer 认证是否已装配",
                        e.getHttpStatus(), code);
            }
        } catch (Throwable t) {
            appReadFace = "UNREACHABLE";
            log.warn("[sc] ⚠ appClient 读面探活异常（读面将静默为空）: {}", t.toString());
        }
    }

    /** 从错误响应取 {@code errorCode}（如 {@code JDS_AUTH_FAILED} / {@code TOKEN_REQUIRED}）。 */
    private static String errCode(ScResponse r) {
        Map<String, Object> b = r.getBody();
        Object c = b == null ? null : b.get("errorCode");
        return c == null ? null : String.valueOf(c);
    }

    // ==================== 能力域 ====================

    private final Access ACCESS = new AccessImpl();
    private final AddressResolverPort DIRECTORY = new DirectoryImpl();
    private final AddressNotifyPort ADDRESS = new AddressImpl();
    private final Uplink UPLINK = new UplinkImpl();
    private final NodeSnapshotPort NODES = new NodeSnapshotImpl();
    private final CatalogPort CATALOG = new CatalogImpl();

    @Override
    public Access access() {
        return ACCESS;
    }

    @Override
    public AddressResolverPort directory() {
        return DIRECTORY;
    }

    @Override
    public AddressNotifyPort address() {
        return ADDRESS;
    }

    @Override
    public Uplink uplink() {
        return UPLINK;
    }

    @Override
    public NodeSnapshotPort nodes() {
        return NODES;
    }

    @Override
    public CatalogPort catalog() {
        return CATALOG;
    }

    // ==================== ⑤ 节点快照（只读，best-effort） ====================

    /**
     * ★ 2026-10-13（阶段3 · 切流）：节点快照 —— **只做传输与形态归一**。
     *
     * <p>口径与 {@code uplink()} 相反：读操作 <b>best-effort</b> —— 未配置 app 令牌 / 鉴权失败 /
     * 非 2xx / 形态不符 / 异常一律返回**空列表，绝不外抛**（调用方按"无数据"回落；
     * 负载不可用不得阻断路由）。<b>不缓存</b>（TTL 归消费方）、
     * <b>不解释负载字段</b>（加权公式属消费方策略）。</p>
     *
     * <p><b>令牌</b>：本类是 appClient 读面 ⇒ 送静态 app 令牌（`skill.center.token`），
     * <b>与 nodeClient 写的 {@code sessionToken} 不同</b>（见 {@code nodes()} 内注释）。</p>
     */
    private final class NodeSnapshotImpl implements NodeSnapshotPort {

        @Override
        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> nodes() {
            // ★ 令牌口径（**实测踩过，勿改**）：`/api/sc/app/**` 是 **appClient** 读面 ——
            //   中心 `ScTokenAuthFilter` 对 P_APP 走 `JdsClusterAuthPort.authenticate(token)`，
            //   要的是**配置的 app 令牌**（`skill.center.token`，由 ScTransport 自动附），
            //   **不是** nodeClient 登录后的 `sessionToken`（写操作才用它）。
            //   故经 `http.get(...)`（= `exchange(..., staticToken)`，与 `directory().resolve()` 同路）；
            //   若误传 sessionToken ⇒ 中心 `JDS_AUTH_FAILED` ⇒ best-effort 静默吞成空表
            //   ⇒ **负载择优静默失效**（不报错，最难查）。
            //   读面亦**不依赖登录**（appClient 凭静态令牌即可），故无 "未登录" 前置门。
            try {
                ScResponse r = http.get(P_NODES);
                if (!r.is2xx()) {
                    return Collections.emptyList();
                }
                Map<String, Object> body = r.getBody();
                Object list = body == null ? null : body.get("nodes");
                if (!(list instanceof List)) {
                    return Collections.emptyList();
                }
                List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
                for (Object o : (List<Object>) list) {
                    if (o instanceof Map) {
                        out.add((Map<String, Object>) o);
                    }
                }
                return out;
            } catch (Throwable t) {
                log.debug("[sc] 节点快照获取失败（按空处理，调用方回落）: {}", t.toString());
                return Collections.emptyList();
            }
        }

        @Override
        public Map<String, Object> node(String nodeId) {
            if (nodeId == null || nodeId.trim().isEmpty()) {
                return null;
            }
            String key = nodeId.trim();
            for (Map<String, Object> n : nodes()) {
                Object id = n.get("nodeId");
                if (id != null && key.equals(String.valueOf(id).trim())) {
                    return n;
                }
            }
            return null;
        }
    }

    // ==================== ⑥ 目录读面（运营/诊断 · 状态保全） ====================

    /**
     * ★ S3（2026-10-13，**console 归一接线**）：目录读面 —— 中心读端点的**唯一传输**。
     *
     * <p>与 {@link NodeSnapshotImpl} 的口径差异：本端口服务**运营/诊断视图**（console 管理台），
     * 消费方必须能区分「中心没数据」与「中心不可达/鉴权失败」⇒ **状态保全**
     * （失败返回 {@code ok=false + 上游状态码}，不静默、不外抛）、**形态保全**
     * （中心原始响应体直接透传，不做字段解释）。</p>
     *
     * <p>令牌：{@code /api/sc/app/**} 与 {@code /api/v1/scenes} 走 {@code http.get/post}
     * （静态 app 令牌自动附）；{@code /api/sc/admin/stats} 另需
     * {@code X-Cluster-Admin-Token}（调用方每次显式传入，本 SDK 不持有管理令牌）。</p>
     */
    private final class CatalogImpl implements CatalogPort {

        @Override
        public ReadResult skills(String capability, String agentId, String nodeId) {
            StringBuilder q = new StringBuilder();
            appendParam(q, "capability", capability);
            appendParam(q, "agentId", agentId);
            appendParam(q, "nodeId", nodeId);
            return read(P_SKILLS + q.toString());
        }

        @Override
        public ReadResult catalogView() {
            return read(P_CATALOG);
        }

        @Override
        public ReadResult agents() {
            return read(P_AGENTS);
        }

        @Override
        public ReadResult nodes() {
            return read(P_NODES);
        }

        @Override
        public ReadResult skillChanges(long since) {
            return read(P_SKILL_CHANGES + "?since=" + since);
        }

        @Override
        public ReadResult categories() {
            return read(P_CATEGORIES);
        }

        @Override
        public ReadResult scenes() {
            return read(P_V1_SCENES);
        }

        @Override
        public ReadResult adminStats(String clusterAdminToken) {
            Map<String, String> hdrs = new LinkedHashMap<String, String>();
            if (clusterAdminToken != null && !clusterAdminToken.trim().isEmpty()) {
                hdrs.put("X-Cluster-Admin-Token", clusterAdminToken.trim());
            }
            return read(P_ADMIN_STATS, hdrs);
        }

        @Override
        public ReadResult resolve(Map<String, Object> request) {
            try {
                ScResponse r = http.post(P_RESOLVE,
                        request == null ? new LinkedHashMap<String, Object>() : request);
                return ReadResult.of(r.is2xx(), r.getStatus(), r.getBody());
            } catch (ScException e) {
                return local(e);
            }
        }

        // ==================== ★ P4 步1（只增）：已存在端点 ====================

        @Override
        public ReadResult skills(String capability, String agentId, String nodeId, String sceneId) {
            StringBuilder q = new StringBuilder();
            appendParam(q, "capability", capability);
            appendParam(q, "agentId", agentId);
            appendParam(q, "nodeId", nodeId);
            appendParam(q, "sceneId", sceneId);
            return read(P_SKILLS + q.toString());
        }

        @Override
        public ReadResult skill(String skillId, String version) {
            if (skillId == null || skillId.trim().isEmpty()) {
                return ReadResult.of(false, 0, null);
            }
            StringBuilder q = new StringBuilder();
            appendParam(q, "version", version);
            return read(P_SKILLS + "/" + encPath(skillId.trim()) + q.toString());
        }

        @Override
        public ReadResult skillVersions(String skillId) {
            if (skillId == null || skillId.trim().isEmpty()) {
                return ReadResult.of(false, 0, null);
            }
            return read(P_SKILLS + "/" + encPath(skillId.trim()) + "/versions");
        }

        @Override
        public ReadResult skillManifest(String skillId) {
            if (skillId == null || skillId.trim().isEmpty()) {
                return ReadResult.of(false, 0, null);
            }
            return read(P_SKILLS + "/" + encPath(skillId.trim()) + "/manifest");
        }

        @Override
        public ReadResult searchSkills(String query, java.util.List<String> tags) {
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            if (query != null && !query.trim().isEmpty()) {
                body.put("query", query.trim());
            }
            if (tags != null && !tags.isEmpty()) {
                body.put("tags", tags);
            }
            try {
                ScResponse r = http.post(P_SKILLS + "/search", body);
                return ReadResult.of(r.is2xx(), r.getStatus(), r.getBody());
            } catch (ScException e) {
                return local(e);
            }
        }
    }

    /** 路径段编码（复用 `URLEncoder`，异常时原样返回 —— 与 SDK 其它客户端同口径 ✓）。 */
    private static String encPath(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** GET 读面（静态 app 令牌自动附；状态保全，不外抛）。 */
    private ReadResult read(String path) {
        return read(path, null);
    }

    private ReadResult read(String path, Map<String, String> extraHeaders) {
        try {
            ScResponse r = extraHeaders == null ? http.get(path) : http.get(path, extraHeaders);
            return ReadResult.of(r.is2xx(), r.getStatus(), r.getBody());
        } catch (ScException e) {
            return local(e);
        }
    }

    /** 本地/传输异常 → 失败结果（body 携带 errorCode/message；status 0 = 连接类）。 */
    private static ReadResult local(ScException e) {
        return ReadResult.failure(e.getHttpStatus(), e.getErrorCode(), e.getMessage());
    }

    /** ★ 2026-11-06：可达性告警只打一次（register/heartbeat 周期调用不刷屏）。 */
    private final AtomicBoolean advertiseWarned = new AtomicBoolean(false);

    private void warnOnce(String prefix, String node) {
        if (advertiseWarned.compareAndSet(false, true)) {
            log.warn("{}{}）；请配置 -Dskill.center.advertise-url=http://<可达host>:<port> 或 "
                    + "-Dskill.center.advertise-ip/-Dskill.center.port", prefix, node);
        }
    }

    /**
     * ★ 2026-11-06：未显式配置端口时，按节点命名约定 {@code <sysId>-<port>} 推导
     * （与 {@link SkillCenterClientBuilder} 文档口径一致）；推导不出 ⇒ {@code null}。
     */
    private static Integer derivePort(String nodeName) {
        if (nodeName == null) {
            return null;
        }
        int dash = nodeName.lastIndexOf('-');
        if (dash <= 0 || dash == nodeName.length() - 1) {
            return null;
        }
        try {
            int p = Integer.parseInt(nodeName.substring(dash + 1).trim());
            return p > 0 && p <= 65535 ? Integer.valueOf(p) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 追加查询参数（null/空白跳过；UTF-8 恒可用，异常按约定不可达仍显式抛出不静默）。 */
    private static void appendParam(StringBuilder q, String key, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        try {
            q.append(q.length() == 0 ? '?' : '&')
                    .append(key).append('=')
                    .append(java.net.URLEncoder.encode(value.trim(), "UTF-8"));
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 编码不可用", e);
        }
    }

    // ==================== ④ 上行上报（nodeClient 写） ====================

    /** 统一写操作：附 {@code sessionToken}，非 2xx 抛带 {@code errors[]} 的异常。 */
    private Map<String, Object> write(String method, String path, Map<String, Object> payload) {
        String token = sessionToken;
        if (token == null || token.isEmpty()) {
            throw new ScException("NOT_LOGGED_IN",
                    "nodeClient 写操作需先 login（sessionToken 缺失）: " + path);
        }
        ScResponse r = http.exchange(method, path,
                payload == null ? new LinkedHashMap<String, Object>() : payload, token);
        if (!r.is2xx()) {
            throw new ScException("UPLINK_FAILED",
                    "上报失败: " + method + " " + path + " status=" + r.getStatus() + " body=" + r.getBody(),
                    r.getStatus());
        }
        return r.getBody();
    }

    private final class UplinkImpl implements Uplink {

        @Override
        public Map<String, Object> reportSkills(Map<String, Object> payload) {
            return write("PUT", "/api/sc/node/" + nodeId + "/skills", payload);
        }

        @Override
        public Map<String, Object> reportScene(Map<String, Object> payload) {
            return write("POST", "/api/sc/node/report/scene", payload);
        }

        @Override
        public Map<String, Object> reportKb(Map<String, Object> payload) {
            return write("POST", "/api/sc/node/report/kb", payload);
        }

        @Override
        public Map<String, Object> reportKbAddress(Map<String, Object> payload) {
            return write("POST", "/api/sc/node/report/kb-address", payload);
        }

        @Override
        public Map<String, Object> reportRoster(Map<String, Object> payload) {
            return write("POST", "/api/sc/node/report/roster", payload);
        }

        @Override
        public Map<String, Object> reportSummary(Map<String, Object> payload) {
            return write("POST", "/api/sc/node/report/summary", payload);
        }
    }

    // ==================== ① 接入 ====================

    private final class AccessImpl implements Access {

        @Override
        public String nodeId() {
            return nodeId;
        }

        @Override
        public String accountId() {
            return accountId;
        }

        @Override
        public String sessionToken() {
            return sessionToken;
        }

        @Override
        public boolean isLoggedIn() {
            return sessionToken != null && !sessionToken.isEmpty();
        }

        /**
         * ★ 2026-11-06（空桩闭合）：对外可达基址 —— 与 {@code SkillCenterNodeReporter} **同一口径**
         * （{@link AdvertiseUrls#resolve}）：合法即用、非法重建、探测不到 host ⇒ 不上报（WARN 一次）。
         */
        private String effectiveAdvertiseUrl() {
            if (nodePort == null && (advertiseUrl == null || advertiseUrl.trim().isEmpty())) {
                // 端口未知且未显式配置 ⇒ 无法构造合法服务地址，宁可不上报
                warnOnce("[sc] advertiseUrl 未上报：nodePort 与 skill.center.advertise-url 均未配置（node=", nodeId);
                return null;
            }
            String resolved = AdvertiseUrls.resolve(advertiseUrl, nodeIp, nodePort);
            if (resolved == null) {
                warnOnce("[sc] advertiseUrl 未上报：候选非法且探测不到非回环 host（node=", nodeId);
            }
            return resolved;
        }

        /** 本节点 webUrl（ip+port 可得时才给；否则 null，不伪造）。 */
        private String webUrlOf() {
            if (nodeIp == null || nodePort == null) {
                return null;
            }
            return AdvertiseUrls.scheme() + "://" + AdvertiseUrls.formatHost(nodeIp) + ":" + nodePort;
        }

        private List<String> capabilityList() {
            String src = capabilities;
            if (src == null || src.trim().isEmpty()) {
                src = PeerTypeRoles.capabilities(role);
            }
            List<String> out = new ArrayList<String>();
            for (String s : src.split(",")) {
                String t = s.trim();
                if (!t.isEmpty()) {
                    out.add(t);
                }
            }
            return out;
        }

        /**
         * ★ 2026-11-05（SC 接线补齐 P0）：对外可达基址。
         *
         * <p>旧 {@code SkillCenterNodeReporter} 每次注册/心跳都上报 {@code advertiseUrl}；
         * SDK 此前**完全不上报** ⇒ 切流后中心侧端点只能沿用旧值，IP/端口变化不生效，
         * 跨节点按该节点投递可能落空。此处复用 {@link AdvertiseUrls} 单一解析口径。</p>
         */
        private String advertiseUrl() {
            String configured = System.getProperty("skill.center.advertise-url");
            if (configured == null || configured.trim().isEmpty()) {
                configured = System.getenv("SKILL_CENTER_ADVERTISE_URL");
            }
            return AdvertiseUrls.resolve(configured, null, portOfNodeId(nodeId));
        }

        /** 节点 web 基址：显式配置优先，否则本机回环 + nodeId 端口（与旧 reporter 同口径）。 */
        private String webUrl() {
            String configured = prop("skill.center.web-url", null);
            if (configured != null && !configured.trim().isEmpty()) {
                return configured.trim();
            }
            Integer p = portOfNodeId(nodeId);
            return p == null ? null : "http://127.0.0.1:" + p;
        }

        /** 主机名（中心 HOST_NAME 列；取不到返回 null，不写）。 */
        private String hostName() {
            try {
                return java.net.InetAddress.getLocalHost().getHostName();
            } catch (Exception e) {
                return null;
            }
        }

        /** 读 {@code skill.center.*}：系统属性优先，回落同名环境变量（点→下划线、去横线、大写）。 */
        private String prop(String key, String def) {
            String v = System.getProperty(key);
            if (v == null || v.trim().isEmpty()) {
                String envKey = key.toUpperCase(java.util.Locale.ROOT).replace('.', '_').replace('-', '_');
                v = System.getenv(envKey);
            }
            return (v == null || v.trim().isEmpty()) ? def : v.trim();
        }

        /** 从节点规范名 {@code <sysId>-<port>} 取端口；取不到 ⇒ null（不带端口）。 */
        private Integer portOfNodeId(String id) {
            if (id == null) {
                return null;
            }
            int i = id.lastIndexOf('-');
            if (i < 0 || i == id.length() - 1) {
                return null;
            }
            try {
                return Integer.valueOf(id.substring(i + 1));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        public Map<String, Object> register() {
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            body.put("nodeId", nodeId);
            // ★ §附B 必填：nodeName（**实测踩过**：缺失 ⇒ 中心 400 {ok:false,errorCode:INVALID_PARAM}）
            body.put("nodeName", nodeName);
            // ★ 2026-11-05（P0）：中心 upsert 对这些列是**无条件覆盖**（`APP_NAME=VALUES(...)`），
            //   SDK 不送就会被清成 NULL（实测 studio-8014 的 APP_NAME/DOMAIN_ID/ORG_ID/WEB_URL 被清空）。
            //   这里按旧 reporter 同口径补齐（值可由 `skill.center.*` 系统属性/环境变量覆盖）。
            body.put("appName", prop("skill.center.app-name", "ooder"));
            body.put("domainId", prop("skill.center.domain-id", "default"));
            body.put("orgId", prop("skill.center.org-id", "ooder"));
            body.put("tenant", prop("skill.center.tenant", "default"));
            String url = webUrl();
            if (url != null && !url.isEmpty()) {
                body.put("webUrl", url);
            }
            body.put("ip", prop("skill.center.ip", "127.0.0.1"));
            Integer np = portOfNodeId(nodeId);
            if (np != null) {
                body.put("port", np);
            }
            String hn = hostName();
            if (hn != null && !hn.isEmpty()) {
                body.put("hostName", hn);
            }
            // 对外基址（`COALESCE` 保护，缺失也不会写坏）
            String adv = advertiseUrl();
            if (adv != null && !adv.isEmpty()) {
                body.put("advertiseUrl", adv);
            }
            if (role != null) {
                body.put("role", role);
            }
            if (peerType != null) {
                body.put("peerType", peerType);
            }
            // ★ §32（**无损接管前提**）：中心 `upsertNode` 对 SC_NODE.CAPABILITIES 是**无条件覆盖**
            //   （`CAPABILITIES=VALUES(CAPABILITIES)`，无 COALESCE 保护，与 SC_SKILL 不同）
            //   ⇒ 注册不送会**清空**线上能力列；故**必送**（显式配置优先，否则按角色表推导，绝不空）。
            List<String> caps = capabilityList();
            if (!caps.isEmpty()) {
                body.put("capabilities", caps);
            }
            // ★ 2026-11-06（空桩闭合）：可达性字段 —— 注册时补齐，否则中心 SC_NODE 无地址，
            //   跨节点派发只能退回"本节点直连"或判 UNDELIVERABLE。
            if (nodeIp != null) {
                body.put("ip", nodeIp);
            }
            if (nodePort != null) {
                body.put("port", nodePort);
            }
            if (tenant != null) {
                body.put("tenant", tenant);
            }
            String webUrl = webUrlOf();
            if (webUrl != null) {
                body.put("webUrl", webUrl);
            }
            String resolvedAdvertise = effectiveAdvertiseUrl();
            if (resolvedAdvertise != null) {
                body.put("advertiseUrl", resolvedAdvertise);
            }
            ScResponse r = http.post(P_REGISTER, body);
            if (!r.is2xx()) {
                throw new ScException("REGISTER_FAILED",
                        "register 失败: status=" + r.getStatus() + ", body=" + r.getBody(), r.getStatus());
            }
            String returned = r.str("nodeId");
            if (returned != null && !returned.trim().isEmpty()) {
                nodeId = returned.trim();
            }
            log.info("[sc] register ok: node={}, status={}", nodeId, r.str("status"));
            return r.getBody();
        }

        @Override
        public Map<String, Object> activate() {
            return activate(credential);
        }

        @SuppressWarnings("unchecked")
        @Override
        public Map<String, Object> activate(String credentialOrNull) {
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            if (credentialOrNull != null && !credentialOrNull.trim().isEmpty()) {
                // ★ 2026-11-05（协议对齐，替代“双字段兜底”）：
                //   《北向协议-服务端与客户端契约-20261010》§activate 的请求体是 **`{keyword}`**，
                //   SDK 此前只送 `credential` 属协议漂移 —— 中心新旧实现都认 `keyword`，
                //   因此这里只送规范字段，不再依赖“双送”兼容。
                body.put("keyword", credentialOrNull.trim());
            }
            ScResponse r = http.post(String.format(P_ACTIVATE, nodeId), body);
            if (!r.is2xx()) {
                throw new ScException("ACTIVATE_FAILED",
                        "activate 失败: status=" + r.getStatus() + ", body=" + r.getBody(), r.getStatus());
            }
            Object boot = r.getBody().get("bootstrap");
            if (boot instanceof Map) {
                bootstrap = Collections.unmodifiableMap(new LinkedHashMap<String, Object>((Map<String, Object>) boot));
                Object rv = bootstrap.get("addressRev");
                if (rv instanceof Number) {
                    rev = ((Number) rv).longValue();
                }
            } else {
                bootstrap = Collections.emptyMap();
            }
            Object acc = r.getBody().get("agentAccount");
            if (acc instanceof Map) {
                Map<String, Object> accMap = (Map<String, Object>) acc;
                Object aid = accMap.get("accountId");
                if (aid != null) {
                    accountId = String.valueOf(aid);
                }
                // ★ 捕获激活下发的凭据 —— login 必须回传（否则中心 400：accountId/credential 必填）
                Object cred = accMap.get("credential");
                if (cred != null && !String.valueOf(cred).trim().isEmpty()) {
                    accountCredential = String.valueOf(cred).trim();
                }
            }
            log.info("[sc] activate ok: node={}, account={}, credentialIssued={}, bootstrapFields={}",
                    nodeId, accountId, accountCredential != null, bootstrap.size());
            return r.getBody();
        }

        @Override
        public Map<String, Object> login() {
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            // ★ 账户主体登录（协议 P1）：accountId + credential **必填**（§附B）；
            //   凭据优先取"激活下发"的那一份（唯一铸权时机），其次取构造器显式配置。
            String acc = accountId != null ? accountId : nodeId;
            body.put("accountId", acc);
            String cred = accountCredential;
            if (cred == null && credential != null && !credential.trim().isEmpty()) {
                cred = credential.trim();
            }
            if (cred == null) {
                throw new ScException("LOGIN_NO_CREDENTIAL",
                        "登录缺少 credential：请先 activate（中心在激活时下发 agentAccount.credential），"
                            + "或经 SkillCenterClientBuilder.credential(...) 显式配置");
            }
            body.put("credential", cred);
            ScResponse r = http.post(String.format(P_LOGIN, nodeId), body);
            if (!r.is2xx()) {
                throw new ScException("LOGIN_FAILED",
                        "login 失败: status=" + r.getStatus() + ", body=" + r.getBody(), r.getStatus());
            }
            String token = r.str("sessionToken");
            if (token == null) {
                token = r.str("token");
            }
            if (token != null && !token.trim().isEmpty()) {
                sessionToken = token.trim();
            }
            log.info("[sc] login ok: node={}, sessionToken={}", nodeId,
                    sessionToken == null ? "null" : sessionToken.substring(0, Math.min(8, sessionToken.length())) + "…");
            return r.getBody();
        }

        @Override
        public Map<String, Object> heartbeat() {
            // ★ 2026-11-05：心跳带上对外基址（与旧 reporter 同口径），避免切流后端点不再刷新
            Map<String, Object> hb = new LinkedHashMap<String, Object>();
            String adv = advertiseUrl();
            if (adv != null && !adv.isEmpty()) {
                hb.put("advertiseUrl", adv);
            }
            ScResponse r = http.exchange("PUT", String.format(P_HEARTBEAT, nodeId), hb, sessionToken);
            if (!r.is2xx()) {
                log.warn("[sc] heartbeat 非 2xx: status={}, body={}", r.getStatus(), r.getBody());
                return r.getBody();
            }
            // ★ B3 捎带：心跳响应 addressRev 前进 ⇒ 触发即时拉取
            long centerRev = r.lng("addressRev", 0L);
            if (centerRev > 0L) {
                rev = Math.max(rev, centerRev);
                AddressSubscriber s = subscriber;
                if (s != null) {
                    s.onHeartbeat(centerRev);
                }
            }
            return r.getBody();
        }
    }

    // ==================== ② 寻址 ====================

    private final class DirectoryImpl implements AddressResolverPort {

        @Override
        public ResolvedTarget resolve(AgentAddress addr) {
            if (addr == null) {
                return null;
            }
            if (addr.rule() == AgentAddress.Rule.P6_UNDELIVERABLE) {
                log.debug("[sc] 地址全空 ⇒ UNDELIVERABLE（不静默回退）");
                return null;
            }
            String key = addr.key();
            ResolvedTarget[] out = new ResolvedTarget[1];
            AgentAddressCache.Lookup lk = cache.lookup(key, out);
            if (lk == AgentAddressCache.Lookup.HIT) {
                return out[0];
            }
            if (lk == AgentAddressCache.Lookup.NEGATIVE) {
                return null;
            }
            // ★ L0 本地地址运算（agent 承载节点已知 ⇒ 本地出结果，不打中心）
            ResolvedTarget local = cache.deriveLocal(addr);
            if (local != null) {
                log.debug("[sc] 本地地址运算命中: addr={} ⇒ node={}（省一次回源）", key, local.getNodeId());
                return local;
            }
            return fetch(addr, key);
        }

        @Override
        public List<ResolvedTarget> resolveCandidates(AgentAddress addr) {
            if (addr == null || addr.rule() == AgentAddress.Rule.P6_UNDELIVERABLE) {
                return Collections.emptyList();
            }
            ResolvedTarget t = resolve(addr);   // 单点（含 L0 本地运算 + L1 缓存）
            if (t != null) {
                return Collections.singletonList(t);
            }
            // 单点无解 ⇒ 可能是**组播地址**（只给 capability/role）⇒ 取中心候选集
            return fetchCandidates(addr);
        }

        /** 单点/组播共用的回源请求体（{@code agentId/nodeId/skills} 三键按需带）。 */
        private Map<String, Object> resolveRequest(AgentAddress addr) {
            Map<String, Object> req = new LinkedHashMap<String, Object>();
            if (addr.hasAccount()) {
                req.put("agentId", addr.getAccountId());
            }
            if (addr.hasNode()) {
                req.put("nodeId", addr.getNodeId());
            }
            if (addr.hasCapability()) {
                req.put("skills", Collections.singletonList(addr.getCapability()));
            }
            return req;
        }

        /** 单点响应 → 可投递目标（缺 {@code nodeId} ⇒ {@code null}）。 */
        private ResolvedTarget singleTarget(ScResponse r, AgentAddress addr) {
            ResolvedTarget t = ResolvedTarget.of(addr, r.str("nodeId"),
                    r.str("agentId") != null ? r.str("agentId") : addr.getAccountId(),
                    r.str("webUrl"), r.str("matchedBy"), rev);
            return t.isDeliverable() ? t : null;
        }

        /**
         * ★ 2026-10-13（**线上实测发现的缺口**）：**组播寻址回源**。
         *
         * <p>中心对"只给 {@code skills} / {@code role}"（无 agentId、无 nodeId）的响应是
         * <b>在线候选集</b>，形如：
         * <pre>{@code {"matched":true,"multicast":true,"matchedBy":"skills-multicast",
         *          "candidates":[{"nodeId":"bpm-5340","skillId":"mcp-server"}],"count":N}}</pre>
         * —— **没有顶层 {@code nodeId}**。原 {@link #fetch} 只读顶层 {@code nodeId} ⇒ 判"不可投递"
         * 并**写负缓存** ⇒ 能力寻址**永远 null**（线上 {@code resolve(capabilityOnly)} 实测 null 才暴露）。</p>
         *
         * <p>故按 SPI 契约单独一条路返回**候选集**；<b>不写单点缓存</b>（候选集随在线状态变化，
         * 且单点负缓存会掩盖新上线的候选）。</p>
         */
        private List<ResolvedTarget> fetchCandidates(AgentAddress addr) {
            try {
                ScResponse r = http.post(P_RESOLVE, resolveRequest(addr));
                if (!r.is2xx()) {
                    log.debug("[sc] resolveCandidates 非 2xx: addr={}, status={}", addr.key(), r.getStatus());
                    return Collections.emptyList();
                }
                List<ResolvedTarget> out = new ArrayList<ResolvedTarget>();
                Object cands = r.getBody() == null ? null : r.getBody().get("candidates");
                if (cands instanceof List) {
                    for (Object o : (List<?>) cands) {
                        if (!(o instanceof Map)) {
                            continue;
                        }
                        Object nid = ((Map<?, ?>) o).get("nodeId");
                        if (nid == null || String.valueOf(nid).trim().isEmpty()) {
                            continue;
                        }
                        out.add(ResolvedTarget.of(addr, String.valueOf(nid).trim(),
                                addr.getAccountId(), null, r.str("matchedBy"), rev));
                    }
                }
                if (out.isEmpty() && r.bool("matched")) {
                    ResolvedTarget t = singleTarget(r, addr);   // 非组播命中也兼容
                    if (t != null) {
                        out.add(t);
                    }
                }
                log.debug("[sc] resolveCandidates: addr={} ⇒ {} 个候选（matchedBy={}）",
                        addr.key(), out.size(), r.str("matchedBy"));
                return out;
            } catch (ScException e) {
                log.warn("[sc] resolveCandidates 失败（不阻断路由）: addr={}, err={}", addr.key(), e.getMessage());
                return Collections.emptyList();
            }
        }

        @Override
        public void invalidate(String addressKey) {
            cache.invalidate(addressKey);
        }

        @Override
        public void invalidateAll() {
            cache.invalidateAll();
        }

        @Override
        public CacheStats stats() {
            return cache.stats();
        }

        /** 回源中心（唯一寻址入口）。 */
        private ResolvedTarget fetch(AgentAddress addr, String key) {
            cache.countFetch();
            Map<String, Object> req = resolveRequest(addr);
            try {
                ScResponse r = http.post(P_RESOLVE, req);
                if (!r.is2xx()) {
                    cache.countFetchFailed();
                    log.debug("[sc] resolve 非 2xx: addr={}, status={}", key, r.getStatus());
                    return null;
                }
                if (r.bool("matched")) {
                    ResolvedTarget t = singleTarget(r, addr);
                    if (t != null) {
                        cache.putHit(key, t);
                        log.debug("[sc] resolve 命中: addr={} ⇒ node={} by={}", key, t.getNodeId(), t.getMatchedBy());
                        return t;
                    }
                    if (r.bool("multicast")) {
                        // ★ 组播响应（只给 capability/role）：**单点语义无唯一答案** ⇒ 返回 null，
                        //   且**刻意不写负缓存**（否则会掩盖新上线的候选）。候选集走 resolveCandidates()。
                        log.debug("[sc] resolve 为组播响应 ⇒ 单点无唯一答案，请用 resolveCandidates(): addr={}", key);
                        return null;
                    }
                    log.debug("[sc] resolve 命中但缺 nodeId（不可投递）: addr={}", key);
                    cache.putMiss(key);
                    return null;
                }
                cache.putMiss(key);
                log.debug("[sc] resolve 未命中（负缓存）: addr={}, reason={}", key, r.str("reason"));
                return null;
            } catch (ScException e) {
                cache.countFetchFailed();
                // 中心不可达 ⇒ 不阻断：不清缓存、不写负缓存（避免把"临时不可达"固化成"确知不存在"）
                if ("LOCAL_UNREACHABLE".equals(e.getErrorCode()) || "LOCAL_TIMEOUT".equals(e.getErrorCode())) {
                    log.warn("[sc] 中心不可达（TTL 兜底，不阻断路由）: addr={}, err={}", key, e.getMessage());
                } else {
                    log.warn("[sc] resolve 失败: addr={}, err={}", key, e.getMessage());
                }
                return null;
            }
        }
    }

    // ==================== ③ 通知（委派订阅器） ====================

    private AddressSubscriber subscriber() {
        AddressSubscriber s = subscriber;
        if (s == null) {
            synchronized (this) {
                s = subscriber;
                if (s == null) {
                    s = new AddressSubscriber(http, cache, changesPath(), streamPath(),
                            addressPollIntervalMs, sseEnabled);
                    subscriber = s;
                }
            }
        }
        return s;
    }

    private final class AddressImpl implements AddressNotifyPort {

        @Override
        public long currentRev() {
            AddressSubscriber s = subscriber;
            return s == null ? rev : Math.max(rev, s.currentRev());
        }

        @Override
        public void subscribe(long sinceRev, AddressChangeListener l) {
            AddressSubscriber s = subscriber();
            if (sinceRev > rev) {
                rev = sinceRev;
            }
            s.start(sinceRev, l);
            log.info("[sc] 地址订阅已启动: sinceRev={}, channels={}", sinceRev, s.activeChannels());
        }

        @Override
        public void unsubscribe() {
            AddressSubscriber s = subscriber;
            if (s != null) {
                s.stop();
            }
        }

        @Override
        public boolean isPushEnabled() {
            AddressSubscriber s = subscriber;
            return s != null && s.isPushEnabled();
        }

        @Override
        public String activeChannels() {
            AddressSubscriber s = subscriber;
            return s == null ? "[ttl]" : s.activeChannels();
        }
    }

    // ==================== bootstrap 路径 ====================

    private String changesPath() {
        return str(bootstrap.get("addressChangesPath"), P_CHANGES);
    }

    private String streamPath() {
        return str(bootstrap.get("addressStreamPath"), P_STREAM);
    }

    // ==================== 预热（快照） ====================

    @SuppressWarnings("unchecked")
    private void primeSnapshot() {
        String snapshotPath = str(bootstrap.get("addressSnapshotPath"), P_SNAPSHOT);
        try {
            ScResponse r = http.get(snapshotPath);
            if (r.isNotFound()) {
                log.debug("[sc] 地址快照端点未就绪（404）: {}", snapshotPath);
                return;
            }
            if (!r.is2xx()) {
                log.debug("[sc] 地址快照非 2xx: status={}", r.getStatus());
                return;
            }
            Object rv = r.getBody().get("rev");
            if (rv instanceof Number && ((Number) rv).longValue() > rev) {
                rev = ((Number) rv).longValue();
            }
            Object list = r.getBody().get("addresses");
            int n = 0;
            if (list instanceof List) {
                n = cache.loadSnapshot((List<Map<String, Object>>) list, rev);
            }
            log.info("[sc] 地址快照预热: loaded={}, rev={}, agents={}", n, rev, cache.agentCount());
        } catch (ScException e) {
            log.debug("[sc] 地址快照预热跳过: {}", e.getMessage());
        }
    }

    /** 探测中心地址版本（版本端点；404/不可达 ⇒ 返回本地 rev）。 */
    public long probeVersion() {
        String path = str(bootstrap.get("addressVersionPath"), P_VERSION);
        try {
            ScResponse r = http.get(path);
            if (r.is2xx()) {
                long centerRev = r.lng("rev", 0L);
                if (centerRev > rev) {
                    rev = centerRev;
                }
            }
        } catch (ScException e) {
            log.debug("[sc] version 探测失败（忽略）: {}", e.getMessage());
        }
        return rev;
    }

    private static String str(Object v, String def) {
        if (v == null) {
            return def;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? def : s;
    }
}
