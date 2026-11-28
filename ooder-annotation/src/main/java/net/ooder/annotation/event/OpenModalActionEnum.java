package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum OpenModalActionEnum implements EventKey {

    CLICK("CLICK", "打开模态框", "profile", "e", "src"),
    OPEN("OPEN", "打开", "profile", "options"),
    CLOSE("CLOSE", "关闭", "profile");

    private String event;
    private String[] params;
    private String name;

    OpenModalActionEnum(String event, String name, String... args) {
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
