package net.ooder.bpm.metadata.annotation;

import net.ooder.annotation.ui.ComponentType;

/**
 * 字段类型归一化枚举 — 12 种标准字段类型。
 *
 * <p>归一 System 1（{@code ComponentType} + 各种数据选择注解）与 System 2（{@code @BpmField.type}）
 * 的字段类型定义，作为前端渲染的唯一事实来源。</p>
 *
 * <p>对应属性标准文档 §4.3 字段类型归一化枚举。</p>
 *
 * <ul>
 *   <li>{@link #TEXT} — 单行文本 (ComponentType.INPUT / BpmField.type=text)</li>
 *   <li>{@link #TEXTAREA} — 多行文本 (ComponentType.MULTILINES / BpmField.type=textarea)</li>
 *   <li>{@link #NUMBER} — 数字 (ComponentType.NUMBER / BpmField.type=number)</li>
 *   <li>{@link #BOOLEAN} — 布尔 (ComponentType.CHECKBOX / BpmField.type=checkbox)</li>
 *   <li>{@link #SELECT} — 下拉选择 (COMBOINPUT+enumClass / BpmField.type=select)</li>
 *   <li>{@link #MULTISELECT} — 多选 (COMBOINPUT + multiple)</li>
 *   <li>{@link #TREE} — 树形选择 (@TreeAnnotation / BpmField.type=tree)</li>
 *   <li>{@link #GRID} — 列表+表单CRUD (@TreeGridAnnotation / BpmField.type=grid)</li>
 *   <li>{@link #PICKER} — 弹出框选择 (@ComboPopAnnotation / BpmField.inputType=popbox)</li>
 *   <li>{@link #DYNAMIC_SELECT} — 动态字典 (@ComboGetterAnnotation / BpmField.inputType=getter)</li>
 *   <li>{@link #RADIO} — 单选组 (ComponentType.RADIO / BpmField.type=radio)</li>
 *   <li>{@link #DATE} — 日期 (ComponentType.DATEPICKER / BpmField.type=date)</li>
 * </ul>
 *
 * @since 1.1
 * @see PropertyGroup
 */
public enum FieldType {

    /** 单行文本 */
    TEXT("text", "单行文本", ComponentType.INPUT),

    /** 多行文本 */
    TEXTAREA("textarea", "多行文本", ComponentType.MULTILINES),

    /** 数字 (复用 INPUT，前端通过 type=number 渲染) */
    NUMBER("number", "数字", ComponentType.INPUT),

    /** 布尔 */
    BOOLEAN("boolean", "布尔", ComponentType.CHECKBOX),

    /** 下拉选择 (静态枚举) */
    SELECT("select", "下拉选择", ComponentType.COMBOINPUT),

    /** 多选 (复用 RADIOBOX 多选框) */
    MULTISELECT("multiselect", "多选", ComponentType.RADIOBOX),

    /** 树形选择 */
    TREE("tree", "树形选择", ComponentType.TREEVIEW),

    /** 列表+表单 CRUD (TreeGrid) */
    GRID("grid", "列表+表单", ComponentType.TREEGRID),

    /** 弹出框选择 */
    PICKER("picker", "弹出框选择", ComponentType.COMBOINPUT),

    /** 动态字典 (异步加载) */
    DYNAMIC_SELECT("dynamic-select", "动态字典", ComponentType.COMBOINPUT),

    /** 单选组 (复用 RADIOBOX) */
    RADIO("radio", "单选组", ComponentType.RADIOBOX),

    /** 日期 */
    DATE("date", "日期", ComponentType.DATEPICKER);

    private final String code;
    private final String displayName;
    private final ComponentType componentType;

    FieldType(String code, String displayName, ComponentType componentType) {
        this.code = code;
        this.displayName = displayName;
        this.componentType = componentType;
    }

    public String getCode() { return code; }
    public String getDisplayName() { return displayName; }
    public ComponentType getComponentType() { return componentType; }

    /**
     * 从 System 2 的 BpmField.type 字符串转换。
     *
     * @param bpmFieldType BpmField.type 值 (text/textarea/number/select/checkbox/section/grid/keyvalue/color/tree/radio/date)
     * @return 对应的 FieldType，未知返回 TEXT
     */
    public static FieldType fromBpmFieldType(String bpmFieldType) {
        if (bpmFieldType == null || bpmFieldType.isEmpty()) return TEXT;
        switch (bpmFieldType.toLowerCase()) {
            case "text": return TEXT;
            case "textarea": return TEXTAREA;
            case "number": return NUMBER;
            case "checkbox": return BOOLEAN;
            case "select": return SELECT;
            case "multiselect": return MULTISELECT;
            case "tree": return TREE;
            case "grid": return GRID;
            case "radio": return RADIO;
            case "date": return DATE;
            case "keyvalue":
            case "section":
            case "color":
            default: return TEXT;
        }
    }

    /**
     * 从 System 1 的 inputType 字符串转换。
     *
     * @param inputType inputType 值 (listbox/getter/popbox)
     * @return 对应的 FieldType，未知返回 null
     */
    public static FieldType fromInputType(String inputType) {
        if (inputType == null || inputType.isEmpty()) return null;
        switch (inputType.toLowerCase()) {
            case "listbox": return SELECT;
            case "getter": return DYNAMIC_SELECT;
            case "popbox": return PICKER;
            default: return null;
        }
    }
}
