package net.ooder.sc.client.internal;

import java.util.Map;
import java.util.function.Consumer;

/**
 * SSE 流抽象（**可注入**）。
 *
 * <p>生产实现由 {@link ScTransport#stream(String)} 提供（JDK {@code HttpURLConnection} 阻塞读行）；
 * 测试实现可逐帧回放 —— 使"推送 → 精准失效"这条链路**无需真实网络**即可验证。</p>
 */
public interface ScStream {

    /**
     * 阻塞消费，逐帧回调（每帧为 `data:` 的 JSON 对象）。
     *
     * <p>返回表示流正常结束；抛异常表示中断（调用方应回退到轮询兜底）。</p>
     */
    void consume(Consumer<Map<String, Object>> onEvent) throws Exception;

    /** 关闭底层连接（幂等；应能打断正在阻塞的 {@link #consume}）。 */
    void close();
}
