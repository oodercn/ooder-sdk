package net.ooder.annotation.event;

import com.alibaba.fastjson2.annotation.JSONField;
import net.ooder.annotation.CustomAction;
import net.ooder.annotation.action.CustomAPICallerAction;
import net.ooder.annotation.action.CustomMQTTAction;

import java.lang.annotation.Annotation;


public enum APICallBack implements APIEvent {

    INVOKE(APIEventEnum.afterInvoke, "调用API", new CustomAction[]{CustomAPICallerAction.INVOKE}),

    SETQUERYDATA(APIEventEnum.afterInvoke, "设置查询参数", new CustomAction[]{CustomAPICallerAction.SETQUERYDATA}),

    JMQCONFIG(APIEventEnum.afterInvoke, "配置JMQ", new CustomAction[]{CustomMQTTAction.JMQCONFIG, CustomMQTTAction.JMQCONNECT}),

    JMQCONNECT(APIEventEnum.afterInvoke, "链接JMQ", new CustomAction[]{CustomMQTTAction.JMQCONNECT}),

    CONNECT(APIEventEnum.afterInvoke, CustomMQTTAction.CONNECT.getDesc(), new CustomAction[]{CustomMQTTAction.CONNECT}),

    DISCONNECT(APIEventEnum.afterInvoke, CustomMQTTAction.DISCONNECT.getDesc(), new CustomAction[]{CustomMQTTAction.DISCONNECT}),

    SUBSCRIBE(APIEventEnum.afterInvoke, CustomMQTTAction.SUBSCRIBE.getDesc(), new CustomAction[]{CustomMQTTAction.SUBSCRIBE}),

    UNSUBSCRIBE(APIEventEnum.afterInvoke, CustomMQTTAction.UNSUBSCRIBE.getDesc(), new CustomAction[]{CustomMQTTAction.UNSUBSCRIBE}),

    PUBLISH(APIEventEnum.afterInvoke, CustomMQTTAction.PUBLISH.getDesc(), new CustomAction[]{CustomMQTTAction.PUBLISH});

    APIEventEnum event;
    CustomAction[] actions;
    String desc;
    @JSONField(name = "return")
    private Boolean _return = true;
    private String eventReturn;

    APICallBack(APIEventEnum event, String desc, CustomAction[] actions) {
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

    APICallBack(APIEvent event) {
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
