/**
 * $RCSfile: EsbHttpClients.java,v $
 * <p>
 * Copyright (c) 2026 ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.web;

import org.apache.http.client.config.RequestConfig;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClients;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ESB 自有 HTTP 连接池 —— 绕开 fluent-hc 的全局共享连接管理器。
 *
 * <p><b>背景（2026-09-15 根因定位）：</b></p>
 * <p>fluent-hc 的 {@code org.apache.http.client.fluent.Executor} 持有
 * {@code static final PoolingHttpClientConnectionManager CONNMGR} 与 {@code static final HttpClient CLIENT}
 * （经 javap 核验），<b>所有 Executor 实例共享同一连接管理器</b>。该全局池一旦被某处
 * {@code close()}（{@code Executor#close()} → {@code CloseableHttpClient#close()} → 连接管理器 shutdown），
 * 便会<b>永久 shutdown</b>，且因字段为 {@code static final} 而<b>无法通过反射替换</b>。</p>
 *
 * <p>后果（实测栈）：</p>
 * <pre>
 * java.lang.IllegalStateException: Connection pool shut down
 *   at org.apache.http.impl.conn.PoolingHttpClientConnectionManager.requestConnection(:269)
 *   at org.apache.http.client.fluent.Request.internalExecute(:173)
 *   at org.apache.http.client.fluent.Executor.execute(:262)
 *   at org.apache.http.client.fluent.Async$ExecRunnable.run(:80)
 *   → 之后所有 ESB 远程调用（newProcess / routeTo / VFS 读等）持续失败
 * </pre>
 *
 * <p><b>修复思路：</b>本类维护<b>独立的</b>连接管理器与 HttpClient，并通过
 * {@code Executor.newInstance(HttpClient)} 显式绑定给 fluent 的 {@code Async}
 * （{@code Async.use(Executor)} 重载已存在），使 ESB 调用不再依赖 fluent 的全局池。
 * 由于该池仅由本类持有，外部无法关闭它，从根本上消除“被误关”的可能；
 * 另提供 {@link #invalidate()} 供调用方在异常兜底时主动重建。</p>
 *
 * <p>调用方：{@code HttpInvocationHandler} / {@code HttpClientInvocationHandler} /
 * {@code HttpAdminInvocationHandler} 三处 ESB 远程调用点。</p>
 *
 * @author ooder team
 * @since 2026-09-15
 */
public final class EsbHttpClients {

    private static final Logger logger = LoggerFactory.getLogger(EsbHttpClients.class);

    /** 自有连接管理器（仅本类持有，外部不可关闭） */
    private static volatile PoolingHttpClientConnectionManager connMgr;

    /** 自有 HttpClient（与 connMgr 同生命周期） */
    private static volatile CloseableHttpClient client;

    /** ★ 2026-10-04：**长操作**专用池（上传 / 部署 / 调试类，见 {@link #longExecutor()}） */
    private static volatile PoolingHttpClientConnectionManager connMgrLong;

    /** 长操作专用 HttpClient（与 connMgrLong 同生命周期） */
    private static volatile CloseableHttpClient clientLong;

    /**
     * ★ 2026-10-04：**超时参数化**（默认值 = 历史硬编码值，行为不变；可用启动参数覆盖）。
     *
     * <p>为什么必须参数化：这三项此前是写死的字面量，属"部署形态"却被编译进代码
     * ⇒ 线上要收紧/放宽只能改代码发版（与"默认以集群下发 + 启动参数覆盖"的口径冲突）。</p>
     * <ul>
     *   <li>{@code -Dooder.esb.http.connectTimeoutMs}（默认 30000）—— 建连上界；</li>
     *   <li>{@code -Dooder.esb.http.socketTimeoutMs}（默认 60000）—— 普通 RPC 读上界；</li>
     *   <li>{@code -Dooder.esb.http.connectionRequestTimeoutMs}（默认 30000）—— 取池连接上界；</li>
     *   <li>{@code -Dooder.esb.http.longSocketTimeoutMs}（默认 600000）—— **长操作**读上界（见下）。</li>
     * </ul>
     */
    public static final int CONNECT_TIMEOUT_MS = intProp("ooder.esb.http.connectTimeoutMs", 30000);
    public static final int SOCKET_TIMEOUT_MS = intProp("ooder.esb.http.socketTimeoutMs", 60000);
    public static final int POOL_TIMEOUT_MS = intProp("ooder.esb.http.connectionRequestTimeoutMs", 30000);

