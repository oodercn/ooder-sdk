package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · {@code POST /api/sc/node/register}」请求 DTO。
 *
 * <p>字段名与类型逐字对齐 §2.1 / §2.1.1 / §2.1.2：</p>
 * <ul>
 *   <li>短标识（nodeType/role/ip/tenant）≤ 64；webUrl ≤ 512；name/url 见 §1.6；</li>
 *   <li>长度上限：nodeId/domainId/orgId/deviceId/appName ≤ 128，nodeName/hostName ≤ 255，webUrl ≤ 512；</li>
 *   <li>枚举：{@code peerType}（§附A，13 值）、{@code routeTargets[].targetType}（NODE|SCENE_GROUP）；</li>
 *   <li>必填（§附B）：{@code nodeId}、{@code nodeName}。</li>
 * </ul>
 *
 * <p>约定见 {@code docs/北向协议-服务端与客户端契约-20261010.md} §11（D1–D8）。</p>
 */
public class RegisterRequest {

    /**
     * §附A：{@code peerType} 值域。
     *
     * <p>★ S4-c(2026-10-11)：业务执行体收敛为 3 角色 —— {@code MCP_AGENT}/{@code ROUTE_AGENT}/{@code END_AGENT}；
     * 旧别名 {@code SCENE_AGENT}/{@code STUDIO_AGENT} **已移除**（节点侧归一，见
     * {@code net.ooder.sc.client.skillcenter.PeerTypeRoles}）。基础设施角色保留、不参与"流程节点映射"。</p>
     */
    public static final List<String> PEER_TYPES = List.of(
        "MCP_AGENT", "ROUTE_AGENT", "END_AGENT",
        "BPM_AGENT", "VFS_STORE_AGENT", "VFS_NAMENODE_AGENT", "ORG_AGENT",
        "KNOWLEDGE_AGENT", "TEST_AGENT", "MESSAGE_AGENT", "UNKNOWN");

    /** §2.1.2：路由目标类型值域。 */
    public static final List<String> TARGET_TYPES = List.of("NODE", "SCENE_GROUP");

    private static final int LEN_64 = 64;
    private static final int LEN_128 = 128;
    private static final int LEN_160 = 160;
    private static final int LEN_255 = 255;
    private static final int LEN_512 = 512;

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
    /**
     * 服务端口。协议名 {@code port}（Integer，§1.2/§2.1）；
     * 历史报文用 {@code servicePort}（String，bpm 侧）—— 由 {@code alternateNames} **读入兼容**
     * （写出恒用协议名 {@code port}），不破坏既有调用方。
     */
    @JSONField(name = "port", alternateNames = {"servicePort"})
    private Integer port;
    @JSONField(name = "tenant")
    private String tenant;
    /**
     * ★ 2026-11-05（P1-1）：节点所属工程（沙箱实例 ↔ 工程绑定）。
     *
     * <p>服务端 {@code upsertNode} 顶层 {@code project} 优先、缺省回落 {@code metadata.project}；
     * 顶层字段上报后 {@code SC_NODE.PROJECT} 才有值，Studio 侧解析链才能按工程命中节点。</p>
     */
    @JSONField(name = "project")
    private String project;
    @JSONField(name = "domainId")
    private String domainId;
    @JSONField(name = "orgId")
    private String orgId;
    @JSONField(name = "deviceId")
    private String deviceId;
    @JSONField(name = "appName")
    private String appName;
    @JSONField(name = "webUrl")
    private String webUrl;
    /** ★ 2026-10-18：对外可达基址（跨节点 A2A 调度；不同于本机 webUrl）。 */
    @JSONField(name = "advertiseUrl")
    private String advertiseUrl;
    @JSONField(name = "hostName")
    private String hostName;
    @JSONField(name = "broadcastPort")
    private Integer broadcastPort;
    @JSONField(name = "capabilities")
    private List<String> capabilities;
    @JSONField(name = "metadata")
    private Map<String, Object> metadata;
    @JSONField(name = "scenes")
    private List<SceneDeclDTO> scenes;
    @JSONField(name = "routeTargets")
    private List<RouteTargetDTO> routeTargets;

    /** §2.1.1：节点声明的场景（{@code sceneGroupId} + {@code sceneId}，均必填）。 */
    public static class SceneDeclDTO {
        @JSONField(name = "sceneGroupId")
        private String sceneGroupId;
        @JSONField(name = "sceneId")
        private String sceneId;

