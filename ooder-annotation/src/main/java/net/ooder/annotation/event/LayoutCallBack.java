package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomLayoutAction;

import java.lang.annotation.Annotation;

public enum LayoutCallBack implements APIEvent {

    RESIZE(APIEventEnum.afterInvoke, CustomLayoutAction.RESIZE.getDesc(), new CustomAction[]{CustomLayoutAction.RESIZE}),

    COLLAPSE(APIEventEnum.afterInvoke, CustomLayoutAction.COLLAPSE.getDesc(), new CustomAction[]{CustomLayoutAction.COLLAPSE}),

    EXPAND(APIEventEnum.afterInvoke, CustomLayoutAction.EXPAND.getDesc(), new CustomAction[]{CustomLayoutAction.EXPAND}),

    TOGGLE(APIEventEnum.afterInvoke, CustomLayoutAction.TOGGLE.getDesc(), new CustomAction[]{CustomLayoutAction.TOGGLE}),

    SWAP(APIEventEnum.afterInvoke, CustomLayoutAction.SWAP.getDesc(), new CustomAction[]{CustomLayoutAction.SWAP});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    LayoutCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    LayoutCallBack(APIEvent event) {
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
