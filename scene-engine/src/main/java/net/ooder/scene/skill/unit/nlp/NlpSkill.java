package net.ooder.scene.skill.unit.nlp;

import net.ooder.scene.flow.execution.SkillExecutionContext;
import net.ooder.scene.flow.SkillFlowEngine.ActivityExecutor;
import net.ooder.skills.executor.SkillUnit;
import net.ooder.skills.executor.SkillUnitDescriptor;

import java.util.Map;

/**
 * NLP Skill接口 - 每个SkillFlow节点对应的独立执行器。
 * 继承自SkillFlowEngine.ActivityExecutor，可直接注册到SkillFlowEngine。
 *
 * <p>已移除的 @Deprecated 方法：</p>
 * <ul>
 *   <li>getSkillId() — 已移至 ActivityExecutor.getSkillId()，注册时仍需覆盖</li>
 *   <li>getGroupId() — 由 ActivityDefinition.swimLaneId 驱动</li>
 *   <li>getDisplayName() — 由 ActivityDefinition.displayName 驱动</li>
 *   <li>getDescription() — 由 ActivityDefinition.description 驱动</li>
 *   <li>getOrder() — 由 ActivityDefinition.order 驱动</li>
 * </ul>
 *
 * <p>★ S3-二期 批 4-B-6(2026-10-07)：本接口为**NLP 载体的最终实现级契约**，已迁入
 * {@code net.ooder.scene.skill.unit.nlp}（命名规约 {@code unit.<载体>}）。
 * 原 S3-二期批 3 的 {@code @Deprecated} 软迁移标记**已撤销** —— 该载体不做删除（不设别名层），
 * 统一门面 {@code net.ooder.scene.skill.executor.SkillExecutorRegistry.execute(SkillInvocation)}
 * 经 {@code NlpSkillRegistryAdapter} 适配本接口。</p>
 */
public interface NlpSkill extends ActivityExecutor, SkillUnit<SkillExecutionContext> {

    /** 是否为Gateway节点 */
    default boolean isGateway() { return false; }

    /** Gateway分支名称列表 */
    default String[] getBranchNames() { return new String[0]; }

    /* ================= ★ 批 4-B-2(2026-10-07)：实现级统一契约桥接 =================
     * 本接口现同时是 L0 的 SkillUnit<SkillExecutionContext> —— 即"41 个 NlpSkill 实现
     * 在实现级统一契约下自动成立"，**无需逐个改动实现类**。
     *
     * 桥接为何可行：ActivityExecutor.execute(SkillExecutionContext) 与
     * SkillUnit.execute(Map, SkillExecutionContext) 是**不同签名**（1 参 vs 2 参），
     * 不构成重载冲突，故可用 default 方法把后者委托给前者。
     *
     * 口径说明：本载体的**原生上下文**即 SkillExecutionContext（含 ActivityDefinition /
     * ProcessDefinition / ActivityInstance / ProcessInstance / rawContext），执行所需信息
     * 已由它承载；`args` 为门面补充通道，由载体级适配器
     * (NlpSkillRegistryAdapter) 负责在调用前折入 ctx，故此处不重复消费。
     * ======================================================================== */

    @Override
    default SkillUnitDescriptor descriptor() {
        String id = getSkillId();
        return SkillUnitDescriptor.of(id, "nlp_skill")
                .name(id)
                .category("nlp-skill")
                .attribute("isGateway", isGateway())
                .attribute("branchNames", getBranchNames())
                .build();
    }

    @Override
    default Object execute(Map<String, Object> args, SkillExecutionContext context) {
        return execute(context);
    }
}