package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomChartAction;
import net.ooder.annotation.action.CustomPageAction;

import java.lang.annotation.Annotation;

public enum ChartCallBack implements APIEvent {

    RELOAD(APIEventEnum.afterInvoke, CustomChartAction.RELOAD.getDesc(), new CustomAction[]{CustomChartAction.RELOAD}),

    REFRESH(APIEventEnum.afterInvoke, CustomChartAction.REFRESH.getDesc(), new CustomAction[]{CustomChartAction.REFRESH}),

    SETOPTION(APIEventEnum.afterInvoke, CustomChartAction.SETOPTION.getDesc(), new CustomAction[]{CustomChartAction.SETOPTION}),

    RESIZE(APIEventEnum.afterInvoke, CustomChartAction.RESIZE.getDesc(), new CustomAction[]{CustomChartAction.RESIZE}),

    EXPORTIMAGE(APIEventEnum.afterInvoke, CustomChartAction.EXPORTIMAGE.getDesc(), new CustomAction[]{CustomChartAction.EXPORTIMAGE}),

    TOGGLELEGEND(APIEventEnum.afterInvoke, CustomChartAction.TOGGLELEGEND.getDesc(), new CustomAction[]{CustomChartAction.TOGGLELEGEND}),

    SWITCHTYPE(APIEventEnum.afterInvoke, CustomChartAction.SWITCHTYPE.getDesc(), new CustomAction[]{CustomChartAction.SWITCHTYPE}),

    RELOADANDREFRESH(APIEventEnum.afterInvoke, "装载并刷新", new CustomAction[]{CustomChartAction.RELOAD, CustomChartAction.REFRESH}),

    RELOADPARENT(APIEventEnum.afterInvoke, "刷新父页", new CustomAction[]{CustomPageAction.RELOADPARENT});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    ChartCallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    ChartCallBack(APIEvent event) {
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
