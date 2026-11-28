package net.ooder.scene.agent.context;

import java.util.ArrayList;
import java.util.List;

/**
 * MCP Agent配置 — 工具调用+协议转换
 * <p>
 * 对应前端activityType: LLM_AGENT
 * <p>
 * 核心职责：调用外部工具/API/服务，维护独立MCP协议上下文
 */
public class MCPAgentConfig extends AgentConfig {

    private String networkId;
    private String protocol;
    private String endpoint;
    private List<String> capabilities = new ArrayList<>();
    private List<String> enabledTools = new ArrayList<>();
    private boolean autoDiscover = true;
    private String southboundProtocol;
    private String southboundEndpoint;
    private String northboundProtocol;
    private String northboundEndpoint;
    private boolean registerToNetwork = true;
    private String toolFilter;

    @Override
    public AgentType getType() {
        return AgentType.MCP;
    }

    public String getNetworkId() { return networkId; }
    public void setNetworkId(String networkId) { this.networkId = networkId; }

    public String getProtocol() { return protocol; }
    public void setProtocol(String protocol) { this.protocol = protocol; }

    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

    public List<String> getCapabilities() { return capabilities; }
    public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }

    public List<String> getEnabledTools() { return enabledTools; }
    public void setEnabledTools(List<String> enabledTools) { this.enabledTools = enabledTools; }

    public boolean isAutoDiscover() { return autoDiscover; }
    public void setAutoDiscover(boolean autoDiscover) { this.autoDiscover = autoDiscover; }

    public String getSouthboundProtocol() { return southboundProtocol; }
    public void setSouthboundProtocol(String southboundProtocol) { this.southboundProtocol = southboundProtocol; }

    public String getSouthboundEndpoint() { return southboundEndpoint; }
    public void setSouthboundEndpoint(String southboundEndpoint) { this.southboundEndpoint = southboundEndpoint; }

    public String getNorthboundProtocol() { return northboundProtocol; }
    public void setNorthboundProtocol(String northboundProtocol) { this.northboundProtocol = northboundProtocol; }

    public String getNorthboundEndpoint() { return northboundEndpoint; }
    public void setNorthboundEndpoint(String northboundEndpoint) { this.northboundEndpoint = northboundEndpoint; }

    public boolean isRegisterToNetwork() { return registerToNetwork; }
    public void setRegisterToNetwork(boolean registerToNetwork) { this.registerToNetwork = registerToNetwork; }

    public String getToolFilter() { return toolFilter; }
    public void setToolFilter(String toolFilter) { this.toolFilter = toolFilter; }
}
