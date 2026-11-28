package net.ooder.sc.client.dto;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.List;

/**
 * ★ T6.2（2026-10-10）：**知识库目录查询响应 DTO**（下行强类型）。
 *
 * <p>字段与 {@code SkillCenterRepository.kbView} 一一对应（协议 §2.1.5，含 T3.3 规模/分层列）；
 * 用于 {@code GET /api/sc/app/kb}（元素含 {@code bindings}）。</p>
 */
public class KbDTO {

    @JSONField(name = "kbId")
    public String kbId;
    @JSONField(name = "name")
    public String name;
    @JSONField(name = "description")
    public String description;
    @JSONField(name = "skillId")
    public String skillId;
    @JSONField(name = "ownerAgentId")
    public String ownerAgentId;
    @JSONField(name = "visibility")
    public String visibility;
    @JSONField(name = "sceneGroupId")
    public String sceneGroupId;
    @JSONField(name = "deployment")
    public String deployment;
    @JSONField(name = "indexPath")
    public String indexPath;
    @JSONField(name = "vfsPath")
    public String vfsPath;
    @JSONField(name = "indexStatus")
    public String indexStatus;
    @JSONField(name = "embeddingModel")
    public String embeddingModel;
    @JSONField(name = "category")
    public String category;
    @JSONField(name = "tierKey")
    public String tierKey;
    @JSONField(name = "documentCount")
    public Integer documentCount;
    @JSONField(name = "totalSize")
    public Long totalSize;
    @JSONField(name = "chunkSize")
    public Integer chunkSize;
    @JSONField(name = "chunkOverlap")
    public Integer chunkOverlap;
    @JSONField(name = "bindings")
    public List<KbBindingDTO> bindings;
    @JSONField(name = "rev")
    public Long rev;
    @JSONField(name = "deleted")
    public Boolean deleted;
    @JSONField(name = "origin")
    public String origin;
    @JSONField(name = "updatedAt")
    public Long updatedAt;

    /** 知识绑定元素：{@code {subjectType, subjectId}}。 */
    public static class KbBindingDTO {
        @JSONField(name = "subjectType")
        public String subjectType;
        @JSONField(name = "subjectId")
        public String subjectId;
    }
}
