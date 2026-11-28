package net.ooder.config;

import com.alibaba.fastjson2.annotation.JSONField;

import java.util.Collection;
import java.util.List;

public class TreeListResultModel<T extends Collection> extends ListResultModel<T> {


    @JSONField(serialize = false)
    public String uiClassName;

    public List<String> ids;

    public List<String> getIds() {
        return ids;
    }

    public void setIds(List<String> ids) {
        this.ids = ids;
    }

    public String getUiClassName() {
        return uiClassName;
    }

    public void setUiClassName(String uiClassName) {
        this.uiClassName = uiClassName;
    }

    @Override
    public T getData() {
        return super.getData();
    }
}