    /**
     * ★ 2026-10-04：**长操作读上界**（默认 10 分钟）。
     *
     * <h3>为什么不能一律用 60s</h3>
     * <p>下面这些调用点**本来就没有任何超时**（走 fluent 全局默认 client），它们的耗时天然可能超过 60s：
     * <ul>
     *   <li>{@code EngineServiceImpl} 的 {@code POST /deployProject} —— 上传整包 ZIP 并部署；</li>
     *   <li>{@code EngineServiceImpl} 的 {@code POST /server/debugCls} —— 下发整份类内容；</li>
     *   <li>{@code RemoteUPLoadTask} —— 大文件上传（**2026-10-03 实测卡 114.43s 的就是它**）。</li>
     * </ul>
     * 若把这些点也压成 60s，等于用"超时"制造新的功能故障 —— 与"不做熔断、这是核心逻辑"的口径相悖。
     * 故**分类**：普通 RPC 用 {@link #executor()}，上述长操作显式用 {@link #longExecutor()}。</p>
     */
    public static final int LONG_SOCKET_TIMEOUT_MS = intProp("ooder.esb.http.longSocketTimeoutMs", 600000);

    private static int intProp(String key, int def) {
        try {
            String v = System.getProperty(key);
            if (v == null || v.trim().isEmpty()) {
                return def;
            }
            int n = Integer.parseInt(v.trim());
            return n > 0 ? n : def;
        } catch (Throwable t) {
            logger.warn("[EsbHttpClients] 启动参数 {} 非法，回退默认 {}ms", key, def);
            return def;
        }
    }

    private EsbHttpClients() {
    }

    /**
     * ★ 2026-10-04：**ESB Executor 统一收口**（带超时的自有池）。
     *
     * <p>所有 {@code Async.newInstance()} 调用点必须写成
     * {@code Async.newInstance().use(EsbHttpClients.executor())}。原因：
     * fluent-hc 的 {@code Async.newInstance()} 默认绑定其**全局 static CLIENT**，
     * 而那个 client **没有设置任何 RequestConfig** ⇒ 连接被静默回收/丢包时
     * {@code socketRead0} **无上界阻塞**（2026-10-03 实测 {@code CommandExecutors-[...]thread}
     * 在其中卡 114.43s，是「工作流实例创建 119s」的直接成因）。</p>
     *
     * <p>极端情况下自有 client 创建失败（{@link #get()} 返回 null）→ 回退 fluent 默认
     * Executor，**不因超时改造而让调用直接 NPE 失败**。</p>
     */
    public static org.apache.http.client.fluent.Executor executor() {
        CloseableHttpClient c = get();
        if (c == null) {
            logger.warn("[EsbHttpClients] 自有 client 不可用，本次回退 fluent 默认 Executor（无超时）");
            return org.apache.http.client.fluent.Executor.newInstance();
        }
        return org.apache.http.client.fluent.Executor.newInstance(c);
    }

