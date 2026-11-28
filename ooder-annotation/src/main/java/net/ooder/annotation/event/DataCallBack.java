package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomDataBinderAction;
import net.ooder.annotation.action.CustomDynModuleAction;
import net.ooder.annotation.action.CustomModuleAction;
import net.ooder.annotation.action.CustomPageAction;
import java.lang.annotation.Annotation;


public enum DataCallBack implements APIEvent {

    RELOAD(APIEventEnum.afterInvoke, CustomPageAction.RELOAD.getDesc(), new CustomAction[]{CustomPageAction.RELOAD}),

    RELOADMENU(APIEventEnum.afterInvoke, CustomPageAction.RELOADMENU.getDesc(), new CustomAction[]{CustomPageAction.RELOADMENU}),

    DYNRELOAD(APIEventEnum.afterInvoke, CustomDynModuleAction.DYNRELOAD.getDesc(), new CustomAction[]{CustomDynModuleAction.DYNRELOAD}),

    SETDATA(APIEventEnum.afterInvoke, CustomModuleAction.SETDATA.getDesc(), new CustomAction[]{CustomModuleAction.SETDATA}),

    INITDATA(APIEventEnum.afterInvoke, CustomModuleAction.INITDATA.getDesc(), new CustomAction[]{CustomModuleAction.INITDATA}),

    CHECKVALID(APIEventEnum.afterInvoke, CustomDataBinderAction.CHECKVALID.getDesc(), new CustomAction[]{CustomDataBinderAction.CHECKVALID}),

    CHECKREQUIRED(APIEventEnum.afterInvoke, CustomDataBinderAction.CHECKREQUIRED.getDesc(), new CustomAction[]{CustomDataBinderAction.CHECKREQUIRED}),

    GETDATA(APIEventEnum.afterInvoke, CustomDataBinderAction.GETDATA.getDesc(), new CustomAction[]{CustomDataBinderAction.GETDATA}),

    ISDIRTIED(APIEventEnum.afterInvoke, CustomDataBinderAction.ISDIRTIED.getDesc(), new CustomAction[]{CustomDataBinderAction.ISDIRTIED}),

    GETDIRTIED(APIEventEnum.afterInvoke, CustomDataBinderAction.GETDIRTIED.getDesc(), new CustomAction[]{CustomDataBinderAction.GETDIRTIED}),

    SETDATABINDER(APIEventEnum.afterInvoke, CustomDataBinderAction.SETDATA.getDesc(), new CustomAction[]{CustomDataBinderAction.SETDATA}),

    UPDATEDATAFROMUI(APIEventEnum.afterInvoke, CustomDataBinderAction.UPDATEDATAFROMUI.getDesc(), new CustomAction[]{CustomDataBinderAction.UPDATEDATAFROMUI}),

    UPDATEDATATOUI(APIEventEnum.afterInvoke, CustomDataBinderAction.UPDATEDATATOUI.getDesc(), new CustomAction[]{CustomDataBinderAction.UPDATEDATATOUI}),

    SAVE(APIEventEnum.afterInvoke, CustomDynModuleAction.SAVE.getDesc(), new CustomAction[]{CustomDynModuleAction.SAVE}),

    LOADMENUDYN(APIEventEnum.afterInvoke, CustomDynModuleAction.LOADMENU.getDesc(), new CustomAction[]{CustomDynModuleAction.LOADMENU}),

    ITEMSETDATA(APIEventEnum.afterInvoke, CustomModuleAction.ITEMSETDATA.getDesc(), new CustomAction[]{CustomModuleAction.ITEMSETDATA});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    DataCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    DataCallBack(APIEvent event) {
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
