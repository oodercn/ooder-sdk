package net.ooder.domain.spi.data;

import java.util.List;

/**
 * ★ 2026-10-18（P3-2 技能目录合流）：**专业域技能契约发布端口**。
 *
 * <p>背景：{@link DomainQueryPort} 暴露的是“执行契约”，平台技能中心（skill-center）需要的是
 * “目录契约”。两者字段同源但宿主不同，故用本端口把前者投影到中心，避免业务域直接依赖
 * skill-center 客户端（ooder-pro 不得反向依赖业务模块，业务模块也不应直接写中心 HTTP）。</p>
 *
 * <p>实现方（宿主侧，如 ooder-pro 的 {@code SkillCenterContractPublisher}）负责：</p>
 * <ul>
 *   <li>把 {@link SkillContract} 转成中心技能行（declarative + schema/capabilities）；</li>
 *   <li>使用本节点身份（provider 位）与中心令牌，行级 upsert；</li>
 *   <li>best-effort：中心不可达只告警，**不得阻断**专业域启动或查询。</li>
 * </ul>
 *
 * <p>约定：{@code skillId} 使用专业域前缀的点号命名（如 {@code finance.cashflow.company_list}），
 * 与 {@code /api/{domain}/query} 的 skillId 完全一致，便于中心目录与执行读口互相对照。</p>
 */
public interface SkillManifestPublisher {

    /**
     * 发布某专业域的全部技能契约（幂等 upsert）。
     *
     * @param domain    专业域 id（如 {@code finance}）
     * @param contracts 技能契约（来自 {@link DomainQueryPort#contracts()}）
     * @return 实际提交的条目数（发布关闭/中心不可达时返回 0）
     */
    int publish(String domain, List<SkillContract> contracts);
}
