package net.ooder.a2a.spi;

/**
 * ★ 2026-10-18（P0 越权审计回传）：A2A 门阀拒绝审计端口。
 *
 * <p>宿主（skill-center / Studio / 各域执行端）实现本端口，把
 * {@code [A2A-AUTHZ][deny]} 从"只写日志"升级为"可聚合的审计事实"。</p>
 *
 * <p><b>契约</b>：实现方必须**自吞异常**，不得让审计失败影响 A2A 主链；
 * 允许异步（建议有界队列 + 批量落库/上报）。</p>
 */
public interface A2aAuthzAuditPort {

    /** 记录一次拒绝。 */
    void onDeny(A2aAuthzAuditEvent event);
}
