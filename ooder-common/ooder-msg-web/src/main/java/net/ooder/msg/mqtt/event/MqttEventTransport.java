package net.ooder.msg.mqtt.event;

import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.eclipse.paho.client.mqttv3.persist.MqttDefaultFilePersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

/**
 * 集群归一(E4-4) — MQTT 消息节点事件传输（paho 客户端）。
 *
 * <p>职责：连接独立 MQTT broker（EMQX，角色 MESSAGE_AGENT），将集群 unified-event
 * 经 topic 映射广播/定向投递，订阅对端事件。topic 规划对齐设计文档 §4A.3：</p>
 * <pre>
 *   ooder/event/{category}/{eventType}   集群事件广播（VFS/BPM/COMPILE/CLUSTER）
 *   ooder/node/{nodeId}/inbox            节点定向（集群控制/节点间 A2A）
 *   ooder/user/{personId}/inbox          人员定向（待办/通知推送）
 *   ooder/command/{target}/request|response  命令下发/应答
 * </pre>
 *
 * <p><b>topic 命名空间隔离（审计 M3 修复）</b>：节点定向与人员定向此前共用
 * {@code ooder/p2p/{id}/inbox}，导致节点 id 与人员 id 处于同一命名空间，
 * 存在越权投递与敏感业务数据泄露风险。现已拆分为 node/user 两个前缀，
 * 订阅方按前缀区分，配合 broker 侧 topic ACL 实现强制隔离。</p>
 *
 * <p><b>断线重连恢复（审计 M2 修复）</b>：实现 {@link MqttCallbackExtended}，在
 * {@code connectComplete(reconnect=true)} 时按 {@link #subscriptions} 登记表
 * 重新订阅。此前使用 {@link MqttCallback} 且 {@code cleanSession=true}，
 * broker 抖动一次后订阅永久丢失，节点静默退出集群事件域（静默脑裂）。</p>
 *
 * <p>payload 采用 String（JSON），不依赖 UnifiedEvent 具体类型，调用方负责序列化，
 * 便于各模块（aiserver/ooder-pro）以反射方式接入而不引入模块级依赖。</p>
 *
 * <p>可靠性：连接失败/断线自动重连，均不抛异常（返回 false / 打日志），
 * 上层据此降级 Gossip/本地事件，不雪崩。</p>
 *
 * @author ooder
 */
public class MqttEventTransport implements net.ooder.msg.spi.MqttTransportPort {

    private static final Logger log = LoggerFactory.getLogger(MqttEventTransport.class);

    /** 连接/订阅等待 broker 确认的超时（毫秒），超时视为失败并降级 Gossip。 */
    private static final long CONNECT_TIMEOUT_MS = 10000L;

    // ==================== ★★ 2026-10-01（R3 传输层）：持久会话 / 多 broker 故障转移配置键 ====================
    /** 是否使用干净会话（默认 false = 持久会话；置 true 可回滚到修复前行为）。 */
    private static final String PROP_CLEAN_SESSION = "ooder.a2a.mqtt.clean-session";
    /** 文件持久化根目录（为空则回落 {@code {studio.instance.data.dir}/mqtt-persistence}）。 */
    private static final String PROP_PERSISTENCE_DIR = "ooder.a2a.mqtt.persistence-dir";
    /** 数据根目录（与 A2aInboundLedger 同口径）。 */
    private static final String PROP_DATA_DIR = "studio.instance.data.dir";

    /**
     * 使用异步客户端：同步客户端 {@code MqttClient.publish(topic, message)} 返回 void 且会无限期阻塞，
     * 既拿不到投递令牌也没法设超时（审计 M5「伪成功」）。异步客户端可显式
     * {@code waitForCompletion(timeout)} 等待 QoS 1 的 PUBACK。
     */
    private MqttAsyncClient client;
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final List<BiConsumer<String, String>> handlers = new CopyOnWriteArrayList<>();

    /**
     * 订阅登记表 topicFilter → qos。断线重连后据此恢复订阅（M2）。
     * 未连接时的 subscribe 调用也会先登记，连通后自动补订。
     */
    private final Map<String, Integer> subscriptions = new ConcurrentHashMap<String, Integer>();

