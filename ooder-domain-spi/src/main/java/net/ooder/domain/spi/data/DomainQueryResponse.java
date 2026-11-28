package net.ooder.domain.spi.data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★ 2026-10-18（P0 数据域查询契约）：跨域只读查询响应。
 *
 * <p>返回必须携带可解释元数据：{@code canonical}（做了哪些去重/过滤）、
 * {@code authz}（主体/域/操作/掩码字段）、{@code asOf/dataVersion}（口径版本）。</p>
 */
public record DomainQueryResponse(
        boolean success,
        String code,
        String message,
        List<Map<String, Object>> rows,
        Map<String, Object> summary,
        int rowCount,
        boolean truncated,
        String asOf,
        String dataVersion,
        Map<String, Object> canonical,
        Map<String, Object> authz) {

    public DomainQueryResponse {
        code = code == null ? (success ? "OK" : "FAILED") : code;
        message = message == null ? "" : message;
        rows = rows == null ? Collections.emptyList() : List.copyOf(rows);
        summary = summary == null ? Map.of() : new LinkedHashMap<>(summary);
        canonical = canonical == null ? Map.of() : new LinkedHashMap<>(canonical);
        authz = authz == null ? Map.of() : new LinkedHashMap<>(authz);
    }

    public static DomainQueryResponse fail(String code, String message) {
        return new DomainQueryResponse(false, code, message, null, null, 0, false,
                null, null, null, null);
    }

    public static DomainQueryResponse ok(List<Map<String, Object>> rows, Map<String, Object> summary,
                                         int rowCount, boolean truncated, String asOf, String dataVersion,
                                         Map<String, Object> canonical, Map<String, Object> authz) {
        return new DomainQueryResponse(true, "OK", "", rows, summary, rowCount, truncated,
                asOf, dataVersion, canonical, authz);
    }
}
