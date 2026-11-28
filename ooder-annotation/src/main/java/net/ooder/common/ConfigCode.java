package net.ooder.common;

import net.ooder.annotation.Enumstype;

public enum ConfigCode implements Enumstype {

    client("client", "客户端"),

    app("app", "业务服务"),

    cluster("cluster", "系统服务"),

    aiserver("aiserver", "系统服务"),

    userdef("userdef", "用户服务"),

    service("service", "API应用"),

    org("org", "组织机构"),

    data("data", "数据处理"),

    device("device", "设备连接"),

    vfs("vfs", "文件存储"),

    gw("gw", "网关长连接"),

    vfsstore("vfsstore", "文件存储"),

    gwdata("gwdata", "网关数据上报"),

    udp("udp", "消息调度"),

    mqtt("mqtt", "长连接"),

    scene("scene", "流程服务"),

    bpm("bpm", "流程服务"),

    // ★ 2026-08-31: 知识库服务子系统(RO_SYS.SYSID='knowledge', CONFIGNAME='knowledge')。
    //   此前枚举缺失该值, 客户端 JSONObject.parseObject(data, SubSystem.class) 反序列化
    //   configname 失败返回 null → ClusterClientImpl.initCluster 用 null 作
    //   ConcurrentHashMap(applicationMap) 的 key → NPE → JDSServer 构造失败 →
    //   getInstance() 反复重建 → GetJDSClient 返回 null → EmptyStackException 重试循环。
    knowledge("knowledge", "知识库服务");

    private String type;

    private String name;

    private String desc;


    ConfigCode(String type, String desc) {
        this.type = type;
        this.name = name();
        this.desc = desc;
    }


    public String getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    public String getDesc() {
        return desc;
    }


    @Override
    public String toString() {
        return name;
    }

    public static ConfigCode fromType(String typeName) {
        if (typeName != null) {
            for (ConfigCode type : ConfigCode.values()) {
                if (type.getType().toUpperCase().equals(typeName.toUpperCase())) {
                    return type;
                }
            }
        }
        return app;
    }


}
