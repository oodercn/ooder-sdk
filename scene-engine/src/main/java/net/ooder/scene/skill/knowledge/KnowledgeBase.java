package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 知识库
 *
 * @author ooder
 * @since 2.3
 */
public class KnowledgeBase {

    public static final String VISIBILITY_PRIVATE = "private";
    public static final String VISIBILITY_PUBLIC = "public";

    /** 知识库ID */
    private String kbId;

    /** 知识库名称 */
    private String name;

    /** 知识库描述 */
    private String description;

    /** 所有者ID */
    private String ownerId;

    /** 可见性 */
    private String visibility;

    /** 嵌入模型 */
    private String embeddingModel;

    /** 分块大小 */
    private int chunkSize;

    /** 分块重叠 */
    private int chunkOverlap;

    /** 标签 */
    private List<String> tags;

    /** 创建时间 */
    private long createdAt;

    /** 更新时间 */
    private long updatedAt;

    /** 文档数量 */
    private int documentCount;

    /** 总大小 */
    private long totalSize;

    /** 索引状态 */
    private String indexStatus;

    /** 扩展属性 */
    private Map<String, Object> metadata;

    // ==================================================================
    // ★ 2026-09-15 补齐（远端 T1-3「分层与评测策略」提交遗漏的模型字段）：
    //   KnowledgeBaseServiceImpl.create/update 已按下列字段映射，但 KnowledgeBase 未随之扩展。
    // ==================================================================

    /** 分类（分层：domain / process / regulation 等） */
    private String category;

    /** 层级键（同层内的知识族标识） */
    private String tierKey;

    /** 评测策略：{@code {sampleRate, threshold(相似度阈值), cron?(暂不自动调度)}} —— Map 形态，
     *  与 {@code SqlKnowledgeRepository} 的 {@code serializeMap/deserializeMapOrNull} 对齐（类型以调用方为准） */
    private Map<String, Object> evalPolicy;

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getTierKey() { return tierKey; }
    public void setTierKey(String tierKey) { this.tierKey = tierKey; }

    public Map<String, Object> getEvalPolicy() { return evalPolicy; }
    public void setEvalPolicy(Map<String, Object> evalPolicy) { this.evalPolicy = evalPolicy; }

    /** ★ 绑定的流程定义ID列表 — 支持知识库与多个流程关联，LLM在流程上下文中自动加载关联知识库 */
    private List<String> processBindingIds;

    public KnowledgeBase() {}

    public KnowledgeBase(String kbId, String name, String ownerId) {
        this.kbId = kbId;
        this.name = name;
        this.ownerId = ownerId;
        this.visibility = VISIBILITY_PRIVATE;
        this.chunkSize = 500;
        this.chunkOverlap = 50;
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = System.currentTimeMillis();
    }

    // Getters and Setters
    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }

    public String getVisibility() { return visibility; }
    public void setVisibility(String visibility) { this.visibility = visibility; }

    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }

    public int getChunkSize() { return chunkSize; }
    public void setChunkSize(int chunkSize) { this.chunkSize = chunkSize; }

    public int getChunkOverlap() { return chunkOverlap; }
    public void setChunkOverlap(int chunkOverlap) { this.chunkOverlap = chunkOverlap; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }

    public int getDocumentCount() { return documentCount; }
    public void setDocumentCount(int documentCount) { this.documentCount = documentCount; }

    public long getTotalSize() { return totalSize; }
    public void setTotalSize(long totalSize) { this.totalSize = totalSize; }

    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    /** ★ 流程绑定 getter/setter */
    public List<String> getProcessBindingIds() { return processBindingIds; }
    public void setProcessBindingIds(List<String> processBindingIds) { this.processBindingIds = processBindingIds; }

    /** ★ 判断知识库是否绑定了指定流程 */
    public boolean isBoundToProcess(String processDefId) {
        return processBindingIds != null && processBindingIds.contains(processDefId);
    }

    /** ★ 添加流程绑定 */
    public void addProcessBinding(String processDefId) {
        if (processBindingIds == null) processBindingIds = new java.util.ArrayList<>();
        if (!processBindingIds.contains(processDefId)) processBindingIds.add(processDefId);
    }

    /** ★ 移除流程绑定 */
    public void removeProcessBinding(String processDefId) {
        if (processBindingIds != null) processBindingIds.remove(processDefId);
    }

    // 业务方法
    public boolean isPublic() {
        return VISIBILITY_PUBLIC.equals(visibility);
    }

    public void incrementDocumentCount() {
        this.documentCount++;
    }

    public void decrementDocumentCount() {
        this.documentCount--;
    }
}
