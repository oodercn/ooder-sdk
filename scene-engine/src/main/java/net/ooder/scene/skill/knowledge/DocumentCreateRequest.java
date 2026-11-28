package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 文档创建请求
 *
 * @author ooder
 * @since 2.3
 */
public class DocumentCreateRequest {

    /** 文档标题 */
    private String title;

    /** 文档内容 */
    private String content;

    /** 文档类型 */
    private String type;

    /** 文档来源 */
    private String source;

    /** 来源URL */
    private String sourceUrl;

    /** 文件路径 */
    private String filePath;

    /** MIME类型 */
    private String mimeType;

    /** 文件大小 */
    private long fileSize;

    /** 标签 */
    private List<String> tags;

    /** 扩展属性 */
    private Map<String, Object> metadata;

    public DocumentCreateRequest() {}

    // Getters and Setters
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getType() { return type; }
    public void setType(String type) { this.type = type; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getSourceUrl() { return sourceUrl; }
    public void setSourceUrl(String sourceUrl) { this.sourceUrl = sourceUrl; }

    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }

    public String getMimeType() { return mimeType; }
    public void setMimeType(String mimeType) { this.mimeType = mimeType; }

    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    // ==================================================================
    // ★ 2026-09-15 补齐（远端 T1-2/T4/T5 提交遗漏的模型字段扩展）：
    //   KnowledgeBaseServiceImpl.addDocument 与 KnowledgeCandidateServiceImpl.publish
    //   已按下列字段映射，但配套的 Request 模型未随之提交，导致 scene-engine 编译不通过。
    //   字段语义见 docs/agent-workflow-kb-unified-design-20260914.md（分层/血缘/质量分）。
    // ==================================================================

    /** 分类（分层：domain / process / regulation 等） */
    private String category;

    /** 来源候选 ID（由知识候选发布而来时回填，便于血缘回溯） */
    private String candidateId;

    /** 血缘快照（来源类型/来源引用/候选/审核人等） */
    private Map<String, Object> lineage;

    /** 质量分（null 表示使用 Document 默认值） */
    private Double qualityScore;

    /** 版本号（null 或 <=0 表示使用 Document 默认值） */
    private Integer version;

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getCandidateId() { return candidateId; }
    public void setCandidateId(String candidateId) { this.candidateId = candidateId; }

    public Map<String, Object> getLineage() { return lineage; }
    public void setLineage(Map<String, Object> lineage) { this.lineage = lineage; }

    public Double getQualityScore() { return qualityScore; }
    public void setQualityScore(Double qualityScore) { this.qualityScore = qualityScore; }

    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
}
