package net.ooder.sdk.cluster.agent;

import net.ooder.sc.client.registration.AbstractClusterJoinClient;

import org.springframework.context.SmartLifecycle;
import org.springframework.lang.NonNull;

/**
 * 集群接入客户端（HTTP 通道，G7）—— **Spring 外壳**。
 *
 * <p>★ 2026-10-13（S4 主干）：骨架已下沉到 SDK 的 {@link AbstractClusterJoinClient}
 * （令牌解析 配置→文件→三段式引导 / {@code nodeId} 与账号推导 / 节点体与登录体组装 /
 * 心跳调度 / 停机置离线 / 能力串委派）。本类**只保留 Spring 生命周期与配置映射**，
 * 下沉前后**行为逐字一致**（同接入顺序、同请求键集、同 reporter 门控）。</p>
 *
 * <h3>接入路径（由骨架实现，按优先级）</h3>
 * <ol>
 *   <li><b>节点令牌（S2）</b>：持有 {@code nt_} 令牌时走 {@code POST /api/cluster/login} —— 令牌即身份；</li>
 *   <li><b>join-link</b>：{@code POST /api/cluster/join}（一次性 token 校验）；</li>
 *   <li><b>直注册（兼容）</b>：{@code POST /api/cluster/nodes}（无鉴权，D3 开闸后被拒属预期）。</li>
 * </ol>
 *
 * <h3>三段式引导（S2）</h3>
 * <p>配置 {@code ooder.cluster.onboarding-ticket} 且当前无 {@code nt_} 令牌时，启动即自举：
 * register（建节点账号）→ activate（签发 {@code nt_}）→ login（入网）；
 * 令牌明文持久化到 {@code ooder.cluster.node-token-file}。</p>
 *
 * <h3>技能中心（F-6）</h3>
 * <p>{@code ooder.cluster.skill-center-report-enabled=false} 用于**宿主已自建北向 reporter** 的场景，
 * 避免同一节点双 reporter 以不同 role 重复 register（互覆 {@code SC_NODE.ROLE}）。</p>
 *
 * <p>实现 {@link SmartLifecycle}：即使宿主开启 {@code spring.main.lazy-initialization}，
 * 也会在 context 启动后自动注册/心跳，关闭时自动置离线。</p>
 */
public class ClusterJoinClient extends AbstractClusterJoinClient implements SmartLifecycle {

    public ClusterJoinClient(ClusterAgentProperties props,
                             String applicationName, int resolvedPort) {
        super(new Config()
                .bootstrapUrl(props.getBootstrapUrl())
                .joinLink(props.getJoinLink())
                .role(props.getRole())
                .nodeName(props.getNodeName())
                .applicationName(applicationName)
                .servicePort(props.getServicePort())
                .resolvedPort(resolvedPort)
                .advertisedHost(props.getAdvertisedHost())
                .domainId(props.getDomainId())
                .orgId(props.getOrgId())
                .project(props.getProject())
                .clusterId(props.getClusterId())
                .heartbeatIntervalMs(props.getHeartbeatIntervalMs())
                .adminToken(props.getAdminToken())
                .nodeToken(props.getNodeToken())
                .nodeTokenFile(props.getNodeTokenFile())
                .onboardingTicket(props.getOnboardingTicket())
                .account(props.getAccount())
                .skillCenterReportEnabled(props.isSkillCenterReportEnabled()));
    }

    // ==================== Spring 生命周期（仅委派骨架） ====================

    @Override
    public boolean isAutoStartup() {
        return true;
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean isRunning() {
        return super.isRunning();
    }

    @Override
    public void start() {
        super.start();
    }

    @Override
    public void stop() {
        super.stop();
    }

    @Override
    public void stop(@NonNull Runnable callback) {
        stop();
        callback.run();
    }
}
