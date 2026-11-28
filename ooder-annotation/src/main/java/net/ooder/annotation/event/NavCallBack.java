package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomNavAction;
import net.ooder.annotation.action.CustomPageAction;

import java.lang.annotation.Annotation;

public enum NavCallBack implements APIEvent {

    SELECT(APIEventEnum.afterInvoke, CustomNavAction.SELECT.getDesc(), new CustomAction[]{CustomNavAction.SELECT}),

    EXPANDALL(APIEventEnum.afterInvoke, CustomNavAction.EXPANDALL.getDesc(), new CustomAction[]{CustomNavAction.EXPANDALL}),

    COLLAPSEALL(APIEventEnum.afterInvoke, CustomNavAction.COLLAPSEALL.getDesc(), new CustomAction[]{CustomNavAction.COLLAPSEALL}),

    SEARCH(APIEventEnum.afterInvoke, CustomNavAction.SEARCH.getDesc(), new CustomAction[]{CustomNavAction.SEARCH}),

    SWITCHVIEW(APIEventEnum.afterInvoke, CustomNavAction.SWITCHVIEW.getDesc(), new CustomAction[]{CustomNavAction.SWITCHVIEW}),

    GOTO(APIEventEnum.afterInvoke, CustomNavAction.GOTO.getDesc(), new CustomAction[]{CustomNavAction.GOTO}),

    BACK(APIEventEnum.afterInvoke, CustomNavAction.BACK.getDesc(), new CustomAction[]{CustomNavAction.BACK}),

    SELECTANDGOTO(APIEventEnum.afterInvoke, "选中并跳转", new CustomAction[]{CustomNavAction.SELECT, CustomNavAction.GOTO}),

    RELOADPARENT(APIEventEnum.afterInvoke, "刷新父页", new CustomAction[]{CustomPageAction.RELOADPARENT});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    NavCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
        this.event = event;
        this.actions = actions;
        this.desc = desc;
    }

    @Override
    public boolean _return() { return true; }

    public String getEventReturn() { return eventReturn; }
    public void setEventReturn(String eventReturn) { this.eventReturn = eventReturn; }
    @Override
    public String eventReturn() { return eventReturn; }

    NavCallBack(APIEvent event) {
        this.event = event.event();
        this.actions = event.actions();
        this.desc = event.desc();
    }

    @Override
    public String eventName() { return name(); }

    public String getDesc() { return desc; }
    public void setDesc(String desc) { this.desc = desc; }
    public APIEventEnum getEvent() { return event; }
    public void setEvent(APIEventEnum event) { this.event = event; }
    public CustomAction[] getActions() { return actions; }
    public void setActions(CustomAction[] actions) { this.actions = actions; }

    @Override
    public APIEventEnum event() { return event; }
    @Override
    public CustomAction[] actions() { return actions; }
    @Override
    public String desc() { return desc; }
    @Override
    public Class<? extends Annotation> annotationType() { return APIEvent.class; }
}
