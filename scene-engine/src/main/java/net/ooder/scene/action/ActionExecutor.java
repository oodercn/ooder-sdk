package net.ooder.scene.action;

import net.ooder.scene.skill.unit.action.UnifiedAction;

import java.util.List;

/**
 * 动作执行器接口
 *
 * <p>统一动作执行入口，处理参数验证、权限检查、执行和审计日志。</p>
 *
 * <h3>核心流程：</h3>
 * <ol>
 *   <li>查找动作（actionId → UnifiedAction）</li>
 *   <li>权限检查（requiredRole vs participantRole）</li>
 *   <li>执行动作（UnifiedAction.execute）</li>
 *   <li>发布审计事件（SceneEventPublisher）</li>
 *   <li>返回结果（ActionResult）</li>
 * </ol>
 */
public interface ActionExecutor {

    /**
     * 通过动作ID执行动作
     *
     * @param actionId 动作ID
     * @param context  执行上下文
     * @return 执行结果
     */
    ActionResult execute(String actionId, ActionContext context);

    /**
     * 获取指定角色可用的动作列表
     *
     * @param sceneGroupId 场景组ID
     * @param role         参与者角色
     * @return 可用动作列表
     */
    List<UnifiedAction> getAvailableActions(String sceneGroupId, String role);

    /**
     * 获取动作
     *
     * @param actionId 动作ID
     * @return 动作实例，不存在则返回null
     */
    UnifiedAction getAction(String actionId);

    /**
     * 注册动作
     *
     * @param action 动作实例
     */
    void registerAction(UnifiedAction action);

    /**
     * 检查动作是否存在
     *
     * @param actionId 动作ID
     * @return 是否存在
     */
    boolean hasAction(String actionId);

    /**
     * ★ S3 二期 二-2(2026-10-02)：**只读列举全部已注册动作**（S1 遗留的枚举缺口）。
     *
     * <p>此前 {@code ActionExecutor} 只有 {@code getAction(id)} / {@code getAvailableActions(sg,role)} /
     * {@code hasAction(id)}，**无法"列出全部"** —— 导致统一门面（{@link net.ooder.scene.skill.SkillExecutor}）
     * 无法把 UnifiedAction 载体纳入登记与派发。</p>
     *
     * <p>以 {@code default} 方法加入 ⇒ **对既有实现零破坏**（契约冻结）；实现类按需覆盖。</p>
     *
     * @return 全部动作（不可变视图或副本）；未覆盖的旧实现返回空列表
     */
    default List<UnifiedAction> getAllActions() {
        return java.util.Collections.emptyList();
    }
}
