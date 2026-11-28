package net.ooder.sdk.nlp.design;

/**
 * LLM输出的结构化字段描述符。
 * 替代Controller侧从llmMeta/MethodConfig/组件树等多处fallback提取字段的弱类型逻辑。
 */
public class FieldDescriptor {

    /** 字段英文名（对应entity属性名） */
    private String fieldName;

    /** 字段中文显示名 */
    private String caption;

    /** 字段Java类型：String/Double/Integer/Long/Date/LocalDate等 */
    private String fieldType;

    /** 前端组件类型：INPUT/COMBOINPUT/RICHEDITOR/CHECKBOX/FILEUPLOAD等 */
    private String componentType;

    public FieldDescriptor() {}

    public FieldDescriptor(String fieldName, String caption, String fieldType, String componentType) {
        this.fieldName = fieldName;
        this.caption = caption;
        this.fieldType = fieldType;
        this.componentType = componentType;
    }

    public String getFieldName() { return fieldName; }
    public void setFieldName(String fieldName) { this.fieldName = fieldName; }

    public String getCaption() { return caption; }
    public void setCaption(String caption) { this.caption = caption; }

    public String getFieldType() { return fieldType; }
    public void setFieldType(String fieldType) { this.fieldType = fieldType; }

    public String getComponentType() { return componentType; }
    public void setComponentType(String componentType) { this.componentType = componentType; }

    @Override
    public String toString() {
        return fieldName + "(" + fieldType + "): " + caption;
    }
}
