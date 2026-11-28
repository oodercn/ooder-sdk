package net.ooder.sc.testkit;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ★ S5-2：**协议级内存中心桩**（JDK {@code HttpServer}，零外部依赖）。
 *
 * <p>让消费端**不依赖真实中心、不依赖数据库**即可做端到端测试：真实走
 * 接入（register→activate→login→heartbeat）/ 寻址（resolve）/ 地址通知（version/changes/snapshot/SSE）/
 * 上行（skills + report/*），并**记录全部请求**供断言。</p>
 *
 * <h3>用法</h3>
 * <pre>
 *   try (FakeSkillCenterServer stub = FakeSkillCenterServer.start()) {
 *       stub.registerTarget("node-1", "fin.bank", "http://node-1:8104");
 *       SkillCenterClient sc = SkillCenterClientBuilder.builder()
 *               .endpoint(stub.baseUrl()).token(stub.token()).nodeName("node-1").build();
 *       sc.start();                                   // 全链打通（含 SSE 建流）
 *       stub.emitChange("node-1|fin.bank|*");          // 触发 B1 推送
 *       ResolvedTarget t = sc.directory().resolve(AgentAddress.of("node-1", "fin.bank", "bank"));
 *       sc.uplink().reportSkills(ProtocolJson.toMap(req));
 *       sc.close();
 *   }
 * </pre>
 *
 * <h3>与真实中心的一致性口径</h3>
 * <ul>
 *   <li>报文形状、必填校验（{@code 400 {ok:false,errorCode:INVALID_PARAM,errors:[…]}}）、
 *       {@code rev} 单调、变更流 {@code {rev, changes:[{rev,key}]}}、SSE {@code data: {json}} 帧、
 *       心跳捎带 {@code addressRev} —— 均按客户端**实际读取的字段**实现（见 SDK {@code DefaultSkillCenterClient}）；</li>
 *   <li>**不覆盖**：JDS 集群认证、Snowflake rev 口径（此处为自增计数）、灰度/审计等中心内部机制。</li>
 * </ul>
 *
 * <h3>扩参</h3>
 * <ul>
 *   <li>{@link #setAuthRequired(boolean)} —— 关闭鉴权（便于二分定位"是鉴权还是业务"问题）；</li>
 *   <li>{@link #setResolveMatched(boolean)} —— 强制未命中（测负缓存/降级）；</li>
 *   <li>{@link #setActivationCredential(String)} —— 改激活下发凭据（测登录失败路径）。</li>
 * </ul>
 */
public final class FakeSkillCenterServer implements AutoCloseable {

    private static final String JSON_UTF8 = "application/json; charset=utf-8";
    private static final String SSE = "text/event-stream; charset=utf-8";

    private final HttpServer server;
    private final ExecutorService pool;
    private final String token;
    private volatile String activationCredential = "acc_cred_1";
    private volatile boolean authRequired = true;
    private volatile boolean resolveMatched = true;
    /** ★ 故障注入：>0 ⇒ 所有请求直接返回该状态（{@code ok:false,errorCode:FORCED_<status>}）。 */
    private volatile int forceStatus = 0;
    /** ★ 故障注入：true ⇒ 所有请求返回非 JSON 文本（模拟网关 HTML 错误页）。 */
    private volatile boolean forceMalformed = false;
    /** ★ 故障注入：>0 ⇒ 每个请求先 sleep（毫秒），用于触发客户端读超时。 */
    private volatile long forceDelayMs = 0L;
    /** ★ 故障注入：>0 ⇒ **仅 {@code /api/sc/app/**}** 返回该状态（nodeClient 不受影响）。 */
    private volatile int forceAppStatus = 0;
    /** ★ 故障注入：>0 ⇒ **仅 SSE 建流端点**返回该状态（验证 B1 被拒 ⇒ 退化 B2）。 */
    private volatile int forceStreamStatus = 0;

    private final AtomicLong rev = new AtomicLong(1L);
    private final Set<String> registeredNodes = ConcurrentHashMap.newKeySet();
    private final Map<String, String> sessionTokens = new ConcurrentHashMap<String, String>();
    private final List<Change> changeLog = Collections.synchronizedList(new ArrayList<Change>());
    private final List<Request> requests = Collections.synchronizedList(new ArrayList<Request>());
    private final List<SseClient> sseClients = new CopyOnWriteArrayList<SseClient>();

