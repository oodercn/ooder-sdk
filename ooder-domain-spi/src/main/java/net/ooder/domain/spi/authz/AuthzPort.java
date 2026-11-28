package net.ooder.domain.spi.authz;

/**
 * 授权决策端口（★ 2026-10-17 P1）—— PDP 的对外契约。
 *
 * <p>实现方：{@code ooder-authz-core}（P1）。消费方：
 * A 层（Studio 入口/工具）、执行器（codeAgent/form）、A2A 入口守卫（P3）。</p>
 *
 * <p>纪律：实现必须**永不返回 null**；拒绝必须带 {@code code + reason}。</p>
 */
public interface AuthzPort {

    /**
     * 做一次授权决策。
     *
     * @param request 决策输入（不得为 null）
     * @return 决策结果（永不为 null）
     */
    AuthzDecision decide(AuthzRequest request);
}
