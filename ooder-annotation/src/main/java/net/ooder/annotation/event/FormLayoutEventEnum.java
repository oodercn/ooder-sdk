package net.ooder.annotation.event;

import net.ooder.common.EventKey;

public enum FormLayoutEventEnum implements EventKey {
    onLayoutChanged("onLayoutChanged", "布局变更", "profile", "oldLayoutData", "newLayoutData"),
    onRender("onRender", "渲染时", "profile", "isForced"),
    onPopMenu("onPopMenu", "弹出菜单", "profile", "popmenu", "menu"),
    onGetCellData("onGetCellData", "获取单元格数据", "profile", "cellCoord", "cellObj", "cellChild"),
    onShowTips("onShowTips", "显示提示", "profile", "node", "pos"),
    onContextmenu("onContextmenu", "上下文菜单", "profile", "e", "src", "item", "pos"),
    beforeRender("beforeRender", "渲染前", "profile"),
    onLayout("onLayout", "布局时", "profile"),
    onResize("onResize", "调整大小", "profile", "width", "height"),
    onDestroy("onDestroy", "销毁时", "profile"),
    beforeDestroy("beforeDestroy", "销毁前", "profile"),
    afterDestroy("afterDestroy", "销毁后", "profile");

    private String event;
    private String[] params;
    private String name;

    FormLayoutEventEnum(String event, String name, String... args) {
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
}
