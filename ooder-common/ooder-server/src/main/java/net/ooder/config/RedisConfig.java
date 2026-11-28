package net.ooder.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * Redis 连接配置（M4 前置修复，2026-09-08）
 *
 * <p>原为无任何接线的纯 POJO。现从 Spring 配置入口 {@code spring.data.redis.*} 注入
 * （与 bpm/org/vfs/aiserver-mysql profile 现有配置键一致），字段命名与 Spring Boot
 * 绑定语义一致（host/port/password/database）。本类只做配置持有与读取，不创建连接，
 * 连接/池/哨兵由各使用方按需构建（im-ai 走档 0 本地缓存，暂不消费；vfs 走 CommonConfig 键）。</p>
 */
@Configuration
public class RedisConfig {

    @Value("${spring.data.redis.host:127.0.0.1}")
    private String host;

    @Value("${spring.data.redis.port:9379}")
    private int port;

    @Value("${spring.data.redis.password:}")
    private String password;

    @Value("${spring.data.redis.database:0}")
    private int database;

    @Value("${spring.data.redis.timeout:3000ms}")
    private String timeout;

    /** Redis 服务地址（含可选哨兵地址，分号分隔的节点列表请走连接层配置） */
    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getPassword() {
        return password;
    }

    public int getDatabase() {
        return database;
    }

    public String getTimeout() {
        return timeout;
    }
}
