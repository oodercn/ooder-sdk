package net.ooder.sdk.context;

/**
 * 上下文附件（D2 契约下沉：自 scene-engine {@code net.ooder.scene.core.context.ContextAttachment}
 * 迁入，内容零改动，仅包名变更）。
 *
 * <p>{@link ContentState} 表达内容驻留状态：FULL（正文在内存）→ SUMMARY_ONLY（仅摘要）→
 * UNLOADED（仅引用），由 {@link #unload()} / {@link #reload(String)} 驱动。</p>
 */
public class ContextAttachment {

    public enum ContentState {
        FULL,
        SUMMARY_ONLY,
        UNLOADED
    }

    private String id;
    private String type;
    private String label;
    private String summary;
    private String detailedContent;
    /** 文件格式：word/pdf/excel/html/txt/md/xlsx/csv（T2-3 新增，承接 pro 附件元数据） */
    private String format;
    /** 解析出的全文文本（可能很长，按需截断存储）（T2-3 新增） */
    private String rawText;
    /** VFS 归一化存储路径（T2-3 新增） */
    private String vfsPath;
    /** 字符数（T2-3 新增） */
    private int charCount;
    /** 文件大小（字节）（T2-3 新增） */
    private long fileSize;
    private String storageRef;
    private String icon;
    private int importance = 5;
    private long createTime;
    private long lastAccessTime;
    private ContentState state = ContentState.FULL;

    public ContextAttachment() {
        long now = System.currentTimeMillis();
        this.createTime = now;
        this.lastAccessTime = now;
    }

    public String getEffectiveContent() {
        if (state == null) state = ContentState.FULL;
        if (state == ContentState.FULL) {
            return detailedContent;
        } else if (state == ContentState.SUMMARY_ONLY) {
            return summary;
        } else {
            return "[附件已卸载，ID: " + id + "，请使用 read_component_content 工具加载]";
        }
    }

    public int estimateTokens() {
        String effective = getEffectiveContent();
        return effective != null ? (int) (effective.length() / 4.0) : 0;
    }

    public boolean hasDetailedContent() {
        return detailedContent != null && !detailedContent.isEmpty();
    }

    public boolean isFull() {
        return state == ContentState.FULL;
    }

    public boolean isSummaryOnly() {
        return state == ContentState.SUMMARY_ONLY;
    }

    public boolean isUnloaded() {
        return state == ContentState.UNLOADED;
    }

    public void unload() {
        if (state == ContentState.FULL) {
            state = ContentState.SUMMARY_ONLY;
        } else if (state == ContentState.SUMMARY_ONLY) {
            state = ContentState.UNLOADED;
        }
        this.lastAccessTime = System.currentTimeMillis();
    }

    public void reload(String content) {
        this.detailedContent = content;
        this.state = ContentState.FULL;
        this.lastAccessTime = System.currentTimeMillis();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getDetailedContent() { return detailedContent; }
    public void setDetailedContent(String detailedContent) { this.detailedContent = detailedContent; }
    /** T2-3：文件格式 */
    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }
    /** T2-3：解析出的全文文本 */
    public String getRawText() { return rawText; }
    public void setRawText(String rawText) { this.rawText = rawText; }
    /** T2-3：VFS 归一化存储路径 */
    public String getVfsPath() { return vfsPath; }
    public void setVfsPath(String vfsPath) { this.vfsPath = vfsPath; }
    /** T2-3：字符数 */
    public int getCharCount() { return charCount; }
    public void setCharCount(int charCount) { this.charCount = charCount; }
    /** T2-3：文件大小（字节） */
    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }
    public String getStorageRef() { return storageRef; }
    public void setStorageRef(String storageRef) { this.storageRef = storageRef; }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
    public int getImportance() { return importance; }
    public void setImportance(int importance) { this.importance = importance; }
    public long getCreateTime() { return createTime; }
    public void setCreateTime(long createTime) { this.createTime = createTime; }
    public long getLastAccessTime() { return lastAccessTime; }
    public void setLastAccessTime(long lastAccessTime) { this.lastAccessTime = lastAccessTime; }
    public ContentState getState() { return state; }
    public void setState(ContentState state) { this.state = state; }
}
