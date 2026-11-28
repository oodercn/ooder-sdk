package net.ooder.annotation.action;

import net.ooder.annotation.Enumstype;

public enum MQTTMethod implements Enumstype {
    setProperties("setProperties", "设置属性", "obj", "syncUI", "force"),
    connect("connect", "连接"),
    disconnect("disconnect", "断开连接"),
    subscribe("subscribe", "订阅"),
    unsubscribe("unsubscribe", "取消订阅"),
    publish("publish", "发布"),
    destroy("destroy", "销毁", "ignoreEffects", "purgeNow");

    private final String type;
    private final String name;
    private final String[] parameters;

    MQTTMethod(String type, String name, String... parameters) {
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
