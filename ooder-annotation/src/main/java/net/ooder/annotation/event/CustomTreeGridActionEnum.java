package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum CustomTreeGridActionEnum implements EventKey {

    CLICK("CLICK", "自定义树网格操作", "profile", "e", "src", "row"),
    DBLCLICK("DBLCLICK", "双击", "profile", "row", "e", "src"),
    COMMAND("COMMAND", "命令", "profile", "cmdkey", "row", "e", "src");

    private String event;
    private String[] params;
    private String name;

    CustomTreeGridActionEnum(String event, String name, String... args) {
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
