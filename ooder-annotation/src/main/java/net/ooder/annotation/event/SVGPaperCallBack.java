package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomSVGPaperAction;

import java.lang.annotation.Annotation;

public enum SVGPaperCallBack implements APIEvent {

    ZOOMIN(APIEventEnum.afterInvoke, CustomSVGPaperAction.ZOOMIN.getDesc(), new CustomAction[]{CustomSVGPaperAction.ZOOMIN}),

    ZOOMOUT(APIEventEnum.afterInvoke, CustomSVGPaperAction.ZOOMOUT.getDesc(), new CustomAction[]{CustomSVGPaperAction.ZOOMOUT}),

    FIT(APIEventEnum.afterInvoke, CustomSVGPaperAction.FIT.getDesc(), new CustomAction[]{CustomSVGPaperAction.FIT}),

    EXPORT(APIEventEnum.afterInvoke, CustomSVGPaperAction.EXPORT.getDesc(), new CustomAction[]{CustomSVGPaperAction.EXPORT}),

    CLEAR(APIEventEnum.afterInvoke, CustomSVGPaperAction.CLEAR.getDesc(), new CustomAction[]{CustomSVGPaperAction.CLEAR}),

    SELECTALL(APIEventEnum.afterInvoke, CustomSVGPaperAction.SELECTALL.getDesc(), new CustomAction[]{CustomSVGPaperAction.SELECTALL}),

    DELETE(APIEventEnum.afterInvoke, CustomSVGPaperAction.DELETE.getDesc(), new CustomAction[]{CustomSVGPaperAction.DELETE}),

    UNDO(APIEventEnum.afterInvoke, CustomSVGPaperAction.UNDO.getDesc(), new CustomAction[]{CustomSVGPaperAction.UNDO}),

    REDO(APIEventEnum.afterInvoke, CustomSVGPaperAction.REDO.getDesc(), new CustomAction[]{CustomSVGPaperAction.REDO});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    SVGPaperCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    SVGPaperCallBack(APIEvent event) {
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
