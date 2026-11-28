package net.ooder.domain.spi.knowledge;

import java.util.Map;

/**
 * ★ 2026-10-07（契约迁址）：渐进式知识**端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.knowledge.ProgressiveKnowledgePort}。
 *
 * <h3>为什么需要它</h3>
 * <p>知识库维护智能体后端与宿主存在双向耦合。实测宿主侧对知识的**实际消费**只有两处：
 * 取整包文本拼进 prompt、以及按披露级别分别注入。⇒ 端口只暴露 {@code String} / {@code Map}
 * 返回方法，无需把知识模型类型搬到宿主。</p>
 *
 * <h3>可缺失（务必按"能力缺席"降级）</h3>
 * <p>宿主未装载知识模块时取不到实现 ⇒ 调用方必须短路，不抛异常、不阻断启动。
 * 返回 {@code null}/空串即"无知识"。</p>
 *
 * <p>实现方：{@code ooder-pro} 的 {@code ProgressiveKnowledgePortProvider}（经
 * {@code META-INF/services} 注册）。本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface ProgressiveKnowledgePort {

    /**
     * 按知识域 + token 预算加载渐进式知识，并**渲染为可直接注入 prompt 的文本**。
     *
     * @param domain      知识域（由场景 id 映射而来）
     * @param tokenBudget token 预算
     * @param context     上下文（可选键：intent / sceneGroupId / deepScene / toolAccess /
     *                    complianceRefinement）；可为 {@code null}
     * @return 渲染后的知识文本；无实现 / 无内容 / 异常时返回 {@code null}（调用方按"无知识"处理）
     */
    String loadProgressiveContent(String domain, int tokenBudget, Map<String, Object> context);

    /**
     * 按知识域 + token 预算加载渐进式知识，返回**「级别名 → 该级内容」**的有序映射。
     *
     * <p>宿主另一处消费点需要**按披露级别分别注入**（L1 恒定注入、L2 场景匹配后注入、
     * L3 合规修正阶段注入），只用整包文本无法满足。</p>
     *
     * <p>键用**级别名的字符串**（如 {@code "L1_IDENTITY"}）而非枚举 ——
     * 使宿主不需要依赖知识模块的枚举类型，保持端口"零模型类型"。</p>
     *
     * @param domain      知识域
     * @param tokenBudget token 预算
     * @param context     同 {@link #loadProgressiveContent}
     * @return 级别名 → 内容（仅含**确实有内容**的级别，按披露顺序）；无实现/异常时返回**空 Map**（非 null）
     */
    Map<String, String> loadProgressiveLevels(String domain, int tokenBudget, Map<String, Object> context);
}