        public String getSceneGroupId() {
            return sceneGroupId;
        }

        public void setSceneGroupId(String sceneGroupId) {
            this.sceneGroupId = sceneGroupId;
        }

        public String getSceneId() {
            return sceneId;
        }

        public void setSceneId(String sceneId) {
            this.sceneId = sceneId;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            DtoValidators.required(errs, "scenes[" + idx + "].sceneGroupId", sceneGroupId, LEN_128);
            DtoValidators.required(errs, "scenes[" + idx + "].sceneId", sceneId, LEN_160);
            return errs;
        }
    }

    /** §2.1.2：路由目标（{@code targetType} + {@code targetId} 必填）。 */
    public static class RouteTargetDTO {
        @JSONField(name = "targetType")
        private String targetType;
        @JSONField(name = "targetId")
        private String targetId;
        @JSONField(name = "ruleId")
        private String ruleId;

        public String getTargetType() {
            return targetType;
        }

        public void setTargetType(String targetType) {
            this.targetType = targetType;
        }

        public String getTargetId() {
            return targetId;
        }

        public void setTargetId(String targetId) {
            this.targetId = targetId;
        }

        public String getRuleId() {
            return ruleId;
        }

        public void setRuleId(String ruleId) {
            this.ruleId = ruleId;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            DtoValidators.required(errs, "routeTargets[" + idx + "].targetType", targetType, 32);
            DtoValidators.oneOf(errs, "routeTargets[" + idx + "].targetType", targetType, TARGET_TYPES);
            DtoValidators.required(errs, "routeTargets[" + idx + "].targetId", targetId, LEN_160);
            DtoValidators.optional(errs, "routeTargets[" + idx + "].ruleId", ruleId, LEN_128);
            return errs;
        }
    }

    /** D5：收全校验错误（不 fail-fast）。空清单表示通过。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "nodeId", nodeId, LEN_128);
        DtoValidators.required(errs, "nodeName", nodeName, LEN_255);
        DtoValidators.optional(errs, "nodeType", nodeType, LEN_64);
        DtoValidators.optional(errs, "role", role, LEN_64);
        DtoValidators.optional(errs, "peerType", peerType, LEN_64);
        DtoValidators.oneOf(errs, "peerType", peerType, PEER_TYPES);
        DtoValidators.optional(errs, "ip", ip, LEN_64);
        DtoValidators.optional(errs, "tenant", tenant, LEN_64);
        DtoValidators.optional(errs, "project", project, LEN_64);
        DtoValidators.optional(errs, "domainId", domainId, LEN_128);
        DtoValidators.optional(errs, "orgId", orgId, LEN_128);
        DtoValidators.optional(errs, "deviceId", deviceId, LEN_128);
        DtoValidators.optional(errs, "appName", appName, LEN_128);
        DtoValidators.optional(errs, "webUrl", webUrl, LEN_512);
        DtoValidators.optional(errs, "advertiseUrl", advertiseUrl, LEN_512);
        DtoValidators.optional(errs, "hostName", hostName, LEN_255);
        if (scenes != null) {
            for (int i = 0; i < scenes.size(); i++) {
                SceneDeclDTO s = scenes.get(i);
                if (s != null) {
                    errs.addAll(s.validate(i));
                }
            }
        }
        if (routeTargets != null) {
            for (int i = 0; i < routeTargets.size(); i++) {
                RouteTargetDTO r = routeTargets.get(i);
                if (r != null) {
                    errs.addAll(r.validate(i));
                }
            }
        }
        return errs;
    }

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

    public String getHostName() {
        return hostName;
    }

    public void setHostName(String hostName) {
        this.hostName = hostName;
    }

    public Integer getBroadcastPort() {
        return broadcastPort;
    }

    public void setBroadcastPort(Integer broadcastPort) {
        this.broadcastPort = broadcastPort;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities;
    }

    public Map<String, Object> getMetadata() {
        return metadata;
    }

    public void setMetadata(Map<String, Object> metadata) {
        this.metadata = metadata;
    }

    public List<SceneDeclDTO> getScenes() {
        return scenes;
    }

    public void setScenes(List<SceneDeclDTO> scenes) {
        this.scenes = scenes;
    }

    public List<RouteTargetDTO> getRouteTargets() {
        return routeTargets;
    }

    public void setRouteTargets(List<RouteTargetDTO> routeTargets) {
        this.routeTargets = routeTargets;
    }
}
