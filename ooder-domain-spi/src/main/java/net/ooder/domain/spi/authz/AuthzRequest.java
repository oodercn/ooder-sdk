package net.ooder.domain.spi.authz;

/**
 * 授权决策请求（★ 2026-10-17 P1/P2）—— PDP 的唯一输入契约。
 *
 * <p><b>调用维度</b>：{@code callerDomain}（专业域）优先；为空时用 {@code domain}（运行域）。
 * 二者至少有一个，否则拒绝（无法确定调用方身份 ⇒ 默认拒绝）。</p>
 *
 * @param subject      主体（用户 id）；为空 ⇒ {@link AuthzCodes#SUBJECT_MISSING}
 * @param domain       调用方**运行域**（决策/维护/助手）；专业域直接调用时可为 null
 * @param callerDomain 调用方**专业域** id（如 {@code finance}）；可为 null
 * @param targetDomain 目标**专业域** id（如 {@code hr}）；助手域可为 null
 * @param operation    操作 id（如 {@code query} / {@code write} / {@code deploy} / {@code restart}）
 * @param dataDomain   目标数据域（如 {@code hr}）；可为 null（按目标专业域基线全量判定）
 * @param resource     资源标识（可选：场景/流程/单据 id，用于审计定位）
 * @param agentId      目标执行体 id（如 {@code fin.reimburse}）；A2A 入站必填，用于执行体级收窄
 */
public record AuthzRequest(
        String subject,
        RuntimeDomain domain,
        String callerDomain,
        String targetDomain,
        String operation,
        String dataDomain,
        String resource,
        String agentId) {

    public AuthzRequest {
        subject = subject == null ? null : subject.trim();
        callerDomain = callerDomain == null ? null : callerDomain.trim();
        targetDomain = targetDomain == null ? null : targetDomain.trim();
        operation = operation == null ? null : operation.trim();
        dataDomain = dataDomain == null ? null : dataDomain.trim();
        resource = resource == null ? "" : resource;
        agentId = agentId == null ? null : agentId.trim();
    }

    /** 兼容旧调用（无执行体 id）。 */
    public AuthzRequest(String subject, RuntimeDomain domain, String callerDomain, String targetDomain,
                        String operation, String dataDomain, String resource) {
        this(subject, domain, callerDomain, targetDomain, operation, dataDomain, resource, null);
    }

    /**
     * 执行体 capability（agentId 去掉命名空间前缀）。
     *
     * <p>例：{@code fin.reimburse} → {@code reimburse}；{@code reimburse} → {@code reimburse}。</p>
     */
    public String agentCapability() {
        if (agentId == null || agentId.isEmpty()) {
            return null;
        }
        int dot = agentId.indexOf('.');
        return dot > 0 && dot < agentId.length() - 1 ? agentId.substring(dot + 1) : agentId;
    }

    /**
     * 调用维度（PDP 与字段策略的统一键）。
     *
     * @return {@code pd:<专业域>} / {@code rt:<运行域>}；两者皆无返回 {@code null}
     */
    public String dimension() {
        if (callerDomain != null && !callerDomain.isEmpty()) {
            return FieldPolicy.PD + callerDomain;
        }
        return domain == null ? null : FieldPolicy.RT + domain.id();
    }
}
