package net.ooder.domain.spi.push;

import java.util.Map;

/**
 * SSE 推送端口（SPI）。
 *
 * <p>业务域把「产出物已生成」「流程节点推进」等事件推给会话订阅方（浏览器 SSE）。
 * 推送实现 {@code net.ooder.studio.chat.engine.SseEventPushService} 属 Studio 内核，
 * 沙箱不含内核 —— 故以本端口解耦，内核实现在适配器里桥接。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P0-3）
 */
public interface SsePushPort {

    /**
     * 向指定会话的所有订阅者广播事件。
     *
     * @return 实际推送成功的订阅者数量
     */
    int broadcastToConversation(String conversationId, String eventName, Object payload, String excludeSessionId);

    /** 推送流程事件（供流程引擎/网关订阅）。 */
    void pushFlowEvent(String eventName, Map<String, Object> data);
}
