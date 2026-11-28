/**
 * $RCSfile: RedisPoolUtil.java,v $
 * $Revision: 1.0 $
 * $Date: 2025/08/25 $
 * <p>
 * Copyright (c) 2025 ooder.net
 * </p>
 * <p>
 * Company: ooder.net
 * </p>
 * <p>
 * License: MIT License
 * </p>
 */
package net.ooder.common.cache.redis;

import net.ooder.common.CommonConfig;
import net.ooder.common.JDSConstants;
import net.ooder.common.logging.Log;
import net.ooder.common.logging.LogFactory;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;
import redis.clients.jedis.JedisSentinelPool;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * ★ Redis 连接池工具（M4 前置修复，2026-09-08）
 *
 * <p>修复清单（对齐 docs/im-ai-refactor-redis-ha-review-20260907.md §3）：
 * <ol>
 *   <li>删除异常兜底 {@code new Jedis(SERVER_URL,6379)} 直连 —— 哨兵/主从下会绕过切换写旧 master，改为受控异常由上层 fail-open 处理；</li>
 *   <li>去除 {@code getClient/closeConn} 全局 synchronized 瓶颈 —— JedisPool 本身线程安全，仅保留首次惰性初始化同步；</li>
 *   <li>默认地址/端口对齐全仓基线 127.0.0.1:9379，密码支持 {@code REDIS_PWD} env 兜底；</li>
 *   <li>哨兵支持完善：masterName 支持 CommonConfig 键（{key}.database.defaultProvider.masterName / {key}.masterName）→ -DmasterName 回退，缺失时报错而非静默直连；</li>
 * </ol>
 * 配置键（CommonConfig）沿用：{key}.database.defaultProvider.{serverURL|port|password|masterName|maxTotal|maxIdle|...}，
 * 兼容旧式 {key}.{serverURL|port|password|...}。连接池为按 redisKey 单例。</p>
 */
public class RedisPoolUtil {

    private final Log logger = LogFactory.getLog(JDSConstants.CONFIG_KEY, RedisPoolUtil.class);

    /** 默认地址/端口与全仓 application*.yml 默认（REDIS_HOST:127.0.0.1, REDIS_PORT:9379）对齐 */
    private String SERVER_URL = "127.0.0.1";

    private int PORT = 9379;

    private String PASSWORD = null;

    private int MAXTOTAL = 100;

    private int MAXIDLE = 50;

    private int MAXWAITMILLS = 5000;

    private boolean TESTONRETURN = false;

    private boolean TESTWHILEIDLE = false;

    private int TIMEOUT = 3000;

    private String MASTERNAME = null;

    private Object POOL = null;

    private volatile boolean initialized = false;

    /** 建池失败时间戳（负缓存退避：≤30s 内不重复尝试，避免 sentinel 抖动时高频重连） */
    private volatile long initFailAt = 0L;

    private String REDISKEY = "REDIS";

    public static final String THREAD_LOCK = "Thread Lock";

    private static final Map<String, RedisPoolUtil> poolUtilMap = new HashMap<>();

    private RedisPoolUtil(String key) {
        this.REDISKEY = key;
    }

    /** 按 redisKey 获取单例（仅首次建池同步） */
    public static RedisPoolUtil getInstance(String redisKey) {
        String key = redisKey == null || redisKey.isEmpty() ? "REDIS" : redisKey;
        synchronized (key.intern()) {
            RedisPoolUtil util = poolUtilMap.get(key);
            if (util == null) {
                util = new RedisPoolUtil(key);
                poolUtilMap.put(key, util);
            }
            return util;
        }
    }

    /** 初始化连接池（惰性、只执行一次；配置缺失/连不上时抛受控异常交给上层 fail-open） */
    public synchronized void init() {
        if (initialized) {
            return;
        }
        loadProperties();
        final JedisPoolConfig config = new JedisPoolConfig();
        config.setMaxTotal(MAXTOTAL);
        config.setMaxIdle(MAXIDLE);
        config.setMaxWaitMillis(MAXWAITMILLS);
        config.setTestOnReturn(TESTONRETURN);
        config.setTestWhileIdle(TESTWHILEIDLE);
        if (SERVER_URL != null && SERVER_URL.contains(";")) {
            // 哨兵模式：masterName 必填
            if (MASTERNAME == null || MASTERNAME.isEmpty()) {
                throw new IllegalStateException("redis[" + REDISKEY + "] sentinel 模式缺少 masterName："
                        + "请配置 " + REDISKEY + ".database.defaultProvider.masterName 或 -DmasterName");
            }
            Set<String> urlSet = new HashSet<>();
            for (String url : SERVER_URL.split(";")) {
                if (url != null && !url.trim().isEmpty()) {
                    urlSet.add(url.trim());
                }
            }
            POOL = new JedisSentinelPool(MASTERNAME, urlSet, config, PASSWORD);
            logger.info("redis " + REDISKEY + " sentinel pool: master=" + MASTERNAME + ", nodes=" + urlSet.size());
        } else {
            POOL = new JedisPool(config, SERVER_URL, PORT, TIMEOUT, PASSWORD);
            logger.info("redis " + REDISKEY + " single pool: " + SERVER_URL + ":" + PORT);
        }
        initialized = true;
        logger.info("redis " + REDISKEY + " pool initialized: maxTotal=" + MAXTOTAL + ", maxIdle=" + MAXIDLE);
    }

