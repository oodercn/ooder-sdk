package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 标准北向协议 v1.0 §2.1「nodeClient · 知识目录上报」请求 DTO（{@code kbs} → §2.1.5）。
 *
 * <p>语义（契约 §1.5）：{@code kbs} 字段缺失 ⇒ 不修改；{@code kbs: [] ⇒ 清空}；{@code kbs: [..]} ⇒ 全量覆盖。</p>
 */
public class ReportKbRequest {

    /** §附A：知识库部署形态值域。 */
    public static final List<String> DEPLOYMENTS = List.of("local", "remote");

    /** §附A：知识绑定主体类型值域。 */
    public static final List<String> SUBJECT_TYPES = List.of("SKILL", "AGENT", "NODE", "SCENE_GROUP");

    @JSONField(name = "kbs")
    private List<KbDTO> kbs;

    /** §2.1.5：知识库目录元素（补 5 项：documentCount / totalSize / chunkSize / chunkOverlap / tierKey）。 */
    public static class KbDTO {
        @JSONField(name = "kbId")
        private String kbId;
        @JSONField(name = "name")
        private String name;
        @JSONField(name = "description")
        private String description;
        @JSONField(name = "skillId")
        private String skillId;
        @JSONField(name = "ownerAgentId")
        private String ownerAgentId;
        @JSONField(name = "visibility")
        private String visibility;
        @JSONField(name = "sceneGroupId")
        private String sceneGroupId;
        @JSONField(name = "deployment")
        private String deployment;
        @JSONField(name = "indexPath")
        private String indexPath;
        @JSONField(name = "vfsPath")
        private String vfsPath;
        @JSONField(name = "embeddingModel")
        private String embeddingModel;
        @JSONField(name = "indexStatus")
        private String indexStatus;
        @JSONField(name = "category")
        private String category;
        @JSONField(name = "tierKey")
        private String tierKey;
        @JSONField(name = "documentCount")
        private Integer documentCount;
        @JSONField(name = "totalSize")
        private Long totalSize;
        @JSONField(name = "chunkSize")
        private Integer chunkSize;
        @JSONField(name = "chunkOverlap")
        private Integer chunkOverlap;
        @JSONField(name = "bindings")
        private List<BindingDTO> bindings;
        @JSONField(name = "origin")
        private String origin;

        public String getKbId() {
            return kbId;
        }

