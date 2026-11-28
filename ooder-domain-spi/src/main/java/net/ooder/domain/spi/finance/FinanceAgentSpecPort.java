package net.ooder.domain.spi.finance;

import java.util.List;

/**
 * ★ 2026-10-07（契约迁址 + 去业务常量）：财务执行体名册**端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.finance.FinanceAgentSpecPort}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主 A2A 工具 {@code a2a_send} / {@code a2a_query} 需要枚举财务执行体
 * （用于目标补全与场景组归属），原先直接静态调用业务注册器 —— 形成"宿主 → 业务模块"反向依赖。</p>
 *
 * <h3>★ 去业务常量（2026-10-07）</h3>
 * <p>原契约内联常量 {@code SCENE_GROUP_FINANCE = "finance"} 使 A 层的接口签名持有业务身份。
 * 现改为 {@link #sceneGroupId()} **由实现方声明**：宿主只取值透传，不再硬编码任何场景组名。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；<b>能力缺席时降级</b>（工具不再补全执行体，但工具本身仍可用）；</li>
 *   <li>实现方：{@code 业务域实现} 的 {@code FinanceAgentSpecAdapter}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FinanceAgentSpecPort {

    /**
     * 本域**场景组 ID**（原 {@code FinanceAgentSpecPort.SCENE_GROUP_FINANCE}；键值由实现方声明）。
     *
     * @return 场景组 ID；能力缺席 → {@code null}（调用方按缺席降级）
     */
    String sceneGroupId();

    /**
     * 财务执行体规格清单（原 {@code agentSpecs()}）。
     *
     * @return 每项为 {@code String[]{agentId, 展示名, 场景ID}}；能力缺席 → 空列表
     */
    List<String[]> agentSpecs();

    /**
     * 财务执行体 ↔ 场景 配对（原 {@code agentScenePairs()}）。
     *
     * @return 每项为 {@code String[]{agentId, sceneId}}；能力缺席 → 空列表
     */
    List<String[]> agentScenePairs();

    /**
     * 执行体 → 场景 ID（原 {@code sceneIdFor(agentId)}）。
     *
     * @return 非本域执行体 → {@code null}
     */
    String sceneIdFor(String agentId);

    /** 是否本域执行体（原 {@code isFinanceAgentId(agentId)}）。 */
    boolean isFinanceAgentId(String agentId);

    /**
     * 【可选】声明"**强制委派**"的场景 ID 集合：这些场景在聊天入口**不本地直执行**，
     * 改为经 A2A 委派给其执行体（`launch` 动作）并回填答复。
     *
     * <p>机制（委派/回填/终态等待）留在宿主；本方法只提供**数据**。默认空集合 ⇒ 不启用，
     * 零行为变化（调用方回落本地场景链）。声明侧由 B 领域包（如 {@code agents.yaml} 的
     * {@code delegateMode: forced}）持有，C 侧实现负责读取并汇总。</p>
     *
     * @return 需强制委派的场景/流程 ID 集合；未声明 → 空集合
     */
    default List<String> forcedDelegateSceneIds() {
        return java.util.Collections.emptyList();
    }

    /**
     * 【可选】本域执行体的**中文提及别名表**（用户面 {@code @别名} → 能力段）。
     *
     * <p>★ 2026-10-10（P1 审计 #3）：业务词表出 A 层红线 —— 原 A 层
     * {@code AgentDirectoryService.ALIAS} 静态表（业务报表/业务流水/税务…）违反
     * 「A 层不出现业务身份」约束，现收口为本端口声明；宿主按缺席降级（无别名 ⇒
     * 仅支持 agentId/能力段/展示名精确匹配）。声明侧由 B 领域包 {@code agents.yaml}
     * 的 {@code aliases:} 段持有，C 侧实现负责读取并兜底。</p>
     *
     * @return 每项为 {@code String[]{别名, 能力段}}（如 {@code ["业务报表","bank-statement"]}）；
     *         未声明 → 空集合
     */
    default List<String[]> mentionAliases() {
        return java.util.Collections.emptyList();
    }
}
