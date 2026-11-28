package net.ooder.domain.spi.modeling;

/**
 * ★ 2026-11-16（formAgent × DSM 重构 M0）：**模型字段规格**。
 *
 * <p>"视图优先 / 表优先 / 模型优先 / 逆向"四条来源统一到此结构后再生成产物；
 * 与 {@link TableColumn} 的区别是：本类只描述业务语义（类型/必填/控件/字典），
 * 不携带物理表的索引、默认值等存储细节。</p>
 */
public class ModelField {

    /** 字段名（小驼峰，如 {@code leaveType}）。 */
    private String name;
    private String label;
    /** Java 类型名（如 {@code String}/{@code java.util.Date}/{@code BigDecimal}）。 */
    private String javaType;
    /** 归一后的数据库类型（如 {@code VARCHAR}/{@code DECIMAL}）。 */
    private String dbType;
    /** 表单控件类型，与 formSchema 口径一致。 */
    private String widget;
    private String dictCode;
    private boolean required;
    /** 主键/审计等默认隐藏字段。 */
    private boolean hidden;
    private Integer length;
    private Integer precision;
    private Integer scale;
    private String comment;
    /** 枚举/下拉候选值（逆向与字典建模回填，保持"设计态=运行态"）。 */
    private java.util.List<String> options = new java.util.ArrayList<>();
    /** 设计态栅格占位（跨列数，空/1 = 单列）。 */
    private Integer span;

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

    public String getJavaType() {
        return javaType;
    }

    public void setJavaType(String javaType) {
        this.javaType = javaType;
    }

    public String getDbType() {
        return dbType;
    }

    public void setDbType(String dbType) {
        this.dbType = dbType;
    }

    public String getWidget() {
        return widget;
    }

    public void setWidget(String widget) {
        this.widget = widget;
    }

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public boolean isRequired() {
        return required;
    }

    public void setRequired(boolean required) {
        this.required = required;
    }

    public boolean isHidden() {
        return hidden;
    }

    public void setHidden(boolean hidden) {
        this.hidden = hidden;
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

    public String getComment() {
        return comment;
    }

    public void setComment(String comment) {
        this.comment = comment;
    }

    public java.util.List<String> getOptions() {
        return options;
    }

    public void setOptions(java.util.List<String> options) {
        this.options = options == null ? new java.util.ArrayList<>() : options;
    }

    public Integer getSpan() {
        return span;
    }

    public void setSpan(Integer span) {
        this.span = span;
    }
}
