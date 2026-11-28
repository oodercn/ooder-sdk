package net.ooder.scene.flow.remote;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 远程 Agent 任务适配器（北向协议客户端）—— P1-W6：由桩实现改为真实实现。
 *
 * <p><b>改造前的问题</b>（对齐 {@code docs/llmagent-remote-service-alignment-plan-20260918.md} §2 G2）：</p>
 * <ul>
 *   <li>{@code executeRemote} 只做 {@code Thread.sleep(100)} 并返回
 *       {@code {remoteExecuted:true}} 假结果；</li>
 *   <li>{@code isRemoteAvailable()} 硬编码 {@code return true}；</li>
 *   <li>全仓调用点 = 0，属"既假又死"的代码。</li>
 * </ul>
 *
 * <p><b>改造后</b>：真实走北向契约 {@code POST /api/agent/task/submit} +
 * {@code GET /api/agent/task/{id}/status|result}，与 {@code ooder-agent-service} 的
 * {@code AgentTaskNorthboundController} 端点一一对应；不可达/被拒/超时一律**显式失败**。</p>
 *
 * <p><b>配置</b>（{@code @Value}，本类为 Spring Bean）：</p>
 * <table>
 *   <tr><th>键</th><th>缺省</th><th>含义</th></tr>
 *   <tr><td>ooder.northbound.base-url（回落 ooder.agent.service.url）</td><td>空</td><td>远端 Agent 服务基址；<b>空 = 未启用远端</b></td></tr>
 *   <tr><td>ooder.northbound.source</td><td>scene-engine</td><td>X-OODER-Source</td></tr>
 *   <tr><td>ooder.northbound.token（回落 ooder.bpm.system.token）</td><td>空</td><td>X-OODER-Token</td></tr>
 *   <tr><td>ooder.northbound.connect-timeout</td><td>3000</td><td>连接超时 ms</td></tr>
 *   <tr><td>ooder.northbound.submit-timeout</td><td>15000</td><td>提交读超时 ms</td></tr>
 *   <tr><td>ooder.northbound.poll-timeout</td><td>5000</td><td>轮询读超时 ms</td></tr>
 *   <tr><td>ooder.northbound.wait-poll-interval-ms</td><td>1000</td><td>等待轮询间隔 ms</td></tr>
 *   <tr><td>ooder.northbound.default-timeout-ms</td><td>120000</td><td>默认任务超时 ms</td></tr>
 * </table>
 */
@Component
public class RemoteTaskAdapter {

    private static final Logger log = LoggerFactory.getLogger(RemoteTaskAdapter.class);

    @Value("${ooder.northbound.base-url:${ooder.agent.service.url:}}")
    private String baseUrl;

    @Value("${ooder.northbound.source:scene-engine}")
    private String source;

    @Value("${ooder.northbound.token:${ooder.bpm.system.token:}}")
    private String token;

    @Value("${ooder.northbound.connect-timeout:3000}")
    private int connectTimeout;

    @Value("${ooder.northbound.submit-timeout:15000}")
    private int submitTimeout;

    @Value("${ooder.northbound.poll-timeout:5000}")
    private int pollTimeout;

    @Value("${ooder.northbound.wait-poll-interval-ms:1000}")
    private long waitPollIntervalMs;

    @Value("${ooder.northbound.default-timeout-ms:120000}")
    private long defaultTimeoutMs;

    /** 健康探测缓存（避免每次活动执行都打一次探测）。 */
    private volatile boolean lastProbeOk = false;
    private volatile long lastProbeAt = 0L;
    private static final long PROBE_CACHE_MS = 30_000L;

    /** 远端是否已配置（未配置即完全不参与链路，存量行为零变化）。 */
    public boolean isRemoteConfigured() {
        return baseUrl != null && !baseUrl.trim().isEmpty();
    }

    public long getDefaultTimeoutMs() {
        return defaultTimeoutMs;
    }