        public void setKbId(String kbId) {
            this.kbId = kbId;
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

        public String getSkillId() {
            return skillId;
        }

        public void setSkillId(String skillId) {
            this.skillId = skillId;
        }

        public String getOwnerAgentId() {
            return ownerAgentId;
        }

        public void setOwnerAgentId(String ownerAgentId) {
            this.ownerAgentId = ownerAgentId;
        }

        public String getVisibility() {
            return visibility;
        }

        public void setVisibility(String visibility) {
            this.visibility = visibility;
        }

        public String getSceneGroupId() {
            return sceneGroupId;
        }

        public void setSceneGroupId(String sceneGroupId) {
            this.sceneGroupId = sceneGroupId;
        }

        public String getDeployment() {
            return deployment;
        }

        public void setDeployment(String deployment) {
            this.deployment = deployment;
        }

        public String getIndexPath() {
            return indexPath;
        }

        public void setIndexPath(String indexPath) {
            this.indexPath = indexPath;
        }

        public String getVfsPath() {
            return vfsPath;
        }

        public void setVfsPath(String vfsPath) {
            this.vfsPath = vfsPath;
        }

        public String getEmbeddingModel() {
            return embeddingModel;
        }

        public void setEmbeddingModel(String embeddingModel) {
            this.embeddingModel = embeddingModel;
        }

        public String getIndexStatus() {
            return indexStatus;
        }

        public void setIndexStatus(String indexStatus) {
            this.indexStatus = indexStatus;
        }

        public String getCategory() {
            return category;
        }

        public void setCategory(String category) {
            this.category = category;
        }

        public String getTierKey() {
            return tierKey;
        }

        public void setTierKey(String tierKey) {
            this.tierKey = tierKey;
        }

        public Integer getDocumentCount() {
            return documentCount;
        }

        public void setDocumentCount(Integer documentCount) {
            this.documentCount = documentCount;
        }

        public Long getTotalSize() {
            return totalSize;
        }

        public void setTotalSize(Long totalSize) {
            this.totalSize = totalSize;
        }

        public Integer getChunkSize() {
            return chunkSize;
        }

        public void setChunkSize(Integer chunkSize) {
            this.chunkSize = chunkSize;
        }

        public Integer getChunkOverlap() {
            return chunkOverlap;
        }

        public void setChunkOverlap(Integer chunkOverlap) {
            this.chunkOverlap = chunkOverlap;
        }

        public List<BindingDTO> getBindings() {
            return bindings;
        }

        public void setBindings(List<BindingDTO> bindings) {
            this.bindings = bindings;
        }

        public String getOrigin() {
            return origin;
        }

        public void setOrigin(String origin) {
            this.origin = origin;
        }

        List<String> validate(int idx) {
            List<String> errs = new ArrayList<>();
            String p = "kbs[" + idx + "].";
            DtoValidators.required(errs, p + "kbId", kbId, 160);
            DtoValidators.optional(errs, p + "name", name, 255);
            DtoValidators.optional(errs, p + "skillId", skillId, 160);
            DtoValidators.optional(errs, p + "ownerAgentId", ownerAgentId, 160);
            DtoValidators.optional(errs, p + "visibility", visibility, 32);
            DtoValidators.optional(errs, p + "sceneGroupId", sceneGroupId, 128);
            DtoValidators.oneOf(errs, p + "deployment", deployment, DEPLOYMENTS);
            DtoValidators.optional(errs, p + "indexPath", indexPath, 512);
            DtoValidators.optional(errs, p + "vfsPath", vfsPath, 512);
            DtoValidators.optional(errs, p + "embeddingModel", embeddingModel, 128);
            DtoValidators.optional(errs, p + "indexStatus", indexStatus, 32);
            DtoValidators.optional(errs, p + "category", category, 64);
            DtoValidators.optional(errs, p + "tierKey", tierKey, 64);
            DtoValidators.optional(errs, p + "origin", origin, 128);
            if (bindings != null) {
                for (int i = 0; i < bindings.size(); i++) {
                    BindingDTO b = bindings.get(i);
                    if (b != null) {
                        errs.addAll(b.validate(p + "bindings[" + i + "]"));
                    }
                }
            }
            return errs;
        }
    }

    /** §2.1.5：知识绑定元素 {@code {subjectType, subjectId}}。 */
    public static class BindingDTO {
        @JSONField(name = "subjectType")
        private String subjectType;
        @JSONField(name = "subjectId")
        private String subjectId;

        public String getSubjectType() {
            return subjectType;
        }

        public void setSubjectType(String subjectType) {
            this.subjectType = subjectType;
        }

        public String getSubjectId() {
            return subjectId;
        }

        public void setSubjectId(String subjectId) {
            this.subjectId = subjectId;
        }

        List<String> validate(String prefix) {
            List<String> errs = new ArrayList<>();
            DtoValidators.required(errs, prefix + ".subjectType", subjectType, 32);
            DtoValidators.oneOf(errs, prefix + ".subjectType", subjectType, SUBJECT_TYPES);
            DtoValidators.required(errs, prefix + ".subjectId", subjectId, 160);
            return errs;
        }
    }

    public List<KbDTO> getKbs() {
        return kbs;
    }

    public void setKbs(List<KbDTO> kbs) {
        this.kbs = kbs;
    }

    /** D5：收全错误（§附B：{@code kbs[].kbId} 必填）。 */
    public List<String> validate() {
        List<String> errs = new ArrayList<>();
        if (kbs != null) {
            for (int i = 0; i < kbs.size(); i++) {
                KbDTO kb = kbs.get(i);
                if (kb != null) {
                    errs.addAll(kb.validate(i));
                }
            }
        }
        return errs;
    }
}
