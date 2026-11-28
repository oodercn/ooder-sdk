package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;

/**
 * ★ T6.2（2026-10-10）：**节点查询响应 DTO**（下行强类型；替代 Map 裸传）。
 *
 * <p>字段与 {@code SkillCenterRepository.nodeView} 一一对应（名称即协议，D2）；响应侧按 §1.4
 * 省略 null。用于 {@code GET /api/sc/app/nodes}、{@code /nodes/online}、{@code /nodes/{id}/status}。</p>
 */
public class NodeDTO {

    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "nodeName")
    private String nodeName;
    @JSONField(name = "nodeType")
    private String nodeType;
    @JSONField(name = "role")
    private String role;
    @JSONField(name = "peerType")
    private String peerType;
    @JSONField(name = "ip")
    private String ip;
    @JSONField(name = "port")
    private Integer port;
    @JSONField(name = "tenant")
    private String tenant;
    /**
     * ★ 2026-11-05（P1-1）：节点所属工程（与 tenant 并列的隔离维度）。
     *
     * <p>repository 的 {@code nodeView} 早已产出该字段，但 DTO 缺列 ⇒ 响应被静默丢弃，
     * Studio 侧解析链看不到节点工程。此处补齐。</p>
     */
    @JSONField(name = "project")
    private String project;
    @JSONField(name = "status")
    private String status;
    @JSONField(name = "capabilities")
    private List<String> capabilities;
    @JSONField(name = "domainId")
    private String domainId;
    @JSONField(name = "orgId")
    private String orgId;
    @JSONField(name = "hostName")
    private String hostName;
    @JSONField(name = "deviceId")
    private String deviceId;
    @JSONField(name = "appName")
    private String appName;
    @JSONField(name = "webUrl")
    private String webUrl;
    /** ★ 2026-10-18：**对外可达基址**（跨节点 A2A 调度用；缺省回退 webUrl）。 */
    @JSONField(name = "advertiseUrl")
    private String advertiseUrl;
    @JSONField(name = "accountId")
    private String accountId;
    @JSONField(name = "registeredAt")
    private Long registeredAt;
    @JSONField(name = "activatedAt")
    private Long activatedAt;
    @JSONField(name = "lastHeartbeat")
    private Long lastHeartbeat;
    @JSONField(name = "loadCpu")
    private Double loadCpu;
    @JSONField(name = "loadMem")
    private Double loadMem;
    @JSONField(name = "loadActive")
    private Integer loadActive;
    @JSONField(name = "loadAt")
    private Long loadAt;
    @JSONField(name = "skillCount")
    private Integer skillCount;

    // ==================== getters / setters ====================

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getNodeName() {
        return nodeName;
    }

    public void setNodeName(String nodeName) {
        this.nodeName = nodeName;
    }

    public String getNodeType() {
        return nodeType;
    }

    public void setNodeType(String nodeType) {
        this.nodeType = nodeType;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getPeerType() {
        return peerType;
    }

    public void setPeerType(String peerType) {
        this.peerType = peerType;
    }

    public String getIp() {
        return ip;
    }

    public void setIp(String ip) {
        this.ip = ip;
    }

    public Integer getPort() {
        return port;
    }

    public void setPort(Integer port) {
        this.port = port;
    }

    public String getTenant() {
        return tenant;
    }

    public void setTenant(String tenant) {
        this.tenant = tenant;
    }

    public String getProject() {
        return project;
    }

    public void setProject(String project) {
        this.project = project;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }

    public String getDomainId() {
        return domainId;
    }

    public void setDomainId(String domainId) {
        this.domainId = domainId;
    }

    public String getOrgId() {
        return orgId;
    }

    public void setOrgId(String orgId) {
        this.orgId = orgId;
    }

    public String getHostName() {
        return hostName;
    }

    public void setHostName(String hostName) {
        this.hostName = hostName;
    }

    public String getDeviceId() {
        return deviceId;
    }

    public void setDeviceId(String deviceId) {
        this.deviceId = deviceId;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getWebUrl() {
        return webUrl;
    }

    public void setWebUrl(String webUrl) {
        this.webUrl = webUrl;
    }

    public String getAdvertiseUrl() {
        return advertiseUrl;
    }

    public void setAdvertiseUrl(String advertiseUrl) {
        this.advertiseUrl = advertiseUrl;
    }

    public String getAccountId() {
        return accountId;
    }

    public void setAccountId(String accountId) {
        this.accountId = accountId;
    }

    public Long getRegisteredAt() {
        return registeredAt;
    }

    public void setRegisteredAt(Long registeredAt) {
        this.registeredAt = registeredAt;
    }

    public Long getActivatedAt() {
        return activatedAt;
    }

    public void setActivatedAt(Long activatedAt) {
        this.activatedAt = activatedAt;
    }

    public Long getLastHeartbeat() {
        return lastHeartbeat;
    }

    public void setLastHeartbeat(Long lastHeartbeat) {
        this.lastHeartbeat = lastHeartbeat;
    }

    public Double getLoadCpu() {
        return loadCpu;
    }

    public void setLoadCpu(Double loadCpu) {
        this.loadCpu = loadCpu;
    }

    public Double getLoadMem() {
        return loadMem;
    }

    public void setLoadMem(Double loadMem) {
        this.loadMem = loadMem;
    }

    public Integer getLoadActive() {
        return loadActive;
    }

    public void setLoadActive(Integer loadActive) {
        this.loadActive = loadActive;
    }

    public Long getLoadAt() {
        return loadAt;
    }

    public void setLoadAt(Long loadAt) {
        this.loadAt = loadAt;
    }

    public Integer getSkillCount() {
        return skillCount;
    }

    public void setSkillCount(Integer skillCount) {
        this.skillCount = skillCount;
    }
}
