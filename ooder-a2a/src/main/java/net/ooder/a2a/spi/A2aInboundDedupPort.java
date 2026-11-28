package net.ooder.a2a.spi;

/**
 * ★★ L2 A2A 入站幂等端口（2026-10-01 R1-1 修复）—— 协议层对"入站消息是否已处理过"的唯一依赖。
 *
 * <h3>为什么需要</h3>
 * <p>协议栈主入站路径 {@code A2AProtocolServiceImpl.dispatchMqttMessage} 此前**无去重**：
 * 每节点同时存在 E4-1({@code ooder/event/#}) 与 E4-2({@code ooder/event/A2A/#}) 两个 qos1 订阅，
 * 同一条 A2A 消息会被双投递；叠加 EMQX qos1 延迟重投，会导致
 * {@code TASK_REQUEST} 被执行两次、{@code PARALLEL_AGGREGATED} 被聚合两次（审计 C4 / R1-1 点名）。</p>
 *
 * <p>宿主侧已有落盘幂等台账（ooder-pro 的 {@code A2aInboundLedger}，TTL 24h），
 * 但仅被并行协调器/运维端点使用。本端口把该能力<b>依赖倒置</b>进协议层，
 * 使 L2 无需依赖 ooder-pro 即可在主入站路径做权威去重。</p>
 *
 * <h3>契约（实现方必须遵守）</h3>
 * <ul>
 *   <li>{@code seenAndRecord(key)} 返回 {@code true} = 该键在保留期内**已出现过**（重复，调用方应丢弃）；
 *       首次出现返回 {@code false} 并登记。</li>
 *   <li><b>容错铁律</b>：实现必须自吞全部异常，<b>不得抛出</b>。任何异常场景一律返回 {@code false}
 *       —— 宁可重复处理，也绝不因去重故障丢消息或中断 A2A 主链。</li>
 * </ul>
 *
 * <p>实现为可选注入（{@code @Autowired(required=false)}）；缺失时协议栈退化为"无去重"模式
 * （与修复前行为一致），但不会因缺实现而失败。</p>
 */
public interface A2aInboundDedupPort {

    /**
     * 判定并登记：返回 {@code true} = 保留期内该键已出现过（重复）。
     *
     * @param key 去重键（协议层使用 {@code "RECV|" + messageId}）
     * @return 是否重复；实现内部异常时返回 {@code false}
     */
    boolean seenAndRecord(String key);
}
