package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;
import java.util.Map;

/**
 * ★ T6.2（2026-10-10）：**agent 镜像查询响应 DTO**（下行强类型）。
 *
 * <p>字段与 {@code SkillCenterRepository.agentView} 一一对应（协议 §2.3）；用于 {@code GET /api/sc/app/agents}。</p>
 */
public class AgentDTO {

    @JSONField(name = "agentId")
    public String agentId;
    @JSONField(name = "name")
    public String name;
    @JSONField(name = "role")
    public String role;
    @JSONField(name = "roleId")
    public String roleId;
    @JSONField(name = "orgId")
    public String orgId;
    @JSONField(name = "strategy")
    public String strategy;
    @JSONField(name = "nodeId")
    public String nodeId;
    /** ★ 2026-10-19：同一 agentId 的提供节点数（去重后目录口径）。 */
    @JSONField(name = "nodeCount")
    public Integer nodeCount;
    /** ★ 2026-10-19：提供节点列表（多副本/多节点同名 agent）。 */
    @JSONField(name = "nodes")
    public List<String> nodes;
    @JSONField(name = "sceneGroupId")
    public String sceneGroupId;
    @JSONField(name = "capabilities")
    public List<String> capabilities;
    @JSONField(name = "metadata")
    public Map<String, Object> metadata;
    @JSONField(name = "type")
    public String type;
    @JSONField(name = "isVirtual")
    public Boolean isVirtual;
    @JSONField(name = "llmProvider")
    public String llmProvider;
    @JSONField(name = "llmModel")
    public String llmModel;
    @JSONField(name = "llmParams")
    public Map<String, Object> llmParams;
    @JSONField(name = "systemPrompt")
    public String systemPrompt;
    @JSONField(name = "temperature")
    public Double temperature;
    @JSONField(name = "maxHistoryLength")
    public Integer maxHistoryLength;
    @JSONField(name = "delegateMode")
    public String delegateMode;
    @JSONField(name = "status")
    public String status;
    @JSONField(name = "syncAt")
    public Long syncAt;
}
