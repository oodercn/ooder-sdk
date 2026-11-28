package net.ooder.scene.skill.executor.adapter;

import net.ooder.scene.skill.unit.nlp.NlpSkill;
import net.ooder.scene.skill.NlpSkillRegistry;
import net.ooder.skills.executor.SkillExecutor;
import net.ooder.skills.executor.SkillInvocation;
import net.ooder.skills.executor.SkillResult;
import net.ooder.scene.skill.registry.SkillCarrierKind;
import net.ooder.scene.skill.registry.SkillDefinitions;

import net.ooder.scene.flow.execution.SkillExecutionContext;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * ★ S3 二期 二-1(2026-10-02)：{@code NlpSkill} 载体的 {@link SkillExecutor} 适配器。
 *
 * <p><b>只读委托</b>：不复制状态、不改注册机制 —— 执行时仍由 {@code NlpSkillRegistry} 提供实例，
 * 仍调用其原生 {@code execute(SkillExecutionContext)}；本类只做"参数装箱 / 结果折返"。</p>
 *
 * <p><b>关键约束（实测得出）</b>：{@code NlpSkill} 是流程活动执行器，其
 * {@code execute(SkillExecutionContext)} 依赖流程引擎在运行期提供的完整上下文
 * （ActivityDefinition / ProcessInstance / rawContext 等），**脱离流程无法执行**。
 * 因此 {@link #requiresNativeContext()} 返回 {@code true}，调用方未提供原生上下文时返回可读失败，
 * 而不是伪造一个空上下文（会造成"看起来成功但语义错误"的假绿）。</p>
 */
@Component
public class NlpSkillRegistryAdapter implements SkillExecutor {

    /** 适配器自身的登记 id（不等于任何具体技能 id）。 */
    public static final String ADAPTER_ID = "carrier-nlp-skill";

    private final NlpSkillRegistry registry;

    public NlpSkillRegistryAdapter(NlpSkillRegistry registry) {
        this.registry = registry;
    }

    @Override
    public net.ooder.skills.api.SkillDefinition definition() {
        Map<String, String> b = new LinkedHashMap<>();
        b.put("carrier", "NlpSkill");
        b.put("registrySize", String.valueOf(registry.getAllSkills().size()));
        return SkillDefinitions.of(ADAPTER_ID, SkillCarrierKind.NLP_SKILL,
                "NLP Skill 载体适配器",
                "以 NlpSkillRegistry 为后端的 SkillExecutor 门面（S3 二期 二-1）；技能须在流程上下文中执行",
                NlpSkillRegistry.class.getName(), b);
    }

    @Override
    public Set<String> skillIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (NlpSkill s : registry.getAllSkills()) {
            if (s.getSkillId() != null) ids.add(s.getSkillId());
        }
        return Collections.unmodifiableSet(ids);
    }

    @Override
    public boolean requiresNativeContext() {
        return true;
    }

    @Override
    public SkillResult execute(SkillInvocation invocation) {
        String target = invocation.skillId();
        if (ADAPTER_ID.equals(target)) {
            return SkillResult.fail("需指定具体 NlpSkill 的 skillId（如 resolveLlmConfig），当前传入的是适配器 id");
        }
        NlpSkill skill = registry.getSkill(target);
        if (skill == null) {
            return SkillResult.fail("未注册的 NlpSkill: " + target);
        }
        SkillExecutionContext ctx = invocation.nativeContextAs(SkillExecutionContext.class);
        if (ctx == null) {
            return SkillResult.fail("NlpSkill 只能在流程执行上下文中运行（需 nativeContext=SkillExecutionContext）");
        }
        try {
            return SkillResult.ok(skill.execute(ctx));
        } catch (Throwable t) {
            return SkillResult.fail("NlpSkill 执行异常: " + t);
        }
    }
}
