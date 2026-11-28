package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · 技能上报」请求 DTO（{@code skills} → §2.1.4）。
 *
 * <p>语义（契约 §1.5）：{@code skills} 字段<b>缺失 ⇒ 不修改</b>；{@code skills: [] ⇒ 清空</b>；
 * {@code skills: [..] ⇒ 全量覆盖</b>。</p>
 *
 * <p><b>版本口径</b>（§2.1.4）：{@code skillVersion} 为技能自身版本；{@code version} 为**提供者位**。</p>
 */
public class ReportSkillsRequest {

    @JSONField(name = "skills")
    private List<SkillDTO> skills;

    /** §2.1.4：技能元素（补 9 项：skillVersion / sceneId / groupId / description / timeout /
     *  asyncSupported / operations / capabilities / config + deleted 软删标记）。 */
    public static class SkillDTO {
        @JSONField(name = "skillId")
        private String skillId;
        @JSONField(name = "skillVersion")
        private String skillVersion;
        @JSONField(name = "version")
        private String version;
        @JSONField(name = "name")
        private String name;
        @JSONField(name = "kind")
        private String kind;
        @JSONField(name = "description")
        private String description;
        /**
         * 技能持有者 agentId。协议名为 {@code ownerAgentId}（§2.1.4）；
         * 历史报文用 {@code agentId} —— 由 {@code alternateNames} **统一兼容**（读入兼容、写出恒用协议名）。
         */
        @JSONField(name = "ownerAgentId", alternateNames = {"agentId"})
        private String ownerAgentId;
        @JSONField(name = "nodeId")
        private String nodeId;
        @JSONField(name = "sceneId")
        private String sceneId;
        @JSONField(name = "groupId")
        private String groupId;
        @JSONField(name = "timeout")
        private Integer timeout;
        @JSONField(name = "asyncSupported")
        private Boolean asyncSupported;
        @JSONField(name = "operations")
        private List<String> operations;
        @JSONField(name = "capabilities")
        private Map<String, Object> capabilities;
        @JSONField(name = "config")
        private Map<String, Object> config;
        @JSONField(name = "schema")
        private Map<String, Object> schema;
        @JSONField(name = "deleted")
        private Boolean deleted;
        @JSONField(name = "origin")
        private String origin;

        public String getSkillId() {
            return skillId;
        }

        public void setSkillId(String skillId) {
            this.skillId = skillId;
        }

        public String getSkillVersion() {
            return skillVersion;
        }

        public void setSkillVersion(String skillVersion) {
            this.skillVersion = skillVersion;
        }

        public String getVersion() {
            return version;
        }

        public void setVersion(String version) {
            this.version = version;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getKind() {
            return kind;
        }

        public void setKind(String kind) {
            this.kind = kind;
        }

        public String getDescription() {
            return description;
        }

        public void setDescription(String description) {
            this.description = description;
        }

        public String getOwnerAgentId() {
            return ownerAgentId;
        }

        public void setOwnerAgentId(String ownerAgentId) {
            this.ownerAgentId = ownerAgentId;
        }

        public String getNodeId() {
            return nodeId;
        }

        public void setNodeId(String nodeId) {
            this.nodeId = nodeId;
        }

        public String getSceneId() {
            return sceneId;
        }

        public void setSceneId(String sceneId) {
            this.sceneId = sceneId;
        }

        public String getGroupId() {
            return groupId;
        }

        public void setGroupId(String groupId) {
            this.groupId = groupId;
        }

        public Integer getTimeout() {
            return timeout;
        }

        public void setTimeout(Integer timeout) {
            this.timeout = timeout;
        }

        public Boolean getAsyncSupported() {
            return asyncSupported;
        }

        public void setAsyncSupported(Boolean asyncSupported) {
            this.asyncSupported = asyncSupported;
        }

        public List<String> getOperations() {
            return operations;
        }

        public void setOperations(List<String> operations) {
            this.operations = operations;
        }

        public Map<String, Object> getCapabilities() {
            return capabilities;
        }

        public void setCapabilities(Map<String, Object> capabilities) {
            this.capabilities = capabilities;
        }

        public Map<String, Object> getConfig() {
            return config;
        }

        public void setConfig(Map<String, Object> config) {
            this.config = config;
        }

        public Map<String, Object> getSchema() {
            return schema;
        }

        public void setSchema(Map<String, Object> schema) {
            this.schema = schema;
        }

        public Boolean getDeleted() {
            return deleted;
        }

        public void setDeleted(Boolean deleted) {
            this.deleted = deleted;
        }

        public String getOrigin() {
            return origin;
        }

        public void setOrigin(String origin) {
            this.origin = origin;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            String p = "skills[" + idx + "].";
            DtoValidators.required(errs, p + "skillId", skillId, 160);
            DtoValidators.optional(errs, p + "skillVersion", skillVersion, 128);
            DtoValidators.optional(errs, p + "version", version, 128);
            DtoValidators.optional(errs, p + "name", name, 255);
            DtoValidators.optional(errs, p + "kind", kind, 64);
            DtoValidators.optional(errs, p + "ownerAgentId", ownerAgentId, 160);
            DtoValidators.optional(errs, p + "nodeId", nodeId, 128);
            DtoValidators.optional(errs, p + "sceneId", sceneId, 160);
            DtoValidators.optional(errs, p + "groupId", groupId, 128);
            DtoValidators.optional(errs, p + "origin", origin, 128);
            return errs;
        }
    }

    public List<SkillDTO> getSkills() {
        return skills;
    }

    public void setSkills(List<SkillDTO> skills) {
        this.skills = skills;
    }

    /** D5：收全错误（§附B：{@code skills[].skillId} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        if (skills != null) {
            for (int i = 0; i < skills.size(); i++) {
                SkillDTO s = skills.get(i);
                if (s != null) {
                    errs.addAll(s.validate(i));
                }
            }
        }
        return errs;
    }
}
