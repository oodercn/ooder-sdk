package net.ooder.sc.client.skillcenter;

import net.ooder.sc.client.dto.ActivateRequest;
import net.ooder.sc.client.dto.ActivateResponse;
import net.ooder.sc.client.dto.HeartbeatRequest;
import net.ooder.sc.client.dto.LoginRequest;
import net.ooder.sc.client.dto.LoginResponse;
import net.ooder.sc.client.dto.ProtocolJson;
import net.ooder.sc.client.dto.RegisterRequest;
import net.ooder.sc.client.dto.ReportSkillsRequest;
import net.ooder.sc.client.dto.SessionRenewRequest;
import net.ooder.sc.client.dto.SessionRenewResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ★ 2026-10-08：**节点 → 技能中心（skill-center）接入客户端**。
 *
 * <p>把各节点"向集群注册"的既有流程补齐为**同时向技能中心接入**，使中心的
 * {@code SC_NODE} 台账与 {@code /api/sc/app/resolve}（跨节点寻址）真正可用。</p>
 *
 * <h3>接入时序（对齐设计契约 / ScNodeController；★ 2026-10-10：三分层路径 nodeClient）</h3>
 * <pre>
 *   POST /api/sc/node/register          （幂等注册）
 *   POST /api/sc/node/{id}/activate     （可选：仅当配置了激活口令）
 *   POST /api/sc/node/{id}/login        （已激活 ⇒ 账户登录，取 sessionToken）
 *   PUT  /api/sc/node/{id}/heartbeat    （周期；携带 status=ONLINE 保持在线态）
 * </pre>
 *
 * <h3>★ 2026-10-10（T2.4 / 序列化统一）：请求/响应全 DTO 化</h3>
 * <p>不再手写 {@code Map} + 手动拼字段名 —— 一律用 {@code ooder-cluster-client} 的协议 DTO
 * （{@link RegisterRequest}/{@link ActivateRequest}/{@link LoginRequest}/{@link HeartbeatRequest}）
 * 与响应 DTO（{@link ActivateResponse}/{@link LoginResponse}），
 * 编解码统一走 {@link ProtocolJson}（D1/D2/D4）。字段名偏差在 DTO 内由 {@code @JSONField}/别名统一。</p>
 *
 * <h3>配置（系统属性，缺省值在单机部署下即正确）</h3>
 * <ul>
 *   <li>{@code skill.center.url}（缺省 {@code http://127.0.0.1:8125}）</li>
 *   <li>{@code skill.center.activation-keyword}（缺省空 = 仍执行 activate，只是不带关键字）</li>
 *   <li>{@code ooder.skill.center.register.enabled}（缺省 true）</li>
 * </ul>
 *
 * <p><b>失败语义</b>：全程 best-effort，任何异常只告警；绝不影响节点对集群的既有注册。</p>
 */
public final class SkillCenterNodeReporter {

    private static final Logger log = LoggerFactory.getLogger(SkillCenterNodeReporter.class);

    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 5000;
    /** 中心心跳 TTL 为 90s（NodeHealthSweeper），此处 30s 上报。 */
    private static final long HEARTBEAT_INTERVAL_MS = 30_000L;
    /** 会话续期周期（login TTL 缺省 30min；10min 续一次，确保过期前可续）。 */
    private static final long RENEW_INTERVAL_MS = 600_000L;

    private final String baseUrl;
    private final String keyword;
    private final String nodeId;
    private final String nodeName;
    private final String nodeType;
    private final String role;
    private final String ip;
    private final Integer port;
    private final String tenant;
    /** 能力清单（**逗号分隔**，与各节点 join client 的 capabilities(role) 口径一致）。 */
    private final String capabilitiesCsv;

    // ★ T1.2（协议 §2.1）：register 驻地/组织/元数据（可选；宿主经 setter 注入；未注入 ⇒ 不写）
    private volatile String domainId;
    private volatile String orgId;
    private volatile String deviceId;
    private volatile String appName;
    private volatile String webUrl;
    /** ★ 2026-10-18：跨节点可达基址（A2A 调度 endpoint；缺省读系统属性/环境变量）。 */
    private volatile String advertiseUrl;
    /** ★ 2026-11-05（P1-1）：节点所属工程 —— 顶层上报，落 {@code SC_NODE.PROJECT}。 */
    private volatile String project;
    private volatile java.util.Map<String, Object> metadata;

    /** ★ 2026-11-05（P1-1）：节点所属工程（沙箱实例 ↔ 工程绑定）。 */
    public void setProject(String project) {
        this.project = project;
    }

    /** ★ T1.2：组织域（{@code ooder.cluster.domain-id} 等）。 */
    public void setDomainId(String domainId) {
        this.domainId = domainId;
    }

    /** ★ T1.2：组织（{@code ooder.cluster.org-id} 等）。 */
    public void setOrgId(String orgId) {
        this.orgId = orgId;
    }

    /** ★ T1.2：设备/主机标识（缺省取本机 hostname）。 */
    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    /** ★ T1.2：应用名（如 {@code spring.application.name}）。 */
    public void setAppName(String appName) {
        this.appName = appName;
    }

    /** ★ T1.2：节点 Web 地址（缺省由 ip:port 推导 {@code http://ip:port}）。 */
    public void setWebUrl(String webUrl) {
        this.webUrl = webUrl;
    }

    /** ★ 2026-10-18：跨节点可达基址（调度 endpoint；缺省回退 webUrl）。 */
    public void setAdvertiseUrl(String advertiseUrl) {
        this.advertiseUrl = advertiseUrl;
    }

    /** ★ T1.2：节点元数据（自由对象）。 */
    public void setMetadata(java.util.Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    // ★ 2026-10-12（S3 · 协议 §2.1）：主机名 —— 此前**从不上报** ⇒ SC_NODE.HOST_NAME 恒空；缺省取本机 hostname。
    private volatile String hostName;

    /** ★ S3：主机名（缺省取本机 hostname）。 */
    public void setHostName(String hostName) {
        this.hostName = hostName;
    }

    private final AtomicBoolean started = new AtomicBoolean(false);
    private ScheduledExecutorService scheduler;

    public SkillCenterNodeReporter(String nodeId, String nodeName, String nodeType, String role,
                                   String ip, Integer port, String tenant, String capabilitiesCsv) {
        this.baseUrl = trimSlash(System.getProperty("skill.center.url", "http://127.0.0.1:8125"));
        this.keyword = System.getProperty("skill.center.activation-keyword",
                System.getenv().getOrDefault("SKILL_CENTER_ACTIVATION_KEYWORD", ""));
        this.nodeId = nodeId;
        this.nodeName = nodeName != null && !nodeName.isEmpty() ? nodeName : nodeId;
        this.nodeType = nodeType;
        this.role = role;
        this.ip = ip;
        this.port = port;
        this.tenant = tenant;
        this.capabilitiesCsv = capabilitiesCsv;
    }

    /**
     * 旧 reporter 是否启用。
     *
     * <p><b>两道闸</b>：</p>
     * <ol>
     *   <li>{@code ooder.skill.center.register.enabled=false} ⇒ 整体关闭（既有口径）；</li>
     *   <li>★ 2026-10-12（**阶段 3 · 互斥闸门**）：{@link #sdkTakesOver()} 为真（即
     *       {@code ooder.sc.sdk.enabled=true}）时**一律返回 false** —— 否则**同节点双 reporter**
     *       会互相覆盖 {@code SC_NODE.ROLE}（阶段 1 铁律；{@code SC_NODE.ROLE} 的**唯一写入源**
     *       就是节点注册报文）。</li>
     * </ol>
     */
    public static boolean enabled() {
        if (sdkTakesOver()) {
            warnSdkTakesOverOnce();
            return false;
        }
        return !"false".equalsIgnoreCase(System.getProperty("ooder.skill.center.register.enabled", "true"));
    }

    /**
     * ★ 阶段 3 互斥闸门：**SDK 是否已接管上报**。
     *
     * <p>读 {@code ooder.sc.sdk.enabled}（系统属性优先，兼容环境变量 {@code OODER_SC_SDK_ENABLED}），
     * 缺省 {@code false} ⇒ **零行为变更**。启用 SDK 的消费端应以此为**唯一判据**让旧上报让位。</p>
     */
    public static boolean sdkTakesOver() {
        String v = System.getProperty("ooder.sc.sdk.enabled");
        if (v == null || v.trim().isEmpty()) {
            v = System.getenv("OODER_SC_SDK_ENABLED");
        }
        return v != null && "true".equalsIgnoreCase(v.trim());
    }

    private static volatile boolean sdkTakeoverWarned;

    private static void warnSdkTakesOverOnce() {
        if (!sdkTakeoverWarned) {
            sdkTakeoverWarned = true;
            log.warn("[sc] 旧上报已让位：ooder.sc.sdk.enabled=true ⇒ SkillCenterNodeReporter **不启动**"
                    + "（避免与 SDK 双 reporter 覆盖 SC_NODE.ROLE）");
        }
    }

    /**
     * 异步启动：立即注册（+可选激活），随后每 30s 心跳。幂等，重复调用无副作用。
     *
     * @param initialDelayMs 首次心跳前的延迟（给注册留时间；注册在启动线程内先执行）
     */
    public void start(long initialDelayMs) {
        if (nodeId == null || nodeId.isEmpty() || !enabled()) {
            return;
        }
        if (!started.compareAndSet(false, true)) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "skill-center-reporter-" + nodeId);
            t.setDaemon(true);
            return t;
        });
        scheduler.schedule(() -> {
            register();
            activateIfConfigured();
            // ★ 北向协议 P1：激活 → 账户登录（未激活则内部跳过，零回归）
            loginIfAccounted();
            heartbeat();
        }, 2, TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::heartbeat,
                Math.max(initialDelayMs, HEARTBEAT_INTERVAL_MS), HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
        // ★ T1.8：会话续期（仅当已登录持有 sessionToken 时实际执行）
        scheduler.scheduleWithFixedDelay(this::renewIfSession,
                RENEW_INTERVAL_MS, RENEW_INTERVAL_MS, TimeUnit.MILLISECONDS);
        log.info("[SkillCenterNode] 节点已接入技能中心: nodeId={}, base={}", nodeId, baseUrl);
    }

    public void start() {
        start(HEARTBEAT_INTERVAL_MS);
    }

    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    // ==================== 时序三段 ====================

    private void register() {
        // ★ T2.4：协议 DTO（D1/D2）—— 字段名由 @JSONField 钉死，双端可编译期对齐
        RegisterRequest req = new RegisterRequest();
        req.setNodeId(nodeId);
        req.setNodeName(nodeName);
        if (nodeType != null) {
            req.setNodeType(nodeType);
        }
        if (role != null) {
            String canonicalRole = PeerTypeRoles.canonicalBusinessRole(role);
            req.setRole(canonicalRole);
            // ★ S10：节点**类型**用 PeerType 语义 —— 注册方 role 即 PeerType 值
            //   （如 END_AGENT / ROUTE_AGENT / MCP_AGENT）
            // ★ S4-c(2026-10-11)：角色收敛为 3 业务角色，旧别名在**节点侧归一**（SCENE_AGENT→MCP_AGENT /
            //   STUDIO_AGENT→ROUTE_AGENT），见 PeerTypeRoles。
            req.setPeerType(canonicalRole);
            if (canonicalRole != null && !canonicalRole.equalsIgnoreCase(role)) {
                log.info("[SkillCenterNode] 角色归一(阶段一): {} -> {}", role, canonicalRole);
            }
        }
        if (ip != null) {
            req.setIp(ip);
        }
        if (port != null) {
            req.setPort(port);
        }
        if (tenant != null) {
            req.setTenant(tenant);
        }
        // ★ 2026-11-05（P1-1）：工程走**顶层字段**（SC 端 upsertNode 顶层优先，落 SC_NODE.PROJECT）
        if (hasText(project)) {
            req.setProject(project.trim());
        }
        // ★ T1.2（协议 §2.1）：补齐**驻地/组织/元数据**（未注入者为 null ⇒ 不写；webUrl/deviceId 有缺省）
        req.setDomainId(domainId);
        req.setOrgId(orgId);
        req.setAppName(appName);
        req.setDeviceId(hasText(deviceId) ? deviceId.trim() : localHostName());
        req.setWebUrl(hasText(webUrl) ? webUrl.trim() : defaultWebUrl());
        req.setAdvertiseUrl(effectiveAdvertiseUrl());
        req.setMetadata(metadata);
        // ★ 2026-10-12（S3 · 协议 §2.1）：补齐 hostName / broadcastPort —— 此前**从不 set** ⇒ SC_NODE 两列恒空
        req.setHostName(hasText(hostName) ? hostName.trim() : localHostName());
        Integer bcastPort = broadcastPortValue();
        if (bcastPort != null) {
            req.setBroadcastPort(bcastPort);
        }
        List<String> caps = capabilities();
        if (!caps.isEmpty()) {
            req.setCapabilities(caps);
        }
        // ★ S4-c(2026-10-11)：**仅 MCP_AGENT/ROUTE_AGENT 上报场景声明/路由目标**（SG 上报）；
        //   END_AGENT（无状态）与基础设施角色不上报。
        String effectiveRole = role != null ? PeerTypeRoles.canonicalBusinessRole(role) : null;
        if (PeerTypeRoles.reportsScenes(effectiveRole)) {
            List<RegisterRequest.SceneDeclDTO> sc = currentScenes();
            if (sc != null && !sc.isEmpty()) {
                req.setScenes(sc);
            }
            List<RegisterRequest.RouteTargetDTO> rt = currentRouteTargets();
            if (rt != null && !rt.isEmpty()) {
                req.setRouteTargets(rt);
            }
        } else {
            log.debug("[SkillCenterNode] 角色 {} 不上报 scenes/routeTargets（仅 MCP_AGENT/ROUTE_AGENT）", effectiveRole);
        }
        call("POST", "/api/sc/node/register", ProtocolJson.toJson(req));
    }

    /** 逗号分隔能力清单 → 列表（空 → 空列表）。 */
    private List<String> capabilities() {
        List<String> caps = new ArrayList<>();
        if (capabilitiesCsv == null || capabilitiesCsv.trim().isEmpty()) {
            return caps;
        }
        for (String c : capabilitiesCsv.split("\\s*,\\s*")) {
            if (!c.trim().isEmpty()) {
                caps.add(c.trim());
            }
        }
        return caps;
    }

    // ==================== ★ S10：完整技能体系（场景层 / 路由层，可选） ====================

    /** 本节点声明的场景（强类型：§2.1.1）。 */
    private volatile List<RegisterRequest.SceneDeclDTO> scenes;

    /** 本节点声明的路由目标（强类型：§2.1.2）。 */
    private volatile List<RegisterRequest.RouteTargetDTO> routeTargets;

    /** 由宿主注入场景清单（随下次注册上报；不注入 ⇒ 不上报，且服务端不清空既有）。 */
    public void setScenes(List<RegisterRequest.SceneDeclDTO> scenes) {
        this.scenes = scenes;
    }

    /** 由宿主注入路由目标清单（随下次注册上报）。 */
    public void setRouteTargets(List<RegisterRequest.RouteTargetDTO> routeTargets) {
        this.routeTargets = routeTargets;
    }

    /**
     * ★ S4-c(2026-10-11)：**声明场景供给**（可选）—— 优先于静态 {@link #setScenes}；
     * 每次注册时现取（供 SG 动态变化时刷新）。仅 MCP_AGENT/ROUTE_AGENT 生效。
     */
    private volatile java.util.function.Supplier<List<RegisterRequest.SceneDeclDTO>> sceneSupplier;

    /** 由宿主注入"声明场景供给"（如按本节点 SG 现算）。 */
    public void setSceneSupplier(java.util.function.Supplier<List<RegisterRequest.SceneDeclDTO>> supplier) {
        this.sceneSupplier = supplier;
    }

    /**
     * ★ 2026-10-12（S4 · 协议 §2.1.2）：**路由目标供给**（可选）—— 优先于静态 {@link #setRouteTargets}；
     * 每次注册现取（供路由域动态变化时刷新）。仅 MCP_AGENT/ROUTE_AGENT 生效。
     *
     * <p>修复背景：此前 {@code setRouteTargets} **全仓无调用方** ⇒ {@code SC_NODE_ROUTE} 恒空。</p>
     */
    private volatile java.util.function.Supplier<List<RegisterRequest.RouteTargetDTO>> routeTargetSupplier;

    /** 由宿主注入"路由目标供给"（如按本节点场景组现算）。 */
    public void setRouteTargetSupplier(
            java.util.function.Supplier<List<RegisterRequest.RouteTargetDTO>> supplier) {
        this.routeTargetSupplier = supplier;
    }

    /** 现取路由目标：供给优先，异常/缺席回落静态 {@link #routeTargets}。 */
    private List<RegisterRequest.RouteTargetDTO> currentRouteTargets() {
        java.util.function.Supplier<List<RegisterRequest.RouteTargetDTO>> sup = this.routeTargetSupplier;
        if (sup != null) {
            try {
                List<RegisterRequest.RouteTargetDTO> v = sup.get();
                if (v != null) {
                    return v;
                }
            } catch (Throwable ignore) {
                // 供给异常 ⇒ 回落静态 routeTargets（不阻断注册）
            }
        }
        return this.routeTargets;
    }

    /** 现取声明场景：供给优先，异常/缺席回落静态 {@link #scenes}。 */
    private List<RegisterRequest.SceneDeclDTO> currentScenes() {
        java.util.function.Supplier<List<RegisterRequest.SceneDeclDTO>> sup = this.sceneSupplier;
        if (sup != null) {
            try {
                List<RegisterRequest.SceneDeclDTO> v = sup.get();
                if (v != null) {
                    return v;
                }
            } catch (Throwable ignore) {
                // 供给异常 ⇒ 回落静态 scenes（不阻断注册）
            }
        }
        return this.scenes;
    }

    private void activateIfConfigured() {
        // ★ 2026-11-05 修复：未配置关键字也必须 activate —— activate 是唯一凭据下发时机。
        //   旧实现直接 return，导致 agentAccount 恒为 null ⇒ 无 sessionToken ⇒ 心跳恒 401、节点永远 OFFLINE。
        String kw = keyword == null ? "" : keyword.trim();
        ActivateRequest req = new ActivateRequest();
        if (!kw.isEmpty()) {
            req.setKeyword(kw);
        } else {
            log.debug("[SkillCenterNode] 未配置 skill.center.activation-keyword，仍执行 activate（不带关键字）: nodeId={}",
                    nodeId);
        }
        // ★ 北向协议 P1：激活是**唯一的凭据下发时机** —— 捕获响应中的 agentAccount（强类型解析）
        String resp = call("POST", "/api/sc/node/" + enc(nodeId) + "/activate", ProtocolJson.toJson(req));
        ActivateResponse parsed = ProtocolJson.parse(resp, ActivateResponse.class);
        if (parsed == null || parsed.getAgentAccount() == null) {
            log.warn("[SkillCenterNode] activate 未下发 agentAccount ⇒ 无会话令牌、心跳将 401: nodeId={}", nodeId);
            return;
        }
        this.agentAccount = parsed.getAgentAccount();
        log.info("[SkillCenterNode] 已获取 agentAccount: nodeId={}, accountId={}, skillCount={}",
                nodeId, this.agentAccount.getAccountId(),
                this.agentAccount.getSkillIds() == null ? 0 : this.agentAccount.getSkillIds().size());
    }

    /**
     * ★ 北向协议 P1：**以 agentAccount 登录**（签发会话令牌）。
     *
     * <p>仅当已获取 agentAccount（即已激活）时执行；未激活 ⇒ 跳过（保持旧 node 主体行为，零回归）。</p>
     */
    private void loginIfAccounted() {
        ActivateResponse.AgentAccount acc = this.agentAccount;
        if (acc == null) {
            return;
        }
        LoginRequest req = new LoginRequest();
        req.setAccountId(acc.getAccountId());
        req.setCredential(acc.getCredential());
        String resp = call("POST", "/api/sc/node/" + enc(nodeId) + "/login", ProtocolJson.toJson(req));
        LoginResponse parsed = ProtocolJson.parse(resp, LoginResponse.class);
        if (parsed != null && parsed.getSessionToken() != null) {
            this.sessionToken = parsed.getSessionToken();
            // ★ F-4：把会话令牌发布到进程内持有器 ⇒ 各上行器对 nodeClient 写路径改用它（不再用静态 token）
            SkillCenterSession.setToken(this.sessionToken);
            log.info("[SkillCenterNode] 账户登录成功: nodeId={}, sessionId={}", nodeId, this.sessionToken);
        }
    }

    /**
     * ★ T1.8：**会话续期**（协议 §2.1 {@code POST /{id}/session/renew}）。
     *
     * <p>仅当已持有 {@code sessionToken} 时执行；续期失败（401 等）不改本地令牌（下次 login 仍可恢复）。</p>
     */
    private void renewIfSession() {
        String token = this.sessionToken;
        if (token == null || token.isEmpty()) {
            return;
        }
        SessionRenewRequest req = new SessionRenewRequest();
        req.setSessionToken(token);
        String resp = call("POST", "/api/sc/node/" + enc(nodeId) + "/session/renew", ProtocolJson.toJson(req));
        SessionRenewResponse parsed = ProtocolJson.parse(resp, SessionRenewResponse.class);
        if (parsed != null && parsed.getSessionToken() != null) {
            this.sessionToken = parsed.getSessionToken();
            // ★ F-4：续期同样刷新持有器（保持上行器可用新令牌）
            SkillCenterSession.setToken(this.sessionToken);
            log.info("[SkillCenterNode] 会话续期成功: nodeId={}, expiresAt={}", nodeId, parsed.getExpiresAt());
        }
    }

    /** ★ 北向协议 P1：本次接入获得的 agentAccount（未激活 → {@code null}）。 */
    public ActivateResponse.AgentAccount getAgentAccount() {
        return agentAccount;
    }

    /** ★ 北向协议 P1：登录会话令牌（未登录 → {@code null}）。 */
    public String getSessionToken() {
        return sessionToken;
    }

    /** 是否已登录（持有 sessionToken）—— nodeClient 写操作的前置条件。 */
    public boolean isLoggedIn() {
        String token = this.sessionToken;
        return token != null && !token.isEmpty();
    }

    /**
     * ★ 2026-10-29（沙箱技能上报）：**技能驻留上报** —— {@code PUT /api/sc/node/{nodeId}/skills}。
     *
     * <p>协议语义（§2.1）：<b>全量覆盖</b> —— 本次未出现在清单里的技能，在本节点上被墓碑软删。
     * 因此调用方应传入「本节点当前可提供的完整集合」，不要分批调用。</p>
     *
     * <p><b>前置</b>：需已登录（{@code activate} → {@code login} 取得 {@code sessionToken}）；
     * 未登录直接返回 {@code false}（中心要求 nodeClient 写操作携带会话令牌，
     * 见 {@code ScTokenAuthFilter}）。</p>
     *
     * <p><b>失败语义</b>：best-effort —— 任何异常只告警并返回 {@code false}，不影响节点存活。</p>
     *
     * @param skills 技能清单（{@code skillId} 必填；{@code version} 为<b>提供者位</b>，建议传 nodeId）
     * @return 中心返回 2xx → true；未登录 / 报文非法 / 网络失败 → false
     */
    public boolean reportSkills(java.util.List<ReportSkillsRequest.SkillDTO> skills) {
        if (skills == null || skills.isEmpty()) {
            return false;
        }
        if (!isLoggedIn()) {
            log.debug("[SkillCenterNode] 未登录，跳过技能上报（需 activate+login）: nodeId={}", nodeId);
            return false;
        }
        ReportSkillsRequest req = new ReportSkillsRequest();
        req.setSkills(skills);
        List<String> errs = req.validate();
        if (!errs.isEmpty()) {
            log.warn("[SkillCenterNode] 技能上报报文非法(已跳过): nodeId={}, errors={}", nodeId, errs);
            return false;
        }
        String resp = call("PUT", "/api/sc/node/" + enc(nodeId) + "/skills", ProtocolJson.toJson(req));
        if (resp == null) {
            return false;
        }
        log.info("[SkillCenterNode] 技能上报成功: nodeId={}, count={}", nodeId, skills.size());
        return true;
    }

    // ==================== ★ 北向协议 P1：账户（agentAccount / 会话令牌） ====================

    /** activate 下发的 agentAccount（含凭据；仅在内存持有，不落盘、不日志全量）。 */
    private volatile ActivateResponse.AgentAccount agentAccount;

    /** login 签发的会话令牌。 */
    private volatile String sessionToken;

    private void heartbeat() {
        HeartbeatRequest req = new HeartbeatRequest();
        req.setStatus("ONLINE");
        // ★ T1.7：心跳携带 accountId（已激活/登录时），供中心核对"上报主体"
        ActivateResponse.AgentAccount acc = this.agentAccount;
        if (acc != null && acc.getAccountId() != null) {
            req.setAccountId(acc.getAccountId());
        }
        // ★ T1.7：心跳携带 skillCount（由宿主注入供给；缺省不带）—— 供中心核对"上报数 = 实际驻留数"
        java.util.function.IntSupplier sc = this.skillCountSupplier;
        if (sc != null) {
            try {
                req.setSkillCount(sc.getAsInt());
            } catch (Throwable ignore) {
                // 供给异常 ⇒ 本次不带 skillCount（不阻断心跳）
            }
        }
        // ★ 2026-10-10（归一 A2）：心跳携带负载 —— 中心 SC_NODE.LOAD_* 承载后，
        //   由 Workflow/SkillEngine 择优消费（修掉 MessageRouter.agentLoad 恒 0 的假实现）。
        double cpu = cpuLoad();
        double mem = memLoad();
        if (cpu >= 0) {
            req.setLoadCpu(cpu);
        }
        if (mem >= 0) {
            req.setLoadMem(mem);
        }
        try {
            req.setLoadActive(activeSupplier.getAsInt());
        } catch (Throwable ignore) {
            // 供给异常 ⇒ 本次不带 loadActive（不阻断心跳）
        }
        // ★ 2026-10-18：心跳同步对外可达基址（支持运行期补报/变更）
        req.setAdvertiseUrl(effectiveAdvertiseUrl());
        call("PUT", "/api/sc/node/" + enc(nodeId) + "/heartbeat", ProtocolJson.toJson(req));
        // ★ 2026-10-30（B3 实测缺陷）：节点启动时若 SC 不可达（register/activate/login 全 Connection refused），
        //   此后心跳会**永久 401 SESSION_INVALID** 且原先不会重试登录 → 节点被判 OFFLINE（即使探活 UP）。
        //   修复：心跳被 401/403 拒绝时，按 30s 冷却重走 register → activate → login，成功后再补发一次心跳。
        if (lastHttpCode == 401 || lastHttpCode == 403) {
            rejoinAndRetry(req);
        }
    }

    /** 上一次 {@link #call} 的 HTTP 状态码（网络异常 → 0）。 */
    private volatile int lastHttpCode;

    /** 上次重连（register→activate→login）时间，用于限流，避免每次心跳都打一轮。 */
    private final java.util.concurrent.atomic.AtomicLong lastRejoinAt = new java.util.concurrent.atomic.AtomicLong(0);

    /** 重连冷却：30s（≈ 一次心跳间隔，SC 恢复后最迟 1 个周期内自愈）。 */
    private static final long REJOIN_COOLDOWN_MS = 30_000L;

    private void rejoinAndRetry(HeartbeatRequest req) {
        long now = System.currentTimeMillis();
        long last = lastRejoinAt.get();
        if (now - last < REJOIN_COOLDOWN_MS) {
            return;
        }
        if (!lastRejoinAt.compareAndSet(last, now)) {
            return;
        }
        log.info("[SkillCenterNode] 心跳被拒(http={})，重新 register → activate → login 后重试", lastHttpCode);
        try {
            sessionToken = null;
            agentAccount = null;
            register();
            activateIfConfigured();
            loginIfAccounted();
        } catch (Throwable e) {
            log.warn("[SkillCenterNode] 重连异常（下个周期再试）: {}", e.toString());
            return;
        }
        if (sessionToken != null && !sessionToken.isEmpty()) {
            call("PUT", "/api/sc/node/" + enc(nodeId) + "/heartbeat", ProtocolJson.toJson(req));
            if (lastHttpCode >= 200 && lastHttpCode < 300) {
                log.info("[SkillCenterNode] 重连成功，心跳已恢复: nodeId={}", nodeId);
            }
        }
    }

    /** ★ 2026-11-06（空桩闭合）：advertiseUrl 解析失败只 WARN 一次，避免每 30s 心跳刷屏。 */
    private volatile boolean advertiseWarned;

    /**
     * 对外可达基址优先级：setter → {@code -Dskill.center.advertise-url} → 环境变量 → webUrl，
     * 全部候选交由 {@link AdvertiseUrls} 统一校验/重建（**唯一口径**）。
     *
     * <p>合法 URL（如 {@code http://127.0.0.1:8081}）原样保留；非法/缺 host（如 {@code http://:8099}）
     * 按探测 host + 本节点端口重建；探测不到 host ⇒ 返回 {@code null} —— **宁可不上报，也不产坏 URL**。</p>
     */
    private String effectiveAdvertiseUrl() {
        String u = advertiseUrl;
        if (!hasText(u)) {
            u = System.getProperty("skill.center.advertise-url",
                    System.getenv().getOrDefault("SKILL_CENTER_ADVERTISE_URL", ""));
        }
        if (!hasText(u)) {
            u = webUrl;
        }
        String resolved = AdvertiseUrls.resolve(u, ip, port);
        if (resolved == null && !advertiseWarned) {
            advertiseWarned = true;
            log.warn("[SkillCenterNode] advertiseUrl 不可解析（候选非法且探测不到非回环 host）⇒ 本次不上报"
                    + "（绝不产出 http://:port）。nodeId={}, candidate={}, ip={}, port={}；"
                    + "请配置 -Dskill.center.advertise-url=http://<可达host>:<port> 或 "
                    + "-Dskill.center.advertise-host=<host>", nodeId, u, ip, port);
        }
        return resolved;
    }

    /** 可选：在办任务数供给（由宿主注入；缺省 0）。 */
    private volatile java.util.function.IntSupplier activeSupplier = () -> 0;

    /** 由宿主注入在办任务数（如 A2A 待回填台账 / 线程池队列深度）。 */
    public void setActiveSupplier(java.util.function.IntSupplier supplier) {
        if (supplier != null) {
            this.activeSupplier = supplier;
        }
    }

    /** ★ T1.7：本节点驻留技能数供给（由宿主注入；缺省 {@code null} ⇒ 心跳不带 {@code skillCount}）。 */
    private volatile java.util.function.IntSupplier skillCountSupplier;

    /** 由宿主注入驻留技能数（供中心核对"上报数 = 实际驻留数"）。 */
    public void setSkillCountSupplier(java.util.function.IntSupplier supplier) {
        this.skillCountSupplier = supplier;
    }

    /** 系统负载均值（不可用 → -1）。 */
    private static double cpuLoad() {
        try {
            double v = java.lang.management.ManagementFactory
                    .getOperatingSystemMXBean().getSystemLoadAverage();
            return v >= 0 ? Math.round(v * 100.0) / 100.0 : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    /** 堆使用率（百分比；不可用 → -1）。 */
    private static double memLoad() {
        try {
            Runtime rt = Runtime.getRuntime();
            long max = rt.maxMemory();
            if (max <= 0) {
                return -1;
            }
            long used = rt.totalMemory() - rt.freeMemory();
            return Math.round(used * 10000.0 / max) / 100.0;
        } catch (Throwable e) {
            return -1;
        }
    }

    // ==================== 最小 HTTP ====================

    /**
     * 最小 HTTP 调用。
     *
     * @return 2xx 响应体（可能为空串）；失败 → {@code null}
     */
    private String call(String method, String path, String bodyJson) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            // ★ T1.1（协议 §1.7）：版本协商头（缺省视为 1；服务端回显）
            conn.setRequestProperty("X-SC-Protocol", "1");
            // ★ ① 鉴权（协议 §12）：login 后**所有后续调用**携带 sessionToken
            //   （register / activate / login 自身豁免 —— login 是取得 token 的途径）
            String token = this.sessionToken;
            if (token != null && !token.isEmpty() && !isAuthExempt(path)) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (bodyJson != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bodyJson.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            lastHttpCode = code;
            boolean ok = code >= 200 && code < 300;
            InputStream is = ok ? conn.getInputStream() : conn.getErrorStream();
            String text = is == null ? "" : new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (!ok) {
                log.warn("[SkillCenterNode] {} {} -> {}: {}", method, path, code,
                        text.length() > 160 ? text.substring(0, 160) : text);
                return null;
            }
            return text;
        } catch (Exception e) {
            lastHttpCode = 0;
            log.warn("[SkillCenterNode] {} {} 失败(非致命): {}", method, path, e.toString());
            return null;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignore) {
                    // 忽略
                }
            }
        }
    }

    /** ★ ① 免 token 路径：注册 / 激活 / 登录（login 是**取得 token 的途径**，天然免 token）。 */
    private static boolean isAuthExempt(String path) {
        return path != null
            && (path.endsWith("/register") || path.endsWith("/activate") || path.endsWith("/login"));
    }

    /** ★ T1.2：非空判断。 */
    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }

    /** ★ T1.2：本机 hostname（不可用 → {@code null}）。 */
    private static String localHostName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception e) {
            return null;
        }
    }

    /** ★ T1.2：由 ip:port 推导 webUrl（不可用 → {@code null}）。 */
    private String defaultWebUrl() {
        if (hasText(ip) && port != null && port > 0) {
            return "http://" + ip.trim() + ":" + port;
        }
        return null;
    }

    /** ★ 2026-10-12（S3）：广播/发现端口 —— 取系统属性 {@code ooder.cluster.broadcast-port}（未配置 ⇒ null，不伪造）。 */
    private static Integer broadcastPortValue() {
        String v = System.getProperty("ooder.cluster.broadcast-port");
        if (v == null || v.trim().isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimSlash(String s) {
        if (s == null || s.isEmpty()) {
            return "http://127.0.0.1:8125";
        }
        String t = s.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }
}
