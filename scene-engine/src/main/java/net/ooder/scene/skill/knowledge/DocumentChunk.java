package net.ooder.scene.skill.knowledge;

/**
 * 文档分块
 *
 * <p>文档分块是文档内容的片段，用于向量化和检索。</p>
 *
 * @author ooder
 * @since 2.3
 */
public class DocumentChunk {
    
    private String chunkId;
    private String docId;
    private String kbId;
    
    private int chunkIndex;
    private String content;
    
    private String vectorId;
    private int tokenCount;
    
    private long createdAt;
    
    // ★ L5.4.1: 位置追踪字段 — 向后兼容（默认值 0/-1 表示未计算）
    private int charOffset = 0;   // chunk在原文中的字符起始偏移
    private int charEnd = -1;     // chunk在原文中的字符结束偏移
    private int lineStart = 0;    // chunk起始行号（1-based）
    private int lineEnd = -1;     // chunk结束行号
    private String headingPath = "";  // 标题层级路径（如 "3.2.1 > 系统架构"）
    
    public DocumentChunk() {
        this.createdAt = System.currentTimeMillis();
    }
    
    public DocumentChunk(String chunkId, String docId, String kbId, int chunkIndex, String content) {
        this();
        this.chunkId = chunkId;
        this.docId = docId;
        this.kbId = kbId;
        this.chunkIndex = chunkIndex;
        this.content = content;
        this.tokenCount = estimateTokenCount(content);
    }
    
    // Getters and Setters
    
    public String getChunkId() { return chunkId; }
    public void setChunkId(String chunkId) { this.chunkId = chunkId; }
    
    public String getDocId() { return docId; }
    public void setDocId(String docId) { this.docId = docId; }
    
    public String getKbId() { return kbId; }
    public void setKbId(String kbId) { this.kbId = kbId; }
    
    public int getChunkIndex() { return chunkIndex; }
    public void setChunkIndex(int chunkIndex) { this.chunkIndex = chunkIndex; }
    
    public String getContent() { return content; }
    public void setContent(String content) { 
        this.content = content; 
        this.tokenCount = estimateTokenCount(content);
    }
    
    public String getVectorId() { return vectorId; }
    public void setVectorId(String vectorId) { this.vectorId = vectorId; }
    
    public int getTokenCount() { return tokenCount; }
    public void setTokenCount(int tokenCount) { this.tokenCount = tokenCount; }
    
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    
    // ★ L5.4.1: 位置追踪 getters/setters
    public int getCharOffset() { return charOffset; }
    public void setCharOffset(int charOffset) { this.charOffset = charOffset; }
    public int getCharEnd() { return charEnd; }
    public void setCharEnd(int charEnd) { this.charEnd = charEnd; }
    public int getLineStart() { return lineStart; }
    public void setLineStart(int lineStart) { this.lineStart = lineStart; }
    public int getLineEnd() { return lineEnd; }
    public void setLineEnd(int lineEnd) { this.lineEnd = lineEnd; }
    public String getHeadingPath() { return headingPath; }
    public void setHeadingPath(String headingPath) { this.headingPath = headingPath; }
    
    // Utility methods
    
    private int estimateTokenCount(String text) {
        if (text == null) return 0;
        return text.length() / 4;
    }
    
    public boolean hasVector() {
        return vectorId != null && !vectorId.isEmpty();
    }
}
