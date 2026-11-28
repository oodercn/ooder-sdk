package net.ooder.skills.executor;

import net.ooder.skills.api.SkillDefinition;

import java.util.Collections;
import java.util.Set;

/**
 * ★ S3-二期 三-3(2026-10-07)：**统一技能执行门面（能力族契约）**。
 *
 * <p>★ 本接口由 {@code scene-engine} 的 {@code net.ooder.scene.skill.SkillExecutor} **上移到 L0**
 * （{@code skills-framework}），并做了一处**签名收口**：{@code definition()} 的返回类型
 * 由引擎侧视图模型改为 **统一模型 {@link SkillDefinition}**（SDK 契约）——
 * 这与全平台统一采用的技能模型一致，也避免 L0 契约反向引用引擎私有类型。</p>
 *
 * <h3>能力族 / 编排族（两族并列，不合并）</h3>
 * <ul>
 *   <li><b>能力族</b>（本接口）：一次调用一次产出，可寻址 —— 收纳 {@code ToolUnit} /
 *       {@code CapabilityUnit} / {@code NlpSkill} / {@code UnifiedAction}；</li>
 *   <li><b>编排族</b>（{@link SkillOrchestrator}）：会话级编排入口 —— 收纳 {@code ChatScene}。</li>
 * </ul>
 *
 * <h3>回退口径</h3>
 * <p>{@link #execute} **不抛异常**给调用方 —— 载体内部异常一律折成 {@link SkillResult#fail(String)}。</p>
 */
public interface SkillExecutor {

    /** 本适配器对应的载体描述（{@code skillType} = 载体编码，见宿主侧 {@code SkillCarrierKind}）。 */
    SkillDefinition definition();

    /** 适配器标识（默认取 {@link #definition()} 的 skillId）。 */
    default String id() {
        SkillDefinition d = definition();
        return d != null ? d.getSkillId() : null;
    }

    /**
     * 执行一次技能调用。
     *
     * @param invocation 入参（{@code skillId} 指定载体内的具体技能）
     * @return 结果；失败不抛异常，返回 {@link SkillResult#fail(String)}
     */
    SkillResult execute(SkillInvocation invocation);

    /**
     * 本适配器**可派发的具体技能 id 集合**（载体自述）。
     *
     * <p>用于统一入口按 {@code skillId} 跨载体派发。默认空集 = 只能按适配器自身 id 直接调用。</p>
     */
    default Set<String> skillIds() {
        return Collections.emptySet();
    }

    /**
     * 是否需要**载体原生上下文**才能执行。
     *
     * <p>{@code true} 表示本载体的技能脱离其原生环境无法执行（如 {@code NlpSkill} 必须由流程引擎
     * 提供执行上下文）；此时调用方不提供原生上下文将得到可读的失败结果。</p>
     */
    default boolean requiresNativeContext() {
        return false;
    }
}
