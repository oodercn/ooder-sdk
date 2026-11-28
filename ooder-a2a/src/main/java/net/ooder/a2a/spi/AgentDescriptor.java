package net.ooder.a2a.spi;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ L2 执行体描述（2026-09-11 A2A 跨层重构）。
 *
 * <p>用于**倒置**协议层与执行体目录层的依赖：协议层（{@code net.ooder.a2a.*}）不再直接引用
 * {@code net.ooder.scene.agent.context.AgentProfile}（scene 内）或 {@code net.ooder.sdk.agentdir.AgentInfo}
 * （SDK 内）—— 二者是同义异构的两套档案模型，此前**无任何互转代码**，是 C23 的模型断层之一。</p>
 *
 * <p>目录实现方（scene 的 {@code AgentContextManager} / SDK 的 {@code AgentRegistry}）各自把
 * 自己的档案**适配**成本描述即可；协议层只认本类型。</p>
 */
public class AgentDescriptor {

    /** 执行体标识（Agent ID） */
    private String agentId;
    /** 显示名 */
    private String name;
    /** 角色（用于 ROLE 路由） */
    private String role;
    /** 所属场景组（用于 scene 内路由隔离） */
    private String sceneGroupId;
    /** ★ C′(2026-09-11) 执行体所在**节点**ID（跨节点定向投递用；未知为 null，届时协议栈跳过发布并告警） */
    private String nodeId;
    /** 类型：PHYSICAL / VIRTUAL 等（保持字符串，避免与任一实现的枚举耦合） */
    private String type;
    /** 是否在线 */
    private boolean online;
    /** 能力清单（用于 CAPABILITY 路由） */
    private List<String> capabilities = new ArrayList<>();

    /**
     * ★ 2026-10-10（归一 A4）：**节点负载**（可选）。
     *
     * <p>由中心 {@code SC_NODE.LOAD_*} 经南北向协议归一后注入；择优
     * （{@code MessageRouter.selectByLoad}）**优先采用本值**（经 {@code NodeLoadProvider} 按 nodeId 取，
     * 取不到才用本字段）。未知 → {@code null}（回落发送侧本地在办计数）。</p>
     */
    private Double load;

    public AgentDescriptor() {
    }

    public AgentDescriptor(String agentId, String name) {
        this.agentId = agentId;
        this.name = name;
    }

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String agentId) {
        this.agentId = agentId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public List<String> getCapabilities() {
        return capabilities;
    }

    public void setCapabilities(List<String> capabilities) {
        this.capabilities = capabilities != null ? capabilities : new ArrayList<>();
    }

    /** ★ 归一 A4：节点负载（见字段注释）。 */
    public Double getLoad() {
        return load;
    }

    public void setLoad(Double load) {
        this.load = load;
    }

    @Override
    public String toString() {
        return "AgentDescriptor{agentId=" + agentId + ", name=" + name + ", role=" + role
                + ", sceneGroupId=" + sceneGroupId + ", online=" + online
                + ", capabilities=" + capabilities + ", load=" + load + "}";
    }
}