    // ==================== 看门狗重连（2026-09-08 真实环境修复） ====================
    //
    // 现网证据(8104)：paho automaticReconnect 在 keepalive 超时断连后静默失效
    // （connectionLost 后 17+ 分钟无任何重连日志、无 connectComplete 回调），
    // 节点静默退出集群事件域。此处叠加应用层看门狗：
    //   - 每 15s 检查一次；连续 2 个 tick 检测到断连（给 paho 内部重连留窗口）后
    //     主动重建客户端（disconnectForcibly + close 旧实例 → 新实例 connect + 恢复订阅）；
    //   - 首次 connect 失败（如 broker 启动竞态）同样由看门狗兜底重试；
    //   - 重建失败不抛异常，下个 tick 重试，不影响宿主线程。
    private ScheduledExecutorService watchdog;
    private final AtomicBoolean reconnecting = new AtomicBoolean(false);
    private final AtomicInteger downTicks = new AtomicInteger(0);
    /**
     * ★★ 2026-10-01（R3 故障转移）：broker 候选列表（由逗号分隔的 brokerUrl 解析）+ 当前生效索引。
     * 替代原单一 {@code lastBrokerUrl}；看门狗重建时按索引轮转，多 broker 部署下可自动切换备用地址。
     * 单地址时列表长度为 1，行为与修复前完全一致。
     */
    private volatile List<String> brokerCandidates = new ArrayList<>();
    private volatile int brokerIndex = 0;
    private volatile String lastClientId;
    private volatile MqttConnectOptions lastOpts;
    private volatile MqttCallbackExtended lastCallback;

    // ==================== Topic 规划（§4A.3 + M3 命名空间隔离） ====================

    public static String eventTopic(String category, String eventType) {
        return "ooder/event/" + category + "/" + eventType;
    }

    /**
     * 节点定向 inbox（M3：原 ooder/p2p/{id}/inbox 拆分为 node 前缀）。
     *
     * @param targetNodeId 目标节点 id
     */
    public static String targetedTopic(String targetNodeId) {
        return "ooder/node/" + targetNodeId + "/inbox";
    }

    /**
     * 人员定向 inbox（M3：原 ooder/p2p/{id}/inbox 拆分为 user 前缀）。
     *
     * @param personId 目标人员 id
     */
    public static String p2pTopic(String personId) {
        return "ooder/user/" + personId + "/inbox";
    }

    /** 节点定向 topic 别名，语义同 {@link #targetedTopic(String)}。 */
    public static String nodeInboxTopic(String nodeId) {
        return targetedTopic(nodeId);
    }

    /** 人员定向 topic 别名，语义同 {@link #p2pTopic(String)}。 */
    public static String userInboxTopic(String personId) {
        return p2pTopic(personId);
    }

    public static String commandRequestTopic(String target) {
        return "ooder/command/" + target + "/request";
    }

    public static String commandResponseTopic(String target) {
        return "ooder/command/" + target + "/response";
    }

    /** 订阅所有集群事件（广播通配）。 */
    public static String allEventTopicFilter() {
        return "ooder/event/#";
    }

    /**
     * 订阅所有人员 inbox（供「人员消息 → SSE」桥接服务使用，M1 配套）。
     * 注意：仅应由具备推送资质的桥接节点订阅，普通业务节点不得订阅，
     * 否则会收到全量人员待办（敏感数据）。
     */
    public static String allUserInboxTopicFilter() {
        return "ooder/user/+/inbox";
    }

    /** ★ A2A 全节点 inbox 订阅通配（与 {@link #targetedTopic} 发布前缀对齐；C22 修复）。 */
    public static String allNodeInboxTopicFilter() {
        return "ooder/node/+/inbox";
    }

