package net.ooder.a2a.spi;

import java.util.Map;

/**
 * ★ 2026-09-12（A2A 落地 Step 4）：A2A 事件出口端口（SPI 倒置）。
 *
 * <p><b>为什么用 SPI</b>：硬约束 —— L2（ooder-a2a）不得依赖 scene-engine（scene 反向依赖本模块）。
 * 因此 L2 不能直接引用 L4 的 SSE 推送实现，只能声明本端口，由宿主（ooder-pro）提供实现并转发到
 * SSE（见 {@code net.ooder.studio.chat.a2a.SseA2AEventPort}）。</p>
 *
 * <p>端口缺失时 L2 只 debug，不影响协议主链（与 {@link AgentDirectoryPort} 同一降级哲学）。</p>
 *
 * @author Ooder Team
 */
public interface A2AEventPort {

    /**
     * 一条 A2A 事件（消息发射 / 失败）。
     *
     * @param eventType 事件类型：{@code a2a_message}（出站/入站消息）/ {@code a2a_failed}（投递失败或有异常）
     * @param data      事件数据（字段见 {@code ChatBusEvents.contract.json} 的 a2a_message / a2a_failed 定义）
     */
    void messageEmitted(String eventType, Map<String, Object> data);
}
