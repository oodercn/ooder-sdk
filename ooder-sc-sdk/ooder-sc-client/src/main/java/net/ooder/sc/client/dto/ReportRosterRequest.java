package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.3「nodeClient · 名册镜像上报」请求 DTO
 * （{@code POST /api/sc/node/report/roster}，原 {@code POST /api/sc/roster/sync} 迁入 nodeClient）。
 *
 * <p>语义：Studio 把本机名册（agentAccount）**镜像**到中心 {@code SC_AGENT}（只读镜像，单向）。
 * 必填见 §附B：{@code nodeId}、{@code agents[].agentId}。</p>
 */
public class ReportRosterRequest {

    /** §附A：{@code agent.type} 值域。 */
    public static final List<String> AGENT_TYPES = List.of("VIRTUAL", "PHYSICAL", "MCP", "ROUTE", "COORDINATOR");

    /** §附A：{@code delegateMode} 值域。 */
    public static final List<String> DELEGATE_MODES = List.of("forced", "normal");

    @JSONField(name = "nodeId")
    private String nodeId;
    @JSONField(name = "agents")
    private List<AgentDTO> agents;

    /** §2.3：agent 元素（含 LLM 运行面；{@code status} 为只读）。 */
    public static class AgentDTO {
        @JSONField(name = "agentId")
        private String agentId;
        @JSONField(name = "name")
        private String name;
        @JSONField(name = "role")
        private String role;
        @JSONField(name = "roleId")
        private String roleId;
        @JSONField(name = "orgId")
        private String orgId;
        @JSONField(name = "strategy")
        private String strategy;
        @JSONField(name = "nodeId")
        private String nodeId;
        @JSONField(name = "sceneGroupId")
        private String sceneGroupId;
        @JSONField(name = "capabilities")
        private List<String> capabilities;
        @JSONField(name = "metadata")
        private java.util.Map<String, Object> metadata;
        @JSONField(name = "type")
        private String type;
        @JSONField(name = "isVirtual")
        private Boolean isVirtual;
        @JSONField(name = "llmProvider")
        private String llmProvider;
        @JSONField(name = "llmModel")
        private String llmModel;
        @JSONField(name = "llmParams")
        private java.util.Map<String, Object> llmParams;
        @JSONField(name = "systemPrompt")
        private String systemPrompt;
        @JSONField(name = "temperature")
        private Double temperature;
        @JSONField(name = "maxHistoryLength")
        private Integer maxHistoryLength;
        @JSONField(name = "delegateMode")
        private String delegateMode;
        @JSONField(name = "status")
        private String status;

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

        public String getRoleId() {
            return roleId;
        }

        public void setRoleId(String roleId) {
            this.roleId = roleId;
        }

        public String getOrgId() {
            return orgId;
        }

        public void setOrgId(String orgId) {
            this.orgId = orgId;
        }

        public String getStrategy() {
            return strategy;
        }

        public void setStrategy(String strategy) {
            this.strategy = strategy;
        }

        public String getNodeId() {
            return nodeId;
        }

        public void setNodeId(String nodeId) {
            this.nodeId = nodeId;
        }

        public String getSceneGroupId() {
            return sceneGroupId;
        }

        public void setSceneGroupId(String sceneGroupId) {
            this.sceneGroupId = sceneGroupId;
        }

        public List<String> getCapabilities() {
            return capabilities;
        }

        public void setCapabilities(List<String> capabilities) {
            this.capabilities = capabilities;
        }

        public java.util.Map<String, Object> getMetadata() {
            return metadata;
        }

        public void setMetadata(java.util.Map<String, Object> metadata) {
            this.metadata = metadata;
        }

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public Boolean getIsVirtual() {
            return isVirtual;
        }

        public void setIsVirtual(Boolean isVirtual) {
            this.isVirtual = isVirtual;
        }

        public String getLlmProvider() {
            return llmProvider;
        }

        public void setLlmProvider(String llmProvider) {
            this.llmProvider = llmProvider;
        }

        public String getLlmModel() {
            return llmModel;
        }

        public void setLlmModel(String llmModel) {
            this.llmModel = llmModel;
        }

        public java.util.Map<String, Object> getLlmParams() {
            return llmParams;
        }

        public void setLlmParams(java.util.Map<String, Object> llmParams) {
            this.llmParams = llmParams;
        }

        public String getSystemPrompt() {
            return systemPrompt;
        }

        public void setSystemPrompt(String systemPrompt) {
            this.systemPrompt = systemPrompt;
        }

        public Double getTemperature() {
            return temperature;
        }

        public void setTemperature(Double temperature) {
            this.temperature = temperature;
        }

        public Integer getMaxHistoryLength() {
            return maxHistoryLength;
        }

        public void setMaxHistoryLength(Integer maxHistoryLength) {
            this.maxHistoryLength = maxHistoryLength;
        }

        public String getDelegateMode() {
            return delegateMode;
        }

        public void setDelegateMode(String delegateMode) {
            this.delegateMode = delegateMode;
        }

        public String getStatus() {
            return status;
        }

        public void setStatus(String status) {
            this.status = status;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            String p = "agents[" + idx + "].";
            DtoValidators.required(errs, p + "agentId", agentId, 160);
            DtoValidators.optional(errs, p + "name", name, 255);
            DtoValidators.optional(errs, p + "role", role, 64);
            DtoValidators.optional(errs, p + "roleId", roleId, 128);
            DtoValidators.optional(errs, p + "orgId", orgId, 128);
            DtoValidators.optional(errs, p + "strategy", strategy, 64);
            DtoValidators.optional(errs, p + "nodeId", nodeId, 128);
            DtoValidators.optional(errs, p + "sceneGroupId", sceneGroupId, 128);
            DtoValidators.oneOf(errs, p + "type", type, AGENT_TYPES);
            DtoValidators.optional(errs, p + "llmProvider", llmProvider, 64);
            DtoValidators.optional(errs, p + "llmModel", llmModel, 128);
            DtoValidators.oneOf(errs, p + "delegateMode", delegateMode, DELEGATE_MODES);
            return errs;
        }
    }

    public String getNodeId() {
        return nodeId;
    }

    public void setNodeId(String nodeId) {
        this.nodeId = nodeId;
    }

    public List<AgentDTO> getAgents() {
        return agents;
    }

    public void setAgents(List<AgentDTO> agents) {
        this.agents = agents;
    }

    /** D5：收全错误（§附B：{@code nodeId}、{@code agents[].agentId} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        DtoValidators.required(errs, "nodeId", nodeId, 128);
        if (agents != null) {
            for (int i = 0; i < agents.size(); i++) {
                AgentDTO a = agents.get(i);
                if (a != null) {
                    errs.addAll(a.validate(i));
                }
            }
        }
        return errs;
    }
}
