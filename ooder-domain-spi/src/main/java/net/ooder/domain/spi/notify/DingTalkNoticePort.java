package net.ooder.domain.spi.notify;

import java.util.Map;

/**
 * 钉钉工作通知端口（SPI）。
 *
 * <p>业务域在关键节点给责任人发工作通知（待处理月度推送、业务审批提醒等）。
 * 发送实现 {@code net.ooder.studio.chat.dingtalk.DingTalkNoticeService} 属 Studio 内核，
 * 沙箱不含内核 —— 故以本端口解耦。</p>
 *
 * @author OODER Team
 * @since 2026-10-29（finance 内核解耦 P0-4）
 */
public interface DingTalkNoticePort {

    /**
     * 发送一条工作通知。
     *
     * @param notice 通知体（userid_list / title / text / agent_id 等，键语义由内核侧定义）
     * @return 钉钉响应（含 errcode/errmsg 等），失败时返回空 Map 而非抛异常
     */
    Map<String, Object> send(Map<String, Object> notice);

    /** 配置热刷新（配置管理保存后调用，使新配置立即生效）。 */
    void refreshRuntimeConfig();
}
