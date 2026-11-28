package net.ooder.sc.spi;

/**
 * skillCenter 客户端统一异常（契约层，零依赖）。
 *
 * <p>放在 {@code ooder-sc-spi} 而非实现模块：消费方（含 C 业务包）需要 {@code catch} 它，
 * 但不得依赖实现 jar。</p>
 *
 * <p>与中心统一错误信封（协议 §2.0）对齐：{@code {ok:false, errorCode, message}}。</p>
 */
public class ScException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** 中心返回的 errorCode；本地错误用 {@code LOCAL_*} 前缀。 */
    private final String errorCode;

    /** HTTP 状态码（本地错误为 0）。 */
    private final int httpStatus;

    public ScException(String errorCode, String message) {
        this(errorCode, message, 0, null);
    }

    public ScException(String errorCode, String message, int httpStatus) {
        this(errorCode, message, httpStatus, null);
    }

    public ScException(String errorCode, String message, int httpStatus, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode == null ? "UNKNOWN" : errorCode;
        this.httpStatus = httpStatus;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    /** 本地连接类错误（中心不可达）——调用方据此走降级（TTL 兜底），不算业务失败。 */
    public static ScException unreachable(String endpoint, Throwable cause) {
        return new ScException("LOCAL_UNREACHABLE", "skillCenter 不可达: " + endpoint, 0, cause);
    }

    /** 本地超时。 */
    public static ScException timeout(String endpoint) {
        return new ScException("LOCAL_TIMEOUT", "skillCenter 请求超时: " + endpoint);
    }

    /** 响应无法解析。 */
    public static ScException malformed(String endpoint, String raw) {
        return new ScException("LOCAL_MALFORMED", "skillCenter 响应无法解析: " + endpoint
                + ", raw=" + (raw == null ? "null" : raw.substring(0, Math.min(200, raw.length()))));
    }
}
