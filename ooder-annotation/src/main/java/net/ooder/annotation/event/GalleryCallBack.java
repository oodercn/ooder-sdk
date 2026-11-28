package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomGalleryAction;
import net.ooder.annotation.action.CustomPageAction;

import java.lang.annotation.Annotation;

public enum GalleryCallBack implements APIEvent {

    RELOAD(APIEventEnum.afterInvoke, CustomGalleryAction.RELOAD.getDesc(), new CustomAction[]{CustomGalleryAction.RELOAD}),

    DELETE(APIEventEnum.afterInvoke, CustomGalleryAction.DELETE.getDesc(), new CustomAction[]{CustomGalleryAction.DELETE}),

    FLAGCLICK(APIEventEnum.afterInvoke, CustomGalleryAction.FLAGCLICK.getDesc(), new CustomAction[]{CustomGalleryAction.FLAGCLICK}),

    ADDITEM(APIEventEnum.afterInvoke, CustomGalleryAction.ADDITEM.getDesc(), new CustomAction[]{CustomGalleryAction.ADDITEM}),

    SELECT(APIEventEnum.afterInvoke, CustomGalleryAction.SELECT.getDesc(), new CustomAction[]{CustomGalleryAction.SELECT}),

    RELOADPARENT(APIEventEnum.afterInvoke, "刷新父页", new CustomAction[]{CustomPageAction.RELOADPARENT}),

    DELETEANDRELOAD(APIEventEnum.afterInvoke, "删除并刷新", new CustomAction[]{CustomGalleryAction.DELETE, CustomGalleryAction.RELOAD});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    GalleryCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    GalleryCallBack(APIEvent event) {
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
