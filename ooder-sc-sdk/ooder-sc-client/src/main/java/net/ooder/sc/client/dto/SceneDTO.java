package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ★ 协议契约 DTO（2026-10-10 约定 · 多层嵌套双向交互样板）。
 *
 * <h3>为什么用 DTO 而不是 Map（审计结论）</h3>
 * <p>此前服务端/客户端全部 {@code Map<String,Object>} 手写 {@code put/get} ——
 * 字段名拼写错误**不编译报错、只在运行时静默 null**，无法保证"双端字段名逐字一致"。
 * 本 DTO 把协议字段**类型化 + 显式钉名 + 边界校验**。</p>
 *
 * <h3>约定（后期所有任务遵循）</h3>
 * <ul>
 *   <li><b>D2</b> 每字段 {@code @JSONField(name=…)} 显式钉名（字段名即协议，防重构改名破坏契约）；</li>
 *   <li><b>D3</b> 多层数据用嵌套 DTO（本类 ⊃ {@code List<ParticipantDTO>} / {@code List<CapBindingDTO>}），
 *       禁止 {@code Map} 嵌套；</li>
 *   <li><b>D4</b> 统一 fastjson2 序列化/反序列化；</li>
 *   <li><b>D5</b> {@link #validate()} 返回**全部**错误（收全，不 fail-fast）⇒ 服务端 400 + 原因清单；</li>
 *   <li><b>D6</b> 枚举值域在 DTO 内定义并校验；</li>
 *   <li><b>D8</b> 长度上限与 DDL 逐字对齐，越界即拒（不靠 DB 截断）。</li>
 * </ul>
 */
public class SceneDTO {

    /** D6：参与者类型值域。 */
    public static final List<String> PARTICIPANT_TYPES = List.of("AGENT", "HUMAN", "NODE");

    // ---- D8：与 SC_SCENE 的 VARCHAR 长度逐字对齐 ----
    private static final int LEN_ID = 160;
    private static final int LEN_GROUP = 128;
    private static final int LEN_NAME = 255;

    @JSONField(name = "sceneId")
    private String sceneId;
    @JSONField(name = "sceneGroupId")
    private String sceneGroupId;
    @JSONField(name = "templateId")
    private String templateId;
    @JSONField(name = "name")
    private String name;
    @JSONField(name = "description")
    private String description;
    @JSONField(name = "processDefId")
    private String processDefId;
    @JSONField(name = "parentGroupId")
    private String parentGroupId;
    @JSONField(name = "category")
    private String category;
    @JSONField(name = "config")
    private Map<String, Object> config;
    @JSONField(name = "llmConfig")
    private Map<String, Object> llmConfig;
    @JSONField(name = "tenant")
    private String tenant;
    @JSONField(name = "origin")
    private String origin;
    @JSONField(name = "participants")
    private List<ParticipantDTO> participants;
    @JSONField(name = "capabilityBindings")
    private List<CapBindingDTO> capabilityBindings;
    /** §2.1.6：场景的**第三类绑定** —— 知识绑定（此前缺失，审计 P-3）。 */
    @JSONField(name = "knowledgeBindings")
    private List<KnowledgeBindingDTO> knowledgeBindings;

    /** 场景参与者（D3：嵌套 DTO）。 */
    public static class ParticipantDTO {
        @JSONField(name = "participantId")
        private String participantId;
        @JSONField(name = "participantType")
        private String participantType;
        @JSONField(name = "role")
        private String role;

        public String getParticipantId() {
            return participantId;
        }

        public void setParticipantId(String participantId) {
            this.participantId = participantId;
        }

        public String getParticipantType() {
            return participantType;
        }

        public void setParticipantType(String participantType) {
            this.participantType = participantType;
        }

        public String getRole() {
            return role;
        }

        public void setRole(String role) {
            this.role = role;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            if (isBlank(participantId)) {
                errs.add("participants[" + idx + "].participantId 必填");
            } else if (participantId.length() > LEN_ID) {
                errs.add("participants[" + idx + "].participantId 超长(>" + LEN_ID + ")");
            }
            if (participantType != null && !participantType.isEmpty()
                    && !PARTICIPANT_TYPES.contains(participantType.toUpperCase())) {
                errs.add("participants[" + idx + "].participantType 非法(仅 " + PARTICIPANT_TYPES + ")");
            }
            return errs;
        }
    }

    /** 场景能力绑定（D3：嵌套 DTO）。 */
    public static class CapBindingDTO {
        @JSONField(name = "capabilityId")
        private String capabilityId;
        @JSONField(name = "agentId")
        private String agentId;

        public String getCapabilityId() {
            return capabilityId;
        }

        public void setCapabilityId(String capabilityId) {
            this.capabilityId = capabilityId;
        }

        public String getAgentId() {
            return agentId;
        }

        public void setAgentId(String agentId) {
            this.agentId = agentId;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            if (isBlank(capabilityId)) {
                errs.add("capabilityBindings[" + idx + "].capabilityId 必填");
            } else if (capabilityId.length() > LEN_ID) {
                errs.add("capabilityBindings[" + idx + "].capabilityId 超长(>" + LEN_ID + ")");
            }
            return errs;
        }
    }

    /** 场景知识绑定（§2.1.6：{@code {kbId, layer, domain, classification}}；D3：嵌套 DTO）。 */
    public static class KnowledgeBindingDTO {
        @JSONField(name = "kbId")
        private String kbId;
        @JSONField(name = "layer")
        private String layer;
        @JSONField(name = "domain")
        private String domain;
        @JSONField(name = "classification")
        private String classification;

        public String getKbId() {
            return kbId;
        }

        public void setKbId(String kbId) {
            this.kbId = kbId;
        }

        public String getLayer() {
            return layer;
        }

        public void setLayer(String layer) {
            this.layer = layer;
        }

        public String getDomain() {
            return domain;
        }

        public void setDomain(String domain) {
            this.domain = domain;
        }

        public String getClassification() {
            return classification;
        }

        public void setClassification(String classification) {
            this.classification = classification;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            if (isBlank(kbId)) {
                errs.add("knowledgeBindings[" + idx + "].kbId 必填");
            } else if (kbId.length() > LEN_ID) {
                errs.add("knowledgeBindings[" + idx + "].kbId 超长(>" + LEN_ID + ")");
            }
            return errs;
        }
    }

    /**
     * D5：**收全**校验错误（不 fail-fast）。
     *
     * @return 错误清单；空表示通过
     */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        if (isBlank(sceneId)) {
            errs.add("sceneId 必填");
        } else if (sceneId.length() > LEN_ID) {
            errs.add("sceneId 超长(>" + LEN_ID + ")");
        }
        if (sceneGroupId != null && sceneGroupId.length() > LEN_GROUP) {
            errs.add("sceneGroupId 超长(>" + LEN_GROUP + ")");
        }
        if (name != null && name.length() > LEN_NAME) {
            errs.add("name 超长(>" + LEN_NAME + ")");
        }
        if (templateId != null && templateId.length() > LEN_ID) {
            errs.add("templateId 超长(>" + LEN_ID + ")");
        }
        if (participants != null) {
            for (int i = 0; i < participants.size(); i++) {
                ParticipantDTO p = participants.get(i);
                if (p != null) {
                    errs.addAll(p.validate(i));
                }
            }
        }
        if (capabilityBindings != null) {
            for (int i = 0; i < capabilityBindings.size(); i++) {
                CapBindingDTO c = capabilityBindings.get(i);
                if (c != null) {
                    errs.addAll(c.validate(i));
                }
            }
        }
        if (knowledgeBindings != null) {
            for (int i = 0; i < knowledgeBindings.size(); i++) {
                KnowledgeBindingDTO k = knowledgeBindings.get(i);
                if (k != null) {
                    errs.addAll(k.validate(i));
                }
            }
        }
        return errs;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    // ==================== getters / setters ====================

    public String getSceneId() {
        return sceneId;
    }

    public void setSceneId(String sceneId) {
        this.sceneId = sceneId;
    }

    public String getSceneGroupId() {
        return sceneGroupId;
    }

    public void setSceneGroupId(String sceneGroupId) {
        this.sceneGroupId = sceneGroupId;
    }

    public String getTemplateId() {
        return templateId;
    }

    public void setTemplateId(String templateId) {
        this.templateId = templateId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getProcessDefId() {
        return processDefId;
    }

    public void setProcessDefId(String processDefId) {
        this.processDefId = processDefId;
    }

    public String getParentGroupId() {
        return parentGroupId;
    }

    public void setParentGroupId(String parentGroupId) {
        this.parentGroupId = parentGroupId;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Map<String, Object> getConfig() {
        return config;
    }

    public void setConfig(Map<String, Object> config) {
        this.config = config;
    }

    public Map<String, Object> getLlmConfig() {
        return llmConfig;
    }

    public void setLlmConfig(Map<String, Object> llmConfig) {
        this.llmConfig = llmConfig;
    }

    public String getTenant() {
        return tenant;
    }

    public void setTenant(String tenant) {
        this.tenant = tenant;
    }

    public String getOrigin() {
        return origin;
    }

    public void setOrigin(String origin) {
        this.origin = origin;
    }

    public List<ParticipantDTO> getParticipants() {
        return participants;
    }

    public void setParticipants(List<ParticipantDTO> participants) {
        this.participants = participants;
    }

    public List<CapBindingDTO> getCapabilityBindings() {
        return capabilityBindings;
    }

    public void setCapabilityBindings(List<CapBindingDTO> capabilityBindings) {
        this.capabilityBindings = capabilityBindings;
    }

    public List<KnowledgeBindingDTO> getKnowledgeBindings() {
        return knowledgeBindings;
    }

    public void setKnowledgeBindings(List<KnowledgeBindingDTO> knowledgeBindings) {
        this.knowledgeBindings = knowledgeBindings;
    }
}
