package net.ooder.sdk.agentdir.capability;

/**
 * ★ L3 执行体目录层（2026-09-11 A2A 跨层重构）：只做 Agent/能力目录与注册心跳，不含消息协议（协议层见 net.ooder.a2a）。
 *
 * A2A认证类型枚举
 *
 * <p>定义了A2A通信中支持的各种认证方式</p>
 *
 * @author Ooder Team
 * @version 2.3
 * @since 2.3
 */
public enum AuthType {

    /**
     * 无认证
     */
    NONE("none", "无认证"),

    /**
     * API密钥认证
     */
    API_KEY("api_key", "API密钥"),

    /**
     * JWT令牌认证
     */
    JWT("jwt", "JWT令牌"),

    /**
     * OAuth2认证
     */
    OAUTH2("oauth2", "OAuth2"),

    /**
     * 基础认证（用户名密码）
     */
    BASIC("basic", "基础认证"),

    /**
     * 自定义认证
     */
    CUSTOM("custom", "自定义认证");

    private final String code;
    private final String description;

    AuthType(String code, String description) {
        this.code = code;
        this.description = description;
    }

    /**
     * 获取认证类型代码
     */
    public String getCode() {
        return code;
    }

    /**
     * 获取认证类型描述
     */
    public String getDescription() {
        return description;
    }

    /**
     * 根据代码获取认证类型
     *
     * @param code 认证类型代码
     * @return 对应的AuthType，如果找不到则返回CUSTOM
     */
    public static AuthType fromCode(String code) {
        if (code == null || code.trim().isEmpty()) {
            return NONE;
        }
        for (AuthType type : values()) {
            if (type.code.equalsIgnoreCase(code.trim())) {
                return type;
            }
        }
        return CUSTOM;
    }

    /**
     * 是否需要认证
     */
    public boolean requiresAuth() {
        return this != NONE;
    }
}
