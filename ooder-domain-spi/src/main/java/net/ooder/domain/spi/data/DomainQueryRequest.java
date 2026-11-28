package net.ooder.domain.spi.data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ 2026-10-18（P0 数据域查询契约）：跨域只读查询请求。
 *
 * <p>调用方（决策域等）**不得直连专业域数据库**，只能以本请求调用专业域技能；
 * 由专业域在 {@link DomainQueryPort} 实现内完成鉴权、字段策略、去重/质量过滤。</p>
 *
 * @param skillId       技能 id（如 {@code finance.cashflow.company_summary}）
 * @param subject       用户主体（PDP subject）；为空时专业域可拒绝
 * @param runtimeDomain 调用方运行域（decision/maintain/assistant）
 * @param callerDomain  调用方专业域（可空；专业域互调时使用）
 * @param targetDomain  目标专业域（如 finance）
 * @param operation     操作 id（query/export）
 * @param dataDomain    目标数据域（如 finance）
 * @param params        技能参数（companyId/from/to/limit…）
 * @param resource      资源标识（审计定位，可空）
 */
public record DomainQueryRequest(
        String skillId,
        String subject,
        String runtimeDomain,
        String callerDomain,
        String targetDomain,
        String operation,
        String dataDomain,
        Map<String, Object> params,
        String resource) {

    public DomainQueryRequest {
        params = params == null ? Map.of() : new LinkedHashMap<>(params);
        resource = resource == null ? "" : resource;
    }
}
