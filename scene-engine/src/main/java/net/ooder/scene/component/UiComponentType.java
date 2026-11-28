package net.ooder.scene.component;

/**
 * UI组件类型枚举 — 统一散布在 FourSeparationEnhancedStep、EntityModelingStage、
 * AxureComponentMapper 等类中的 16+ 种组件类型字符串。
 *
 * <p>所有需要引用组件类型的代码应使用此枚举，避免硬编码字符串。</p>
 *
 * <h3>分类：</h3>
 * <ul>
 *   <li>容器类 — TREEGRID, FORMLAYOUT, TABS, TREEVIEW, NAV, LIST, GALLERY, DIV, BLOCK</li>
 *   <li>字段类 — INPUT, COMBOINPUT, CHECKBOX, RADIOBOX, DATEPICKER, MULTILINES, RICHEDITOR, FILEUPLOAD</li>
 *   <li>基础元素 — BUTTON, LABEL, IMAGE</li>
 * </ul>
 */
public enum UiComponentType {

    // ==================== 容器类 ====================
    TREEGRID("TREEGRID", "表格", "数据表格组件，支持列定义和数据行"),
    FORMLAYOUT("FORMLAYOUT", "表单", "表单布局组件，支持字段列表"),
    TABS("TABS", "标签页", "标签页面板组件，支持多面板"),
    TREEVIEW("TREEVIEW", "树视图", "树形展示组件，支持递归节点"),
    NAV("NAV", "导航", "导航树组件，支持导航项列表"),
    LIST("LIST", "列表", "列表组件"),
    GALLERY("GALLERY", "画廊", "画廊展示组件"),
    DIV("DIV", "容器", "通用块级容器"),
    BLOCK("BLOCK", "块", "矩形块容器"),

    // ==================== 字段类 ====================
    INPUT("INPUT", "输入框", "单行文本输入"),
    COMBOINPUT("COMBOINPUT", "下拉选择", "下拉选择输入"),
    CHECKBOX("CHECKBOX", "复选框", "布尔选择复选框"),
    RADIOBOX("RADIOBOX", "单选框", "枚举选择单选框"),
    DATEPICKER("DATEPICKER", "日期选择", "日期选择器"),
    MULTILINES("MULTILINES", "多行文本", "多行文本域"),
    RICHEDITOR("RICHEDITOR", "富文本", "富文本编辑器"),
    FILEUPLOAD("FILEUPLOAD", "文件上传", "文件上传组件"),

    // ==================== 基础元素 ====================
    BUTTON("BUTTON", "按钮", "操作按钮"),
    LABEL("LABEL", "标签", "文本标签"),
    IMAGE("IMAGE", "图片", "图片展示");

    private final String value;
    private final String label;
    private final String description;

    UiComponentType(String value, String label, String description) {
        this.value = value;
        this.label = label;
        this.description = description;
    }

    /**
     * 获取枚举值（大写字符串，如 "TREEGRID"）
     */
    public String getValue() {
        return value;
    }

    /**
     * 获取中文标签
     */
    public String getLabel() {
        return label;
    }

    /**
     * 获取描述
     */
    public String getDescription() {
        return description;
    }

    /**
     * 安全转换：根据字符串值获取枚举实例。
     * 找不到匹配时返回 null。
     *
     * @param value 组件类型字符串（如 "TREEGRID"），大小写不敏感
     * @return 匹配的枚举实例，或 null
     */
    public static UiComponentType fromValue(String value) {
        if (value == null) return null;
        String upper = value.toUpperCase();
        for (UiComponentType type : values()) {
            if (type.value.equals(upper)) {
                return type;
            }
        }
        return null;
    }

    /**
     * 安全转换：根据字符串值获取枚举实例，带默认值。
     *
     * @param value 组件类型字符串
     * @param defaultValue 找不到时的默认返回值
     * @return 匹配的枚举实例，或 defaultValue
     */
    public static UiComponentType fromValue(String value, UiComponentType defaultValue) {
        UiComponentType result = fromValue(value);
        return result != null ? result : defaultValue;
    }

    /**
     * 判断是否为字段类组件
     */
    public boolean isFormField() {
        return this == INPUT || this == COMBOINPUT || this == CHECKBOX
            || this == RADIOBOX || this == DATEPICKER || this == MULTILINES
            || this == RICHEDITOR || this == FILEUPLOAD;
    }

    /**
     * 判断是否为容器类组件
     */
    public boolean isContainer() {
        return this == TREEGRID || this == FORMLAYOUT || this == TABS
            || this == TREEVIEW || this == NAV || this == LIST
            || this == GALLERY || this == DIV || this == BLOCK;
    }
}
