package net.ooder.server;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ★ B′1(2026-09-13) 会话层 Redis 化配置助手（方案 §10.6）。
 *
 * <p>将 JDSServer 会话四缓存（sessionHandleCache / sessionhandleConnectInfoCache /
 * connectTimeCache / connectHandleCache）切到共享 Redis，使集群内节点互认
 * {@link JDSSessionHandle}、进程重启会话不丢。落地键（与
 * {@code CacheManagerFactory.loadCacheManager} / {@code RedisCacheManager} /
 * {@code RedisPoolUtil} 的读取链一致）：</p>
 *
 * <pre>
 *   JDS.cache.databaseRef                        = REDIS
 *   REDIS.database.defaultProvider.serverURL     = &lt;host&gt;
 *   REDIS.database.defaultProvider.port          = &lt;port&gt;   (缺省 9379)
 *   REDIS.database.defaultProvider.password      = &lt;pwd&gt;    (可选)
 *   REDIS.database.defaultProvider.masterName    = &lt;master&gt; (可选，哨兵模式)
 *   session.enabled                              = true     (JDSServer.init 启动 SessionCheckTask)
 *   session.ExpireTime                           = &lt;分钟&gt;    (缺省 30)
 * </pre>
 *
 * <p><b>Redis 地址统一收口（2026-09-13 重构）</b>：节点不再各自读取本地 env/配置，
 * 统一从集群管理面 {@code GET {bootstrap}/api/cluster/redis-config} 下发获取
 * （对齐 ClusterJoinClient.discoverUdpServer 先例）。解析优先级：</p>
 * <ol>
 *   <li>本地显式系统属性 {@code -Dooder.session.redis.host/...}（运维显式覆盖，最高）；</li>
 *   <li>cluster 管理面下发（缺省路径，host/port/password/masterName 全部以管理面为准）；</li>
 *   <li>本地 env / 默认值（管理面不可达或 enabled=false 时降级，保持原行为）。</li>
 * </ol>
 * <p>下发成功后同步回填三组消费方键（均为「已有显式值则不覆盖」）：
 * {@code ooder.session.redis.*}（本类输入）、{@code spring.redis.*}（org-server 等
 * Spring 侧，systemProperties 优先级高于 application.yml，可整体对齐）、
 * {@code vfs.redis.*}（VfsEsbInitializer 的 env 兜底链，getProperty 优先于 env）。</p>
 *
 * <p><b>门控</b>：会话层 Redis 化默认<b>关闭</b>（向后兼容）。开启方式（二选一）：</p>
 * <pre>
 *   -Dooder.session.redis.enabled=true
 *   环境变量 OODER_SESSION_REDIS_ENABLED=true
 * </pre>
 *
 * <p><b>签名说明</b>：核心入口取 {@code Map<String, String>}——宿主初始化器各自持有
 * {@code net.ooder.common.property.Properties}（原生 {@code Hashtable} 子类，即 raw Map），
 * 可直接传入本方法（宽松调用 + unchecked 转换）。注意：不另设 {@code Properties} 重载，
 * 否则 raw 类型下两方法互不更具针对性，调用点会报二义性。</p>
 *
 * <p><b>填充语义</b>：{@code REDIS.database.defaultProvider.*} 逐键「缺才补」——若宿主
 * （如 vfs {@code VfsEsbInitializer}）已写入 Redis 地址，则沿用既有值，不产生覆盖分叉；
 * {@code JDS.cache.databaseRef} / {@code session.enabled} / {@code session.ExpireTime}
 * 在门控开启时强制写入。</p>
 */
public final class JdsSessionRedisConfig {

    /** 门控系统属性：-Dooder.session.redis.enabled=true */
    public static final String ENABLED_KEY = "ooder.session.redis.enabled";
    /** 门控环境变量：OODER_SESSION_REDIS_ENABLED=true */
    public static final String ENABLED_ENV = "OODER_SESSION_REDIS_ENABLED";

    public static final String DATABASE_REF_KEY = "JDS.cache.databaseRef";
    public static final String SESSION_ENABLED_KEY = "session.enabled";
    public static final String SESSION_EXPIRE_KEY = "session.ExpireTime";
    public static final String SESSION_CHECK_INTERVAL_KEY = "session.CheckInterval";

