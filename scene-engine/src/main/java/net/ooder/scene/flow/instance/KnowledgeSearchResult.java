package net.ooder.scene.flow.instance;

/**
 * 知识库检索结果 — 强类型 Bean 替代 Map<String, Object>
 *
 * <p>对应 KnowledgeCallRecord.results 中每个检索结果条目。
 * 使用 Fastjson2 完成序列化/反序列化，消除手工 Map 转换。</p>
 */
public class KnowledgeSearchResult {

    /** 相关性分数 (0.0 ~ 1.0) */
    private double score;
    /** 匹配片段文本 */
    private String snippet;
    /** 知识库路径 */
    private String path;
    /** 文档键名 */
    private String key;
    /** 文档标题 */
    private String title;
    /** 文档类型 */
    private String type;
    /** 文档大小 */
    private long size;
    /** 创建时间戳 */
    private long createdAt;
    /** 扩展属性 (少量动态字段) */
    private String extra;

    public KnowledgeSearchResult() {}

    public double getScore() { return score; }
    public void setScore(double score) { this.score = score; }
    public String getSnippet() { return snippet; }
    public void setSnippet(String snippet) { this.snippet = snippet; }
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }
    public String getKey() { return key; }
    public void setKey(String key) { this.key = key; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public long getSize() { return size; }
    public void setSize(long size) { this.size = size; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public String getExtra() { return extra; }
    public void setExtra(String extra) { this.extra = extra; }
}