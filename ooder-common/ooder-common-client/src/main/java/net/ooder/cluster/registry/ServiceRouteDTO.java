package net.ooder.cluster.registry;

import java.io.Serializable;

/**
 * 服务路由条目（aiserver 统一下发，端侧消费）。
 *
 * <p>一条路由描述「一个服务键 → 目标地址」的映射，覆盖两类调用：</p>
 * <ul>
 *   <li>{@code transport=ESB}：经 ESB Server 型远程代理（RemoteAdminFunction/RemoteClientFunction），
 *       地址注入 {@link ServiceAddressRegistry}，供 {@code EsbUtil.parExpression} 消费；</li>
 *   <li>{@code transport=HTTP}：HTTP 直连服务（模板/知识库/代理网关等），
 *       地址由 {@link RouteRegistry#urlOf(String)} 提供给 {@code RouteUrlProvider} 等调用方。</li>
 * </ul>
 *
 * <p>{@code local=true} 表示该服务由请求节点自身承载，端侧<b>不注入</b>远程地址（保持本地解析）。</p>
 */
public class ServiceRouteDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 服务键：ESB beanId（如 IDSClientService）或 HTTP 服务键（如 template）。 */
    private String serviceKey;

    /** 归属子系统（RO_SYS.SYSID）。 */
    private String sysId;

    /** 消费接口全限定名（可空）。 */
    private String interfaceCls;

    /** 生产类全限定名（ESB bean.clazz，用于方法路径解析；可空）。 */
    private String serverCls;

    /** 类级 @RequestMapping 前缀（如 /api/vfs/disk/）。 */
    private String restPrefix;

    /** admin / user / guest（ESB 代理鉴权模式）。 */
    private String tokenType;

    /** ESB / HTTP。 */
    private String transport = "ESB";

    /** 可见角色（逗号分隔；空=全部）。 */
    private String roles;

    /** 1=请求节点自身承载，端侧不注入远程地址。 */
    private int local = 0;

    private int enabled = 1;

    /** 解析后的完整基址（subsystem.url + restPrefix），外网部署时为域名地址。 */
    private String url;

    /** 目标节点是否在线。 */
    private boolean online = true;

    /** 路由版本（etag，用于增量刷新）。 */
    private long version;

    public ServiceRouteDTO() {
    }

    public ServiceRouteDTO(String serviceKey, String sysId, String url, String transport, String restPrefix) {
        this.serviceKey = serviceKey;
        this.sysId = sysId;
        this.url = url;
        this.transport = transport;
        this.restPrefix = restPrefix;
    }

    public boolean isEsbTransport() {
        return transport == null || "ESB".equalsIgnoreCase(transport);
    }

    public boolean isApplicable() {
        return enabled == 1 && local == 0 && url != null && !url.trim().isEmpty();
    }

    public String getServiceKey() {
        return serviceKey;
    }

    public void setServiceKey(String serviceKey) {
        this.serviceKey = serviceKey;
    }

    public String getSysId() {
        return sysId;
    }

    public void setSysId(String sysId) {
        this.sysId = sysId;
    }

    public String getInterfaceCls() {
        return interfaceCls;
    }

    public void setInterfaceCls(String interfaceCls) {
        this.interfaceCls = interfaceCls;
    }

    public String getServerCls() {
        return serverCls;
    }

    public void setServerCls(String serverCls) {
        this.serverCls = serverCls;
    }

    public String getRestPrefix() {
        return restPrefix;
    }

    public void setRestPrefix(String restPrefix) {
        this.restPrefix = restPrefix;
    }

    public String getTokenType() {
        return tokenType;
    }

    public void setTokenType(String tokenType) {
        this.tokenType = tokenType;
    }

    public String getTransport() {
        return transport;
    }

    public void setTransport(String transport) {
        this.transport = transport;
    }

    public String getRoles() {
        return roles;
    }

    public void setRoles(String roles) {
        this.roles = roles;
    }

    public int getLocal() {
        return local;
    }

    public void setLocal(int local) {
        this.local = local;
    }

    public int getEnabled() {
        return enabled;
    }

    public void setEnabled(int enabled) {
        this.enabled = enabled;
    }

    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public long getVersion() {
        return version;
    }

    public void setVersion(long version) {
        this.version = version;
    }

    @Override
    public String toString() {
        return "ServiceRouteDTO{" + serviceKey + " -> " + url + " [" + transport + ", local=" + local
                + ", online=" + online + "]}";
    }
}
