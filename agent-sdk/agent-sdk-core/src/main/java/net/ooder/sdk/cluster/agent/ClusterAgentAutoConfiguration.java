package net.ooder.sdk.cluster.agent;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * cluster-agent 自动装配（G7 全节点接入）。
 *
 * 仅当 ooder.cluster.agent-enabled=true 时生效（拆分节点显式配置），
 * aiserver/bpm-server（自带完整自组网）不受影响。
 * ClusterJoinClient 实现 SmartLifecycle：即使宿主开启 spring.main.lazy-initialization，
 * 也会在 context 启动后自动注册/心跳，关闭时自动置离线。
 */
@Configuration
@ConditionalOnProperty(prefix = "ooder.cluster", name = "agent-enabled", havingValue = "true")
@EnableConfigurationProperties(ClusterAgentProperties.class)
public class ClusterAgentAutoConfiguration {

    @Bean
    public ClusterJoinClient clusterJoinClient(ClusterAgentProperties props, Environment env) {
        String appName = env.getProperty("spring.application.name", "app");
        int port = parsePort(env.getProperty("server.port", "8080"));
        return new ClusterJoinClient(props, appName, port);
    }

    private int parsePort(String port) {
        try {
            return Integer.parseInt(port);
        } catch (Exception e) {
            return 8080;
        }
    }
}
