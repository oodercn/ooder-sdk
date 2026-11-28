package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum TimerEventEnum implements EventKey {
    onTime("onTime", "定时触发", "profile", "threadId"),
    onStart("onStart", "启动", "profile", "threadId"),
    onSuspend("onSuspend", "暂停", "profile", "threadId"),
    onEnd("onEnd", "结束", "profile", "threadId");

    private String event;
    private String[] params;
    private String name;

    TimerEventEnum(String event, String name, String... args) {
        this.event = event;
        this.name = name;
        this.params = args;
    }

    public void setEvent(String event) {
        this.event = event;
    }

    @Override
    public String[] getParams() {
        return params;
    }

    public void setParams(String[] params) {
        this.params = params;
    }

    @Override
    public String getEvent() {
        return event;
    }

    public String getName() {
        return name;
    }

    @Override
    public String toString() {
        return event;
    }
}
