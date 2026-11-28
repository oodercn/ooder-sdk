package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum EChartEventEnum implements EventKey {
    RELOAD("RELOAD", "重新加载"),
    REFRESH("REFRESH", "刷新数据"),
    CLICK("CLICK", "图表点击", "params"),
    LEGENDCLICK("LEGENDCLICK", "图例点击", "name", "selected"),
    SWITCHTYPE("SWITCHTYPE", "切换图表类型"),
    SETOPTION("SETOPTION", "设置图表选项", "option"),
    RESIZE("RESIZE", "调整图表大小"),
    EXPORTIMAGE("EXPORTIMAGE", "导出图片"),
    TOGGLELEGEND("TOGGLELEGEND", "切换图例显示"),
    DATACLICK("DATACLICK", "数据点击", "params"),
    MOUSEOVER("MOUSEOVER", "鼠标悬停", "params");

    private String event;
    private String[] params;
    private String name;

    EChartEventEnum(String event, String name) {
        this.event = event;
        this.name = name;
        this.params = new String[0];
    }

    EChartEventEnum(String event, String name, String... args) {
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
