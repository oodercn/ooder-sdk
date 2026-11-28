package net.ooder.domain.spi.form;

import java.util.List;

/**
 * ★ 2026-10-11（formAgent 泛化）：**表单中心执行体名册端口（SPI）**。
 *
 * <p>与 {@code finance.FinanceAgentSpecPort} 同范式：宿主 A2A 工具（{@code a2a_send} /
 * {@code a2a_query}）需要枚举"表单中心"执行体（用于目标补全与场景组归属），
 * 但不能反向依赖业务模块 —— 故以端口倒置：插件侧实现，宿主侧只依赖本接口。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；<b>能力缺席时降级</b>（不补全执行体，工具本身仍可用）；</li>
 *   <li>{@link #sceneGroupId()} 由实现方声明（不在 A 层接口签名里内联业务常量）；</li>
 *   <li>实现方：{@code ooder-biz-form} 的 {@code FormAgentSpecAdapter}。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface FormAgentSpecPort {

    /**
     * 本域**场景组 ID**（键值由实现方声明）。
     *
     * @return 场景组 ID；能力缺席 → {@code null}（调用方按缺席降级）
     */
    String sceneGroupId();

    /**
     * 表单中心执行体规格清单。
     *
     * @return 每项为 {@code String[]{agentId, 展示名, 场景ID}}；能力缺席 → 空列表
     */
    List<String[]> agentSpecs();

    /**
     * 表单中心执行体 ↔ 场景 配对。
     *
     * @return 每项为 {@code String[]{agentId, sceneId}}；能力缺席 → 空列表
     */
    List<String[]> agentScenePairs();

    /**
     * 执行体 → 场景 ID。
     *
     * @return 非本域执行体 → {@code null}
     */
    String sceneIdFor(String agentId);

    /** 是否本域执行体。 */
    boolean isFormAgentId(String agentId);

    /**
     * 【可选】B 侧 {@code delegateMode: forced} 的强制委派场景清单。
     *
     * <p>宿主路由据此决定"不本地直执行，改经 A2A 委派给执行体"；
     * 未声明 → 空集合（保持旧行为）。</p>
     */
    default List<String> forcedDelegateSceneIds() {
        return java.util.Collections.emptyList();
    }

    /**
     * 【可选】本域执行体的中文提及别名表（用户面 {@code @别名} → 能力段）。
     *
     * @return 每项为 {@code String[]{别名, 能力段}}；未声明 → 空集合
     */
    default List<String[]> mentionAliases() {
        return java.util.Collections.emptyList();
    }
}
