package net.ooder.annotation.action;

import net.ooder.annotation.Enumstype;

public enum PageBarMethod implements Enumstype {
    getPage("getPage", "获取当前页"),
    setPage("setPage", "设置当前页"),
    setTotalCount("setTotalCount", "设置总条数"),
    getTotalPages("getTotalPages", "获取总页数"),
    buindAPI("buindAPI", "绑定API");

    private final String type;
    private final String name;
    private final String[] parameters;

    PageBarMethod(String type, String name, String... parameters) {
        this.type = type;
        this.name = name;
        this.parameters = parameters;
    }

    @Override
    public String getType() {
        return type;
    }

    @Override
    public String getName() {
        return name;
    }

    public String[] getParameters() {
        return parameters;
    }
}
