package net.ooder.domain.spi.authz;

import java.util.Collections;
import java.util.List;

/**
 * 授权决策结果（★ 2026-10-17 P0/P1/P5）—— PDP 的唯一输出契约。
 *
 * <p>纪律：
 * <ul>
 *   <li>拒绝必须带 {@code code + reason}（可审计、可统计），**禁止静默拒绝**；</li>
 *   <li>允许时下发 {@code scope}（行级范围）与字段计划（{@code fieldMasks} / {@code blockedFields}），
 *       由数据出口 PEP（{@code FieldMasker}）统一执行；{@code scope == null} 表示不施加行级限制。</li>
 * </ul>
 *
 * @param allowed       是否放行
 * @param code          结果码（见 {@link AuthzCodes}）
 * @param reason        人类可读原因（拒绝时必填）
 * @param scope         行级范围（允许时下发；null = 不限制）
 * @param fieldMasks    字段 → 保留末 N 位（空 = 不掩码）
 * @param blockedFields 对该调用维度**不可读**的字段（出口必须移除，不能只掩码）
 */
public record AuthzDecision(
        boolean allowed,
        String code,
        String reason,
        DataScope scope,
        List<FieldMask> fieldMasks,
        List<String> blockedFields) {

    public AuthzDecision {
        code = code == null ? (allowed ? AuthzCodes.ALLOWED : AuthzCodes.DENIED) : code;
        reason = reason == null ? "" : reason;
        fieldMasks = fieldMasks == null ? Collections.emptyList() : List.copyOf(fieldMasks);
        blockedFields = blockedFields == null ? Collections.emptyList() : List.copyOf(blockedFields);
    }

    /** 字段掩码项（{@code keep} = 保留末尾位数；{@code 0} = 不掩码）。 */
    public record FieldMask(String field, int keep) {
    }

    /** 放行（带范围 + 完整字段计划）。 */
    public static AuthzDecision allow(DataScope scope, List<FieldMask> fieldMasks, List<String> blockedFields) {
        return new AuthzDecision(true, AuthzCodes.ALLOWED, "", scope, fieldMasks, blockedFields);
    }

    /** 放行（带范围与掩码计划，无不可读字段）。 */
    public static AuthzDecision allow(DataScope scope, List<FieldMask> fieldMasks) {
        return allow(scope, fieldMasks, Collections.emptyList());
    }

    /** 放行（不限制范围、不掩码）。 */
    public static AuthzDecision allow() {
        return allow(null, Collections.emptyList(), Collections.emptyList());
    }

    /** 拒绝（必须给原因）。 */
    public static AuthzDecision deny(String code, String reason) {
        return new AuthzDecision(false, code, reason, null,
                Collections.emptyList(), Collections.emptyList());
    }

    /** 是否有需要出口执行的字段动作（掩码或移除）。 */
    public boolean hasFieldPlan() {
        return !fieldMasks.isEmpty() || !blockedFields.isEmpty();
    }
}
