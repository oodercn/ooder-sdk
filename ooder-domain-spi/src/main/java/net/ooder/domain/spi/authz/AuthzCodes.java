package net.ooder.domain.spi.authz;

/**
 * 授权结果码（★ 2026-10-17 P0）—— PDP 输出与 A2A 拒绝响应的**唯一码表**。
 *
 * <p>纪律：拒绝一律带码 + 原因；A2A 侧沿用 {@code REQUEST_ERROR} 承载（P3 接线）。</p>
 */
public final class AuthzCodes {

    private AuthzCodes() {
    }

    /** 放行。 */
    public static final String ALLOWED = "ALLOWED";

    /** 通用拒绝（不应作为常规出口，需具体化为下列码之一）。 */
    public static final String DENIED = "DENIED";

    /** 调用方运行域无权调用该执行体/域。 */
    public static final String DOMAIN_FORBIDDEN = "DOMAIN_FORBIDDEN";

    /** 操作不在该域的声明/授权白名单内（如决策域请求 restart）。 */
    public static final String OPERATION_DENIED = "OPERATION_DENIED";

    /** 数据域不在授权范围（如财务域请求 hr 明细）。 */
    public static final String DATA_SCOPE_DENIED = "DATA_SCOPE_DENIED";

    /** 主体缺失（未认证）。 */
    public static final String SUBJECT_MISSING = "SUBJECT_MISSING";

    /** 声明文件不合法（装载期 fail-fast）。 */
    public static final String DECLARATION_INVALID = "DECLARATION_INVALID";

    /** 观察模式放行（迁移期专用，P6 删除）。 */
    public static final String OBSERVE_ONLY = "OBSERVE_ONLY";
}