    /**
     * 远端是否可用 —— 真实探测 {@code GET /api/agent/task/health}（该端点无需凭据）。
     *
     * <p>结果缓存 {@value #PROBE_CACHE_MS} ms；未配置远端直接返回 false（不再"硬编码 true"）。</p>
     */
    public boolean isAvailable() {
        if (!isRemoteConfigured()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastProbeAt < PROBE_CACHE_MS) {
            return lastProbeOk;
        }
        HttpURLConnection conn = null;
        try {
            conn = open("GET", "/api/agent/task/health", connectTimeout);
            boolean ok = conn.getResponseCode() == 200;
            lastProbeOk = ok;
            return ok;
        } catch (Exception e) {
            log.debug("[RemoteTaskAdapter] 远端健康探测失败: {}", e.getMessage());
            lastProbeOk = false;
            return false;
        } finally {
            lastProbeAt = System.currentTimeMillis();
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ==================== 提交 ====================

    /**
     * 提交远程 Agent 任务。
     *
     * @param activityId   活动 ID（写入任务描述，便于远端溯源）
     * @param agentId      目标执行体（可空；空则由远端按 taskType 兜底）
     * @param capabilityId 能力/场景 ID（可空）
     * @param input        任务输入（必含 prompt 或等价键，否则远端返回 INPUT_PROMPT_MISSING）
     * @param metadata     元数据（flowId / sceneGroupId / conversationId 等）
     * @param taskContext  流程上下文（processInstId / activityInstId / activityDefId / userId）
     * @param timeoutMs    任务超时（&lt;=0 用默认）
     * @return 任务句柄
     * @throws RemoteCallException 未配置远端 / 提交失败（HTTP 非 2xx 或网络异常）
     */
    public Handle submit(String activityId, String agentId, String capabilityId,
                         Map<String, Object> input, Map<String, Object> metadata,
                         Map<String, Object> taskContext, long timeoutMs) {
        return submit(activityId, agentId, capabilityId, input, metadata, taskContext, timeoutMs, null);
    }

    /**
     * ★ 2026-10-11（按节点寻址派发）：提交到**指定节点**。
     *
     * <p>{@code baseUrlOverride} 非空 ⇒ 用该节点可达基址（如 {@code SC_NODE.WEB_URL}，同端口同 context）；
     * 空 ⇒ 回落全局 {@code ooder.northbound.base-url}（现状，零行为变更）。</p>
     */
    public Handle submit(String activityId, String agentId, String capabilityId,
                         Map<String, Object> input, Map<String, Object> metadata,
                         Map<String, Object> taskContext, long timeoutMs, String baseUrlOverride) {
        if (!isRemoteConfigured() && !hasText(baseUrlOverride)) {
            throw new RemoteCallException("REMOTE_NOT_CONFIGURED",
                    "未配置远端 Agent 服务（ooder.northbound.base-url / ooder.agent.service.url）");
        }
        String taskId = "t-" + UUID.randomUUID().toString().replace("-", "");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("taskId", taskId);
        body.put("taskType", "LLM_AGENT");
        body.put("taskName", activityId);
        body.put("description", activityId);
        if (agentId != null && !agentId.isEmpty()) {
            body.put("agentId", agentId);
        }
        if (capabilityId != null && !capabilityId.isEmpty()) {
            body.put("capabilityId", capabilityId);
        }
        body.put("input", input != null ? input : new LinkedHashMap<String, Object>());
        body.put("metadata", metadata != null ? metadata : new LinkedHashMap<String, Object>());
        body.put("taskContext", taskContext != null ? taskContext : new LinkedHashMap<String, Object>());
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("timeout", timeoutMs > 0 ? timeoutMs : defaultTimeoutMs);
        body.put("config", config);

        HttpURLConnection conn = null;
        try {
            conn = open("POST", "/api/agent/task/submit", submitTimeout, baseUrlOverride);
            conn.setDoOutput(true);
            byte[] payload = JSON.toJSONString(body).getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }
            int code = conn.getResponseCode();
            String respBody = readBody(conn, code);
            if (code != 200 && code != 201 && code != 202) {
                throw new RemoteCallException("REMOTE_SUBMIT_HTTP_" + code,
                        "远端拒绝受理（HTTP " + code + "）: " + abbreviate(respBody));
            }
            JSONObject json = parse(respBody);
            String remoteTaskId = json != null ? json.getString("taskId") : null;
            String state = json != null ? json.getString("state") : null;
            String effectiveTaskId = (remoteTaskId != null && !remoteTaskId.isEmpty()) ? remoteTaskId : taskId;
            log.info("[RemoteTaskAdapter] 远端已受理: activity={}, agentId={}, taskId={}, state={}, base={}",
                    activityId, agentId, effectiveTaskId, state,
                    hasText(baseUrlOverride) ? baseUrlOverride : "(global)");
            return new Handle(effectiveTaskId, state);
        } catch (RemoteCallException e) {
            throw e;
        } catch (Exception e) {
            throw new RemoteCallException("REMOTE_UNREACHABLE",
                    e.getClass().getSimpleName() + ": " + e.getMessage(), e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ==================== 状态 / 结果 ====================

    /**
     * 查询远端任务状态。
     *
     * @return 状态；网络异常返回 null（**不伪造**）
     */
    public Status status(String taskId) {
        return status(taskId, null);
    }

    /** ★ 按节点寻址：{@code baseUrlOverride} 非空 ⇒ 用该节点地址查询状态。 */
    public Status status(String taskId, String baseUrlOverride) {
        if (!isRemoteConfigured() && !hasText(baseUrlOverride)) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            conn = open("GET", "/api/agent/task/" + taskId + "/status", pollTimeout, baseUrlOverride);
            int code = conn.getResponseCode();
            String body = readBody(conn, code);
            if (code == 404) {
                return new Status(taskId, "FAILED", 0D, "REMOTE_TASK_NOT_FOUND: 远端不存在该任务", true);
            }
            if (code != 200) {
                return null;
            }
            JSONObject json = parse(body);
            if (json == null) {
                return null;
            }
            String state = json.getString("state");
            double progress = json.getDoubleValue("progress");
            String message = json.getString("message");
            return new Status(taskId, state, progress, message, isTerminal(state));
        } catch (Exception e) {
            log.warn("[RemoteTaskAdapter] 状态查询失败(保留本地判定): taskId={}, err={}", taskId, e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 拉取远端任务结果。
     *
     * @return 结果；未终结或网络异常返回 null
     */
    @SuppressWarnings("unchecked")
    public Result result(String taskId) {
        return result(taskId, null);
    }

    /** ★ 按节点寻址：{@code baseUrlOverride} 非空 ⇒ 用该节点地址取结果。 */
    @SuppressWarnings("unchecked")
    public Result result(String taskId, String baseUrlOverride) {
        if (!isRemoteConfigured() && !hasText(baseUrlOverride)) {
            return null;
        }
        HttpURLConnection conn = null;
        try {
            conn = open("GET", "/api/agent/task/" + taskId + "/result", pollTimeout, baseUrlOverride);
            int code = conn.getResponseCode();
            String body = readBody(conn, code);
            if (code != 200) {
                return null;
            }
            JSONObject json = parse(body);
            if (json == null) {
                return null;
            }
            boolean success = Boolean.TRUE.equals(json.getBoolean("success"));
            Object output = json.get("output");
            return new Result(taskId, success, output,
                    json.getString("errorCode"), json.getString("errorMessage"),
                    (Map<String, Object>) json.get("metrics"));
        } catch (Exception e) {
            log.warn("[RemoteTaskAdapter] 结果拉取失败: taskId={}, err={}", taskId, e.getMessage());
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 等待任务终结（有界轮询）。
     *
     * <p><b>为什么同步等待</b>（记录为方案偏差 D6）：{@code SKILLS} 任务与 {@code SUBPROCESS} 在场景引擎中
     * 本就是同步阻塞语义（后者 {@code startExecution().join()}），同步等待与之一致，且**彻底避免**
     * "活动永久 PAUSED"这一最高风险失败模式。长耗时任务（分钟级以上）应改异步 PAUSED + 定时回填，
     * 属后续迭代（方案 §13.5 的 ASYNC 分支）。</p>
     *
     * @return 终态结果；本地等待超时返回 {@code TIMEOUT} 失败
     */
    public Result waitForCompletion(String taskId, long timeoutMs) {
        return waitForCompletion(taskId, timeoutMs, null);
    }

    /** ★ 按节点寻址：{@code baseUrlOverride} 非空 ⇒ 轮询该节点地址（须与 submit 的节点一致）。 */
    public Result waitForCompletion(String taskId, long timeoutMs, String baseUrlOverride) {
        long deadline = System.currentTimeMillis() + (timeoutMs > 0 ? timeoutMs : defaultTimeoutMs);
        String lastState = "UNKNOWN";
        while (System.currentTimeMillis() < deadline) {
            Status st = status(taskId, baseUrlOverride);
            if (st == null) {
                // 远端瞬断：不立即失败，继续重试到 deadline（避免把抖动当失败）
                sleepQuietly(waitPollIntervalMs);
                continue;
            }
            lastState = st.getState();
            if (st.isTerminal()) {
                if ("FAILED".equals(st.getState()) || "CANCELLED".equals(st.getState())
                        || "TIMEOUT".equals(st.getState())) {
                    return new Result(taskId, false, null, "REMOTE_" + st.getState(),
                            st.getMessage() != null ? st.getMessage() : ("远端终态=" + st.getState()), null);
                }
                Result r = result(taskId, baseUrlOverride);
                if (r != null) {
                    return r;
                }
                return new Result(taskId, true, null, null,
                        "远端已完成但结果体不可取（result 端点未返回 200）", null);
            }
            sleepQuietly(waitPollIntervalMs);
        }
        log.warn("[RemoteTaskAdapter] 本地等待超时: taskId={}, timeoutMs={}, lastState={}",
                taskId, timeoutMs, lastState);
        return new Result(taskId, false, null, "REMOTE_WAIT_TIMEOUT",
                "本地等待超时（" + timeoutMs + "ms），超时前远端状态=" + lastState, null);
    }

    private static boolean isTerminal(String state) {
        return "COMPLETED".equals(state) || "FAILED".equals(state)
                || "CANCELLED".equals(state) || "TIMEOUT".equals(state);
    }

    // ==================== HTTP 基础设施 ====================

    private HttpURLConnection open(String method, String path, int readTimeout) throws Exception {
        return open(method, path, readTimeout, baseUrl);
    }

    /**
     * ★ 按节点寻址：{@code base} 非空 ⇒ 用该基址（节点地址）；空 ⇒ 回落全局 {@code baseUrl}。
     */
    private HttpURLConnection open(String method, String path, int readTimeout, String base) throws Exception {
        String effective = hasText(base) ? base : baseUrl;
        String url = trimTrailingSlash(effective) + path;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("X-OODER-Source", source != null && !source.isEmpty() ? source : "scene-engine");
        if (token != null && !token.isEmpty()) {
            conn.setRequestProperty("X-OODER-Token", token);
        }
        conn.setConnectTimeout(connectTimeout);
        conn.setReadTimeout(readTimeout);
        return conn;
    }

    private static boolean hasText(String s) {
        return s != null && !s.trim().isEmpty();
    }

    private static String readBody(HttpURLConnection conn, int code) {
        try {
            InputStream in = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            if (in == null) {
                return "";
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            in.close();
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static JSONObject parse(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            return JSON.parseObject(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(Math.max(100, ms));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String trimTrailingSlash(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        while (t.endsWith("/")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 400 ? s.substring(0, 400) + "...(truncated)" : s;
    }

    // ==================== 模型 ====================

    /** 任务句柄。 */
    public static final class Handle {
        private final String taskId;
        private final String state;

        Handle(String taskId, String state) {
            this.taskId = taskId;
            this.state = state;
        }

        public String getTaskId() { return taskId; }
        public String getState() { return state; }
    }

    /** 任务状态。 */
    public static final class Status {
        private final String taskId;
        private final String state;
        private final double progress;
        private final String message;
        private final boolean terminal;

        Status(String taskId, String state, double progress, String message, boolean terminal) {
            this.taskId = taskId;
            this.state = state;
            this.progress = progress;
            this.message = message;
            this.terminal = terminal;
        }

        public String getTaskId() { return taskId; }
        public String getState() { return state; }
        public double getProgress() { return progress; }
        public String getMessage() { return message; }
        public boolean isTerminal() { return terminal; }
    }

    /** 任务结果。 */
    public static final class Result {
        private final String taskId;
        private final boolean success;
        private final Object output;
        private final String errorCode;
        private final String errorMessage;
        private final Map<String, Object> metrics;

        Result(String taskId, boolean success, Object output, String errorCode, String errorMessage,
               Map<String, Object> metrics) {
            this.taskId = taskId;
            this.success = success;
            this.output = output;
            this.errorCode = errorCode;
            this.errorMessage = errorMessage;
            this.metrics = metrics;
        }

        public String getTaskId() { return taskId; }
        public boolean isSuccess() { return success; }
        public Object getOutput() { return output; }
        public String getErrorCode() { return errorCode; }
        public String getErrorMessage() { return errorMessage; }
        public Map<String, Object> getMetrics() { return metrics; }

        /** 供写入流程上下文的紧凑视图（避免把整个 output 塞进日志/上下文）。 */
        public Map<String, Object> asContextView() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("taskId", taskId);
            m.put("success", success);
            if (errorCode != null) {
                m.put("errorCode", errorCode);
            }
            if (errorMessage != null) {
                m.put("errorMessage", errorMessage);
            }
            if (metrics != null) {
                m.put("metrics", metrics);
            }
            return m;
        }
    }

    /** 远端调用异常（携带稳定错误码）。 */
    public static class RemoteCallException extends RuntimeException {
        private final String code;

        public RemoteCallException(String code, String message) {
            super(message);
            this.code = code;
        }

        public RemoteCallException(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public String getCode() { return code; }
    }
}