    /**
     * ★ C22(2026-09-10): 遗留通配（全仓已无订阅方）。
     *
     * @deprecated 定向消息实际发布在 {@code ooder/node/{id}/inbox}（见 {@link #targetedTopic}），
     *             订阅请改用 {@link #allNodeInboxTopicFilter()}；本方法保留仅为兼容历史引用。
     */
    @Deprecated
    public static String allP2pTopicFilter() {
        return "ooder/p2p/+/inbox";
    }

    // ==================== 连接管理 ====================

    /**
     * 连接 broker。任一异常均不抛出，返回是否连接成功。
     *
     * <p>★ 2026-10-01（R3）：{@code brokerUrl} 支持<b>逗号分隔的多地址</b>
     * （如 {@code tcp://a:1883,tcp://b:1883}），按顺序尝试直到成功；单地址行为不变。
     * 选中的 broker 与候选列表会记录，供看门狗重建时轮转复用。</p>
     *
     * @param brokerUrl broker 地址（可逗号分隔多地址），如 {@code tcp://127.0.0.1:1883}
     * @param clientId  客户端标识（建议用节点 id，须保证全局唯一）
     * @param user      账号（可为 null）
     * @param pwd       密码（可为 null）
     */
    public boolean connect(String brokerUrl, String clientId, String user, String pwd) {
        List<String> candidates = parseBrokerCandidates(brokerUrl);
        if (candidates.isEmpty()) {
            log.warn("[MqttEventTransport] broker url 为空，跳过连接（降级 Gossip/本地事件）");
            return false;
        }
        // 先固化重连快照：即使后续 buildOptions 抛异常，看门狗线程名等也有据可依。
        brokerCandidates = candidates;
        brokerIndex = 0;
        lastClientId = clientId;
        try {
            MqttConnectOptions opts = buildOptions(user, pwd);
            MqttCallbackExtended callback = buildCallback(clientId);
            lastOpts = opts;
            lastCallback = callback;
            // ★ 2026-10-01（R3 故障转移）：按候选顺序尝试，首个成功者即选中。
            MqttAsyncClient connectedClient = null;
            String selected = null;
            int selectedIdx = -1;
            String lastErr = null;
            for (int i = 0; i < candidates.size(); i++) {
                String url = candidates.get(i);
                try {
                    MqttAsyncClient c = new MqttAsyncClient(url, clientId, buildPersistence(clientId));
                    c.setCallback(callback);
                    c.connect(opts).waitForCompletion(CONNECT_TIMEOUT_MS);
                    connectedClient = c;
                    selected = url;
                    selectedIdx = i;
                    break;
                } catch (Exception attemptErr) {
                    lastErr = attemptErr.getMessage();
                    log.warn("[MqttEventTransport] connect 候选失败: broker={}, err={}", url, attemptErr.getMessage());
                }
            }
            if (connectedClient == null) {
                connected.set(false);
                log.warn("[MqttEventTransport] connect failed（全部候选不可达，降级）: candidates={}, lastErr={}",
                        candidates, lastErr);
                // 首连失败也启动看门狗：broker 启动竞态/网络抖动时由看门狗兜底重试。
                startWatchdog();
                return false;
            }
            client = connectedClient;
            connected.set(true);
            brokerIndex = selectedIdx;
            log.info("[MqttEventTransport] connected to broker: {} (clientId={}, candidates={})",
                    selected, clientId, candidates);
            // 首次连接同样恢复登记表（兼容 connect 前已调用 subscribe 的场景）
            resubscribeAll();
            startWatchdog();
            return true;
        } catch (Exception e) {
            connected.set(false);
            log.warn("[MqttEventTransport] connect failed (降级): {}", e.getMessage());
            // 首连失败也启动看门狗兜底重试
            startWatchdog();
            return false;
        }
    }

