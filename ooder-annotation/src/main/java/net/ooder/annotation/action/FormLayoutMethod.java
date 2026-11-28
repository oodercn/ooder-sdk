package net.ooder.annotation.action;

import net.ooder.annotation.Enumstype;

public enum FormLayoutMethod implements Enumstype {
    // 从父类ood.UI继承的方法
    get("get", "获取元素", "index"),
    size("size", "获取大小"),
    boxing("boxing", "获取包装对象"),
    each("each", "遍历", "fun", "scope"),
    getRoot("getRoot", "获取根元素", "rtnPrf"),
    getRootNode("getRootNode", "获取根节点"),
    getContainer("getContainer", "获取容器", "subId"),
    setHost("setHost", "设置宿主", "value", "alias"),
    getHost("getHost", "获取宿主"),
    setAlias("setAlias", "设置别名", "alias"),
    getAlias("getAlias", "获取别名"),
    setProperties("setProperties", "设置属性", "obj", "syncUI", "force"),
    getProperties("getProperties", "获取属性"),
    getProperty("getProperty", "获取属性值", "key"),
    setProperty("setProperty", "设置属性值", "key", "value", "syncUI", "force"),
    getUIValue("getUIValue", "获取UI值"),
    setUIValue("setUIValue", "设置UI值", "value", "flag", "ignoreErr", "fromEvent"),
    getValue("getValue", "获取值"),
    setValue("setValue", "设置值", "value", "flag", "ignoreErr", "fromEvent"),
    resetValue("resetValue", "重置值", "fromEvent"),
    updateValue("updateValue", "更新值"),
    isDirtied("isDirtied", "是否已修改"),
    checkValid("checkValid", "检查有效性"),
    checkRequired("checkRequired", "检查必填项"),
    getFormValues("getFormValues", "获取表单值", "isAll"),
    getAllFormValues("getAllFormValues", "获取所有表单值", "isAll"),
    setFormValues("setFormValues", "设置表单值", "obj", "useNull"),
    clearErrors("clearErrors", "清除错误"),
    getChildren("getChildren", "获取子元素"),
    append("append", "追加元素", "target", "subId", "base", "callback"),
    removeChildren("removeChildren", "移除子元素", "subId", "destroy", "noRedraw"),
    destroyChildren("destroyChildren", "销毁子元素", "subId", "noRedraw"),
    setCustomStyle("setCustomStyle", "设置自定义样式", "obj", "target"),
    setCustomAttr("setCustomAttr", "设置自定义属性", "obj", "target"),
    getCustomStyle("getCustomStyle", "获取自定义样式", "target"),
    getCustomAttr("getCustomAttr", "获取自定义属性", "target"),
    serialize("serialize", "序列化", "pure", "host", "ignoreHost", "ignoreTpl", "ignoreChildren", "ignoreEvents", "ignoreEnv", "withValue", "withAlias", "withClass", "withHost", "withTpl", "withChildren", "withEvents", "withEnv", "withPrfId", "withPrfAlias"),
    toHtml("toHtml", "转换为HTML", "tpl", "data", "subId", "tplMarker", "htmlMarker"),
    render("render", "渲染", "force", "host", "subId", "callback"),
    activate("activate", "激活"),
    destroy("destroy", "销毁", "ignoreEffects", "purgeNow"),
    show("show", "显示", "parent", "subId", "left", "top", "callback", "ignoreEffects"),
    hide("hide", "隐藏", "ignoreEffects"),
    toggle("toggle", "切换显示/隐藏", "ignoreEffects"),
    isVisible("isVisible", "是否可见"),
    adjustLayout("adjustLayout", "响应式布局调整"),
    adjustResponsive("adjustResponsive", "响应式调整"),
    setScreenReaderLabel("setScreenReaderLabel", "设置屏幕阅读器标签", "label"),
    enableKeyboardNavigation("enableKeyboardNavigation", "启用键盘导航"),

    // FormLayout 特有方法 - 单元格操作
    getCellData("getCellData", "获取单元格数据", "cellId"),
    setCellData("setCellData", "设置单元格数据", "cellId", "data"),
    getCellComponent("getCellComponent", "获取单元格内子组件", "cellId"),

    // FormLayout 特有方法 - 行列操作
    insertRow("insertRow", "插入行", "index", "count"),
    removeRow("removeRow", "删除行", "index", "count"),
    insertCol("insertCol", "插入列", "index", "count"),
    removeCol("removeCol", "删除列", "index", "count"),
    moveRow("moveRow", "移动行", "from", "to"),
    moveCol("moveCol", "移动列", "from", "to"),
    setRowHeight("setRowHeight", "设置行高", "rowIndex", "height"),
    setColWidth("setColWidth", "设置列宽", "colIndex", "width"),

    // FormLayout 特有方法 - 合并单元格
    mergeCells("mergeCells", "合并单元格", "cellRange"),
    unmergeCells("unmergeCells", "取消合并", "cellRange"),

    // FormLayout 特有方法 - 表单穿透操作
    getFormValues2("getFormValues", "穿透获取表单值", "dirtiedOnly", "subId", "penetrate"),
    setFormValues2("setFormValues", "穿透设置表单值", "values", "subId", "penetrate"),
    getFormElements("getFormElements", "获取表单元素", "dirtiedOnly", "subId", "penetrate"),
    formClear("formClear", "清空表单", "subId", "penetrate"),
    formReset("formReset", "重置表单", "subId", "penetrate"),

    // FormLayout 特有方法 - 主题
    setTheme("setTheme", "设置主题", "theme"),
    getTheme("getTheme", "获取当前主题"),
    toggleDarkMode("toggleDarkMode", "切换暗黑模式"),

    // FormLayout 特有方法 - 无障碍
    enhanceAccessibility("enhanceAccessibility", "增强可访问性支持"),

    // FormLayout 特有方法 - 响应式
    getBreakpoint("getBreakpoint", "获取当前断点");

    private final String type;
    private final String name;
    private final String[] parameters;

    FormLayoutMethod(String type, String name, String... parameters) {
        this.type = type;
        this.name = name;
        this.parameters = parameters;
    }

    @Override
    public String getType() {
        return type;
    }

    @Override
    public String getName() {
        return name;
    }

    public String[] getParameters() {
        return parameters;
    }
}