package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomFormAction;
import net.ooder.annotation.action.CustomPageAction;

import java.lang.annotation.Annotation;


public enum FormCallBack implements APIEvent {

    SAVE(APIEventEnum.afterInvoke, "保存表单", new CustomAction[]{CustomFormAction.SAVE}),

    RESET(APIEventEnum.afterInvoke, "重置表单", new CustomAction[]{CustomFormAction.RESET}),

    RELOAD(APIEventEnum.afterInvoke, "重新装载", new CustomAction[]{CustomFormAction.RELOAD}),

    SEARCH(APIEventEnum.afterInvoke, "查询", new CustomAction[]{CustomFormAction.SEARCH}),

    SAVEANDCLOSE(APIEventEnum.afterInvoke, "保存并关闭", new CustomAction[]{CustomFormAction.SAVE, CustomPageAction.CLOSE}),

    SAVEANDRELOAD(APIEventEnum.afterInvoke, "保存并刷新", new CustomAction[]{CustomFormAction.SAVE, CustomFormAction.RELOAD}),

    SAVEANDRELOADPARENT(APIEventEnum.afterInvoke, "保存并刷新父页", new CustomAction[]{CustomFormAction.SAVE, CustomPageAction.RELOADPARENT}),

    SAVEANDCLOSEPARENT(APIEventEnum.afterInvoke, "保存并关闭父页", new CustomAction[]{CustomFormAction.SAVE, CustomPageAction.CLOSEPARENT}),

    DYNRELOAD(APIEventEnum.afterInvoke, CustomFormAction.DYNRELOAD.getDesc(), new CustomAction[]{CustomFormAction.DYNRELOAD}),

    LOADMENU(APIEventEnum.afterInvoke, CustomFormAction.LOADMENU.getDesc(), new CustomAction[]{CustomFormAction.LOADMENU}),

    ONCHANGE(APIEventEnum.afterInvoke, CustomFormAction.ONCHANGE.getDesc(), new CustomAction[]{CustomFormAction.ONCHANGE}),

    SAVEANDRELOADTOP(APIEventEnum.afterInvoke, "保存并刷新顶级", new CustomAction[]{CustomFormAction.SAVE, CustomPageAction.RELOADTOP}),

    SAVEANDRELOADTOPPARENT(APIEventEnum.afterInvoke, "保存并刷新顶级父页", new CustomAction[]{CustomFormAction.SAVE, CustomPageAction.RELOADTOPPARENT});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    FormCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    FormCallBack(APIEvent event) {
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
