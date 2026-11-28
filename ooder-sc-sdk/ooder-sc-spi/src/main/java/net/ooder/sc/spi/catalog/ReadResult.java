package net.ooder.sc.spi.catalog;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ 目录读面单次读取结果（**状态保全 + 形态保全**）。
 *
 * <p>与寻址/节点快照等**路由消费面**的 best-effort 口径（失败 ⇒ 空、静默）不同，
 * 目录读面服务**运营/诊断视图**（console 管理台等）：消费方必须能区分
 * 「中心真的没数据」与「中心不可达 / 鉴权失败」—— 故结果**携带上游状态**，绝不静默。</p>
 *
 * <h3>口径</h3>
 * <ul>
 *   <li>{@code ok} = 上游 2xx；{@code status} = 上游 HTTP 状态码（本地连接类异常 = 0）；</li>
 *   <li>{@code body} = 中心**原始响应体**（{@code Map} 承载，零依赖；形态保全 ——
 *       代理面可直接透传，不做字段解释与归一）；</li>
 *   <li>失败时 {@code body} 尽力携带 {@code {errorCode, message}}（来自中心错误信封或本地异常）；</li>
 *   <li>**不外抛**：所有失败都折算成 {@code ok=false} 的结果（诊断面永不打断页面）。</li>
 * </ul>
 */
public final class ReadResult {

    private final boolean ok;
    private final int status;
    private final Map<String, Object> body;

    private ReadResult(boolean ok, int status, Map<String, Object> body) {
        this.ok = ok;
        this.status = status;
        this.body = body == null ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(body));
    }

    /** 工厂：按上游状态构造（body 为中心原始响应体，可为 {@code null} ⇒ 空表）。 */
    public static ReadResult of(boolean ok, int status, Map<String, Object> body) {
        return new ReadResult(ok, status, body);
    }

    /** 工厂：本地/上游失败（body 携带 {@code {errorCode, message}}）。 */
    public static ReadResult failure(int status, String errorCode, String message) {
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("ok", Boolean.FALSE);
        if (errorCode != null && !errorCode.isEmpty()) {
            body.put("errorCode", errorCode);
        }
        if (message != null && !message.isEmpty()) {
            body.put("message", message);
        }
        return new ReadResult(false, status, body);
    }

    /** 是否成功（上游 2xx）。 */
    public boolean isOk() {
        return ok;
    }

    /** 上游 HTTP 状态码；本地连接类异常 = 0。 */
    public int getStatus() {
        return status;
    }

    /** 中心原始响应体（不可变；失败时尽力含 {@code errorCode}/{@code message}）。 */
    public Map<String, Object> getBody() {
        return body;
    }

    @Override
    public String toString() {
        return "ReadResult{ok=" + ok + ", status=" + status + ", bodyKeys=" + body.keySet() + '}';
    }
}
