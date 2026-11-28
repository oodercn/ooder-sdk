package net.ooder.annotation.action;

import net.ooder.annotation.Enumstype;

public enum DataBinderMethod implements Enumstype {
    setProperties("setProperties", "设置属性", "obj", "syncUI", "force"),
    updateValue("updateValue", "更新值"),
    resetValue("resetValue", "重置值"),
    clearValue("clearValue", "清空值"),
    updateDataFromUI("updateDataFromUI", "从UI更新数据"),
    updateDataToUI("updateDataToUI", "更新数据到UI"),
    getDirtied("getDirtied", "获取已修改项"),
    checkValid("checkValid", "检查有效性"),
    checkRequired("checkRequired", "检查必填项"),
    isDirtied("isDirtied", "是否已修改"),
    getData("getData", "获取数据"),
    setData("setData", "设置数据"),
    destroy("destroy", "销毁", "ignoreEffects", "purgeNow");

    private final String type;
    private final String name;
    private final String[] parameters;

    DataBinderMethod(String type, String name, String... parameters) {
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
