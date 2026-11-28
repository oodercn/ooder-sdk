package net.ooder.sdk.cluster.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * cluster-agent 接入配置（G7 全节点接入）。
 *
 * <pre>
 * ooder:
 *   cluster:
 *     agent-enabled: true                  # 总开关（默认 false，避免 aiserver/bpm-server 重复注册）
 *     bootstrap-url: http://127.0.0.1:9004 # 集群管理面地址（aiserver）
 *     join-link: ""                        # 可选：Join Link（含一次性 token），配置后走 /api/cluster/join
 *     role: VFS_STORE_AGENT                # 节点角色（见 PeerType）
 *     node-name: vfs-store-5341            # 节点名（默认 spring.application.name-server.port）
 *     service-port: 5341                   # 对外服务端口（默认 server.port）
 *     advertised-host: ""                  # 通告地址（默认探测真实网卡 IP）
 *     domain-id: default
 *     org-id: ooder
 *     cluster-id: ooder-cluster
 *     heartbeat-interval-ms: 5000
 * </pre>
 */
@ConfigurationProperties(prefix = "ooder.cluster")
public class ClusterAgentProperties {

    /** 总开关：仅拆分节点（vfs-store/vfs-namenode/org/lucene/ooder-pro）配置为 true */
    private boolean agentEnabled = false;

    /** 集群管理面地址（aiserver，如 http://127.0.0.1:9004） */
    private String bootstrapUrl = "";

    /** 可选 Join Link（ooder://join?clusterId=..&token=..），配置后走 /api/cluster/join 一次性接入 */
    private String joinLink = "";

    /** 节点角色（PeerType） */
    private String role = "END_AGENT";

    /** 节点名，默认 spring.application.name-server.port */
    private String nodeName = "";

    /** 对外服务端口，默认 server.port */
    private int servicePort = 0;

    /** 通告地址，默认探测真实网卡 IP */
    private String advertisedHost = "";

    private String domainId = "default";

    private String orgId = "ooder";

    private String clusterId = "ooder-cluster";

    /**
     * ★ 2026-11-05（P1-1）：节点所属工程 —— 随 SC 注册上报（{@code SC_NODE.PROJECT}）。
     * 空 ⇒ 不上报；沙箱等"一节点一工程"的宿主应由自身作用域键映射到此。
     */
    private String project = "";

    private long heartbeatIntervalMs = 5000;

    /**
     * ★ F-6（2026-10-11）：是否**同时接入技能中心（北向 reporter）**。
     *
     * <p>缺省 {@code true}（拆分节点自接入）。**宿主已自建北向 reporter 时须置 {@code false}** ——
     * 否则同一节点会有两个 reporter 以不同 {@code role} 重复 register（实测 Studio：本类
     * {@code STUDIO_AGENT} 与 {@code rad.cluster} 的 {@code END_AGENT} 互相覆盖 {@code SC_NODE.ROLE}）。</p>
     */
    private boolean skillCenterReportEnabled = true;

    // ==================== ★ 2026-10-04（S2）：凭据与三段式引导 ====================

    /**
     * 共享管理令牌（请求头 {@code X-Cluster-Admin-Token}）。管理面配置 {@code ooder.cluster.admin-token}
     * 后，节点访问 {@code /api/cluster/**} 写端点必须携带；空则不携带（兼容未开闸环境）。
     */
    private String adminToken = "";

    /** 节点自身 {@code nt_} 令牌（明文，优先于 {@link #nodeTokenFile}）；由三段式 activate 取得后下发。 */
    private String nodeToken = "";

    /**
     * {@code nt_} 令牌持久化文件路径。启动时若 {@link #nodeToken} 为空则从此文件读取；
     * 三段式引导成功后写入。为空则令牌不持久化（重启后需重新引导或显式下发 node-token）。
     */
    private String nodeTokenFile = "";

    /**
     * 一次性入网票据。配置后且当前无 {@code nt_} 令牌时，启动即走三段式引导
     * （register → activate → login）自举节点身份；票据一次性，仅首次有效。
     */
    private String onboardingTicket = "";

    /** 节点账号（默认 {@code node-<nodeId>}，与注册端点派生口径一致）；用于日志与载荷记录。 */
    private String account = "";

    public boolean isAgentEnabled() { return agentEnabled; }
    public void setAgentEnabled(boolean agentEnabled) { this.agentEnabled = agentEnabled; }
    public String getBootstrapUrl() { return bootstrapUrl; }
    public void setBootstrapUrl(String bootstrapUrl) { this.bootstrapUrl = bootstrapUrl; }
    public String getJoinLink() { return joinLink; }
    public void setJoinLink(String joinLink) { this.joinLink = joinLink; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public String getNodeName() { return nodeName; }
    public void setNodeName(String nodeName) { this.nodeName = nodeName; }
    public int getServicePort() { return servicePort; }
    public void setServicePort(int servicePort) { this.servicePort = servicePort; }
    public String getAdvertisedHost() { return advertisedHost; }
    public void setAdvertisedHost(String advertisedHost) { this.advertisedHost = advertisedHost; }
    public String getDomainId() { return domainId; }
    public void setDomainId(String domainId) { this.domainId = domainId; }
    public String getOrgId() { return orgId; }
    public void setOrgId(String orgId) { this.orgId = orgId; }
    public String getClusterId() { return clusterId; }
    public void setClusterId(String clusterId) { this.clusterId = clusterId; }
    public String getProject() { return project; }
    public void setProject(String project) { this.project = project; }
    public long getHeartbeatIntervalMs() { return heartbeatIntervalMs; }
    public void setHeartbeatIntervalMs(long heartbeatIntervalMs) { this.heartbeatIntervalMs = heartbeatIntervalMs; }

    public boolean isSkillCenterReportEnabled() { return skillCenterReportEnabled; }
    public void setSkillCenterReportEnabled(boolean skillCenterReportEnabled) { this.skillCenterReportEnabled = skillCenterReportEnabled; }

    public String getAdminToken() { return adminToken; }
    public void setAdminToken(String adminToken) { this.adminToken = adminToken; }
    public String getNodeToken() { return nodeToken; }
    public void setNodeToken(String nodeToken) { this.nodeToken = nodeToken; }
    public String getNodeTokenFile() { return nodeTokenFile; }
    public void setNodeTokenFile(String nodeTokenFile) { this.nodeTokenFile = nodeTokenFile; }
    public String getOnboardingTicket() { return onboardingTicket; }
    public void setOnboardingTicket(String onboardingTicket) { this.onboardingTicket = onboardingTicket; }
    public String getAccount() { return account; }
    public void setAccount(String account) { this.account = account; }
}
