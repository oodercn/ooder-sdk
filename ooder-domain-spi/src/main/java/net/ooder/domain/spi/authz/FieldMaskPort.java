package net.ooder.domain.spi.authz;

import java.util.List;
import java.util.Map;

/**
 * 字段脱敏出口端口（★ 2026-10-17 P5）。
 *
 * <p>为什么是端口：A2A 协议层（L2）只依赖契约，不依赖 PDP 实现；
 * 脱敏规则由 `FieldMasker`（ooder-authz-core）执行，协议层只负责在出口调用。</p>
 */
public interface FieldMaskPort {

    /**
     * 就地执行 PDP 下发的字段计划（掩码 + 移除）。
     *
     * @param payload  数据树（Map/List/标量）
     * @param decision PDP 决策（必须 allowed）
     * @param subject  主体（审计）
     * @param domain   目标专业域（审计 + 域前缀归一）
     * @return 同一数据树（便于链式使用）
     */
    Map<String, Object> maskInPlace(Map<String, Object> payload, AuthzDecision decision,
                                    String subject, String domain);

    /**
     * 对**行集**执行同一字段计划（★ 2026-10-18 P1）。
     *
     * <p>为什么需要：查询结果通常是 {@code rows: [ {...}, {...} ]} 的列表，
     * 字段路径相对**行**（如 {@code bank_account}），而不是相对外层信封（{@code rows.bank_account}）。
     * 逐行调用 {@link #maskInPlace} 语义正确，但实现方应合并审计日志，避免按行刷屏。</p>
     *
     * @param rows     行集（就地修改）
     * @param decision PDP 决策（必须 allowed）
     * @param subject  主体（审计）
     * @param domain   目标专业域（审计 + 域前缀归一）
     * @return 同一行集
     */
    default List<Map<String, Object>> maskRows(List<Map<String, Object>> rows, AuthzDecision decision,
                                               String subject, String domain) {
        if (rows == null) {
            return null;
        }
        for (Map<String, Object> row : rows) {
            if (row != null) {
                maskInPlace(row, decision, subject, domain);
            }
        }
        return rows;
    }
}
