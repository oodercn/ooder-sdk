package net.ooder.sc.client.internal;

import net.ooder.sc.spi.ScException;
import net.ooder.sc.spi.address.AddressChangeEvent;
import net.ooder.sc.spi.address.AddressChangeListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ★ 地址变更订阅器（**B1 推送 + B2 拉取 + B3 心跳捎带 + B4 TTL 兜底**，逐级递降）。
 *
 * <table border="1">
 *   <tr><th>级</th><th>机制</th><th>本类行为</th></tr>
 *   <tr><td>B1</td><td>SSE {@code GET /api/sc/app/address/stream}</td><td>**首选**：建流成功即进入推送模式（&lt;1s）</td></tr>
 *   <tr><td>B2</td><td>游标拉取 {@code /address/changes?since=rev}</td><td>接入时**先追平一次**；B1 不可用/中断时转周期轮询</td></tr>
 *   <tr><td>B3</td><td>心跳响应 {@code addressRev}</td><td>{@link #onHeartbeat(long)} 发现 rev 前进 ⇒ **立即拉取**（B1 断流期间仍有效）</td></tr>
 *   <tr><td>B4</td><td>本地 TTL</td><td>两级均不可用（404/不可达）⇒ 退回纯 TTL，明确 WARN</td></tr>
 * </table>
 *
 * <p><b>失效口径</b>：变更键（{@code nodeId|accountId|*} / {@code nodeId|*|*}）经
 * {@link AgentAddressCache#invalidateByChangeKey(String)} **精准失效**；键为空 ⇒ 全量失效兜底。
 * B1 帧与 B2 单条**同形**，故两条通道复用同一段失效代码。</p>
 *
 * <p>线程：SSE 占一条 daemon 读线程；B2 占一条 daemon 调度线程；{@link #stop()} 幂等且能打断阻塞读。</p>
 */
public final class AddressSubscriber {

    private static final Logger log = LoggerFactory.getLogger(AddressSubscriber.class);

    private static final String P_CHANGES = "/api/sc/app/address/changes";
    private static final String P_STREAM = "/api/sc/app/address/stream";

    private final ScHttp http;
    private final AgentAddressCache cache;
    private final String changesPath;
    private final String streamPath;
    private final long pollIntervalMs;
    private final boolean sseEnabled;

    private final AtomicLong rev = new AtomicLong();
    private final AtomicLong applied = new AtomicLong();
    private final AtomicLong polls = new AtomicLong();
    private final AtomicLong sinceLastEvent = new AtomicLong();

    private volatile boolean started;
    private volatile boolean centerReady = true;
    private volatile boolean warned404;
    private volatile boolean sseActive;
    private volatile String activeChannels = "[ttl]";
    private volatile AddressChangeListener listener;

    private ScheduledExecutorService scheduler;
    private volatile ScStream stream;
    private volatile Thread sseThread;

    /**
     * ★ SSE **断流自动重连**（2026-10-12）。
     *
     * <p>动因：B1 流一旦因网络抖动/中心重启断开，此前只会永久退化为 B2 轮询（丢失 &lt;1s 时效）。
     * 现改为**退避重连**（1s→2s→4s…30s 封顶），且**重连前先 B2 追平一次**（断流期变更不丢，
     * 靠 {@code rev} 单调游标保证幂等）。{@link #stop()} 会取消待重连。</p>
     */
    private volatile Thread reconnectThread;
    private final AtomicLong reconnects = new AtomicLong();
    private volatile boolean reconnectPending;

    public AddressSubscriber(ScHttp http, AgentAddressCache cache,
                             String changesPath, String streamPath,
                             long pollIntervalMs, boolean sseEnabled) {
        this.http = http;
        this.cache = cache;
        this.changesPath = (changesPath == null || changesPath.trim().isEmpty()) ? P_CHANGES : changesPath;
        this.streamPath = (streamPath == null || streamPath.trim().isEmpty()) ? P_STREAM : streamPath;
        this.pollIntervalMs = pollIntervalMs <= 0L ? 5_000L : pollIntervalMs;
        this.sseEnabled = sseEnabled;
    }

    /** 兼容旧构造（无 SSE 路径 ⇒ 用默认；SSE 关闭）。 */
    public AddressSubscriber(ScHttp http, AgentAddressCache cache, String changesPath, long pollIntervalMs) {
        this(http, cache, changesPath, P_STREAM, pollIntervalMs, false);
    }

    // ==================== 生命周期 ====================

    /**
     * 启动订阅：**先追平历史（B2 一次）→ 再首选 B1 推送 → 失败则 B2 周期轮询**。
     */
    public synchronized void start(long sinceRev, AddressChangeListener changeListener) {
        this.listener = changeListener;
        if (sinceRev > rev.get()) {
            rev.set(sinceRev);
        }
        if (started) {
            return;
        }
        started = true;
        pollOnce("initial");
        if (sseEnabled && startSse()) {
            return;
        }
        startPolling();
    }

    /**
     * 幂等停止（关闭流 + 中断读线程 + 停调度）。
     *
     * <p>★ **锁纪律（实测死锁修复）**：关闭流可能阻塞（等 SSE 读线程退出），而读线程退出时
     * 又需要本对象的监视器（`finally → startPolling()` 为同步方法）⇒ **绝不能在持锁时关闭流**。
     * 故：先在同步块内**摘状态**，再在**锁外**做阻塞关闭。</p>
     */
    public void stop() {
        ScStream s;
        Thread t;
        Thread rt;
        ScheduledExecutorService sc;
        synchronized (this) {
            started = false;
            listener = null;
            s = stream;
            stream = null;
            t = sseThread;
            sseThread = null;
            // ★ 取消待重连（否则 stop() 后还会再建流）
            rt = reconnectThread;
            reconnectThread = null;
            reconnectPending = false;
            sc = scheduler;
            scheduler = null;
            sseActive = false;
        }
        if (s != null) {
            try {
                s.close();
            } catch (Throwable ignore) {
                // 忽略
            }
        }
        if (t != null) {
            t.interrupt();
        }
        if (rt != null) {
            rt.interrupt();
        }
        if (sc != null) {
            sc.shutdownNow();
        }
    }

    /** B3：心跳捎带的中心 rev —— 若前进则**立即**拉取（不等下个周期）。 */
    public void onHeartbeat(long centerRev) {
        if (centerRev <= 0L) {
            return;
        }
        if (centerRev > rev.get()) {
            log.debug("[sc] 心跳捎带 rev 前进: local={} → center={}，触发即时拉取", rev.get(), centerRev);
            pollOnce("heartbeat");
        }
    }

    // ==================== B1：SSE 推送 ====================

    private boolean startSse() {
        try {
            ScStream s = http.stream(streamPath);
            this.stream = s;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        s.consume(new java.util.function.Consumer<Map<String, Object>>() {
                            @Override
                            public void accept(Map<String, Object> frame) {
                                applyFrame(frame);
                            }
                        });
                        log.info("[sc] 地址变更 SSE 流已结束（转 B2 轮询兜底）");
                    } catch (Throwable e) {
                        log.warn("[sc] 地址变更 SSE 中断（转 B2 轮询兜底）: {}", e.toString());
                    } finally {
                        sseActive = false;
                        startPolling();
                        // ★ 断流不放弃：退避重连（stop() 后自然不再连；sseEnabled=false 亦不连）
                        scheduleReconnect();
                    }
                }
            }, "sc-address-sse");
            t.setDaemon(true);
            this.sseThread = t;
            this.sseActive = true;
            this.activeChannels = "[sse,changes,heartbeat]";
            t.start();
            log.info("[sc] 地址变更订阅已启用 **B1（SSE 推送）**: path={}", streamPath);
            return true;
        } catch (Throwable e) {
            log.warn("[sc] 地址变更 SSE 不可用（回退 B2 轮询）: {}", e.toString());
            return false;
        }
    }

    /**
     * 调度一次**退避重连**（幂等：已有待重连则忽略）。
     *
     * <p>线程模型：独立 daemon 线程循环「睡 → 先 B2 追平 → 试建流」，建流成功即退出循环。
     * <b>不在持锁时建流</b>（沿用本类"锁纪律"：建流/关流都可能阻塞）。</p>
     */
    private void scheduleReconnect() {
        if (!started || !sseEnabled || !centerReady) {
            return;
        }
        synchronized (this) {
            if (!started || reconnectPending) {
                return;
            }
            reconnectPending = true;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                long backoff = 1_000L;
                try {
                    while (started && !Thread.currentThread().isInterrupted()) {
                        try {
                            Thread.sleep(backoff);
                        } catch (InterruptedException e) {
                            return;
                        }
                        if (!started) {
                            return;
                        }
                        // 重连前先追平（断流期变更不丢；rev 单调 ⇒ 幂等）
                        pollOnce("reconnect-catchup");
                        if (startSse()) {
                            reconnects.incrementAndGet();
                            log.info("[sc] 地址变更 SSE **已重连**（第 {} 次）: path={}", reconnects.get(), streamPath);
                            return;
                        }
                        backoff = Math.min(backoff * 2L, 30_000L);
                        log.debug("[sc] SSE 重连未成功，下次退避 {}ms", backoff);
                    }
                } finally {
                    reconnectPending = false;
                }
            }
        }, "sc-address-sse-reconnect");
        t.setDaemon(true);
        this.reconnectThread = t;
        t.start();
    }

    /** 处理一帧 SSE（B1）：与 B2 单条同形 ⇒ 同一段失效代码。 */
    public void applyFrame(Map<String, Object> frame) {
        if (frame == null) {
            return;
        }
        long r = frame.get("rev") instanceof Number ? ((Number) frame.get("rev")).longValue() : 0L;
        if (r > rev.get()) {
            rev.set(r);
        }
        Object k = frame.get("key");
        if (k == null) {
            // hello 帧：仅对账 rev
            log.debug("[sc] SSE hello: rev={}, subscribers={}", rev.get(), frame.get("subscribers"));
            return;
        }
        String key = String.valueOf(k);
        cache.invalidateByChangeKey(key);
        applied.incrementAndGet();
        sinceLastEvent.set(System.currentTimeMillis());
        log.info("[sc] 地址变更已应用(B1·sse): key={}, rev={} ⇒ {}", key, rev.get(), cache.statsEx());
        notifyListener(Collections.singletonList(key), AddressChangeEvent.Source.STREAM);
    }

    // ==================== B2：游标拉取 ====================

    private synchronized void startPolling() {
        if (!started || scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "sc-address-subscriber");
                t.setDaemon(true);
                return t;
            }
        });
        scheduler.scheduleWithFixedDelay(new Runnable() {
            @Override
            public void run() {
                pollOnce("scheduled");
            }
        }, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);
        if (!sseActive) {
            activeChannels = centerReady ? "[changes,heartbeat]" : "[ttl]";
        }
        log.info("[sc] 地址变更订阅已启用 **B2（游标轮询）**: intervalMs={}, centerReady={}",
                pollIntervalMs, centerReady);
    }

    /**
     * 拉取一次增量并应用。
     *
     * @return 应用的变更条数；{@code -1} = 中心端点不可用（TTL 兜底）
     */
    public int pollOnce(String trigger) {
        if (!centerReady) {
            return -1;
        }
        polls.incrementAndGet();
        String path = changesPath + "?since=" + rev.get();
        try {
            ScResponse r = http.get(path);
            if (r.isNotFound()) {
                if (!warned404) {
                    warned404 = true;
                    log.warn("[sc] 中心暂不支持地址变更流（404: {}）⇒ **退回 B4 TTL 兜底模式**"
                            + "（地址仍可用，仅失去「变更即时生效」能力）", path);
                }
                centerReady = false;
                sseActive = false;
                activeChannels = "[ttl]";
                return -1;
            }
            if (!r.is2xx()) {
                log.warn("[sc] 地址变更流非 2xx: status={}, trigger={}", r.getStatus(), trigger);
                return 0;
            }
            long centerRev = r.lng("rev", rev.get());
            int n = applyChanges(r.getBody());
            if (centerRev > rev.get()) {
                rev.set(centerRev);
            }
            return n;
        } catch (ScException e) {
            boolean unreachable = "LOCAL_UNREACHABLE".equals(e.getErrorCode())
                    || "LOCAL_TIMEOUT".equals(e.getErrorCode());
            if (unreachable) {
                log.warn("[sc] 地址变更拉取失败（中心不可达，TTL 兜底，不阻断）: {}", e.getMessage());
            } else {
                log.warn("[sc] 地址变更拉取失败: {}", e.getMessage());
            }
            return 0;
        } catch (Throwable t) {
            log.warn("[sc] 地址变更拉取异常（已隔离）: {}", t.toString());
            return 0;
        }
    }

    @SuppressWarnings("unchecked")
    private int applyChanges(Map<String, Object> body) {
        Object listObj = body.get("changes");
        if (!(listObj instanceof List)) {
            return 0;
        }
        List<Map<String, Object>> changes = (List<Map<String, Object>>) listObj;
        if (changes.isEmpty()) {
            return 0;
        }
        List<String> keys = new ArrayList<String>();
        long maxAppliedRev = rev.get();
        for (Map<String, Object> c : changes) {
            if (c == null) {
                continue;
            }
            Object revObj = c.get("rev");
            long r = revObj instanceof Number ? ((Number) revObj).longValue() : 0L;
            if (r > maxAppliedRev) {
                maxAppliedRev = r;
            }
            Object k = c.get("key");
            if (k != null) {
                keys.add(String.valueOf(k));
            }
        }
        if (keys.isEmpty()) {
            log.debug("[sc] 变更事件无键明细 ⇒ 全量失效兜底（{} 条变更）", changes.size());
            cache.invalidateAll();
        } else {
            for (String k : keys) {
                cache.invalidateByChangeKey(k);
            }
        }
        if (maxAppliedRev > rev.get()) {
            rev.set(maxAppliedRev);
        }
        applied.addAndGet(changes.size());
        sinceLastEvent.set(System.currentTimeMillis());
        log.info("[sc] 地址变更已应用(B2·changes): count={}, rev={} ⇒ {}", changes.size(), rev.get(), cache.statsEx());
        notifyListener(keys, AddressChangeEvent.Source.CHANGES);
        return changes.size();
    }

    private void notifyListener(List<String> keys, AddressChangeEvent.Source source) {
        AddressChangeListener l = listener;
        if (l == null) {
            return;
        }
        try {
            l.onAddressChanged(new AddressChangeEvent(rev.get(), keys, source));
        } catch (Throwable t) {
            log.debug("[sc] 变更回调异常（已隔离）: {}", t.toString());
        }
    }

    // ==================== 观测 ====================

    public long currentRev() {
        return rev.get();
    }

    /** 是否处于"可用通道"模式（false ⇒ 纯 TTL 兜底）。 */
    public boolean isPushEnabled() {
        return centerReady;
    }

    /** 实际生效的通道（诊断用）。 */
    public String activeChannels() {
        return activeChannels;
    }

    /** 是否正在走 B1 SSE。 */
    public boolean isSseActive() {
        return sseActive;
    }

    public long appliedCount() {
        return applied.get();
    }

    public long pollCount() {
        return polls.get();
    }

    /** SSE **成功重连次数**（诊断用；0 ⇒ 从未断流，或从未连上过）。 */
    public long reconnectCount() {
        return reconnects.get();
    }

    public long lastEventAt() {
        return sinceLastEvent.get();
    }
}
