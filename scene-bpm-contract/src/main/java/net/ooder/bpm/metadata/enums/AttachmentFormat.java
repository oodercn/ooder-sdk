package net.ooder.bpm.metadata.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 附件格式枚举 — 定义支持的附件文件格式。
 */
public enum AttachmentFormat implements TypedEnum {

    WORD("word","Word文档","Microsoft Word格式"),
    EXCEL("excel","Excel表格","Microsoft Excel格式"),
    PDF("pdf","PDF文档","Adobe PDF格式"),
    HTML("html","HTML","HTML网页格式"),
    CSV("csv","CSV","CSV逗号分隔格式"),
    FIGMA("figma","Figma","Figma设计稿");

    private final String code;
    private final String label;
    private final String description;

    AttachmentFormat(String code, String label, String description) {
        this.code = code;
        this.label = label;
        this.description = description;
    }

    @JsonValue
    @Override
    public String getCode() { return code; }

    @Override
    public String getLabel() { return label; }

    @Override
    public String getDescription() { return description; }

    @JsonCreator
    public static AttachmentFormat fromCode(String code) {
        for (AttachmentFormat v : values()) {
            if (v.code.equals(code)) return v;
        }
        return null;
    }

    public static AttachmentFormat fromConfigValue(String value, AttachmentFormat defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        AttachmentFormat result = fromCode(value);
        return result != null ? result : defaultValue;
    }

    @Override
    public String toString() { return code; }
}