    /** ★ 2026-10-01（R3）：解析逗号分隔的多 broker 地址（去空白、去空项）。 */
    private static List<String> parseBrokerCandidates(String brokerUrl) {
        List<String> out = new ArrayList<>();
        if (brokerUrl == null) {
            return out;
        }
        for (String s : brokerUrl.split(",")) {
            String v = s.trim();
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private MqttConnectOptions buildOptions(String user, String pwd) {
        MqttConnectOptions opts = new MqttConnectOptions();
        // ★★ 2026-10-01（R3 传输层）：持久会话可配 —— 默认 cleanSession=false。
        //   原写死 true：cleanSession=true 时断线窗口/离线期间 broker 丢弃全部未投递消息，
        //   节点短暂抖动即造成消息永久丢失（QoS1 也救不回被清掉的会话订阅）。置 true 可回滚旧行为。
        opts.setCleanSession(booleanProp(PROP_CLEAN_SESSION, false));
        opts.setConnectionTimeout(10);
        opts.setKeepAliveInterval(30);
        opts.setAutomaticReconnect(true);
        if (user != null && !user.isEmpty()) {
            opts.setUserName(user);
        }
        if (pwd != null && !pwd.isEmpty()) {
            opts.setPassword(pwd.toCharArray());
        }
        return opts;
    }

    /**
     * ★★ 2026-10-01（R3 传输层）：构建客户端持久化实现。
     *
     * <p>cleanSession=false（默认）时必须用<b>文件持久化</b>，否则进程重启后 QoS1 的未确认
     * 消息（inflight）丢失；且 paho 要求同一目录不被多个客户端共用（文件锁冲突），
     * 故<b>必须按 clientId 分子目录</b>。</p>
     *
     * <p>目录解析：{@code ooder.a2a.mqtt.persistence-dir} → 为空回落
     * {@code {studio.instance.data.dir}/mqtt-persistence/{clientId}}。创建失败只 WARN 并
     * 回落内存持久化（fail-soft，绝不阻断连接）。</p>
     */
    private MqttClientPersistence buildPersistence(String clientId) {
        if (booleanProp(PROP_CLEAN_SESSION, false)) {
            // cleanSession=true：会话不保留，内存持久化即可（与修复前一致）。
            return new MemoryPersistence();
        }
        try {
            String override = System.getProperty(PROP_PERSISTENCE_DIR, "");
            String base;
            if (override != null && !override.trim().isEmpty()) {
                base = override.trim();
            } else {
                String dataDir = System.getProperty(PROP_DATA_DIR, "data/studio-db");
                base = dataDir + File.separator + "mqtt-persistence";
            }
            // 必须按 clientId 分子目录：多客户端共用同一目录会因文件锁冲突导致启动失败。
            String safeClientId = (clientId == null || clientId.isEmpty())
                    ? "anon" : clientId.replaceAll("[\\\\/:*?\"<>|]", "_");
            File dir = new File(base, safeClientId);
            if (!dir.exists() && !dir.mkdirs()) {
                log.warn("[MqttEventTransport] 持久化目录创建失败，回落 MemoryPersistence: {}", dir.getAbsolutePath());
                return new MemoryPersistence();
            }
            return new MqttDefaultFilePersistence(dir.getAbsolutePath());
        } catch (Exception e) {
            log.warn("[MqttEventTransport] 文件持久化初始化失败，回落 MemoryPersistence: {}", e.getMessage());
            return new MemoryPersistence();
        }
    }

    /** 读取布尔系统属性；缺失/解析失败一律回落默认值（fail-soft）。 */
    private static boolean booleanProp(String name, boolean def) {
        try {
            String v = System.getProperty(name);
            if (v == null || v.trim().isEmpty()) {
                return def;
            }
            return Boolean.parseBoolean(v.trim());
        } catch (Exception e) {
            return def;
        }
    }

    /** ★ M2：必须用 Extended 回调，才能在自动重连完成后恢复订阅 */
    private MqttCallbackExtended buildCallback(String clientId) {
        return new MqttCallbackExtended() {
            @Override
            public void connectComplete(boolean reconnect, String serverURI) {
                connected.set(true);
                if (reconnect) {
                    log.warn("[MqttEventTransport] reconnected to broker: {}，恢复订阅 {} 项",
                            serverURI, subscriptions.size());
                    resubscribeAll();
                } else {
                    log.info("[MqttEventTransport] connected to broker: {} (clientId={})", serverURI, clientId);
                    resubscribeAll();
                }
            }

            @Override
            public void connectionLost(Throwable cause) {
                connected.set(false);
                // M13：断线必须 warn，否则集群静默脑裂无迹可寻
                log.warn("[MqttEventTransport] connection lost, cluster events suspended until reconnect: {}",
                        cause != null ? cause.getMessage() : "unknown");
            }

            @Override
            public void messageArrived(String topic, MqttMessage message) {
                String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
                for (BiConsumer<String, String> handler : handlers) {
                    try {
                        handler.accept(topic, payload);
                    } catch (Exception e) {
                        log.warn("[MqttEventTransport] handler error on topic {}: {}", topic, e.getMessage());
                    }
                }
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {
            }
        };
    }

    /** ★ 看门狗：周期检查连接，连续断线 2 个 tick 后主动重建客户端（paho autoReconnect 静默失效兜底）。 */
    private void startWatchdog() {
        if (watchdog != null) {
            return;
        }
        synchronized (this) {
            if (watchdog != null) {
                return;
            }
            final String threadName = "mqtt-evt-watchdog-" + (lastClientId == null ? "anon" : lastClientId);
            watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, threadName);
                t.setDaemon(true);
                return t;
            });
        }
        watchdog.scheduleWithFixedDelay(this::ensureConnected, 15L, 15L, TimeUnit.SECONDS);
        log.info("[MqttEventTransport] watchdog started: interval=15s, clientId={}", lastClientId);
    }