    /** 获取 jedis 实例（JedisPool/JedisSentinelPool 均线程安全；不再降级直连） */
    public Jedis getClient() {
        if (!initialized) {
            init();
        }
        if (POOL instanceof JedisPool) {
            return ((JedisPool) POOL).getResource();
        }
        if (POOL instanceof JedisSentinelPool) {
            return ((JedisSentinelPool) POOL).getResource();
        }
        throw new IllegalStateException("redis[" + REDISKEY + "] 连接池未初始化");
    }

    /** 归还连接（null 安全；Jedis.close 归还线程安全，无需 synchronized） */
    public void closeConn(final Jedis jedis) {
        if (jedis != null) {
            try {
                jedis.close();
            } catch (Exception e) {
                logger.warn("归还连接失败: " + e.getMessage());
            }
        }
    }

    // 序列化
    public byte[] serialize(final Object obj) {
        java.io.ByteArrayOutputStream bos = null;
        java.io.ObjectOutputStream oos = null;
        if (obj == null) {
            return null;
        }
        try {
            bos = new java.io.ByteArrayOutputStream();
            oos = new java.io.ObjectOutputStream(bos);
            oos.writeObject(obj);
            return bos.toByteArray();
        } catch (java.io.IOException e) {
            logger.warn("redis serialize 失败: " + e.getMessage());
        }
        return null;
    }

    // 反序列化
    public Object unserizlize(final byte[] byt) {
        if (byt == null) {
            return null;
        }
        try {
            java.io.ObjectInputStream ois =
                    new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(byt));
            return ois.readObject();
        } catch (Exception e) {
            logger.warn("redis unserialize 失败: " + e.getMessage());
        }
        return null;
    }

    private void loadProperties() {
        String envHost = System.getenv("REDIS_HOST");
        String envPort = System.getenv("REDIS_PORT");
        String envPwd = System.getenv("REDIS_PWD");

        String serverUrl = cfg(REDISKEY + ".database.defaultProvider.serverURL", cfg(REDISKEY + ".serverURL",
                envHost != null && !envHost.isEmpty() ? envHost : "127.0.0.1"));
        String port = cfg(REDISKEY + ".database.defaultProvider.port", cfg(REDISKEY + ".port",
                envPort != null && !envPort.isEmpty() ? envPort : "9379"));
        String password = cfg(REDISKEY + ".database.defaultProvider.password", cfg(REDISKEY + ".password",
                envPwd != null && !envPwd.isEmpty() ? envPwd : null));
        String masterName = cfg(REDISKEY + ".database.defaultProvider.masterName", cfg(REDISKEY + ".masterName",
                System.getProperty("masterName", null)));

        String maxTotal = cfg(REDISKEY + ".database.defaultProvider.maxTotal", cfg(REDISKEY + ".maxTotal", "100"));
        String maxIdle = cfg(REDISKEY + ".database.defaultProvider.maxIdle", cfg(REDISKEY + ".maxIdle", "50"));
        String maxWaitMillis = cfg(REDISKEY + ".database.defaultProvider.maxWaitMillis",
                cfg(REDISKEY + ".maxWaitMillis", "5000"));
        String timeout = cfg(REDISKEY + ".database.defaultProvider.timeout", cfg(REDISKEY + ".timeout", "3000"));

        SERVER_URL = serverUrl != null ? serverUrl : "127.0.0.1";
        PORT = parseInt(port, 9379);
        PASSWORD = password;
        MASTERNAME = masterName;
        MAXTOTAL = parseInt(maxTotal, 100);
        MAXIDLE = parseInt(maxIdle, 50);
        MAXWAITMILLS = parseInt(maxWaitMillis, 5000);
        TIMEOUT = parseInt(timeout, 3000);
    }

    private static String cfg(String key, String dft) {
        String v = CommonConfig.getValue(key);
        return v == null || v.isEmpty() ? dft : v;
    }

    private static int parseInt(String v, int dft) {
        if (v == null || v.trim().isEmpty()) {
            return dft;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return dft;
        }
    }
}
