package net.ooder.lucene.index;

import java.util.*;

/**
 * Lucene索引文档模型。
 */
public class IndexDocument {

    private String docId;
    private String kbId;
    private String title;
    private String content;
    private String summary;
    private String filePath;
    private String vfsPath;
    private String fileType;
    private String category;
    private List<String> tags = new ArrayList<>();
    private String author;
    private long fileModified;
    private String fileFingerprint;
    private Map<String, Object> metadata = new HashMap<>();

    public IndexDocument() {}

    public IndexDocument(String docId, String kbId, String title, String content) {
        this.docId = docId;
        this.kbId = kbId;
        this.title = title;
        this.content = content;
        if (content != null && content.length() > 200) {
            this.summary = content.substring(0, 200);
        } else {
            this.summary = content;
        }
    }

    // Fluent setters
    public IndexDocument docId(String docId) { this.docId = docId; return this; }
    public IndexDocument kbId(String kbId) { this.kbId = kbId; return this; }
    public IndexDocument title(String title) { this.title = title; return this; }
    public IndexDocument content(String content) {
        this.content = content;
        if (content != null && content.length() > 200) this.summary = content.substring(0, 200);
        else this.summary = content;
        return this;
    }
    public IndexDocument filePath(String filePath) { this.filePath = filePath; return this; }
    public IndexDocument vfsPath(String vfsPath) { this.vfsPath = vfsPath; return this; }
    public IndexDocument fileType(String fileType) { this.fileType = fileType; return this; }
    public IndexDocument category(String category) { this.category = category; return this; }
    public IndexDocument tags(List<String> tags) { this.tags = tags; return this; }
    public IndexDocument author(String author) { this.author = author; return this; }
    public IndexDocument fileModified(long fileModified) { this.fileModified = fileModified; return this; }
    public IndexDocument fileFingerprint(String fp) { this.fileFingerprint = fp; return this; }
    public IndexDocument metadata(Map<String, Object> meta) { this.metadata = meta; return this; }

    // Getters
    public String getDocId() { return docId; }
    public String getKbId() { return kbId; }
    public String getTitle() { return title; }
    public String getContent() { return content; }
    public String getSummary() { return summary; }
    public String getFilePath() { return filePath; }
    public String getVfsPath() { return vfsPath; }
    public String getFileType() { return fileType; }
    public String getCategory() { return category; }
    public List<String> getTags() { return tags; }
    public String getAuthor() { return author; }
    public long getFileModified() { return fileModified; }
    public String getFileFingerprint() { return fileFingerprint; }
    public Map<String, Object> getMetadata() { return metadata; }

    public void setDocId(String docId) { this.docId = docId; }
    public void setKbId(String kbId) { this.kbId = kbId; }
    public void setTitle(String title) { this.title = title; }
    public void setContent(String content) { this.content = content; }
    public void setSummary(String summary) { this.summary = summary; }
    public void setFilePath(String filePath) { this.filePath = filePath; }
    public void setVfsPath(String vfsPath) { this.vfsPath = vfsPath; }
    public void setFileType(String fileType) { this.fileType = fileType; }
    public void setCategory(String category) { this.category = category; }
    public void setTags(List<String> tags) { this.tags = tags; }
    public void setAuthor(String author) { this.author = author; }
    public void setFileModified(long fileModified) { this.fileModified = fileModified; }
    public void setFileFingerprint(String fileFingerprint) { this.fileFingerprint = fileFingerprint; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