    private void ensureConnected() {
        try {
            List<String> candidates = brokerCandidates;
            if (candidates == null || candidates.isEmpty() || lastOpts == null || lastCallback == null) {
                return;
            }
            MqttAsyncClient cur = client;
            if (cur != null && cur.isConnected()) {
                downTicks.set(0);
                return;
            }
            int ticks = downTicks.incrementAndGet();
            if (ticks < 2) {
                // 第一个 tick 仅记录：给 paho automaticReconnect 一个重连窗口
                log.warn("[MqttEventTransport] watchdog: connection down (tick={}, paho自愈窗口等待), clientId={}",
                        ticks, lastClientId);
                return;
            }
            if (!reconnecting.compareAndSet(false, true)) {
                return;
            }
            try {
                log.warn("[MqttEventTransport] watchdog: rebuilding client after {} ticks down, clientId={}",
                        ticks, lastClientId);
                if (cur != null) {
                    try {
                        cur.disconnectForcibly(2000);
                    } catch (Exception ignore) {
                        // 未连接/已在断开流程：直接 close
                    }
                    try {
                        cur.close();
                    } catch (Exception ignore) {
                        // 关闭残留实例失败不阻断重建
                    }
                }
                // ★★ 2026-10-01（R3 故障转移）：从当前候选起顺序重试；当前 broker 连续失败时
                //   轮转到下一个候选（多 broker 部署下自动切备用地址；单地址时只有一项，行为不变）。
                int total = candidates.size();
                int start = brokerIndex < 0 ? 0 : brokerIndex % total;
                for (int attempt = 0; attempt < total; attempt++) {
                    int idx = (start + attempt) % total;
                    String url = candidates.get(idx);
                    try {
                        MqttAsyncClient fresh = new MqttAsyncClient(url, lastClientId, buildPersistence(lastClientId));
                        fresh.setCallback(lastCallback);
                        fresh.connect(lastOpts).waitForCompletion(CONNECT_TIMEOUT_MS);
                        client = fresh;
                        connected.set(true);
                        brokerIndex = idx;
                        downTicks.set(0);
                        resubscribeAll();
                        log.warn("[MqttEventTransport] watchdog: reconnected to broker {} & resubscribed {} topics, clientId={}",
                                url, subscriptions.size(), lastClientId);
                        return;
                    } catch (Exception attemptErr) {
                        log.warn("[MqttEventTransport] watchdog: broker 候选重连失败，尝试下一个: broker={}, err={}",
                                url, attemptErr.getMessage());
                    }
                }
                connected.set(false);
                // 全部候选失败：下次从下一个候选起试，避免长期死磕同一个不可达地址。
                brokerIndex = (start + 1) % total;
                log.warn("[MqttEventTransport] watchdog: 全部 broker 候选重连失败（15s后重试）: candidates={}, clientId={}",
                        candidates, lastClientId);
            } finally {
                reconnecting.set(false);
            }
        } catch (Exception e) {
            connected.set(false);
            log.warn("[MqttEventTransport] watchdog reconnect failed (15s后重试): clientId={}, err={}",
                    lastClientId, e.getMessage());
        }
    }

