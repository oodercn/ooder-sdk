package net.ooder.sc.spi.discovery;

import net.ooder.sc.spi.address.ResolvedTarget;

import java.util.List;

/**
 * ★ 服务/能力发现端口（契约层，零依赖）。
 *
 * <p><b>为什么需要</b>：实测全仓存在 **4 处发现入口**
 * （{@code agent-sdk-core/.../service/discovery/DiscoveryService}、
 * {@code skills-framework/.../core/discovery/SkillCenterDiscoverer}、
 * {@code scene-engine/.../discovery/provider/SkillCenterDiscoveryProvider}、
 * {@code scene-engine/.../discovery/internal/InternalDiscoveryServiceImpl}），
 * 同一能力在不同入口可能得到不同结果 ⇒ 隐性漂移。</p>
 *
 * <p>收敛为**一个端口 + 一个实现**（{@code ooder-sc-client}），四处改为委托。</p>
 */
public interface DiscoveryPort {

    /**
     * 列出某能力段的候选执行体（跨节点）。
     *
     * @param capability 能力段；{@code null}/空 ⇒ 等价于列出全部
     * @return 候选集（可能为空，**不返回 null**）
     */
    List<ResolvedTarget> listCandidates(String capability);

    /** 列出当前已知的全部执行体（运营/诊断视图）。 */
    List<ResolvedTarget> listAll();
}
