package net.ooder.sc.client.internal;

import java.util.Collections;
import java.util.Map;

/**
 * skillCenter HTTP 响应（状态码 + 已解析信封 + 原文）。
 *
 * <p>从 {@code ScTransport} 内嵌类提取为顶层类型：使 {@link ScHttp} 可被**测试替身**实现
 * （单测无需真实 HTTP）。提供 {@link #of(int, Map)} 便于构造桩数据。</p>
 */
public final class ScResponse {

    private final int status;
    private final Map<String, Object> body;
    private final String raw;

    public ScResponse(int status, Map<String, Object> body, String raw) {
        this.status = status;
        this.body = body == null ? Collections.<String, Object>emptyMap() : body;
        this.raw = raw;
    }

    /** 构造桩响应（测试用）。 */
    public static ScResponse of(int status, Map<String, Object> body) {
        return new ScResponse(status, body, null);
    }

    public int getStatus() {
        return status;
    }

    public Map<String, Object> getBody() {
        return body;
    }

    public String getRaw() {
        return raw;
    }

    public boolean is2xx() {
        return status >= 200 && status < 300;
    }

    public boolean isNotFound() {
        return status == 404;
    }

    /** 取字符串字段（缺失 ⇒ null）。 */
    public String str(String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** 取布尔字段（仅 {@code Boolean.TRUE} 为真）。 */
    public boolean bool(String key) {
        return Boolean.TRUE.equals(body.get(key));
    }

    /** 取 long 字段（缺失/非法 ⇒ {@code def}）。 */
    public long lng(String key, long def) {
        Object v = body.get(key);
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        if (v != null) {
            try {
                return Long.parseLong(String.valueOf(v).trim());
            } catch (NumberFormatException ignore) {
                return def;
            }
        }
        return def;
    }

    @Override
    public String toString() {
        return "ScResponse{status=" + status + ", keys=" + body.keySet() + '}';
    }
}
