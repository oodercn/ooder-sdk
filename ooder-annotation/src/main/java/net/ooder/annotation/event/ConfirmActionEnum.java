package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum ConfirmActionEnum implements EventKey {

    CLICK("CLICK", "确认操作", "profile", "e", "src"),
    CONFIRM("CONFIRM", "确认", "profile", "result"),
    CANCEL("CANCEL", "取消", "profile");

    private String event;
    private String[] params;
    private String name;

    ConfirmActionEnum(String event, String name, String... args) {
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
