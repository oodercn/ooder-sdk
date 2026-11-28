package net.ooder.scene.skill.unit.action;

import net.ooder.scene.action.ActionContext;
import net.ooder.scene.action.ActionResult;
import net.ooder.skills.executor.SkillUnit;
import net.ooder.skills.executor.SkillUnitDescriptor;

import java.util.Map;

/**
 * 统一动作接口 — REST API 与 ToolCall 同源实现。
 * 每个动作只有一个实现，REST Controller 和 ToolUnit 适配器共享此实现。
 *
 * <p>★ S3-二期 批 4-B-6(2026-10-07)：本接口为**动作载体的最终实现级契约**，已迁入
 * {@code net.ooder.scene.skill.unit.action}（命名规约 {@code unit.<载体>}）。
 * 原 S3-二期批 3 的 {@code @Deprecated} 软迁移标记**已撤销** —— 该载体不做删除（不设别名层），
 * 统一门面 {@code net.ooder.scene.skill.executor.SkillExecutorRegistry.execute(SkillInvocation)}
 * 经 {@code UnifiedActionExecutorAdapter} 适配本接口。</p>
 */
public interface UnifiedAction extends SkillUnit<ActionContext> {
    /** 动作唯一标识（如 "todo.create", "snapshot.list", "skill.install"） */
    String getActionId();
    /** 动作描述（供LLM理解用途） */
    String getDescription();
    /** 参数定义（JSON Schema格式） */
    Map<String, Object> getParamSchema();
    /** 执行动作 */
    ActionResult execute(ActionContext context);
    /** 该动作所需的最低角色（null=无限制） */
    default String getRequiredRole() { return null; }
    /** 该动作所属的类别（供分组和发现） */
    default String getCategory() { return "general"; }

    /* ================= ★ 批 4-B-3(2026-10-07)：实现级统一契约桥接 =================
     * 本接口现同时是 L0 的 SkillUnit<ActionContext> —— "37 个动作实现在实现级统一
     * 契约下自动成立"，**无需逐个改动实现文件**。
     *
     * 桥接为何可行：UnifiedAction.execute(ActionContext) 与
     * SkillUnit.execute(Map, ActionContext) 是**不同签名**（1 参 vs 2 参），
     * 不构成重载冲突，故可用 default 方法把后者委托给前者。
     *
     * 口径说明：本载体的**原生上下文** ActionContext 已承载执行所需参数与调用方身份
     * （REST Controller 与 ToolCall 两条通道各自装箱）；`args` 为门面补充通道，由载体级
     * 适配器（UnifiedActionExecutorAdapter）在调用前折入 ctx，故此处不重复消费。
     * 载体特有的授权语义 getRequiredRole() 折入 descriptor().attributes，不另立契约。
     * ======================================================================== */

    @Override
    default SkillUnitDescriptor descriptor() {
        String id = getActionId();
        return SkillUnitDescriptor.of(id, "unified_action")
                .name(id)
                .description(getDescription())
                .category(getCategory())
                .paramSchema(getParamSchema())
                .attribute("requiredRole", getRequiredRole())
                .build();
    }

    @Override
    default Object execute(Map<String, Object> args, ActionContext context) {
        return execute(context);
    }
}
