package net.ooder.sc.client.internal;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.sc.spi.ScException;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 极简 HTTP 传输（{@link ScHttp} 的生产实现）。
 *
 * <p><b>刻意零三方依赖</b>：仅 JDK {@link HttpURLConnection} + fastjson2 —— 本模块是 SDK 实现层，
 * 消费方含独立节点/沙箱/第三方，必须保持"零重依赖"（对齐 {@code ooder-cluster-client} 口径）。</p>
 *
 * <p>鉴权：appClient 携带 {@code Authorization: Bearer ${skill.center.token}}；
 * nodeClient 写操作可传 {@code sessionToken}（由调用方经 {@code bearer} 参数指定）。</p>
 *
 * <p>错误口径：非 2xx 正常返回 {@link ScResponse}（由调用方判状态码）；
 * 仅"连接/超时/解析"三类故障抛 {@link ScException}（{@code LOCAL_*}）。</p>
 *
 * <p>★ 另提供 {@link #stream(String)}：SSE（{@code text/event-stream}）阻塞流，供 B1 推送使用。</p>
 */
public final class ScTransport implements ScHttp {

    private final String endpoint;
    private final String staticToken;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public ScTransport(String endpoint, String staticToken, int connectTimeoutMs, int readTimeoutMs) {
        String e = endpoint == null ? "" : endpoint.trim();
        while (e.endsWith("/")) {
            e = e.substring(0, e.length() - 1);
        }
        this.endpoint = e;
        this.staticToken = staticToken;
        this.connectTimeoutMs = connectTimeoutMs <= 0 ? 3_000 : connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs <= 0 ? 10_000 : readTimeoutMs;
    }

    public String endpoint() {
        return endpoint;
    }

    // ==================== ScHttp：请求-响应 ====================

    @Override
    public ScResponse get(String path) {
        return exchange("GET", path, null, staticToken);
    }

    @Override
    public ScResponse get(String path, Map<String, String> extraHeaders) {
        return exchangeFull("GET", path, null, staticToken, extraHeaders);
    }

    @Override
    public ScResponse post(String path, Map<String, Object> body) {
        return exchange("POST", path, body, staticToken);
    }

    @Override
    public ScResponse put(String path, Map<String, Object> body) {
        return exchange("PUT", path, body, staticToken);
    }

    @Override
    public ScResponse exchange(String method, String path, Map<String, Object> body, String bearer) {
        return exchangeFull(method, path, body, bearer, null);
    }

    private ScResponse exchangeFull(String method, String path, Map<String, Object> body, String bearer,
                                    Map<String, String> extraHeaders) {
        String url = endpoint + (path == null ? "" : path);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Accept", "application/json");
            if (bearer != null && !bearer.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearer.trim());
            }
            if (extraHeaders != null) {
                for (Map.Entry<String, String> en : extraHeaders.entrySet()) {
                    if (en.getKey() != null && en.getValue() != null && !en.getValue().trim().isEmpty()) {
                        conn.setRequestProperty(en.getKey(), en.getValue().trim());
                    }
                }
            }
            if (body != null) {
                byte[] payload = JSON.toJSONString(body).getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                } finally {
                    os.close();
                }
            }

            int status = conn.getResponseCode();
            String raw = readBody(status >= 200 && status < 400
                    ? conn.getInputStream() : conn.getErrorStream());
            return new ScResponse(status, parseEnvelope(raw, url, status), raw);
        } catch (ScException e) {
            throw e;
        } catch (java.net.SocketTimeoutException e) {
            throw ScException.timeout(url);
        } catch (IOException e) {
            throw ScException.unreachable(url, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ==================== ScHttp：SSE 流（B1） ====================

    @Override
    public ScStream stream(String path) throws Exception {
        String url = endpoint + path;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(connectTimeoutMs);
        // SSE：无限读超时（由服务端 timeout 或 close() 结束）
        conn.setReadTimeout(0);
        conn.setRequestProperty("Accept", "text/event-stream");
        if (staticToken != null && !staticToken.trim().isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + staticToken.trim());
        }
        int status = conn.getResponseCode();
        if (status < 200 || status >= 300) {
            conn.disconnect();
            throw new ScException("STREAM_UNAVAILABLE", "SSE 建流失败: status=" + status, status);
        }
        return new TransportStream(conn);
    }

    /** {@link ScStream} 的 JDK 实现（阻塞读行 → 帧回调）。 */
    private static final class TransportStream implements ScStream {

        private final HttpURLConnection conn;
        /** ★ 持有输入流：`close()` 需**先关流**才能打断阻塞中的 `read()`。 */
        private volatile InputStream in;
        private volatile boolean closed;

        TransportStream(HttpURLConnection conn) {
            this.conn = conn;
        }

        @Override
        public void consume(Consumer<Map<String, Object>> onEvent) throws Exception {
            if (closed) {
                return;
            }
            InputStream is = conn.getInputStream();
            this.in = is;
            if (closed) {
                // 极端竞态：建流与关闭同时发生
                try {
                    is.close();
                } catch (IOException ignore) {
                    // 忽略
                }
                return;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            StringBuilder data = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    // 帧结束：有 data ⇒ 回调
                    if (data.length() > 0) {
                        emit(data.toString(), onEvent);
                        data.setLength(0);
                    }
                    continue;
                }
                if (line.charAt(0) == ':') {
                    continue;                     // 心跳注释
                }
                if (line.startsWith("data:")) {
                    if (data.length() > 0) {
                        data.append('\n');
                    }
                    data.append(line.substring(5).trim());
                }
                // event: / id: / retry: 忽略（负载自身已含类型语义）
            }
            if (data.length() > 0) {
                emit(data.toString(), onEvent);
            }
        }

        private void emit(String json, Consumer<Map<String, Object>> onEvent) {
            try {
                JSONObject obj = JSON.parseObject(json);
                if (obj != null) {
                    onEvent.accept(obj);
                }
            } catch (Exception e) {
                // 单帧坏数据不中断整条流
                org.slf4j.LoggerFactory.getLogger(ScTransport.class)
                        .debug("[sc] SSE 帧解析失败（跳过）: {}", e.toString());
            }
        }

        /**
         * ★ 关闭（**实测踩过的阻塞点**）：当另一线程正阻塞于"无限读超时的 {@code read()}"时，
         * {@code InputStream.close()} / {@link HttpURLConnection#disconnect()} **都可能长时间不返回**
         * （线程转储已证：真实端到端 {@code client.close()} 卡在此行）。
         *
         * <p>故本方法**只摘状态并异步拆除**：<b>立即返回</b>，实际的关流/disconnect 交给 daemon 线程
         * —— 既保证调用方不被阻塞，又能通过"关输入流"打断阻塞中的读（读线程随之退出）。</p>
         */
        @Override
        public void close() {
            closed = true;
            final InputStream is = in;
            final HttpURLConnection c = conn;
            Thread t = new Thread(new Runnable() {
                @Override
                public void run() {
                    if (is != null) {
                        try {
                            is.close();
                        } catch (Throwable ignore) {
                            // 忽略
                        }
                    }
                    try {
                        c.disconnect();
                    } catch (Throwable ignore) {
                        // 忽略
                    }
                }
            }, "sc-sse-close");
            t.setDaemon(true);
            t.start();
        }
    }

    // ==================== 内部 ====================

    private Map<String, Object> parseEnvelope(String raw, String url, int status) {
        if (raw == null || raw.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        JSONObject obj;
        try {
            obj = JSON.parseObject(raw);
        } catch (Exception e) {
            // 非 JSON（如 HTML 错误页）——非 2xx 时容忍，交由调用方按状态码处理
            if (status >= 200 && status < 300) {
                throw ScException.malformed(url, raw);
            }
            Map<String, Object> fallback = new LinkedHashMap<String, Object>();
            fallback.put("raw", raw);
            return fallback;
        }
        if (obj != null && Boolean.FALSE.equals(obj.get("ok"))) {
            String code = obj.get("errorCode") == null ? "SC_ERROR" : String.valueOf(obj.get("errorCode"));
            String msg = obj.get("message") == null ? "skillCenter 返回失败" : String.valueOf(obj.get("message"));
            // ★ 诊断友好（**实测教训**：中心 badRequest 信封只有 {ok:false,errorCode,errors[]}，无 message
            //   ⇒ 原来异常只显示"返回失败"，定位不到是哪个字段不合规）。此处把 code 与 errors[] 一并带出。
            StringBuilder sb = new StringBuilder("skillCenter 返回失败");
            sb.append(" [code=").append(code).append(", status=").append(status).append(']');
            sb.append(": ").append(msg);
            Object errs = obj.get("errors");
            if (errs != null) {
                sb.append("; errors=").append(errs);
            }
            throw new ScException(code, sb.toString(), status);
        }
        return obj == null ? Collections.<String, Object>emptyMap() : obj;
    }

    private static String readBody(InputStream in) throws IOException {
        if (in == null) {
            return null;
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try {
                in.close();
            } catch (IOException ignore) {
                // 忽略关闭异常
            }
        }
    }
}