    /**
     * ★ 2026-10-04：**长操作 Executor**（读上界 {@link #LONG_SOCKET_TIMEOUT_MS}，默认 10 分钟）。
     *
     * <p>专供"耗时天然可能超过 60s"的调用点（{@code deployProject} / {@code debugCls} / 文件上传），
     * 详见 {@link #LONG_SOCKET_TIMEOUT_MS} 的说明。与 {@link #executor()} 用**各自独立的池**，
     * 避免长操作占满普通 RPC 的连接槽位（反之亦然）—— 这是分类而非熔断。</p>
     */
    public static org.apache.http.client.fluent.Executor longExecutor() {
        CloseableHttpClient c = getLong();
        if (c == null) {
            logger.warn("[EsbHttpClients] 长操作用 client 不可用，本次回退普通 Executor");
            return executor();
        }
        return org.apache.http.client.fluent.Executor.newInstance(c);
    }

    /** 长操作用 HttpClient（首次调用创建，之后复用）。 */
    public static CloseableHttpClient getLong() {
        CloseableHttpClient current = clientLong;
        if (current != null) {
            return current;
        }
        synchronized (EsbHttpClients.class) {
            if (clientLong == null) {
                rebuild();
            }
            return clientLong;
        }
    }

    /**
     * 获取 ESB 自有 HttpClient（首次调用时创建，之后复用）。
     *
     * @return CloseableHttpClient；极端情况下创建失败返回 null，调用方需容忍
     */
    public static CloseableHttpClient get() {
        CloseableHttpClient current = client;
        if (current != null) {
            return current;
        }
        synchronized (EsbHttpClients.class) {
            if (client == null) {
                rebuild();
            }
            return client;
        }
    }

    /**
     * 主动失效并重建连接池。
     *
     * <p>供调用方在捕获到“连接池已关闭 / 连接不可用”类异常后作为兜底自愈调用；
     * 正常情况下无需触发（自有池不会被外部关闭）。</p>
     */
    public static void invalidate() {
        synchronized (EsbHttpClients.class) {
            rebuild();
        }
    }

    /**
     * 重建自有连接池（普通 + 长操作两个池；旧池若存在则先释放，避免句柄泄漏）。
     *
     * <p>两个池分别创建：任一失败不影响另一个（例如长操作池建不起来时，普通 RPC 仍可用）。</p>
     */
    private static void rebuild() {
        boolean isRebuild = client != null || connMgr != null || clientLong != null || connMgrLong != null;

        // 先释放旧池
        closeQuietly(client, connMgr);
        closeQuietly(clientLong, connMgrLong);
        client = null;
        connMgr = null;
        clientLong = null;
        connMgrLong = null;

        PoolingHttpClientConnectionManager cm = buildManager();
        client = buildClient(cm, SOCKET_TIMEOUT_MS);
        connMgr = cm;

        PoolingHttpClientConnectionManager cmLong = buildManager();
        clientLong = buildClient(cmLong, LONG_SOCKET_TIMEOUT_MS);
        connMgrLong = cmLong;

        logger.info("[EsbHttpClients] ESB 自有 HTTP 连接池已{} (maxTotal=200, perRoute=50, connect={}ms, "
                + "socket={}ms, 长操作socket={}ms, pool={}ms) 普通池={} 长操作池={}",
                isRebuild ? "重建" : "创建", CONNECT_TIMEOUT_MS, SOCKET_TIMEOUT_MS, LONG_SOCKET_TIMEOUT_MS,
                POOL_TIMEOUT_MS, client != null, clientLong != null);
    }

