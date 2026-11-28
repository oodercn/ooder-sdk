package net.ooder.scene.skill.knowledge;

import java.util.Map;

/**
 * 单文件批量解析结果 DTO — 对齐 tools.json 中 batch_parse_documents 期望的输出格式 {path, content, format, metadata}。
 *
 * <p>本类是 tools.json 期望输出的超集：额外携带 success/error/charCount/fileName 等内部字段，
 * 便于 Capability 层聚合统计与降级处理，同时保持与流程定义的兼容性。</p>
 *
 * @author ooder
 * @since 4.2.0
 */
public class BatchParseResult {

    /** VFS 路径（原始输入） */
    private String path;

    /** 解析后文本（Excel 为 JSON 结构化字符串，对齐 FileParseServiceImpl.parseExcel 输出） */
    private String content;

    /** 文件格式（pdf/word/excel/md/html/txt/csv/json/xml，取自 Document.type） */
    private String format;

    /** 从 path 提取的文件名 */
    private String fileName;

    /** 是否解析成功 */
    private boolean success;

    /** 失败原因（success=false 时填充） */
    private String error;

    /** 解析内容字符数 */
    private int charCount;

    /** 元数据（含 mimeType/fileSize/parsedAt/parserVersion，取自 Document.metadata 并补充） */
    private Map<String, Object> metadata;

    public BatchParseResult() {}

    /** 快速构造失败结果 */
    public static BatchParseResult failure(String path, String error) {
        BatchParseResult r = new BatchParseResult();
        r.path = path;
        r.fileName = extractFileName(path);
        r.success = false;
        r.error = error;
        r.charCount = 0;
        return r;
    }

    /** 快速构造成功结果 */
    public static BatchParseResult success(String path, String content, String format,
                                           Map<String, Object> metadata) {
        BatchParseResult r = new BatchParseResult();
        r.path = path;
        r.fileName = extractFileName(path);
        r.content = content;
        r.format = format;
        r.success = true;
        r.charCount = content != null ? content.length() : 0;
        r.metadata = metadata;
        return r;
    }

    private static String extractFileName(String path) {
        if (path == null) return "";
        int slash = path.lastIndexOf('/');
        int backslash = path.lastIndexOf('\\');
        int idx = Math.max(slash, backslash);
        return idx >= 0 ? path.substring(idx + 1) : path;
    }

    // Getters and Setters
    public String getPath() { return path; }
    public void setPath(String path) { this.path = path; }

    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }

    public String getFormat() { return format; }
    public void setFormat(String format) { this.format = format; }

    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }

    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public int getCharCount() { return charCount; }
    public void setCharCount(int charCount) { this.charCount = charCount; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
