package net.ooder.sc.client.registration;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ★ T5.4（2026-10-10）：**集群接入协议的唯一实现**（免依赖：JDK {@link HttpURLConnection} + fastjson2）。
 *
 * <h3>为什么</h3>
 * <p>此前 vfs-core / lucene-server / im-ai / agent-sdk-core 四份 {@code ClusterJoinClient} **各自实现**
 * 同一套集群接入协议（端点/三段式/鉴权头/心跳/停机）—— HTTP 库、错误处理、activate 令牌解析逐份漂移。
 * 本类把**协议实现收敛为一份**，四处 JoinClient 仅保留各自 Spring 外壳（配置/生命周期）并**委派**本类。</p>
 *
 * <h3>协议（与 ooder-cluster 管理面一致）</h3>
 * <ul>
 *   <li>加入：{@code POST /api/cluster/join}（join-link 一次性 token）或 {@code POST /api/cluster/nodes}（直注册回退）；</li>
 *   <li>三段式：{@code POST /api/cluster/register}（建账号）→ {@code POST /api/cluster/activate}（签发 {@code nt_}）→ {@code POST /api/cluster/login}（令牌即身份入网）；</li>
 *   <li>保活：{@code PUT /api/cluster/nodes/{id}/heartbeat}；停机：{@code PUT /api/cluster/nodes/{id}/status}（{@code status=OFFLINE}）。</li>
 * </ul>
 *
 * <h3>鉴权头</h3>
 * <p>由调用方经 {@link HeaderProvider} 提供：{@code X-Cluster-Admin-Token}（管理令牌）与
 * {@code X-Cluster-Node-Id}/{@code X-Cluster-Node-Token}（节点 {@code nt_} 令牌，仅 {@code withNodeToken=true} 时）。
 * 各模块的配置来源不同，故鉴权头留在调用方（本类不绑定 Spring 配置）。</p>
 *
 * <h3>失败语义</h3>
 * <p><b>绝不外抛</b>：异常/非 2xx 以状态码 {@code -1} / 原码返回，由调用方按 best-effort 记日志。</p>
 */
public final class ClusterRegistrationClient {

    /** 鉴权头提供者（由各模块按自身配置实现）。 */
    public interface HeaderProvider {
        /**
         * @param withNodeToken 是否附节点 {@code nt_} 令牌（引导/兼容路径传 {@code false}，只带管理令牌）
         * @return 需附加的请求头（可空）
         */
        Map<String, String> headers(boolean withNodeToken);
    }

    /** 网络失败（连接/IO 异常）时的状态码。 */
    public static final int STATUS_UNREACHABLE = -1;

    private final String baseUrl;
    private final HeaderProvider headerProvider;
    private final int timeoutMs;

    public ClusterRegistrationClient(String baseUrl, HeaderProvider headerProvider, int timeoutMs) {
        this.baseUrl = trimSlash(baseUrl);
        this.headerProvider = headerProvider;
        this.timeoutMs = timeoutMs <= 0 ? 3000 : timeoutMs;
    }

    /** 规范化基址（无尾斜杠）。 */
    public String baseUrl() {
        return baseUrl;
    }

    // ==================== 协议方法 ====================

    /** 直注册（兼容/回退通道）：{@code POST /api/cluster/nodes}。 */
    public int registerNode(Map<String, Object> node) {
        return post("/api/cluster/nodes", node, false);
    }

    /** join-link 鉴权接入：{@code POST /api/cluster/join}。 */
    public int join(Map<String, Object> body) {
        return post("/api/cluster/join", body, false);
    }

    /** 三段式①建节点账号：{@code POST /api/cluster/register}。 */
    public int registerAccount(Map<String, Object> body) {
        return post("/api/cluster/register", body, false);
    }

    /**
     * 三段式②签发 {@code nt_}：{@code POST /api/cluster/activate}。
     *
     * @return 令牌；未返回/不可达 → {@code null}
     */
    public String activate(Map<String, Object> body) {
        return extractToken(exec("POST", "/api/cluster/activate", body, false).body);
    }

    /** 三段式③令牌即身份入网：{@code POST /api/cluster/login}。 */
    public int login(Map<String, Object> body) {
        return post("/api/cluster/login", body, true);
    }

    /** 心跳：{@code PUT /api/cluster/nodes/{nodeId}/heartbeat}。 */
    public int heartbeat(String nodeId) {
        return exec("PUT", "/api/cluster/nodes/" + enc(nodeId) + "/heartbeat", null, true).status;
    }

    /** 停机置离线：{@code PUT /api/cluster/nodes/{nodeId}/status}（{@code status=OFFLINE}）。 */
    public int markOffline(String nodeId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "OFFLINE");
        return exec("PUT", "/api/cluster/nodes/" + enc(nodeId) + "/status", body, true).status;
    }

    // ==================== 内部 ====================

    private int post(String path, Map<String, Object> body, boolean withNodeToken) {
        return exec("POST", path, body, withNodeToken).status;
    }

    /**
     * 从 activate 响应体提取 {@code token}（兼容顶层 {@code token} 与嵌套 {@code data.token}）。
     * 该方法同时供各模块复用（响应形态唯一）。
     */
    public static String extractToken(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject o = JSON.parseObject(body);
            if (o == null) {
                return null;
            }
            Object tok = o.get("token");
            if (tok == null) {
                JSONObject data = o.getJSONObject("data");
                tok = data == null ? null : data.get("token");
            }
            if (tok == null) {
                return null;
            }
            String s = String.valueOf(tok).trim();
            return s.isEmpty() ? null : s;
        } catch (Exception e) {
            return null;
        }
    }

    private Response exec(String method, String path, Map<String, Object> body, boolean withNodeToken) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(baseUrl + path).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("Accept", "application/json");
            Map<String, String> headers = headerProvider == null
                    ? Collections.emptyMap()
                    : headerProvider.headers(withNodeToken);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(JSON.toJSONString(body).getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String text = is == null ? "" : new String(is.readAllBytes(), StandardCharsets.UTF_8);
            return new Response(code, text);
        } catch (Exception e) {
            return new Response(STATUS_UNREACHABLE, null);
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignore) {
                    // 忽略
                }
            }
        }
    }

    private static String trimSlash(String s) {
        if (s == null || s.trim().isEmpty()) {
            return "";
        }
        String t = s.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return s == null ? "" : s;
        }
    }

    /** 内部响应（状态码 + 体）。 */
    private static final class Response {
        final int status;
        final String body;

        Response(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }
}