    /** 建一个连接管理器（两个池容量策略一致）。 */
    private static PoolingHttpClientConnectionManager buildManager() {
        PoolingHttpClientConnectionManager cm = new PoolingHttpClientConnectionManager();
        // 与 JDS 的 RemoteConnectionManager 默认容量(150)对齐并留余量
        cm.setMaxTotal(200);
        cm.setDefaultMaxPerRoute(50);
        /**
         * ★ 2026-11-15（重启后首次调用慢 8~39s 的根因）：**借出前校验陈旧连接**。
         *
         * <p>实证栈：VFS(namenode) 重启后第一次 `getFolderByPath("BPM")` 阻塞在
         * {@code BasicFuture.get}，请求已发出但 8~39s 才返回；同一调用第二次起毫秒级。
         * 原因是池里保留着指向"已死进程"的 keep-alive 连接：对端进程退出（kill -9）后，
         * 本端 socket 仍处于 ESTABLISHED，报文写到半开连接上 ⇒ 只能等内核 TCP 重传退避
         * （表现为 8s / 17s / 30s / 39s 这类不规则秒数），最后才重连成功。</p>
         *
         * <p>口径：{@code setValidateAfterInactivity(1000)} —— 连接空闲超过 1s 再次借出时，
         * 先做一次廉价可用性校验（对端 FIN/RST 会使其判为 stale 并重建）。正常高频调用
         * （空闲 <1s）不触发校验，零额外开销。</p>
         */
        cm.setValidateAfterInactivity(1000);
        try {
            cm.setDefaultSocketConfig(org.apache.http.config.SocketConfig.custom()
                    .setSoKeepAlive(true)
                    .setTcpNoDelay(true)
                    .build());
        } catch (Throwable ignore) {
            // 老版本 HttpCore 无该 API 时忽略，不影响主链
        }
        return cm;
    }

    /** 用给定 socket 读上界建 client；失败返回 null（调用方需容忍）。 */
    private static CloseableHttpClient buildClient(PoolingHttpClientConnectionManager cm, int socketTimeoutMs) {
        try {
            RequestConfig requestConfig = RequestConfig.custom()
                    .setConnectTimeout(CONNECT_TIMEOUT_MS)
                    .setSocketTimeout(socketTimeoutMs)
                    .setConnectionRequestTimeout(POOL_TIMEOUT_MS)
                    .build();
            return HttpClients.custom()
                    .setConnectionManager(cm)
                    .setDefaultRequestConfig(requestConfig)
                    // ★ 2026-11-15：定期清掉过期/空闲连接，缩短"对端重启后仍持有死连接"的窗口
                    .evictExpiredConnections()
                    .evictIdleConnections(30, java.util.concurrent.TimeUnit.SECONDS)
                    /**
                     * ★★ 2026-11-15（重启后首次 VFS 调用 8~39s 的**根因收口**）：**不复用连接**。
                     *
                     * <p>半开连接的坑：对端进程退出后，本端 socket 仍 ESTABLISHED，报文写进去只会等
                     * 内核 TCP 重传退避（实测 8s / 15s / 30s / 39s 不规则秒数）。而
                     * {@code validateAfterInactivity} 依赖 {@code InputStream.available()>0} 判 stale，
                     * 对端只发 FIN 无数据时返回 0 ⇒ **判不出死连接**（实测：加了校验后首个 newProcess
                     * 从 8.2s 降到 2.4s，但紧接着的 process-inst mkDir 仍卡 14.9s）。</p>
                     *
                     * <p>本金 ESB 服务链（aiserver/bpm/org/vfs）都在同机回环，TCP 握手成本 ~0.1ms，
                     * 复用连接带来的收益远小于"重启后卡 8~39s"的代价。故直接关闭连接复用：
                     * 每次请求新建连接、用完即关，从根上不存在"死连接被复用"这条路径。</p>
                     */
                    .setConnectionReuseStrategy(org.apache.http.impl.NoConnectionReuseStrategy.INSTANCE)
                    .build();
        } catch (Throwable t) {
            logger.error("[EsbHttpClients] 建池失败(socket={}ms): {}: {}",
                    socketTimeoutMs, t.getClass().getSimpleName(), t.getMessage());
            return null;
        }
    }

    /** 释放旧 client + 连接管理器（异常忽略，shutdown 幂等）。 */
    private static void closeQuietly(CloseableHttpClient c, PoolingHttpClientConnectionManager cm) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception ignore) {
                // 旧 client 释放失败不影响重建
            }
        }
        if (cm != null) {
            try {
                cm.shutdown();
            } catch (Exception ignore) {
                // shutdown 幂等，重复调用无害
            }
        }
    }
}
