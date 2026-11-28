package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomPageAction;
import net.ooder.annotation.action.CustomTreeAction;
import net.ooder.annotation.action.LocalTreeAction;

import java.lang.annotation.Annotation;


public enum TreeCallBack implements APIEvent {

    SAVE(APIEventEnum.afterInvoke, CustomTreeAction.SAVE.getDesc(), new CustomAction[]{CustomTreeAction.SAVE}),

    RELOADNODE(APIEventEnum.afterInvoke, LocalTreeAction.RELOADNODE.getDesc(), new CustomAction[]{LocalTreeAction.RELOADNODE}),

    OPENTONODE(APIEventEnum.afterInvoke, LocalTreeAction.OPENTONODE.getDesc(), new CustomAction[]{LocalTreeAction.OPENTONODE}),

    TOGGLENODE(APIEventEnum.afterInvoke, LocalTreeAction.TOGGLENODE.getDesc(), new CustomAction[]{LocalTreeAction.TOGGLENODE}),

    INSERTITEMS(APIEventEnum.afterInvoke, LocalTreeAction.INSERTITEMS.getDesc(), new CustomAction[]{LocalTreeAction.INSERTITEMS}),

    REMOVEITEMS(APIEventEnum.afterInvoke, LocalTreeAction.REMOVEITEMS.getDesc(), new CustomAction[]{LocalTreeAction.REMOVEITEMS}),

    CLEARITEMS(APIEventEnum.afterInvoke, LocalTreeAction.CLEARITEMS.getDesc(), new CustomAction[]{LocalTreeAction.CLEARITEMS}),

    FIREITEMCLICKEVENT(APIEventEnum.afterInvoke, LocalTreeAction.FIREITEMCLICKEVENT.getDesc(), new CustomAction[]{LocalTreeAction.FIREITEMCLICKEVENT}),

    RELOAD(APIEventEnum.afterInvoke, CustomTreeAction.RELOAD.getDesc(), new CustomAction[]{CustomTreeAction.RELOAD}),

    RELOADCHILD(APIEventEnum.afterInvoke, CustomTreeAction.RELOADCHILD.getDesc(), new CustomAction[]{CustomTreeAction.RELOADCHILD}),

    DELETE(APIEventEnum.afterInvoke, CustomTreeAction.DELETE.getDesc(), new CustomAction[]{CustomTreeAction.DELETE}),

    SAVEROW(APIEventEnum.afterInvoke, CustomTreeAction.SAVEROW.getDesc(), new CustomAction[]{CustomTreeAction.SAVEROW}),

    EDITOR(APIEventEnum.afterInvoke, CustomTreeAction.EDITOR.getDesc(), new CustomAction[]{CustomTreeAction.EDITOR}),

    CONFIG(APIEventEnum.afterInvoke, CustomTreeAction.CONFIG.getDesc(), new CustomAction[]{CustomTreeAction.CONFIG}),

    RESET(APIEventEnum.afterInvoke, CustomTreeAction.RESET.getDesc(), new CustomAction[]{CustomTreeAction.RESET}),

    LOADMENU(APIEventEnum.afterInvoke, CustomTreeAction.LOADMENU.getDesc(), new CustomAction[]{CustomTreeAction.LOADMENU}),

    FIRETOGGLENODE(APIEventEnum.afterInvoke, LocalTreeAction.FIRETOGGLENODE.getDesc(), new CustomAction[]{LocalTreeAction.FIRETOGGLENODE}),

    SAVEANDRELOADPARENT(APIEventEnum.afterInvoke, "保存并刷新父页", new CustomAction[]{CustomTreeAction.SAVE, CustomPageAction.RELOADPARENT}),

    SAVEANDCLOSE(APIEventEnum.afterInvoke, "保存并关闭", new CustomAction[]{CustomTreeAction.SAVE, CustomPageAction.CLOSE});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    TreeCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    TreeCallBack(APIEvent event) {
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
