package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomFieldAction;

import java.lang.annotation.Annotation;


public enum FieldCallBack implements APIEvent {

    RELOAD(APIEventEnum.afterInvoke, CustomFieldAction.RELOAD.getDesc(), new CustomAction[]{CustomFieldAction.RELOAD}),

    DYNRELOAD(APIEventEnum.afterInvoke, CustomFieldAction.DYNRELOAD.getDesc(), new CustomAction[]{CustomFieldAction.DYNRELOAD}),

    POPEDITOR(APIEventEnum.afterInvoke, CustomFieldAction.POPEDITOR.getDesc(), new CustomAction[]{CustomFieldAction.POPEDITOR}),

    UPLOAD(APIEventEnum.afterInvoke, CustomFieldAction.UPLOAD.getDesc(), new CustomAction[]{CustomFieldAction.UPLOAD}),

    LOADCS(APIEventEnum.afterInvoke, CustomFieldAction.LOADCS.getDesc(), new CustomAction[]{CustomFieldAction.LOADCS}),

    LOADITEMS(APIEventEnum.afterInvoke, CustomFieldAction.LOADITEMS.getDesc(), new CustomAction[]{CustomFieldAction.LOADITEMS}),

    ONCHANGE(APIEventEnum.afterInvoke, CustomFieldAction.ONCHANGE.getDesc(), new CustomAction[]{CustomFieldAction.ONCHANGE}),

    LOADMENU(APIEventEnum.afterInvoke, CustomFieldAction.LOADMENU.getDesc(), new CustomAction[]{CustomFieldAction.LOADMENU});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    FieldCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
        this.event = event;
        this.actions = actions;
        this.desc = desc;
    }

    @Override
    public boolean _return() {
        return true;
    }

    public String getEventReturn() {
        return eventReturn;
    }

    public void setEventReturn(String eventReturn) {
        this.eventReturn = eventReturn;
    }

    @Override
    public String eventReturn() {
        return eventReturn;
    }

    FieldCallBack(APIEvent event) {
        this.event = event.event();
        this.actions = event.actions();
        this.desc = event.desc();
        this.eventReturn = event.eventReturn();
    }

    @Override
    public String eventName() {
        return name();
    }

    public String getDesc() {
        return desc;
    }

    public void setDesc(String desc) {
        this.desc = desc;
    }

    public APIEventEnum getEvent() {
        return event;
    }

    public void setEvent(APIEventEnum event) {
        this.event = event;
    }

    public CustomAction[] getActions() {
        return actions;
    }

    public void setActions(CustomAction[] actions) {
        this.actions = actions;
    }

    @Override
    public APIEventEnum event() {
        return event;
    }

    @Override
    public CustomAction[] actions() {
        return actions;
    }

    @Override
    public String desc() {
        return desc;
    }

    @Override
    public Class<? extends Annotation> annotationType() {
        return APIEvent.class;
    }
}