    /** resolve 目标：nodeId → (accountId → webUrl)。 */
    private final Map<String, Map<String, String>> targets = new ConcurrentHashMap<String, Map<String, String>>();
    /**
     * capability → ["nodeId|accountId", …]（**多提供者** —— 与真实中心一致：
     * 只给 {@code skills} 时返回**组播候选集** {@code {multicast:true,candidates:[{nodeId,skillId}]}}，
     * 而非单选；见 §30/§36）。
     */
    private final Map<String, List<String>> capabilities = new ConcurrentHashMap<String, List<String>>();

    /**
     * ★ §44.6：**技能行夹具**（app 面 {@code GET /api/sc/app/skills} 的数据源）。
     *
     * <p>行字段与真实中心同形：{@code skillId/name/description/version/sceneId/downloadUrl/
     * checksum/tags/size/mainClass/author/license}；另可带 {@code capability} 供 {@code ?capability=}
     * **服务端过滤**（真实中心即按该条件过滤）。</p>
     */
    private final List<Map<String, Object>> skillRows =
            Collections.synchronizedList(new ArrayList<Map<String, Object>>());

    public static FakeSkillCenterServer start() {
        return start(0);
    }

    public static FakeSkillCenterServer start(int port) {
        return new FakeSkillCenterServer(port);
    }

