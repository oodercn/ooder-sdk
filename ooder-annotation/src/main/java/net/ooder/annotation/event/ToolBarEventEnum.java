package net.ooder.annotation.event;

import net.ooder.common.EventKey;

/**
 * ToolBar组件事件枚举
 * 对应JS中的ood.UI.ToolBar.EventHandlers定义
 */
public enum ToolBarEventEnum implements EventKey {
    // 点击事件
    onClick("onClick", "点击时", "profile", "item", "group", "e", "src", "itemid"),
    onMenuBtnClick("onMenuBtnClick", "菜单按钮点击", "profile", "item", "e", "src"),
    
    // 父类事件
    beforeRender("beforeRender", "渲染前", "profile"),
    onRender("onRender", "渲染时", "profile"),
    onLayout("onLayout", "布局时", "profile"),
    onResize("onResize", "调整大小", "profile", "width", "height"),
    onMove("onMove", "移动时", "profile", "left", "top", "right", "bottom"),
    onDock("onDock", "停靠时", "profile", "region"),
    beforePropertyChanged("beforePropertyChanged", "属性变更前", "profile", "name", "value", "ovalue"),
    afterPropertyChanged("afterPropertyChanged", "属性变更后", "profile", "name", "value", "ovalue"),
    beforeAppend("beforeAppend", "添加前", "profile", "child"),
    afterAppend("afterAppend", "添加后", "profile", "child"),
    beforeRemove("beforeRemove", "移除前", "profile", "child", "subId", "bdestroy"),
    afterRemove("afterRemove", "移除后", "profile", "child", "subId", "bdestroy"),
    onDestroy("onDestroy", "销毁时", "profile"),
    beforeDestroy("beforeDestroy", "销毁前", "profile"),
    afterDestroy("afterDestroy", "销毁后", "profile"),
    onShowTips("onShowTips", "显示提示", "profile", "node", "pos"),
    onContextmenu("onContextmenu", "上下文菜单", "profile", "e", "src", "item", "pos"),

    // ===== 流程按钮事件（CRUD编排模式新增） =====
    onFlowSubmit("onFlowSubmit", "流程提交", "profile", "formData", "activityId"),
    onFlowApprove("onFlowApprove", "审批通过", "profile", "formData", "activityId"),
    onFlowReject("onFlowReject", "流程退回", "profile", "formData", "activityId"),
    onFlowTransfer("onFlowTransfer", "转办", "profile", "formData", "assignee"),
    onFlowSuspend("onFlowSuspend", "挂起", "profile", "instanceId"),
    onFlowTerminate("onFlowTerminate", "终止", "profile", "instanceId"),
    onFlowSaveDraft("onFlowSaveDraft", "保存草稿", "profile", "formData"),
    onFlowView("onFlowView", "查看流程", "profile", "instanceId");

    private String event;
    private String[] params;
    private String name;

    ToolBarEventEnum(String event, String name, String... args) {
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