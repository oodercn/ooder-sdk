package net.ooder.sdk.agentdir.capability;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：只做 Agent/能力目录与注册心跳，不含消息协议（协议层见 net.ooder.a2a）。
 *
 * 技能状态
 *
 * @author Agent-SDK Team
 * @version 3.0
 * @since 3.0
 */
public enum SkillStatus {
    ACTIVE("活跃"),
    INACTIVE("非活跃"),
    ERROR("错误"),
    MAINTENANCE("维护中");
    
    private final String name;
    
    SkillStatus(String name) {
        this.name = name;
    }
    
    public String getName() {
        return name;
    }
}
