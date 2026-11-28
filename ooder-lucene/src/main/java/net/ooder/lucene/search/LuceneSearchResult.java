package net.ooder.lucene.search;

import java.util.Map;

/**
 * Lucene检索结果模型。
 */
public class LuceneSearchResult {

    private String docId;
    private String kbId;
    private String title;
    private String content;
    private String highlightedContent;
    private float score;
    private String filePath;
    private String fileType;
    private String category;
    private Map<String, Object> metadata;

    public LuceneSearchResult() {}

    public LuceneSearchResult(String docId, String kbId, float score) {
        this.docId = docId;
        this.kbId = kbId;
        this.score = score;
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
    public String getHighlightedContent() { return highlightedContent; }
    public void setHighlightedContent(String highlightedContent) { this.highlightedContent = highlightedContent; }
    public float getScore() { return score; }
    public void setScore(float score) { this.score = score; }
    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }
    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