    private FakeSkillCenterServer(int port) {
        try {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        } catch (IOException e) {
            throw new IllegalStateException("FakeSkillCenterServer 启动失败: " + e.getMessage(), e);
        }
        // ★ 必须用线程池：SSE 会长期占住一个请求；单线程调度器会导致后续请求全部饿死
        this.pool = Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "fake-sc");
            t.setDaemon(true);
            return t;
        });
        this.server.setExecutor(pool);
        this.server.createContext("/", this::dispatch);
        this.server.start();
        this.token = "fake-token";
    }

    // ==================== 生命周期 ====================

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String token() {
        return token;
    }

    public long rev() {
        return rev.get();
    }

    @Override
    public void close() {
        for (SseClient c : sseClients) {
            c.close();
        }
        sseClients.clear();
        server.stop(0);
        pool.shutdownNow();
    }

    // ==================== 数据准备 ====================

    /** 登记一个"可投递"执行体（供 resolve 命中）。 */
    public FakeSkillCenterServer registerTarget(String nodeId, String accountId, String webUrl) {
        targets.computeIfAbsent(nodeId, k -> new ConcurrentHashMap<String, String>()).put(accountId, webUrl);
        return this;
    }

    /**
     * 登记能力 → 执行体（供 capability-only 寻址；**不覆盖**已登记目标的 webUrl）。
     *
     * <p><b>可多次调用</b>：同一 capability 登记多个执行体 ⇒ 与真实中心一样返回**组播候选集**。</p>
     */
    public FakeSkillCenterServer registerCapability(String capability, String nodeId, String accountId) {
        capabilities.computeIfAbsent(capability, k -> new CopyOnWriteArrayList<String>())
                .add(nodeId + "|" + accountId);
        targets.computeIfAbsent(nodeId, k -> new ConcurrentHashMap<String, String>())
                .putIfAbsent(accountId, "http://" + nodeId + ":0");
        return this;
    }

    public FakeSkillCenterServer setAuthRequired(boolean v) {
        this.authRequired = v;
        return this;
    }

    public FakeSkillCenterServer setResolveMatched(boolean v) {
        this.resolveMatched = v;
        return this;
    }

    public FakeSkillCenterServer setActivationCredential(String v) {
        this.activationCredential = v;
        return this;
    }

    // ==================== ★ 故障注入（健壮性矩阵用） ====================

    /**
     * 强制所有请求返回该状态码 + {@code {ok:false,errorCode:"FORCED_<status>"}}。
     *
     * <p>注意：中心错误信封会被 {@code ScTransport.parseEnvelope} **转成 {@code ScException} 抛出**
     * （不是返回非 2xx 响应）⇒ 消费端"读面 best-effort / 写面显式报错"的契约正应在此形态下验证。</p>
     */
    public FakeSkillCenterServer setForceStatus(int status) {
        this.forceStatus = status;
        return this;
    }

    /** 强制所有请求返回**非 JSON** 文本（模拟网关 HTML 错误页）。 */
    public FakeSkillCenterServer setForceMalformed(boolean v) {
        this.forceMalformed = v;
        return this;
    }

    /** 强制每个请求先延迟（毫秒）——用于触发客户端读超时。 */
    public FakeSkillCenterServer setForceDelayMs(long ms) {
        this.forceDelayMs = ms;
        return this;
    }

    /**
     * ★ **仅** appClient 读面（{@code /api/sc/app/**}）强制返回该状态码 —— 与线上
     * 「nodeClient 正常、读面被拒」场景同形（§28/§29）：**接入仍可成功**，读面独立失败，
     * 从而可断言探活结论与读面 best-effort 行为。
     */
    public FakeSkillCenterServer setForceAppStatus(int status) {
        this.forceAppStatus = status;
        return this;
    }

    /**
     * ★ **仅 SSE 建流端点**（{@code /api/sc/app/address/stream}）强制返回该状态 —— 用于验证
     * 「B1 被拒 ⇒ 退化 B2」（其余端点仍正常，可继续断言 B2 拉取生效）。
     */
    public FakeSkillCenterServer setForceStreamStatus(int status) {
        this.forceStreamStatus = status;
        return this;
    }

    // ==================== 观测/断言支撑 ====================

    public List<Request> requests() {
        return new ArrayList<Request>(requests);
    }

    /** 是否收到过某请求（路径包含匹配 + 方法匹配；method 传 null 表示不限）。 */
    public boolean hasRequest(String method, String pathFragment) {
        for (Request r : requests) {
            if ((method == null || method.equalsIgnoreCase(r.method)) && r.path.contains(pathFragment)) {
                return true;
            }
        }
        return false;
    }

    public int countRequests(String method, String pathFragment) {
        int n = 0;
        for (Request r : requests) {
            if ((method == null || method.equalsIgnoreCase(r.method)) && r.path.contains(pathFragment)) {
                n++;
            }
        }
        return n;
    }

    public List<Change> changeLog() {
        return new ArrayList<Change>(changeLog);
    }

    public boolean isRegistered(String nodeId) {
        return registeredNodes.contains(nodeId);
    }

    public String issuedSessionToken(String nodeId) {
        return sessionTokens.get(nodeId);
    }

    public int sseSubscriberCount() {
        return sseClients.size();
    }

    /**
     * 模拟**网络抖动 / 中心重启**：强制断开当前所有 SSE 连接。
     *
     * <p>用于验证客户端的**断流自动重连**（B1 恢复）与**断流期变更追平**（B2 catch-up）。
     *
     * @return 被断开的订阅数
     */
    public int dropSseStreams() {
        int n = 0;
        for (SseClient c : sseClients) {
            c.close();
            sseClients.remove(c);
            n++;
        }
        return n;
    }

    // ==================== 变更驱动 ====================

    /** 推进 rev（不产生变更键）。 */
    public long bumpRev() {
        return rev.incrementAndGet();
    }

    /** 产生一个地址变更：rev 自增 + 记变更流 + **推送 B1 帧**。返回新 rev。 */
    public long emitChange(String key) {
        long r = rev.incrementAndGet();
        changeLog.add(new Change(r, key));
        broadcast("{\"rev\":" + r + ",\"key\":\"" + key + "\"}");
        return r;
    }

    // ==================== 路由 ====================

    private void dispatch(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod().toUpperCase();
        String path = ex.getRequestURI().getPath();
        String query = ex.getRequestURI().getQuery();
        String bearer = bearer(ex);
        String body = readBody(ex);
        requests.add(new Request(method, path, query, bearer, body));
        // ★ 故障注入：先记录请求（便于断言"确实发出了"），再按注入策略应答
        if (forceDelayMs > 0L) {
            try {
                Thread.sleep(forceDelayMs);
            } catch (InterruptedException ignore) {
                Thread.currentThread().interrupt();
            }
        }
        if (forceMalformed) {
            text(ex, 502, "<html><body>502 Bad Gateway</body></html>");
            ex.close();
            return;
        }
        int forced = forceStatus > 0 ? forceStatus
                : (forceStreamStatus > 0 && path.endsWith("/address/stream") ? forceStreamStatus
                : (forceAppStatus > 0 && path.startsWith("/api/sc/app") ? forceAppStatus : 0));
        if (forced > 0) {
            deny(ex, forced, "FORCED_" + forced);
            ex.close();
            return;
        }
        // ★ SSE 是**长连接**：其 exchange 必须保持打开（由 SseClient 持有，随 close() 关闭），
        //   若在此 finally 里关闭，流会被立刻掐断（实测踩过：客户端随即退化为 B2）。
        boolean sse = false;
        try {
            // ① nodeClient 握手（免 token）
            if ("POST".equals(method) && path.equals("/api/sc/node/register")) {
                register(ex, body);
                return;
            }
            if ("POST".equals(method) && path.endsWith("/activate")) {
                activate(ex, path, body);
                return;
            }
            if ("POST".equals(method) && path.endsWith("/login")) {
                login(ex, path, body);
                return;
            }
            // ② nodeClient 写（需 sessionToken）
            if (path.startsWith("/api/sc/node")) {
                if (!nodeAuthOk(bearer)) {
                    deny(ex, 401, "SESSION_INVALID");
                    return;
                }
                if ("PUT".equals(method) && path.endsWith("/heartbeat")) {
                    json(ex, 200, map("ok", Boolean.TRUE, "nodeId", nodeIdOf(path, "/heartbeat"),
                            "addressRev", rev.get()));
                    return;
                }
                if ("PUT".equals(method) && path.endsWith("/skills")) {
                    uplinkSkills(ex, body);
                    return;
                }
                if ("POST".equals(method) && path.startsWith("/api/sc/node/report/")) {
                    uplinkReport(ex, path.substring("/api/sc/node/report/".length()), body);
                    return;
                }
                deny(ex, 404, "NO_SUCH_NODE_ENDPOINT");
                return;
            }
            // ③ appClient 读（需 token）
            if (path.startsWith("/api/sc/app")) {
                if (authRequired && !token.equals(bearer)) {
                    deny(ex, 401, "TOKEN_REQUIRED");
                    return;
                }
                if ("POST".equals(method) && path.equals("/api/sc/app/resolve")) {
                    resolve(ex, body);
                    return;
                }
                // ★ 节点快照（SDK 能力域⑤；与真实中心同形 {nodes:[…],count}）
                if ("GET".equals(method) && path.equals("/api/sc/app/nodes")) {
                    nodes(ex);
                    return;
                }
                // ★ §44.6 技能行（SDK 目录面 catalog().skills(...) 的假源；同形 {skills:[…],count}）
                if ("GET".equals(method) && path.equals("/api/sc/app/skills")) {
                    skills(ex, query);
                    return;
                }
                if ("GET".equals(method) && path.equals("/api/sc/app/address/version")) {
                    json(ex, 200, map("rev", rev.get()));
                    return;
                }
                if ("GET".equals(method) && path.equals("/api/sc/app/address/changes")) {
                    changes(ex, query);
                    return;
                }
                if ("GET".equals(method) && path.equals("/api/sc/app/address/snapshot")) {
                    snapshot(ex);
                    return;
                }
                if ("GET".equals(method) && path.equals("/api/sc/app/address/stream")) {
                    openSse(ex);
                    sse = true;
                    return;
                }
                deny(ex, 404, "NO_SUCH_APP_ENDPOINT");
                return;
            }
            deny(ex, 404, "NOT_FOUND");
        } catch (RuntimeException e) {
            try {
                json(ex, 500, map("success", Boolean.FALSE, "status", 500,
                        "message", "桩内部错误: " + e));
            } catch (IOException ignore) {
                // 忽略
            }
        } finally {
            if (!sse) {
                ex.close();
            }
        }
    }

    // ==================== nodeClient ====================

    private void register(HttpExchange ex, String body) throws IOException {
        JSONObject o = parse(body);
        List<String> errs = new ArrayList<String>();
        String nodeId = str(o, "nodeId");
        String nodeName = str(o, "nodeName");
        if (isBlank(nodeId)) {
            errs.add("nodeId 必填");
        }
        if (isBlank(nodeName)) {
            errs.add("nodeName 必填");
        }
        if (!errs.isEmpty()) {
            badRequest(ex, errs);
            return;
        }
        registeredNodes.add(nodeId);
        json(ex, 200, map("ok", Boolean.TRUE, "nodeId", nodeId, "nodeName", nodeName,
                "role", str(o, "role"), "peerType", str(o, "peerType"), "status", "REGISTERED"));
    }

    private void activate(HttpExchange ex, String path, String body) throws IOException {
        String nodeId = nodeIdOf(path, "/activate");
        if (!registeredNodes.contains(nodeId)) {
            badRequest(ex, Collections.singletonList("节点未注册: " + nodeId));
            return;
        }
        json(ex, 200, map(
                "ok", Boolean.TRUE,
                "agentAccount", map("accountId", nodeId, "credential", activationCredential, "status", "ACTIVE"),
                "bootstrap", bootstrapMap()));
    }

    private void login(HttpExchange ex, String path, String body) throws IOException {
        String nodeId = nodeIdOf(path, "/login");
        JSONObject o = parse(body);
        List<String> errs = new ArrayList<String>();
        String accountId = str(o, "accountId");
        String credential = str(o, "credential");
        if (isBlank(accountId)) {
            errs.add("accountId 必填");
        }
        if (isBlank(credential)) {
            errs.add("credential 必填");
        }
        if (!errs.isEmpty()) {
            badRequest(ex, errs);
            return;
        }
        if (!activationCredential.equals(credential)) {
            badRequest(ex, Collections.singletonList("credential 不匹配（应取 activate 下发值）"));
            return;
        }
        String session = "scs_fake_" + nodeId;
        sessionTokens.put(nodeId, session);
        json(ex, 200, map("ok", Boolean.TRUE, "nodeId", nodeId, "accountId", accountId,
                "sessionToken", session, "expiresAt", System.currentTimeMillis() + 3_600_000L));
    }

    private void uplinkSkills(HttpExchange ex, String body) throws IOException {
        JSONObject o = parse(body);
        Object skills = o == null ? null : o.get("skills");
        if (!(skills instanceof List)) {
            json(ex, 200, map("ok", Boolean.TRUE, "applied", 0));
            return;
        }
        List<String> errs = new ArrayList<String>();
        int i = 0;
        for (Object s : (List<?>) skills) {
            if (!(s instanceof Map)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) s;
            if (isBlank(String.valueOf(m.get("skillId"))) || "null".equals(String.valueOf(m.get("skillId")))) {
                errs.add("skills[" + i + "].skillId 必填");
            }
            i++;
        }
        if (!errs.isEmpty()) {
            badRequest(ex, errs);
            return;
        }
        json(ex, 200, map("applied", i, "removed", 0));
    }

    private void uplinkReport(HttpExchange ex, String kind, String body) throws IOException {
        JSONObject o = parse(body);
        List<String> errs = new ArrayList<String>();
        switch (kind) {
            case "roster":
                if (isBlank(str(o, "nodeId"))) {
                    errs.add("nodeId 必填");
                }
                if (!(o != null && o.get("agents") instanceof List && !((List<?>) o.get("agents")).isEmpty())) {
                    errs.add("agents[] 必填");
                }
                break;
            case "scene":
                if (!(o != null && o.get("scenes") instanceof List && !((List<?>) o.get("scenes")).isEmpty())) {
                    errs.add("scenes[] 必填");
                }
                break;
            case "kb":
                if (o == null || (o.get("kbs") == null && o.get("kbId") == null)) {
                    errs.add("kbs[]（或含 kbId 的平铺对象）必填");
                }
                break;
            case "kb-address":
                if (isBlank(str(o, "kbId"))) {
                    errs.add("kbId 必填");
                }
                if (isBlank(str(o, "nodeId"))) {
                    errs.add("nodeId 必填");
                }
                break;
            case "summary":
                if (isBlank(str(o, "nodeId"))) {
                    errs.add("nodeId 必填");
                }
                if (o == null || (o.get("context") == null && o.get("tasks") == null)) {
                    errs.add("context 与 tasks 至少给其一");
                }
                break;
            default:
                deny(ex, 404, "NO_SUCH_REPORT_KIND");
                return;
        }
        if (!errs.isEmpty()) {
            badRequest(ex, errs);
            return;
        }
        json(ex, 200, map("count", 1, "state", "REGISTERED", "nodeId", str(o, "nodeId")));
    }

    // ==================== appClient ====================

    private void resolve(HttpExchange ex, String body) throws IOException {
        JSONObject o = parse(body);
        String nodeId = str(o, "nodeId");
        String agentId = str(o, "agentId");
        String cap = null;
        if (o != null && o.get("skills") instanceof List && !((List<?>) o.get("skills")).isEmpty()) {
            cap = String.valueOf(((List<?>) o.get("skills")).get(0));
        }
        if (!resolveMatched) {
            json(ex, 200, map("matched", Boolean.FALSE, "reason", "FORCED_NO_MATCH"));
            return;
        }
        // P0/P1：nodeId(+agentId) 直取
        if (!isBlank(nodeId)) {
            Map<String, String> accounts = targets.get(nodeId);
            if (accounts != null && !accounts.isEmpty()) {
                String acct = isBlank(agentId) ? accounts.keySet().iterator().next() : agentId;
                String web = accounts.get(acct);
                if (web == null) {
                    web = accounts.values().iterator().next();
                }
                json(ex, 200, map("matched", Boolean.TRUE, "nodeId", nodeId, "agentId", acct,
                        "webUrl", web, "matchedBy", "nodeId"));
                return;
            }
            json(ex, 200, map("matched", Boolean.FALSE, "reason", "NODE_NOT_FOUND"));
            return;
        }
        // P3：accountId 跨节点
        if (!isBlank(agentId)) {
            for (Map.Entry<String, Map<String, String>> e : targets.entrySet()) {
                String web = e.getValue().get(agentId);
                if (web != null) {
                    json(ex, 200, map("matched", Boolean.TRUE, "nodeId", e.getKey(), "agentId", agentId,
                            "webUrl", web, "matchedBy", "agentId"));
                    return;
                }
            }
            json(ex, 200, map("matched", Boolean.FALSE, "reason", "AGENT_NOT_FOUND"));
            return;
        }
        // P4：capability only ⇒ **组播候选集**（与真实中心同形；**无**顶层 nodeId ⇒
        //     单点 resolve() 返回 null，候选集走 resolveCandidates()，见文档 §30/§36）
        if (!isBlank(cap)) {
            List<Map<String, Object>> cands = new ArrayList<Map<String, Object>>();
            List<String> hits = capabilities.get(cap);
            if (hits != null) {
                for (String hit : hits) {
                    String[] parts = hit.split("\\|", 2);
                    cands.add(map("nodeId", parts[0], "skillId", cap));
                }
            }
            json(ex, 200, map("matched", !cands.isEmpty(), "multicast", Boolean.TRUE,
                    "matchedBy", "skills-multicast", "candidates", cands, "count", cands.size(),
                    "confidence", cands.isEmpty() ? 0.0d : 0.5d,
                    "reason", cands.isEmpty() ? "无在线候选节点" : null));
            return;
        }
        json(ex, 200, map("matched", Boolean.FALSE, "reason", "EMPTY_ADDRESS"));
    }

    private void changes(HttpExchange ex, String query) throws IOException {
        long since = 0L;
        if (query != null) {
            for (String kv : query.split("&")) {
                if (kv.startsWith("since=")) {
                    try {
                        since = Long.parseLong(kv.substring(6).trim());
                    } catch (NumberFormatException ignore) {
                        since = 0L;
                    }
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        synchronized (changeLog) {
            for (Change c : changeLog) {
                if (c.rev > since) {
                    out.add(map("rev", c.rev, "key", c.key));
                }
            }
        }
        json(ex, 200, map("rev", rev.get(), "changes", out));
    }

    /**
     * ★ 节点快照（{@code GET /api/sc/app/nodes}）—— 与真实中心同形：每行含
     * {@code nodeId/nodeName/status/capabilities} 与**负载字段** {@code loadActive/loadCpu/loadMem}
     * （消费端"按负载择优"的数据源）。
     */
    /**
     * ★ §44.6：注入一行技能（app 面 {@code GET /api/sc/app/skills} 的行形状）。
     *
     * @param capability 该行的能力标签（供 {@code ?capability=} **服务端过滤**）；null ⇒ 该行无标签
     */
    public FakeSkillCenterServer addSkill(String skillId, String name, String capability) {
        Map<String, Object> row = map("skillId", skillId, "name", name, "description", name + " 描述",
                "version", "1.0.0", "sceneId", "scene-1",
                "downloadUrl", "http://example/" + skillId + ".zip", "checksum", "sum-" + skillId,
                "size", 1024L, "mainClass", "com.example." + skillId,
                "author", "ooder", "license", "Apache-2.0",
                "tags", new ArrayList<String>(java.util.Arrays.asList("t1", "t2")));
        if (capability != null) {
            row.put("capability", capability);
        }
        skillRows.add(row);
        return this;
    }

    /** ★ §44.6：注入一行**自定义**技能（完整字段控制；用于覆盖形态/缺字段等场景）。 */
    public FakeSkillCenterServer addSkill(Map<String, Object> row) {
        if (row != null) {
            skillRows.add(row);
        }
        return this;
    }

    /** 技能行：{@code GET /api/sc/app/skills?capability=}（与真实中心同形；服务端按 capability 过滤）。 */
    private void skills(HttpExchange ex, String query) throws IOException {
        String capability = null;
        if (query != null) {
            for (String kv : query.split("&")) {
                if (kv.startsWith("capability=")) {
                    capability = decode(kv.substring("capability=".length()).trim());
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        synchronized (skillRows) {
            for (Map<String, Object> row : skillRows) {
                if (capability == null || capability.equals(String.valueOf(row.get("capability")))) {
                    out.add(row);
                }
            }
        }
        json(ex, 200, map("skills", out, "count", out.size()));
    }

    private static String decode(String s) {
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private void nodes(HttpExchange ex) throws IOException {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map.Entry<String, Map<String, String>> e : targets.entrySet()) {
            String nodeId = e.getKey();
            Map<String, Object> n = map("nodeId", nodeId, "nodeName", nodeId, "status", "ACTIVE",
                    "loadActive", 0, "loadCpu", 0.1d, "loadMem", 10.0d);
            n.put("capabilities", capabilitiesOf(nodeId));
            for (Map.Entry<String, String> a : e.getValue().entrySet()) {
                n.put("accountId", a.getKey());
                n.put("webUrl", a.getValue());
                break;
            }
            out.add(n);
        }
        json(ex, 200, map("nodes", out, "count", out.size()));
    }

    /** 该节点承载的能力清单（由其登记的能力反查）。 */
    private List<String> capabilitiesOf(String nodeId) {
        List<String> out = new ArrayList<String>();
        for (Map.Entry<String, List<String>> e : capabilities.entrySet()) {
            for (String hit : e.getValue()) {
                if (hit.startsWith(nodeId + "|")) {
                    out.add(e.getKey());
                    break;
                }
            }
        }
        return out;
    }

    private void snapshot(HttpExchange ex) throws IOException {
        List<Map<String, Object>> out = new ArrayList<Map<String, Object>>();
        for (Map.Entry<String, Map<String, String>> e : targets.entrySet()) {
            for (Map.Entry<String, String> a : e.getValue().entrySet()) {
                out.add(map("key", e.getKey() + "|" + a.getKey() + "|*", "nodeId", e.getKey(),
                        "accountId", a.getKey(), "webUrl", a.getValue(), "status", "ONLINE"));
            }
        }
        json(ex, 200, map("rev", rev.get(), "addresses", out));
    }

    // ==================== SSE（B1） ====================

    private void openSse(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", SSE);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);            // 0 ⇒ chunked（流式）
        SseClient c = new SseClient(ex);
        sseClients.add(c);
        // hello 帧：无 key ⇒ 客户端仅对账 rev（**注意**：此时客户端尚未把该连接视为"已推送"）
        c.write("{\"rev\":" + rev.get() + ",\"subscribers\":" + sseClients.size() + "}");
    }

    private void broadcast(String json) {
        for (SseClient c : sseClients) {
            if (!c.write(json)) {
                sseClients.remove(c);
            }
        }
    }

    private static final class SseClient {
        private final HttpExchange ex;
        private final OutputStream out;

        SseClient(HttpExchange ex) {
            this.ex = ex;
            this.out = ex.getResponseBody();
        }

        synchronized boolean write(String json) {
            try {
                out.write(("data: " + json + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
                return true;
            } catch (IOException e) {
                return false;
            }
        }

        void close() {
            try {
                ex.close();
            } catch (Throwable ignore) {
                // 忽略
            }
        }
    }

    // ==================== 工具 ====================

    /** 与真实中心对齐的接入自描述字段（客户端读 {@code bootstrap.address*} 等）。 */
    private Map<String, Object> bootstrapMap() {
        Map<String, Object> b = new LinkedHashMap<String, Object>();
        b.put("heartbeatIntervalMs", 10_000);
        b.put("nodeOfflineTtlMs", 60_000);
        b.put("skillReportPath", "/api/sc/node/{id}/skills");
        b.put("kbAddressPath", "/api/sc/node/report/kb-address");
        b.put("clonePath", "/api/sc/node/clone");
        b.put("addressResolvePath", "/api/sc/app/resolve");
        b.put("addressSnapshotPath", "/api/sc/app/address/snapshot");
        b.put("addressVersionPath", "/api/sc/app/address/version");
        b.put("addressChangesPath", "/api/sc/app/address/changes");
        b.put("addressStreamPath", "/api/sc/app/address/stream");
        b.put("addressRev", rev.get());
        b.put("addressTtlMs", 30_000);
        b.put("notifyChannels", new ArrayList<String>(java.util.Arrays.asList("sse", "changes", "heartbeat")));
        b.put("protocolVersion", "nb/1");
        return b;
    }

    private boolean nodeAuthOk(String bearer) {
        if (!authRequired) {
            return true;
        }
        return bearer != null && bearer.startsWith("scs_");
    }

    private static String nodeIdOf(String path, String suffix) {
        String p = path.substring("/api/sc/node/".length());
        int idx = p.lastIndexOf(suffix);
        return idx <= 0 ? p : p.substring(0, idx);
    }

    private static String bearer(HttpExchange ex) {
        String h = ex.getRequestHeaders().getFirst("Authorization");
        if (h == null) {
            return null;
        }
        String v = h.trim();
        return v.regionMatches(true, 0, "Bearer ", 0, 7) ? v.substring(7).trim() : v;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            byte[] b = is.readAllBytes();
            return new String(b, StandardCharsets.UTF_8);
        }
    }

    private static JSONObject parse(String body) {
        if (body == null || body.trim().isEmpty()) {
            return new JSONObject();
        }
        try {
            JSONObject o = JSON.parseObject(body);
            return o == null ? new JSONObject() : o;
        } catch (RuntimeException e) {
            return new JSONObject();
        }
    }

    private static String str(JSONObject o, String k) {
        if (o == null) {
            return null;
        }
        Object v = o.get(k);
        return v == null ? null : String.valueOf(v);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty() || "null".equals(s.trim());
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    /** 非 JSON 文本应答（模拟网关错误页；客户端应容忍并归类为"解析失败"）。 */
    private static void text(HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    private static void json(HttpExchange ex, int status, Map<String, Object> body) throws IOException {
        byte[] b = JSON.toJSONString(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", JSON_UTF8);
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    /** D5 口径：400 收全错误 ⇒ {@code {ok:false,errorCode:INVALID_PARAM,errors:[…],count}}。 */
    private static void badRequest(HttpExchange ex, List<String> errs) throws IOException {
        json(ex, 400, map("ok", Boolean.FALSE, "errorCode", "INVALID_PARAM",
                "errors", errs, "count", errs.size()));
    }

    private static void deny(HttpExchange ex, int status, String errorCode) throws IOException {
        json(ex, status, map("ok", Boolean.FALSE, "errorCode", errorCode));
    }

    // ==================== 值对象 ====================

    /** 已收到的请求（供断言）。 */
    public static final class Request {
        public final String method;
        public final String path;
        public final String query;
        public final String bearer;
        public final String body;

        Request(String method, String path, String query, String bearer, String body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.bearer = bearer;
            this.body = body;
        }

        public String methodAndPath() {
            return method + " " + path;
        }

        @Override
        public String toString() {
            return method + " " + path + (query == null ? "" : "?" + query)
                    + " bearer=" + bearer + " body=" + body;
        }
    }

    /** 变更流条目。 */
    public static final class Change {
        public final long rev;
        public final String key;

        Change(long rev, String key) {
            this.rev = rev;
            this.key = key;
        }

        @Override
        public String toString() {
            return "Change{rev=" + rev + ", key='" + key + "'}";
        }
    }
}
