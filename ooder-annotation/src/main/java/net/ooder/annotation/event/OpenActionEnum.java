package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum OpenActionEnum implements EventKey {

    CLICK("CLICK", "打开操作", "profile", "e", "src"),
    OPEN("OPEN", "打开", "profile", "target", "params");

    private String event;
    private String[] params;
    private String name;

    OpenActionEnum(String event, String name, String... args) {
        this.event = event;
        this.name = name;
        this.params = args;
    }

    @Override
    public String getEvent() {
        return event;
    }

    @Override
    public String[] getParams() {
        return params;
    }

    public String getName() {
        return name;
    }

    @Override
    public String toString() {
        return event;
    }
}
