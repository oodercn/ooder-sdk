package net.ooder.sc.starter;

import net.ooder.sc.client.SkillCenterClientBuilder;
import net.ooder.sc.spi.SkillCenterClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * ★ S5：skillCenter 客户端**自动装配**（消费端"一条依赖即接入"）。
 *
 * <h3>装配条件（三闸）</h3>
 * <ol>
 *   <li>{@code skill.center.enabled} 缺省 true（{@code false} ⇒ 完全不出 bean）；</li>
 *   <li>{@code skill.center.url} **必须存在** —— 缺失则**不装配**（宁可不装配，不出坏 bean）；</li>
 *   <li>{@code @ConditionalOnMissingBean}：消费端可自行提供 {@link SkillCenterClient} 覆盖（可测/可替身）。</li>
 * </ol>
 *
 * <h3>装配物</h3>
 * <ul>
 *   <li>{@link SkillCenterClient}（由 {@link SkillCenterProperties#toBuilder()} 构造 ⇒ 与编程式零漂移）；</li>
 *   <li>{@link SkillCenterLifecycle}（随上下文启动接入；中心不可达**不阻断启动**，见该类注释）。</li>
 * </ul>
 */
@AutoConfiguration
@ConditionalOnClass(SkillCenterClient.class)
@EnableConfigurationProperties(SkillCenterProperties.class)
@ConditionalOnProperty(prefix = "skill.center", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SkillCenterAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(SkillCenterAutoConfiguration.class);

    /**
     * 装配客户端（**仅在 {@code skill.center.url} 存在时**）。
     */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "skill.center", name = "url")
    public SkillCenterClient skillCenterClient(SkillCenterProperties props, Environment env) {
        SkillCenterClientBuilder b = props.toBuilder();
        String nodeName = resolveNodeName(props, env);
        if (nodeName != null) {
            b.nodeName(nodeName);
        }
        // ★ §33（**无损接管**）：角色/类型/能力串三键同样走取值链 —— 与既有生产者（oodle-rad 插件
        //   的配置键、各 shell 的默认值）同源。中心 upsertNode 对 ROLE/PEER_TYPE/CAPABILITIES
        //   均为**无条件覆盖** ⇒ 若以框架默认值注册，会**改写**线上该节点的角色与能力（§32 体检所证）。
        String role = resolveRole(props, env);
        String peerType = resolvePeerType(props, env, role);
        b.role(role).peerType(peerType);
        String caps = resolveCapabilities(props, env);
        if (caps != null) {
            b.capabilities(caps);
        }
        log.info("[sc] 装配 SkillCenterClient: url={}, nodeName={}, role={}, peerType={}, capabilities={},"
                        + " autoStart={}, sse={}, cache={}ms/{}ms",
                props.getUrl(), nodeName, role, peerType, caps == null ? "(按角色表推导)" : caps,
                props.isAutoStart(), props.getAddress().isSseEnabled(),
                props.getCache().getTtlMs(), props.getCache().getNegativeTtlMs());
        return b.build();
    }

    /** 生命周期（依赖客户端；无客户端则不出）。 */
    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(SkillCenterClient.class)
    public SkillCenterLifecycle skillCenterLifecycle(SkillCenterClient client, SkillCenterProperties props) {
        return new SkillCenterLifecycle(client, props.isAutoStart());
    }

    /**
     * node-name 取值链（**减少一处必填配置**）：
     * {@code skill.center.node-name} → {@code ooder.cluster.node-name} →
     * {@code <spring.application.name>-<server.port>} → {@code null}（交客户端告警并回落）。
     */
    static String resolveNodeName(SkillCenterProperties props, Environment env) {
        String nn = trimToNull(props.getNodeName());
        if (nn != null) {
            return nn;
        }
        nn = trimToNull(env == null ? null : env.getProperty("ooder.cluster.node-name"));
        if (nn != null) {
            return nn;
        }
        String app = trimToNull(env == null ? null : env.getProperty("spring.application.name"));
        String port = trimToNull(env == null ? null : env.getProperty("server.port"));
        if (app == null) {
            return null;
        }
        // 口径：nodeId = <sysId>-<port>（§13.3；端口未知时不拼后缀，避免出现 "app-" 这类半成品）
        return port == null ? app : app + "-" + port;
    }

    /**
     * ★ §33：**role 取值链**（无损接管）：
     * {@code skill.center.role} → {@code ooder.cluster.registration.role} → {@code ooder.cluster.role}
     * → {@code END_AGENT}（末级非 null，保证注册必带 role）。
     */
    static String resolveRole(SkillCenterProperties props, Environment env) {
        String r = trimToNull(props.getRole());
        if (r != null) {
            return r;
        }
        r = firstNonNull(prop(env, "ooder.cluster.registration.role"), prop(env, "ooder.cluster.role"));
        return r == null ? "END_AGENT" : r;
    }

    /** ★ §33：**peerType 取值链**：{@code skill.center.peer-type} → {@code ooder.cluster.registration.peer-type} → 角色。 */
    static String resolvePeerType(SkillCenterProperties props, Environment env, String role) {
        String p = trimToNull(props.getPeerType());
        if (p != null) {
            return p;
        }
        p = firstNonNull(prop(env, "ooder.cluster.registration.peer-type"), prop(env, "ooder.cluster.peer-type"));
        return p == null ? role : p;
    }

    /**
     * ★ §33：**capabilities 取值链**：{@code skill.center.capabilities} →
     * {@code ooder.cluster.registration.capabilities} → {@code null}（⇒ 交客户端按角色表推导）。
     */
    static String resolveCapabilities(SkillCenterProperties props, Environment env) {
        String c = trimToNull(props.getCapabilities());
        return c != null ? c : prop(env, "ooder.cluster.registration.capabilities");
    }

    private static String prop(Environment env, String key) {
        return trimToNull(env == null ? null : env.getProperty(key));
    }

    private static String firstNonNull(String a, String b) {
        return a != null ? a : b;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }
}
