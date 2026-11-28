package net.ooder.annotation.action;

import net.ooder.annotation.Enumstype;

public enum MessageServiceMethod implements Enumstype {
    setProperties("setProperties", "设置属性", "obj", "syncUI", "force"),
    broadcast("broadcast", "广播消息"),
    destroy("destroy", "销毁", "ignoreEffects", "purgeNow");

    private final String type;
    private final String name;
    private final String[] parameters;

    MessageServiceMethod(String type, String name, String... parameters) {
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
