package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum SelectActionEnum implements EventKey {

    SELECT("SELECT", "选择操作", "profile", "row", "e", "src"),
    SELECTED("SELECTED", "已选择", "profile", "row"),
    UNSELECT("UNSELECT", "取消选择", "profile", "row");

    private String event;
    private String[] params;
    private String name;

    SelectActionEnum(String event, String name, String... args) {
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
