package net.ooder.scene.flow.constant;

/**
 * 流程类别枚举 — v4严格区分子流程与场景流程。
 *
 * <h3>核心差异：</h3>
 * <table>
 *   <tr><th>维度</th><th>子流程(SubProcess)</th><th>场景流程(ScenarioFlow)</th></tr>
 *   <tr><td>定义</td><td>原子化、可复用步骤序列</td><td>完整用户价值交付流程</td></tr>
 *   <tr><td>生命周期</td><td>随父流程创建/销毁</td><td>独立持久化/跨会话恢复</td></tr>
 *   <tr><td>上下文</td><td>继承父流程上下文</td><td>独立6层上下文</td></tr>
 *   <tr><td>路由能力</td><td>仅顺序执行</td><td>XOR/AND/LOOP/BACKWARD</td></tr>
 *   <tr><td>人工节点</td><td>禁止HUMAN节点</td><td>可含HUMAN确认(FC Loop)</td></tr>
 *   <tr><td>验证循环</td><td>无</td><td>validationLoop(最多3次)</td></tr>
 *   <tr><td>可中断性</td><td>不可独立中断</td><td>可独立暂停/恢复</td></tr>
 *   <tr><td>持久化</td><td>状态嵌入父流程</td><td>独立VFS持久化</td></tr>
 * </table>
 *
 * @author Ooder Team
 * @version 4.0
 * @since 2026-07-29
 * @see FlowDefId#flowCategory()
 */
public enum FlowCategory {

    /** 场景流程：完整用户价值交付，独立生命周期，可含GATEWAY/HUMAN/验证循环 */
    SCENARIO_FLOW,

    /** 子流程：原子化可复用步骤序列，无GATEWAY/HUMAN，随父流程创建/销毁 */
    SUB_PROCESS
}