    /** 会话有效期（分钟），可经 -Dooder.session.expire-minutes 覆盖 */
    public static final String EXPIRE_MINUTES_KEY = "ooder.session.expire-minutes";
    /** 会话巡检间隔（分钟），可经 -Dooder.session.check-interval-minutes 覆盖 */
    public static final String CHECK_INTERVAL_MINUTES_KEY = "ooder.session.check-interval-minutes";

    private static final String REDIS_PREFIX = "REDIS.database.defaultProvider.";
    /** 集群管理面 bootstrap 地址系统属性 */
    public static final String BOOTSTRAP_URL_KEY = "ooder.cluster.bootstrapUrl";
    /** 集群管理面 bootstrap 环境变量（org-server/bpm application.yml 同名 env 先例） */
    public static final String BOOTSTRAP_URL_ENV = "CLUSTER_BOOTSTRAP_URL";
    private static final String REDIS_CONFIG_PATH = "/api/cluster/redis-config";
    private static final int FETCH_TIMEOUT_MS = 3000;

    private static final Pattern HOST_P = Pattern.compile("\"host\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern PORT_P = Pattern.compile("\"port\"\\s*:\\s*\"?([0-9]+)\"?");
    private static final Pattern PASSWORD_P = Pattern.compile("\"password\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern MASTER_P = Pattern.compile("\"masterName\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern DATABASE_P = Pattern.compile("\"database\"\\s*:\\s*\"?([0-9]+)\"?");

    /** cluster 下发结果是否已成功应用（进程内单次） */
    private static volatile boolean clusterApplied = false;

    private JdsSessionRedisConfig() {
    }

    /** 会话层 Redis 化是否开启（默认关闭，向后兼容）。 */
    public static boolean isEnabled() {
        String v = System.getProperty(ENABLED_KEY, System.getenv(ENABLED_ENV));
        return v != null && (v.trim().equalsIgnoreCase("true") || v.trim().equals("1"));
    }

    /**
     * 门控开启时向 props 写入 B′1 会话层 Redis 配置；关闭时为无操作。
     *
     * @param props 宿主初始化器的属性集（raw Map 形态，兼容 net.ooder.common.property.Properties）
     * @return true=已写入（门控开启）
     */
    public static boolean apply(Map<String, String> props) {
        if (!isEnabled()) {
            return false;
        }
        // ★ 2026-09-13 重构: Redis 地址统一从 cluster 管理面下发（本地显式 > cluster > env/默认降级）
        ensureClusterRedis();

        // 1) 会话四缓存所属的 JDS configKey 指向 REDIS
        props.put(DATABASE_REF_KEY, "REDIS");

        // 2) REDIS 连接参数 —— 缺才补（沿用宿主已写入的 vfs.redis.* 值，避免覆盖分叉）
        putIfAbsent(props, REDIS_PREFIX + "serverURL",
                System.getProperty("ooder.session.redis.host", envOr("REDIS_HOST", "127.0.0.1")).trim());
        putIfAbsent(props, REDIS_PREFIX + "port",
                System.getProperty("ooder.session.redis.port", envOr("REDIS_PORT", "9379")).trim());
        String pwd = System.getProperty("ooder.session.redis.password", System.getenv("REDIS_PWD"));
        if (pwd != null && !pwd.trim().isEmpty()) {
            putIfAbsent(props, REDIS_PREFIX + "password", pwd.trim());
        }
        String master = System.getProperty("ooder.session.redis.masterName", System.getenv("OODER_REDIS_MASTER_NAME"));
        if (master != null && !master.trim().isEmpty()) {
            putIfAbsent(props, REDIS_PREFIX + "masterName", master.trim());
        }

        // 3) 会话生命周期 —— JDSServer.init() 读取：enabled 启动 SessionCheckTask，
        //    ExpireTime 单位分钟（Constants.MINUTE 换算）
        props.put(SESSION_ENABLED_KEY, "true");
        props.put(SESSION_EXPIRE_KEY, System.getProperty(EXPIRE_MINUTES_KEY, "30").trim());
        String checkInterval = System.getProperty(CHECK_INTERVAL_MINUTES_KEY);
        if (checkInterval != null && !checkInterval.trim().isEmpty()) {
            props.put(SESSION_CHECK_INTERVAL_KEY, checkInterval.trim());
        }
        return true;
    }

    // ==================== cluster 统一下发（2026-09-13 重构） ====================