    public void disconnect() {
        connected.set(false);
        // 主动断开：先停看门狗，避免断开后被看门狗自动重连
        ScheduledExecutorService wd = watchdog;
        watchdog = null;
        if (wd != null) {
            try {
                wd.shutdownNow();
            } catch (Exception ignore) {
            }
        }
        try {
            if (client != null && client.isConnected()) {
                client.disconnect();
            }
        } catch (Exception e) {
            log.debug("[MqttEventTransport] disconnect failed: {}", e.getMessage());
        }
    }

    public boolean isConnected() {
        return connected.get() && client != null && client.isConnected();
    }

    /** 重连后恢复全部已登记订阅（M2 核心）。 */
    private void resubscribeAll() {
        if (subscriptions.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Integer> entry : subscriptions.entrySet()) {
            try {
                client.subscribe(entry.getKey(), entry.getValue()).waitForCompletion(CONNECT_TIMEOUT_MS);
                log.info("[MqttEventTransport] resubscribed: {}", entry.getKey());
            } catch (Exception e) {
                log.warn("[MqttEventTransport] resubscribe failed {}: {}", entry.getKey(), e.getMessage());
            }
        }
    }

    // ==================== 发布 ====================

    /**
     * 发布消息到 topic（QoS 1，不等待 broker 确认）。失败返回 false，不抛异常。
     * 注意：返回 true 仅代表已写入发送队列，不代表 broker 已确认；
     * 需要确认语义请使用 {@link #publish(String, String, long)}。
     */
    public boolean publish(String topic, String payload) {
        return publish(topic, payload, 0L);
    }

    /**
     * 发布消息并可选等待 broker 确认（QoS 1 PUBACK）。
     *
     * @param ackTimeoutMs &gt; 0 时同步等待 PUBACK；超时或失败返回 false
     */
    public boolean publish(String topic, String payload, long ackTimeoutMs) {
        if (!isConnected()) {
            return false;
        }
        try {
            MqttMessage message = new MqttMessage(payload.getBytes(StandardCharsets.UTF_8));
            message.setQos(1);
            IMqttDeliveryToken token = client.publish(topic, message);
            if (ackTimeoutMs > 0) {
                token.waitForCompletion(ackTimeoutMs);
            }
            return true;
        } catch (Exception e) {
            log.warn("[MqttEventTransport] publish failed topic={}: {}", topic, e.getMessage());
            return false;
        }
    }

    // ==================== 订阅 ====================

    /**
     * 订阅 topic 过滤器（如 {@code ooder/event/#}）。失败返回 false，不抛异常。
     * 无论当前是否已连接，都会先登记到 {@link #subscriptions}，连通后自动补订。
     */
    public boolean subscribe(String topicFilter) {
        if (topicFilter == null || topicFilter.isEmpty()) {
            return false;
        }
        subscriptions.put(topicFilter, 1);
        if (!isConnected()) {
            log.debug("[MqttEventTransport] 未连接，订阅已登记待补订: {}", topicFilter);
            return false;
        }
        try {
            client.subscribe(topicFilter, 1).waitForCompletion(CONNECT_TIMEOUT_MS);
            log.info("[MqttEventTransport] subscribed: {}", topicFilter);
            return true;
        } catch (Exception e) {
            log.warn("[MqttEventTransport] subscribe failed {}: {}", topicFilter, e.getMessage());
            return false;
        }
    }

    public void addHandler(BiConsumer<String, String> handler) {
        if (handler != null) {
            handlers.add(handler);
        }
    }

    public void removeHandler(BiConsumer<String, String> handler) {
        handlers.remove(handler);
    }
}
