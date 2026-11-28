package net.ooder.sc.spi.execution;

import java.util.Map;

/**
 * ★ 执行端口（契约层，零依赖）。
 *
 * <p><b>职责边界</b>（对齐归一 §10.3）：</p>
 * <ul>
 *   <li>执行端**只负责执行 + 回填**，**不选目标**（选目标在调度层经
 *       {@code AddressResolverPort}）；</li>
 *   <li>默认实现位于 A 层本地 skill 引擎（{@code SkillFlowEngine} + {@code SkillRegistrationTable}）；
 *       C 业务包实现具体技能；</li>
 *   <li>跨节点执行经南向下发（MQTT），**不在本端口内做网络寻址**。</li>
 * </ul>
 */
public interface ExecutionPort {

    /**
     * 执行一个技能。
     *
     * @param skillId 技能 ID（owner agent 内唯一）
     * @param input   入参
     * @param ctx     执行上下文
     * @return 执行结果（**不得返回 null**；失败也返回 {@link ExecutionResult#fail}）
     */
    ExecutionResult execute(String skillId, Map<String, Object> input, ExecutionContext ctx);
}