    /**
     * 确保集群 Redis 连接配置已解析：本地显式系统属性存在时尊重点跳过；否则从
     * cluster 管理面拉取一次（进程内单次，失败降级本地 env/默认，行为与重构前一致）。
     */
    private static void ensureClusterRedis() {
        // 本地显式覆盖（运维显式指定）→ 尊重本地，不拉取
        if (System.getProperty("ooder.session.redis.host") != null) {
            return;
        }
        if (clusterApplied) {
            return;
        }
        String bootstrap = System.getProperty(BOOTSTRAP_URL_KEY, envOr(BOOTSTRAP_URL_ENV, "http://127.0.0.1:9004")).trim();
        String body = fetchRedisConfig(bootstrap);
        if (body == null) {
            return; // 降级：沿用本地 env/默认
        }
        String host = group(body, HOST_P);
        if (host == null || host.trim().isEmpty()) {
            return; // enabled=false 或格式不符 → 降级
        }
        String port = group(body, PORT_P);
        String password = group(body, PASSWORD_P);
        String masterName = group(body, MASTER_P);
        String database = group(body, DATABASE_P);

        // 1) 本类输入键（后续 apply 读取）
        System.setProperty("ooder.session.redis.host", host.trim());
        if (port != null && !port.trim().isEmpty()) {
            System.setProperty("ooder.session.redis.port", port.trim());
        }
        if (password != null && !password.trim().isEmpty()) {
            System.setProperty("ooder.session.redis.password", password.trim());
        }
        if (masterName != null && !masterName.trim().isEmpty()) {
            System.setProperty("ooder.session.redis.masterName", masterName.trim());
        }

        // 2) Spring 侧对齐（org-server 等的 spring.redis.*；systemProperties 优先级高于 application.yml）
        setIfAbsent("spring.redis.host", host.trim());
        setIfAbsent("spring.redis.port", port);
        setIfAbsent("spring.redis.password", password);
        setIfAbsent("spring.redis.database", database);

        // 3) vfs ESB 初始化器对齐（vfs.redis.* getProperty 优先于 env 兜底）
        setIfAbsent("vfs.redis.host", host.trim());
        setIfAbsent("vfs.redis.port", port);
        setIfAbsent("vfs.redis.password", password);

        clusterApplied = true;
        System.out.println("[JdsSessionRedisConfig] cluster redis-config applied from " + bootstrap
                + " -> " + host.trim() + ":" + (port == null ? "6379" : port.trim()));
    }

    /** GET {bootstrap}/api/cluster/redis-config，返回 data 节点原始 JSON；失败返回 null。 */
    private static String fetchRedisConfig(String bootstrap) {
        HttpURLConnection conn = null;
        try {
            String base = bootstrap.endsWith("/") ? bootstrap.substring(0, bootstrap.length() - 1) : bootstrap;
            conn = (HttpURLConnection) new URL(base + REDIS_CONFIG_PATH).openConnection();
            conn.setConnectTimeout(FETCH_TIMEOUT_MS);
            conn.setReadTimeout(FETCH_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            int code = conn.getResponseCode();
            if (code != 200) {
                System.out.println("[JdsSessionRedisConfig] cluster redis-config HTTP " + code + " from " + base);
                return null;
            }
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[4096];
                StringBuilder sb = new StringBuilder();
                int n;
                while ((n = in.read(buf)) > 0) {
                    sb.append(new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8));
                }
                return sb.toString();
            }
        } catch (Exception e) {
            // 降级（管理面不可达/未启用）：保持本地 env/默认，行为与重构前一致
            System.out.println("[JdsSessionRedisConfig] cluster redis-config unreachable (" + e.getMessage()
                    + "), fallback to local env/defaults");
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 极简 JSON 字符串/数字取值（响应结构固定，避免引入 JSON 依赖）。 */
    private static String group(String body, Pattern p) {
        Matcher m = p.matcher(body);
        return m.find() ? m.group(1) : null;
    }

    private static void setIfAbsent(String key, String value) {
        if (value == null || value.trim().isEmpty()) {
            return;
        }
        if (System.getProperty(key) == null) {
            System.setProperty(key, value.trim());
        }
    }

    private static void putIfAbsent(Map<String, String> props, String key, String value) {
        if (!props.containsKey(key)) {
            props.put(key, value);
        }
    }

    private static String envOr(String envKey, String def) {
        String v = System.getenv(envKey);
        return (v == null || v.trim().isEmpty()) ? def : v;
    }
}
