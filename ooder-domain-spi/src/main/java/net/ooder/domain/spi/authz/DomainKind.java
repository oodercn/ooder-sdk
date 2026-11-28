package net.ooder.domain.spi.authz;

/**
 * 域类型（★ 2026-10-17 域权限架构 P0）。
 *
 * <p>模型口径（产品已锁定）：
 * <ul>
 *   <li>{@link #RUNTIME} —— <b>固定运行域</b>：决策 / 维护 / 助手，平台内置、不随领域包扩展；</li>
 *   <li>{@link #PROFESSIONAL} —— <b>专业域</b>：财务 / 人力 / 销售 / 开发…，<b>平行、可扩展</b>，
 *       由各 B 领域包自带 <code>domain.yaml</code> 声明。</li>
 * </ul>
 *
 * <p>与"入口能力 profile（entryProfile）"是**两个概念**：前者是权限/数据边界，后者是入口默认能力；
 * 禁止互相复用（见 ADR §1）。</p>
 */
public enum DomainKind {

    /** 固定运行域（决策 / 维护 / 助手）。 */
    RUNTIME,

    /** 可扩展专业域（财务 / 人力 / 销售 / 开发…）。 */
    PROFESSIONAL
}
