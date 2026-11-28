package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 知识库文档
 *
 * @author ooder
 * @since 2.3
 */
public class Document {

    public static final String SOURCE_UPLOAD = "upload";
    public static final String SOURCE_TEXT = "text";
    public static final String SOURCE_URL = "url";
    public static final String STATUS_PROCESSING = "processing";
    public static final String STATUS_INDEXED = "indexed";
    public static final String STATUS_FAILED = "failed";

    /** ★ 2026-09-14 四层知识体系分类：行业知识（L1） */
    public static final String CATEGORY_INDUSTRY = "industry";
    /** ★ 2026-09-14 四层知识体系分类：领域知识（L2） */
    public static final String CATEGORY_DOMAIN = "domain";
    /** ★ 2026-09-14 四层知识体系分类：流程经验知识（L3，由飞轮回流产出） */
    public static final String CATEGORY_PROCESS = "process";
    /** ★ 2026-09-14 四层知识体系分类：项目知识（L2 平级，项目私有） */
    public static final String CATEGORY_PROJECT = "project";

    /** 质量分默认值（未评测/无反馈时的中性基线） */
    public static final double DEFAULT_QUALITY_SCORE = 0.5;

    /** 文档ID */
    private String docId;

    /** 知识库ID */
    private String kbId;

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

    /** 创建时间 */
    private long createdAt;

    /** 更新时间 */
    private long updatedAt;

    /** 索引状态 */
    private String indexStatus;

    /** 分块数量 */
    private int chunkCount;

    /** 扩展属性 */
    private Map<String, Object> metadata;

    // ==================== ★ 2026-09-14 T1-1：四层知识体系与飞轮治理字段（全部可空兼容存量） ====================

    /** 知识分层：industry / domain / process / project（四层知识体系 L1-L2） */
    private String category;

    /** 质量分 0~1（评测 + 反馈加权，默认 0.5） */
    private double qualityScore = 0.5;

    /** 被检索命中次数（累计） */
    private int usageCount;

    /** 命中后被 LLM 采纳引用次数 */
    private int adoptCount;

    /** 版本号，内容变更 +1 */
    private int version = 1;

    /**
     * 血缘：{@code {sourceType: flow_archive|chat|manual|url,
     * sourceRef: processInstId|conversationId|filePath, createdBy, createdAt}}
     */
    private Map<String, Object> lineage;

    /** 若由候选池发布而来，回链候选 ID */
    private String candidateId;

    public Document() {}

    public Document(String docId, String kbId, String title, String content) {
        this.docId = docId;
        this.kbId = kbId;
        this.title = title;
        this.content = content;
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = System.currentTimeMillis();
    }

    // Getters and Setters
    public String getDocId() { return docId; }
    public void setDocId(String docId) { this.docId = docId; }

    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }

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

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }

    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }

    /**
     * 设置状态（与 setIndexStatus 相同）
     * @param status 状态
     */
    public void setStatus(String status) { this.indexStatus = status; }

    public int getChunkCount() { return chunkCount; }
    public void setChunkCount(int chunkCount) { this.chunkCount = chunkCount; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    // ---- ★ T1-1 新增字段访问器 ----

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public double getQualityScore() { return qualityScore; }
    public void setQualityScore(double qualityScore) { this.qualityScore = qualityScore; }

    public int getUsageCount() { return usageCount; }
    public void setUsageCount(int usageCount) { this.usageCount = usageCount; }

    public int getAdoptCount() { return adoptCount; }
    public void setAdoptCount(int adoptCount) { this.adoptCount = adoptCount; }

    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }

    public Map<String, Object> getLineage() { return lineage; }
    public void setLineage(Map<String, Object> lineage) { this.lineage = lineage; }

    public String getCandidateId() { return candidateId; }
    public void setCandidateId(String candidateId) { this.candidateId = candidateId; }

    /** 命中计数 +1（检索侧调用） */
    public void incrementUsage() { this.usageCount++; }

    /** 采纳计数 +1（LLM 引用侧调用） */
    public void incrementAdopt() { this.adoptCount++; }

    // 业务方法
    public void markProcessing() {
        this.indexStatus = STATUS_PROCESSING;
        this.updatedAt = System.currentTimeMillis();
    }

    public void markIndexed(int chunkCount) {
        this.indexStatus = STATUS_INDEXED;
        this.chunkCount = chunkCount;
        this.updatedAt = System.currentTimeMillis();
    }

    public void markFailed(String errorMessage) {
        this.indexStatus = STATUS_FAILED;
        this.updatedAt = System.currentTimeMillis();
    }

}
