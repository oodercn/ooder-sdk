package net.ooder.domain.spi.modeling;

import java.util.ArrayList;
import java.util.List;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M0）：**表列规格**。
 *
 * <p>"数据库表优先"路线的列级契约：DDL 解析、表结构维护、表→表单映射共用同一份结构。
 * 本类零依赖（仅 JDK），Jackson 可直接按属性名序列化。</p>
 *
 * <h3>字段口径</h3>
 * <ul>
 *   <li>{@code dbType} —— 原样保留 DDL 里的类型文本（如 {@code VARCHAR(64)}），回吐 SQL 用它；</li>
 *   <li>{@code dataType} —— 归一后的类型词（如 {@code VARCHAR}），用于映射；</li>
 *   <li>{@code fieldType} —— 目标表单控件类型（{@code text/textarea/number/amount/date/select/switch}），
 *       与平台 formSchema 的字段类型口径一致；</li>
 *   <li>{@code dictCode} —— 可选字典编码（模型优先/字典归集时写入）。</li>
 * </ul>
 */
public class TableColumn {

    private String name;
    private String label;
    private String dbType;
    private String dataType;
    private Integer length;
    private Integer precision;
    private Integer scale;
    private boolean nullable = true;
    private boolean primaryKey;
    private boolean autoIncrement;
    private String defaultValue;
    private String comment;
    private String fieldType;
    private String dictCode;
    private List<String> options = new ArrayList<>();

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getDbType() {
        return dbType;
    }

    public void setDbType(String dbType) {
        this.dbType = dbType;
    }

    public String getDataType() {
        return dataType;
    }

    public void setDataType(String dataType) {
        this.dataType = dataType;
    }

    public Integer getLength() {
        return length;
    }

    public void setLength(Integer length) {
        this.length = length;
    }

    public Integer getPrecision() {
        return precision;
    }

    public void setPrecision(Integer precision) {
        this.precision = precision;
    }

    public Integer getScale() {
        return scale;
    }

    public void setScale(Integer scale) {
        this.scale = scale;
    }

    public boolean isNullable() {
        return nullable;
    }

    public void setNullable(boolean nullable) {
        this.nullable = nullable;
    }

    public boolean isPrimaryKey() {
        return primaryKey;
    }

    public void setPrimaryKey(boolean primaryKey) {
        this.primaryKey = primaryKey;
    }

    public boolean isAutoIncrement() {
        return autoIncrement;
    }

    public void setAutoIncrement(boolean autoIncrement) {
        this.autoIncrement = autoIncrement;
    }

    public String getDefaultValue() {
        return defaultValue;
    }

    public void setDefaultValue(String defaultValue) {
        this.defaultValue = defaultValue;
    }

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public String getFieldType() {
        return fieldType;
    }

    public void setFieldType(String fieldType) {
        this.fieldType = fieldType;
    }

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public List<String> getOptions() {
        return options;
    }

    public void setOptions(List<String> options) {
        this.options = options == null ? new ArrayList<>() : options;
    }
}
