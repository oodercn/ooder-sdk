package net.ooder.sc.client.internal;

import java.util.Map;

/**
 * skillCenter HTTP 抽象（**可注入**）。
 *
 * <p>生产实现 = {@link ScTransport}（JDK {@code HttpURLConnection}，零三方依赖）；
 * 测试实现 = 内存桩（返回预置 {@link ScResponse}）。</p>
 *
 * <p>引入本接口的动因：地址订阅（B1/B2/B3）与缓存失效是"协议语义"正确性所在，
 * 必须能在**无中心、无网络**的条件下单测。</p>
 */
public interface ScHttp {

    ScResponse get(String path);

    /**
     * GET + 附加头（**appClient 静态令牌照常自动附**）—— 供目录读面的管理层端点
     * （{@code X-Cluster-Admin-Token}）等需要额外头的读操作使用。
     */
    ScResponse get(String path, Map<String, String> extraHeaders);

    ScResponse post(String path, Map<String, Object> body);

    ScResponse put(String path, Map<String, Object> body);

    /** 指定 bearer（nodeClient 写操作传 sessionToken）。 */
    ScResponse exchange(String method, String path, Map<String, Object> body, String bearer);

    /**
     * 以 SSE 方式建流（**B1 推送**）。
     *
     * @throws Exception 建流失败（非 2xx / 不可达）——调用方据此回退到 B2 轮询
     */
    ScStream stream(String path) throws Exception;
}
