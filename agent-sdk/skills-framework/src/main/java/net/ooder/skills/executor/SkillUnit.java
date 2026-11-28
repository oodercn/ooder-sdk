package net.ooder.skills.executor;

import java.util.Map;

/**
 * ★ S3-二期 批 4-B-1(2026-10-07)：**技能单元（实现级统一契约）**。
 *
 * <h3>为什么是泛型 {@code <C>}，而不是"把四种载体塞进一个接口"</h3>
 * <p>四套载体的原生执行上下文**本就不同**（{@code ChatContext} / {@code CapabilityContext} /
 * {@code SkillExecutionContext} / {@code ActionContext}）。若强行定义无参上下文，会得到
 * 4 种 execute 签名 + 4 种上下文混杂的**泄漏型接口**；若强行统一上下文，则等于把某个载体的
 * 私有类型提升为全平台契约（反向依赖）。</p>
 * <p>故本契约**泛型于载体原生上下文 {@code C}**：实现类各自声明自己的 {@code C}，
 * 由**载体级门面** {@link SkillExecutor}（一载体一适配器）负责把调用方的
 * {@code SkillInvocation.nativeContext} 转成对应的 {@code C}。⇒ 实现级统一（本接口）
 * 与载体级统一（{@code SkillExecutor}）**分层承担**，互不泄漏。</p>
 *
 * <h3>与 {@link SkillExecutor} 的关系</h3>
 * <pre>
 *   调用方 → SkillExecutor（载体级门面，L0）→ 该载体的适配器 → SkillUnit&lt;C&gt;（实现级，本接口）
 * </pre>
 *
 * <h3>迁移口径（批 4-B）</h3>
 * <p>各载体实现由 {@code implements ToolUnit} 等改为 {@code implements SkillUnit<ChatContext>} 等；
 * 载体特有契约（{@code ToolUnit.toFunctionDefinition()}、{@code NlpSkill.isGateway()}、
 * {@code UnifiedAction.getRequiredRole()}）保留为**载体专属子接口**，不塞进本接口。</p>
 */
public interface SkillUnit<C> {

    /** 统一描述（id / name / description / category / paramSchema / 载体专属 attributes）。 */
    SkillUnitDescriptor descriptor();

    /**
     * 执行一次调用。
     *
     * @param args    入参（载体自定键名；null 视为空）
     * @param context **载体原生上下文**（由载体级适配器装箱传入；可为 null，由实现自行判定）
     * @return 载体原生结果对象（不由本契约规定形态，由载体级适配器折返给调用方）
     */
    Object execute(Map<String, Object> args, C context);

    /** 便捷：实现自述 id（默认取 {@link #descriptor()}）。 */
    default String unitId() {
        SkillUnitDescriptor d = descriptor();
        return d != null ? d.id() : null;
    }
}
