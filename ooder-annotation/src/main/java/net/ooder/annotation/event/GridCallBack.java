package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomPageAction;
import net.ooder.annotation.action.CustomTreeGridAction;

import java.lang.annotation.Annotation;


public enum GridCallBack implements APIEvent {

    RELOAD(APIEventEnum.afterInvoke, CustomTreeGridAction.RELOAD.getDesc(), new CustomAction[]{CustomTreeGridAction.RELOAD}),

    BEGINEDIT(APIEventEnum.afterInvoke, CustomTreeGridAction.BEGINEDIT.getDesc(), new CustomAction[]{CustomTreeGridAction.BEGINEDIT}),

    ENDEDIT(APIEventEnum.afterInvoke, CustomTreeGridAction.ENDEDIT.getDesc(), new CustomAction[]{CustomTreeGridAction.ENDEDIT}),

    LOADMENU(APIEventEnum.afterInvoke, CustomTreeGridAction.LOADMENU.getDesc(), new CustomAction[]{CustomTreeGridAction.LOADMENU}),

    NEXTPAGE(APIEventEnum.afterInvoke, CustomTreeGridAction.NEXTPAGE.getDesc(), new CustomAction[]{CustomTreeGridAction.NEXTPAGE}),

    DELETE(APIEventEnum.afterInvoke, CustomTreeGridAction.DELETE.getDesc(), new CustomAction[]{CustomTreeGridAction.DELETE}),

    SAVEROW(APIEventEnum.afterInvoke, CustomTreeGridAction.SAVEROW.getDesc(), new CustomAction[]{CustomTreeGridAction.SAVEROW}),

    SAVEALLROW(APIEventEnum.afterInvoke, CustomTreeGridAction.SAVEALLROW.getDesc(), new CustomAction[]{CustomTreeGridAction.SAVEALLROW}),

    STARTRELOAD(APIEventEnum.afterInvoke, CustomTreeGridAction.STARTRELOAD.getDesc(), new CustomAction[]{CustomTreeGridAction.STARTRELOAD}),

    SAVE(APIEventEnum.afterInvoke, CustomTreeGridAction.SAVE.getDesc(), new CustomAction[]{CustomTreeGridAction.SAVE}),

    RESET(APIEventEnum.afterInvoke, CustomTreeGridAction.RESET.getDesc(), new CustomAction[]{CustomTreeGridAction.RESET}),

    SEARCH(APIEventEnum.afterInvoke, CustomTreeGridAction.SEARCH.getDesc(), new CustomAction[]{CustomTreeGridAction.SEARCH}),

    SORTUP(APIEventEnum.afterInvoke, CustomTreeGridAction.SORTUP.getDesc(), new CustomAction[]{CustomTreeGridAction.SORTUP}),

    SORTDOWN(APIEventEnum.afterInvoke, CustomTreeGridAction.SORTDOWN.getDesc(), new CustomAction[]{CustomTreeGridAction.SORTDOWN}),

    LASTPAGE(APIEventEnum.afterInvoke, CustomTreeGridAction.LASTPAGE.getDesc(), new CustomAction[]{CustomTreeGridAction.LASTPAGE}),

    CLEAR(APIEventEnum.afterInvoke, CustomTreeGridAction.CLEAR.getDesc(), new CustomAction[]{CustomTreeGridAction.CLEAR}),

    SAVEANDRELOADPARENT(APIEventEnum.afterInvoke, "保存并刷新父页", new CustomAction[]{CustomTreeGridAction.SAVE, CustomPageAction.RELOADPARENT}),

    SAVEANDCLOSE(APIEventEnum.afterInvoke, "保存并关闭", new CustomAction[]{CustomTreeGridAction.SAVE, CustomPageAction.CLOSE});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    GridCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
        this.event = event;
        this.actions = actions;
        this.desc = desc;
    }

    @Override
    public boolean _return() {
        return _return;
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

    GridCallBack(APIEvent event) {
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
