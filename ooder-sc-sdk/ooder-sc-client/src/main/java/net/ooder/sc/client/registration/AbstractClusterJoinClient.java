package net.ooder.sc.client.registration;

import net.ooder.sc.client.skillcenter.PeerTypeRoles;
import net.ooder.sc.client.skillcenter.SkillCenterNodeReporter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * ★ S4 主干（2026-10-13）：**集群接入外壳骨架的唯一实现**（框架无关）。
 *
 * <p>背景：T5.4 已把**协议**收敛为 {@link ClusterRegistrationClient}（端点 / 三段式 / 鉴权头 /
 * 心跳 / 停机）。但 4 份外壳（agent-sdk-core、vfs-core、lucene-server、im-ai）仍各自重复同一套
 * <b>骨架</b>：令牌解析（显式配置 → 持久化文件 → 三段式引导）、{@code nodeId}/{@code account} 推导、
 * 节点体与登录体组装、心跳调度、停机置离线、能力串委派 —— 且逐份漂移
 * （im-ai 有 3 次线性退避重试；agent-sdk 有 join-link 通道与 hostName 等差异）。</p>
 *
 * <h3>设计边界（刻意的）</h3>
 * <ul>
 *   <li><b>框架无关</b>：不依赖 Spring —— Spring 的 {@code SmartLifecycle} 留在各外壳，仅做委派；</li>
 *   <li><b>协议可替换</b>：{@link Protocol} 默认委派 {@link ClusterRegistrationClient}
 *       （该类是 {@code final}，不可子类化）⇒ 单测可注入记录型替身；</li>
 *   <li><b>不做策略</b>：IP / 主机名 / 能力串 / 节点体均可覆写；默认实现即现有 4 份的**公共口径**。
 *       外壳若需额外键（如 im-ai 的 {@code hostName}/{@code broadcastPort}），覆写 {@link #buildNode()} 即可；</li>
 *   <li><b>本类只加不改</b>：不触碰 4 份外壳（待统一重启窗口再让其继承，属 §16.5 的窗口任务）。</li>
 * </ul>
 *
 * <h3>失败语义（与现有外壳一致）</h3>
 * <p>全程 <b>best-effort</b>：未配置基址 ⇒ 跳过；注册 / 登录 / 引导 / 心跳失败仅记日志，
 * <b>绝不外抛</b>（不影响宿主启动）。心跳任务自身吞异常 ⇒ <b>不会因中心报错被永久取消</b>
 * （该坑已在 §38 用测试固化）。</p>
 */
public abstract class AbstractClusterJoinClient {

    private static final Logger log = LoggerFactory.getLogger(AbstractClusterJoinClient.class);

    /** 鉴权头常量（与 ooder-cluster 管理面一致；本模块自包含，不反向依赖服务端模块）。 */
    public static final String HEADER_ADMIN_TOKEN = "X-Cluster-Admin-Token";
    public static final String HEADER_NODE_ID = "X-Cluster-Node-Id";
    public static final String HEADER_NODE_TOKEN = "X-Cluster-Node-Token";

    /** 协议端口（默认实现委派 {@link ClusterRegistrationClient}；单测注入替身）。 */
    public interface Protocol {

        int registerNode(Map<String, Object> node);

        int join(Map<String, Object> body);

        int registerAccount(Map<String, Object> body);

        String activate(Map<String, Object> body);

        int login(Map<String, Object> body);

        int heartbeat(String nodeId);

        int markOffline(String nodeId);
    }

    /**
     * 接入配置（由各外壳从自身配置源填充；**本类不做 Spring 绑定**）。
     *
     * <p>字段与 4 份外壳的配置项一一对应，便于逐份迁移时**逐字对照**。</p>
     */
    public static final class Config {

        private String bootstrapUrl;
        private String role;
        private String nodeName;
        private String applicationName;
        private int servicePort;
        private int resolvedPort;
        private long heartbeatIntervalMs = 5000L;
        private String adminToken;
        private String nodeToken;
        private String nodeTokenFile;
        private String onboardingTicket;
        private String clusterId;
        private String joinLink;
        private String account;
        private String advertisedHost;
        private String domainId;
        private String orgId;
        /**
         * ★ 2026-11-05（P1-1）：节点所属工程 —— 随 SC 注册上报（落 {@code SC_NODE.PROJECT}）。
         * 空 ⇒ 不上报（SC 保持原值），与改造前一致。
         */
        private String project = "";
        /** 直注册重试次数（im-ai 为 3；其余为 1）。 */
        private int registerAttempts = 1;
        /** 是否额外接入技能中心（SC_NODE 台账）；置 false 表示宿主已自建北向 reporter。 */
        private boolean skillCenterReportEnabled = true;
        /**
         * ★ 2026-10-17（P1-a / R5）：注册载荷的 metadata（JSON 字符串）。
         * 留空 = 由 {@link NodeMetadata#build} 自动生成（role/instanceId/group/jarMd5/bizJars/startedAt/version）。
         */
        private String metadata;

        public Config bootstrapUrl(String v) {
            this.bootstrapUrl = v;
            return this;
        }

        public Config role(String v) {
            this.role = v;
            return this;
        }

        public Config nodeName(String v) {
            this.nodeName = v;
            return this;
        }

        public Config applicationName(String v) {
            this.applicationName = v;
            return this;
        }

        public Config servicePort(int v) {
            this.servicePort = v;
            return this;
        }

        public Config resolvedPort(int v) {
            this.resolvedPort = v;
            return this;
        }

        public Config heartbeatIntervalMs(long v) {
            this.heartbeatIntervalMs = v;
            return this;
        }

        public Config adminToken(String v) {
            this.adminToken = v;
            return this;
        }

        public Config nodeToken(String v) {
            this.nodeToken = v;
            return this;
        }

        public Config nodeTokenFile(String v) {
            this.nodeTokenFile = v;
            return this;
        }

        public Config onboardingTicket(String v) {
            this.onboardingTicket = v;
            return this;
        }

        public Config clusterId(String v) {
            this.clusterId = v;
            return this;
        }

        public Config joinLink(String v) {
            this.joinLink = v;
            return this;
        }

        public Config account(String v) {
            this.account = v;
            return this;
        }

        public Config advertisedHost(String v) {
            this.advertisedHost = v;
            return this;
        }

        public Config domainId(String v) {
            this.domainId = v;
            return this;
        }

        public Config orgId(String v) {
            this.orgId = v;
            return this;
        }

        /** ★ 2026-11-05（P1-1）：节点所属工程（沙箱实例 ↔ 工程绑定）。 */
        public Config project(String v) {
            this.project = v;
            return this;
        }

        public Config registerAttempts(int v) {
            this.registerAttempts = v;
            return this;
        }

        public Config skillCenterReportEnabled(boolean v) {
            this.skillCenterReportEnabled = v;
            return this;
        }

        /** ★ P1-a（R5）：显式指定注册 metadata（JSON）；留空则自动生成。 */
        public Config metadata(String v) {
            this.metadata = v;
            return this;
        }
    }

    private final Config cfg;
    private final String nodeId;
    private final String account;

    private Protocol protocol;
    /** 当前生效的 {@code nt_} 令牌（配置 → 文件 → 三段式引导后取得）。 */
    private volatile String nodeToken;
    private ScheduledExecutorService scheduler;
    private volatile boolean running;
    /**
     * 最近一次注册/入网是否成功 —— 供 {@link #afterRegister()} 决策。
     *
     * <p>为什么需要：lucene-server 的外壳**仅在注册成功后才起心跳**，失败则改走后台重连
     * （其余三份外壳无论如何都起心跳）。故该结论必须可被外壳读到。</p>
     */
    private volatile boolean registerOk = true;
    private SkillCenterNodeReporter skillCenterReporter;
    /** ★ P1-a（R5）：注册 metadata 的进程内缓存（md5 只需算一次）。 */
    private volatile String metadataJson;

    protected AbstractClusterJoinClient(Config cfg) {
        this.cfg = cfg == null ? new Config() : cfg;
        this.nodeId = notBlank(this.cfg.nodeName)
                ? this.cfg.nodeName.trim()
                : this.cfg.applicationName + "-" + effectivePort();
        this.account = notBlank(this.cfg.account) ? this.cfg.account.trim() : ("node-" + nodeId);
    }

    // ==================== 生命周期（外壳的 SmartLifecycle 直接委派） ====================

    public String getNodeId() {
        return nodeId;
    }

    public String getAccount() {
        return account;
    }

    public boolean isRunning() {
        return running;
    }

    /** 是否具备接入条件（外壳可用于 {@code isAutoStartup()}）。 */
    protected boolean enabled() {
        return true;
    }

    public synchronized void start() {
        if (running || !enabled()) {
            return;
        }
        String base = baseUrl();
        if (base == null) {
            log.warn("[sc-join] ooder.cluster.bootstrap-url 未配置，跳过集群注册（nodeId={}）", nodeId);
            return;
        }
        this.protocol = createProtocol(base);
        // ① 令牌解析：显式配置 → 持久化文件 → 三段式引导（一次性 ticket）
        this.nodeToken = resolveNodeToken();
        if (this.nodeToken == null) {
            this.nodeToken = onboard();
        }
        // ② 入网（有 nt_ ⇒ login；否则 join-link / 直注册）
        register();
        running = true;
        log.info("[sc-join] 已发起集群接入 nodeId={}, account={}, bootstrapUrl={}, role={}, auth={}",
                nodeId, account, base, cfg.role, authMode());
        // ③ 注册后置步骤：默认「起心跳 + 接入技能中心」；外壳可覆写（如 lucene-server：注册失败改走后台重连）
        afterRegister();
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            onStopping();
        } catch (Throwable t) {
            log.debug("[sc-join] 停机前置步骤失败(忽略): {}", t.toString());
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (skillCenterReporter != null) {
            try {
                skillCenterReporter.stop();
            } catch (Throwable t) {
                log.debug("[sc-join] 技能中心停机失败(忽略): {}", t.toString());
            }
        }
        try {
            int code = protocol == null ? -1 : protocol.markOffline(nodeId);
            log.info("[sc-join] 已置离线 nodeId={} (http {})", nodeId, code);
        } catch (Throwable t) {
            log.debug("[sc-join] 停机注销失败: {}", t.toString());
        }
    }

    // ==================== 可覆写扩展点 ====================

    /**
     * 创建协议客户端（默认委派 {@link ClusterRegistrationClient}）。
     *
     * <p>单测覆写此方法注入替身（协议类为 {@code final}，无法子类化）。</p>
     */
    protected Protocol createProtocol(String baseUrl) {
        final ClusterRegistrationClient client =
                new ClusterRegistrationClient(baseUrl, this::authHeaders, 3000);
        return new Protocol() {
            @Override
            public int registerNode(Map<String, Object> node) {
                return client.registerNode(node);
            }

            @Override
            public int join(Map<String, Object> body) {
                return client.join(body);
            }

            @Override
            public int registerAccount(Map<String, Object> body) {
                return client.registerAccount(body);
            }

            @Override
            public String activate(Map<String, Object> body) {
                return client.activate(body);
            }

            @Override
            public int login(Map<String, Object> body) {
                return client.login(body);
            }

            @Override
            public int heartbeat(String nodeId) {
                return client.heartbeat(nodeId);
            }

            @Override
            public int markOffline(String nodeId) {
                return client.markOffline(nodeId);
            }
        };
    }

    /** 接入后的后置步骤（默认：按配置接入技能中心；外壳可覆写为其它动作或空实现）。 */
    protected void onJoined() {
        if (!cfg.skillCenterReportEnabled || !SkillCenterNodeReporter.enabled()) {
            return;
        }
        skillCenterReporter = new SkillCenterNodeReporter(
                nodeId, nodeName(), cfg.role, cfg.role, resolveIp(), effectivePort(),
                "default", capabilities());
        skillCenterReporter.setAppName(cfg.applicationName);
        skillCenterReporter.setDomainId(cfg.domainId);
        skillCenterReporter.setOrgId(cfg.orgId);
        // ★ 2026-11-05（P1-1）：工程随注册上报（SC_NODE.PROJECT），供 Studio 按工程寻址
        skillCenterReporter.setProject(cfg.project);
        skillCenterReporter.start();
    }

    /**
     * 注册后置步骤（默认：起心跳 + 接入技能中心）。
     *
     * <p>覆写点：lucene-server 的外壳**仅在注册未抛异常时才起心跳**，否则改走后台重连 ⇒
     * 它的子类覆写为 {@code if (registerOk()) { super.afterRegister(); } else { /* 后台重连 *&#47; }}</p>
     */
    protected void afterRegister() {
        startHeartbeat();
        try {
            onJoined();
        } catch (Throwable t) {
            log.warn("[sc-join] 接入后置步骤失败(非致命): {}", t.toString());
        }
    }

    /** 最近一次入网是否"打通"（未抛异常）。语义为**外壳原义**：非 2xx 亦算已送达，仅异常算未打通。 */
    protected boolean registerOk() {
        return registerOk;
    }

    /** 停机前置步骤（覆写点：如 vfs-core 需在此停掉额外的 UDP 心跳 / 释放资源）。 */
    protected void onStopping() {
        // 默认空实现
    }

    /** 鉴权头（管理令牌 + 需要时附节点令牌）。 */
    protected Map<String, String> authHeaders(boolean withNodeToken) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        if (notBlank(cfg.adminToken)) {
            h.put(HEADER_ADMIN_TOKEN, cfg.adminToken.trim());
        }
        if (withNodeToken && nodeToken != null) {
            h.put(HEADER_NODE_ID, nodeId);
            h.put(HEADER_NODE_TOKEN, nodeToken);
        }
        return h;
    }

    /** 注册/入网请求体（外壳可覆写以补自身特有键）。 */
    protected Map<String, Object> buildNode() {
        Map<String, Object> node = new LinkedHashMap<String, Object>();
        node.put("nodeId", nodeId);
        node.put("nodeName", nodeName());
        node.put("nodeType", cfg.role);
        node.put("role", cfg.role);
        node.put("ipAddress", resolveIp());
        node.put("servicePort", String.valueOf(effectivePort()));
        node.put("domainId", cfg.domainId);
        node.put("orgId", cfg.orgId);
        node.put("capabilities", capabilities());
        String md = metadata();
        if (!md.isEmpty()) {
            node.put("metadata", md);
        }
        return node;
    }

    /** 令牌入网（三段式第③步）请求体。 */
    protected Map<String, Object> buildLoginBody() {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("nodeId", nodeId);
        body.put("token", nodeToken);
        body.put("nodeName", nodeName());
        body.put("nodeType", cfg.role);
        body.put("role", cfg.role);
        body.put("ipAddress", resolveIp());
        body.put("servicePort", String.valueOf(effectivePort()));
        body.put("orgId", cfg.orgId);
        body.put("domainId", cfg.domainId);
        body.put("capabilities", capabilities());
        String md = metadata();
        if (!md.isEmpty()) {
            body.put("metadata", md);
        }
        return body;
    }

    /**
     * ★ 2026-10-17（P1-a / R5）：注册 metadata（JSON 字符串），进程内只算一次。
     *
     * <p>首选 {@link Config#metadata}（外壳显式指定）；否则由 {@link NodeMetadata#build}
     * 自动生成 role / instanceId / group / version / jarMd5 / bizJars / startedAt / capabilities。
     * 服务端 CLUSTER_NODE 已有 METADATA 列（{@code ClusterService.registerNode} 直接写），
     * 故这是**纯增量**：老节点不带该键时行为不变。</p>
     */
    protected String metadata() {
        if (cfg.metadata != null && !cfg.metadata.trim().isEmpty()) {
            return cfg.metadata.trim();
        }
        String cached = metadataJson;
        if (cached == null) {
            synchronized (this) {
                cached = metadataJson;
                if (cached == null) {
                    cached = NodeMetadata.build(cfg.role, nodeName(), cfg.applicationName, capabilities());
                    metadataJson = cached;
                }
            }
        }
        return cached;
    }

    /**
     * 能力串（★ S4：唯一来源为 SDK 权威表 {@link PeerTypeRoles#capabilities(String)}）。
     *
     * <p>原 4 份外壳各自内联同一张表（逐字节相同，且有 im-ai 一处已漂移副本，见文档 §31）；
     * 此处统一委派，外壳无需再自带表。</p>
     */
    protected String capabilities() {
        return PeerTypeRoles.capabilities(cfg.role);
    }

    protected String nodeName() {
        return notBlank(cfg.nodeName) ? cfg.nodeName.trim() : cfg.applicationName;
    }

    protected String resolveIp() {
        if (notBlank(cfg.advertisedHost)) {
            return cfg.advertisedHost.trim();
        }
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Throwable t) {
            return "127.0.0.1";
        }
    }

    protected String localHostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Throwable t) {
            return nodeName();
        }
    }

    protected int effectivePort() {
        return cfg.servicePort > 0 ? cfg.servicePort : cfg.resolvedPort;
    }

    protected String baseUrl() {
        if (!notBlank(cfg.bootstrapUrl)) {
            return null;
        }
        return cfg.bootstrapUrl.trim().replaceAll("/+$", "");
    }

    /** 鉴权模式（仅日志用，便于排障时一眼看出走了哪条通道）。 */
    protected String authMode() {
        if (nodeToken != null) {
            return "node-token(nt_)";
        }
        if (notBlank(cfg.adminToken)) {
            return "admin-token";
        }
        return "none(legacy)";
    }

    // ==================== 入网 ====================

    private void register() {
        if (nodeToken != null) {
            login();
            registerOk = true;
            return;
        }
        String joinToken = extractJoinToken();
        if (joinToken != null) {
            try {
                Map<String, Object> req = new LinkedHashMap<String, Object>();
                req.put("token", joinToken);
                req.put("clusterId", cfg.clusterId);
                req.put("role", cfg.role);
                req.put("node", buildNode());
                log.info("[sc-join] join 成功 nodeId={}, resp={}", nodeId, protocol.join(req));
                registerOk = true;
            } catch (Throwable t) {
                registerOk = false;
                log.warn("[sc-join] join 失败（心跳将按周期重试）: {}", t.toString());
            }
            return;
        }
        int attempts = cfg.registerAttempts > 1 ? cfg.registerAttempts : 1;
        int last = ClusterRegistrationClient.STATUS_UNREACHABLE;
        boolean threw = false;
        for (int i = 1; i <= attempts; i++) {
            try {
                last = protocol.registerNode(buildNode());
                threw = false;
                if (last >= 200 && last < 300) {
                    log.info("[sc-join] 集群注册成功 nodeId={} (http {})", nodeId, last);
                    registerOk = true;
                    return;
                }
                log.warn("[sc-join] 集群注册返回非 2xx(http {})，第 {}/{} 次", last, i, attempts);
            } catch (Throwable t) {
                threw = true;
                log.warn("[sc-join] 集群注册失败(第 {}/{}): {}", i, attempts, t.toString());
            }
            if (i < attempts) {
                sleepQuietly(2000L * i);
            }
        }
        // ★ 语义对齐外壳原义：**非 2xx 亦视为"已送达"**（仅异常算未打通）—— 见 registerOk() 说明
        registerOk = !threw;
        log.warn("[sc-join] 集群注册 {} 次均失败(last http {})，管理面恢复后需重启接入", attempts, last);
    }

    /**
     * ★ S4 外壳迁移（2/4 起新增，纯加法）：触发一次重新入网（外壳覆写 {@link #afterRegister()}
     * 做"初始注册失败 ⇒ 后台重连"时使用，如 lucene-server）。语义与 {@code start()} 内的
     * {@link #register()} 完全一致：成功后 {@link #registerOk()} 翻 true。
     */
    protected void retryRegister() {
        register();
    }

    /** 持 {@code nt_} 令牌入网（三段式第③步）。 */
    private void login() {
        try {
            int code = protocol.login(buildLoginBody());
            if (code >= 200 && code < 300) {
                log.info("[sc-join] 节点登录入网成功 nodeId={}, account={} (http {})", nodeId, account, code);
            } else {
                log.warn("[sc-join] 节点登录入网返回非 2xx(http {})，令牌可能已失效", code);
            }
        } catch (Throwable t) {
            log.warn("[sc-join] 节点登录入网失败（不影响应用启动）: {}", t.toString());
        }
    }

    /**
     * 三段式引导（第①②步）：register（建节点账号）→ activate（签发 {@code nt_}）→ 持久化。
     * 第③步 login 由 {@link #register()} 续接。任何异常仅 WARN 不抛。
     */
    private String onboard() {
        if (!notBlank(cfg.onboardingTicket)) {
            return null;
        }
        try {
            String ticket = cfg.onboardingTicket.trim();
            Map<String, Object> reg = new LinkedHashMap<String, Object>();
            reg.put("nodeId", nodeId);
            reg.put("nodeName", nodeName());
            reg.put("ticket", ticket);
            reg.put("clusterId", cfg.clusterId);
            reg.put("role", cfg.role);
            log.info("[sc-join] 三段式①register: nodeId={}, resp={}", nodeId, protocol.registerAccount(reg));

            Map<String, Object> act = new LinkedHashMap<String, Object>();
            act.put("nodeId", nodeId);
            act.put("ticket", ticket);
            act.put("clusterId", cfg.clusterId);
            act.put("role", cfg.role);
            String nt = protocol.activate(act);
            if (nt == null) {
                log.warn("[sc-join] 三段式②activate 未返回令牌（ticket 是否已被用/过期？）");
                return null;
            }
            persistToken(nt);
            log.info("[sc-join] 三段式②activate 成功，已取得 nt_ 令牌（明文仅此一次返回）");
            return nt;
        } catch (Throwable t) {
            log.warn("[sc-join] 三段式引导失败（ticket 无效/管理面不可达）: {}", t.toString());
            return null;
        }
    }

    // ==================== 心跳 ====================

    /** 启动心跳（幂等：已启动则忽略）。默认由 {@link #afterRegister()} 调用；外壳也可自行掌控时机。 */
    protected synchronized void startHeartbeat() {
        if (scheduler != null) {
            return;
        }
        long interval = cfg.heartbeatIntervalMs > 0 ? cfg.heartbeatIntervalMs : 5000L;
        scheduler = newScheduler();
        scheduler.scheduleAtFixedRate(this::heartbeat, interval, interval, TimeUnit.MILLISECONDS);
    }

    /** 追加周期性任务（覆写点用途：如 lucene-server 的后台重连）。 */
    protected synchronized void scheduleAtFixedRate(Runnable task, long intervalMs) {
        if (scheduler == null) {
            scheduler = newScheduler();
        }
        long interval = intervalMs > 0 ? intervalMs : 5000L;
        scheduler.scheduleAtFixedRate(task, interval, interval, TimeUnit.MILLISECONDS);
    }

    /** 心跳线程池是否已启动（覆写点用途：避免重复调度）。 */
    protected boolean heartbeatStarted() {
        return scheduler != null;
    }

    private ScheduledExecutorService newScheduler() {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cluster-join-heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 一次心跳 —— <b>必须吞掉全部异常</b>：{@code scheduleAtFixedRate} 的任务一旦抛出，
     * 该任务会被**永久取消**（节点将静默掉线）。此坑已在文档 §38 用测试固化。
     */
    protected void heartbeat() {
        try {
            protocol.heartbeat(nodeId);
        } catch (Throwable t) {
            log.debug("[sc-join] 心跳失败: {}", t.toString());
        }
    }

    // ==================== 令牌文件 ====================

    private String resolveNodeToken() {
        if (notBlank(cfg.nodeToken)) {
            return cfg.nodeToken.trim();
        }
        return readTokenFile();
    }

    private String readTokenFile() {
        String p = cfg.nodeTokenFile;
        if (!notBlank(p)) {
            return null;
        }
        try {
            Path path = Paths.get(p.trim());
            if (!Files.exists(path)) {
                return null;
            }
            String s = new String(Files.readAllBytes(path), StandardCharsets.UTF_8).trim();
            if (!s.isEmpty()) {
                log.info("[sc-join] 已从文件读取 nt_ 令牌: {}", path);
                return s;
            }
        } catch (Throwable t) {
            log.warn("[sc-join] 读取 nt_ 令牌文件失败（忽略，走后续路径）: {}", t.toString());
        }
        return null;
    }

    private void persistToken(String token) {
        String p = cfg.nodeTokenFile;
        if (!notBlank(p)) {
            log.warn("[sc-join] 未配置 ooder.cluster.node-token-file ⇒ nt_ 令牌无法持久化，"
                    + "重启后需重新引导或显式下发 ooder.cluster.node-token");
            return;
        }
        try {
            Path path = Paths.get(p.trim());
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.write(path, token.getBytes(StandardCharsets.UTF_8));
            try {
                path.toFile().setReadable(false, false);
                path.toFile().setReadable(true, true);
                path.toFile().setWritable(false, false);
                path.toFile().setWritable(true, true);
            } catch (Throwable ignored) {
                // 尽力收紧权限（Windows 上可能无效）
            }
            log.info("[sc-join] nt_ 令牌已持久化: {}", path);
        } catch (Throwable t) {
            log.warn("[sc-join] 持久化 nt_ 令牌失败: {}", t.toString());
        }
    }

    /** 从 join-link 中提取一次性 token（{@code ...?token=xxx&...}）。 */
    private String extractJoinToken() {
        if (!notBlank(cfg.joinLink)) {
            return null;
        }
        int idx = cfg.joinLink.indexOf("token=");
        if (idx < 0) {
            return null;
        }
        String rest = cfg.joinLink.substring(idx + "token=".length());
        int amp = rest.indexOf('&');
        if (amp >= 0) {
            rest = rest.substring(0, amp);
        }
        return notBlank(rest) ? rest.trim() : null;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    protected static boolean notBlank(String s) {
        return s != null && !s.trim().isEmpty();
    }
}
