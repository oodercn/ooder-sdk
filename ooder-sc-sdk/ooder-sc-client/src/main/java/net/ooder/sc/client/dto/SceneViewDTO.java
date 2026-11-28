package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;
import java.util.Map;

/**
 * ★ T6.2（2026-10-10）：**场景实体查询响应 DTO**（下行强类型；{@code GET /api/sc/app/scene}）。
 *
 * <p>字段与 {@code SkillCenterRepository.sceneView}（+ {@code listScene} 追加的三类绑定）一一对应
 * （协议 §2.1.6）；与**请求** {@link SceneDTO} 分离，含只读字段 {@code rev/deleted/updatedAt}。</p>
 */
public class SceneViewDTO {

    @JSONField(name = "sceneId")
    public String sceneId;
    @JSONField(name = "sceneGroupId")
    public String sceneGroupId;
    @JSONField(name = "templateId")
    public String templateId;
    @JSONField(name = "name")
    public String name;
    @JSONField(name = "description")
    public String description;
    @JSONField(name = "processDefId")
    public String processDefId;
    @JSONField(name = "parentGroupId")
    public String parentGroupId;
    @JSONField(name = "category")
    public String category;
    @JSONField(name = "config")
    public Map<String, Object> config;
    @JSONField(name = "llmConfig")
    public Map<String, Object> llmConfig;
    @JSONField(name = "rev")
    public Long rev;
    @JSONField(name = "deleted")
    public Boolean deleted;
    @JSONField(name = "origin")
    public String origin;
    @JSONField(name = "updatedAt")
    public Long updatedAt;
    @JSONField(name = "participants")
    public List<ParticipantDTO> participants;
    @JSONField(name = "capabilityBindings")
    public List<CapBindingDTO> capabilityBindings;
    @JSONField(name = "knowledgeBindings")
    public List<KnowledgeBindingDTO> knowledgeBindings;

    /** 参与者：{@code {participantId, participantType, role}}。 */
    public static class ParticipantDTO {
        @JSONField(name = "participantId")
        public String participantId;
        @JSONField(name = "participantType")
        public String participantType;
        @JSONField(name = "role")
        public String role;
    }

    /** 能力绑定：{@code {capabilityId, agentId}}。 */
    public static class CapBindingDTO {
        @JSONField(name = "capabilityId")
        public String capabilityId;
        @JSONField(name = "agentId")
        public String agentId;
    }

    /** 知识绑定：{@code {kbId, layer, domain, classification}}。 */
    public static class KnowledgeBindingDTO {
        @JSONField(name = "kbId")
        public String kbId;
        @JSONField(name = "layer")
        public String layer;
        @JSONField(name = "domain")
        public String domain;
        @JSONField(name = "classification")
        public String classification;
    }
}
