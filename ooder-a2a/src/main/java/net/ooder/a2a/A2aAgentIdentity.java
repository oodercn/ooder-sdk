package net.ooder.a2a;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ★★★ 2026-09-27（Agent 可信身份闭环 P1）：A2A 平面可信身份（HMAC 来源验证）。
 *
 * <p><b>背景（闭环审计 #10/#11）</b>：A2A/MQTT 面此前"声称即信任"——TASK_REQUEST/RESPONSE、
 * FLOW-RELAY 批次均无签名无来源核对，broker 匿名，fromAgentId/requestId 可任意伪造。</p>
 *
 * <p><b>机制</b>：每节点配置 {@code -Dooder.a2a.auth-token=<秘密>}（A2A 平面共享秘密）；
 * 出站统一在 {@code publishGroup}（全部跨节点消息的唯一出口）计算
 * {@code HMAC-SHA256(token, messageId|fromAgentId|messageType|ts)} 写入
 * {@code headers["x-a2a-sig"]}；入站两个缝隙（L2 {@code dispatchMqttMessage} 与
 * studio E4-1 {@code A2aParallelCoordinator}）统一 {@link #accept} 判定：</p>
 * <ul>
 *   <li>{@code NOT_CONFIGURED}（本节点未配 token）→ 放行（存量兼容，warn 一次）；</li>
 *   <li>{@code OK} → 放行；</li>
 *   <li>{@code UNSIGNED}（无签名头，旧版本节点/杂散消息）→ strict 拒绝 / loose 放行告警；</li>
 *   <li>{@code BAD_SIG} → <b>一律拒绝</b>（签名存在但错误 = 明确伪造/密钥不一致）。</li>
 * </ul>
 *
 * <p><b>配置</b>：{@code -Dooder.a2a.auth-mode=strict|loose}（默认 loose）。
 * 集群互通要求各节点同 token；single-node/本地开发可不配置。</p>
 */
public final class A2aAgentIdentity {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(A2aAgentIdentity.class);

    public static final String HDR_SIG = "x-a2a-sig";
    public static final String HDR_FROM_NODE = "x-a2a-node";

    private static final String PROP_TOKEN = "ooder.a2a.auth-token";
    private static final String PROP_MODE = "ooder.a2a.auth-mode";

    /** P3 删除 audit 后的历史值告警（只提示一次，避免每消息刷日志）。 */
    private static final AtomicBoolean LEGACY_MODE_WARNED = new AtomicBoolean(false);

    private A2aAgentIdentity() {
    }

    public static String token() {
        String t = System.getProperty(PROP_TOKEN, "");
        return t == null ? "" : t.trim();
    }

    /**
     * ★ 认证档位（2026-09-27 任务1 / 2026-10-17 P3 收敛）：strict=强制（不符即拒）；
     * loose=宽松（无签名放行、错签名仍拒）。
     *
     * <p>★ 2026-10-17（域权限 P3）：**删除 audit 档** —— 它让 BAD_SIG 也放行，
     * 等于关闭了强认证，属安全漏洞而非"测试便利"。历史脚本若仍传
     * {@code audit|off|test}，按 {@link #LOOSE} 处理并告警一次（错签名仍拒）。</p>
     */
    public enum AuthMode {
        STRICT, LOOSE;

        public static AuthMode of(String v) {
            if (v == null) {
                return LOOSE;
            }
            switch (v.trim().toLowerCase()) {
                case "strict":
                    return STRICT;
                case "audit":
                case "off":
                case "test":
                    warnLegacy(v);
                    return LOOSE;
                default:
                    return LOOSE;
            }
        }

        private static void warnLegacy(String v) {
            if (LEGACY_MODE_WARNED.compareAndSet(false, true)) {
                log.warn("[A2A-AUTH] ooder.a2a.auth-mode={} 已废弃（audit 档会让错签名也放行），"
                        + "按 loose 处理：无签名放行、错签名仍拒绝。请改用 strict 或 loose。", v);
            }
        }
    }

    public static AuthMode authMode() {
        return AuthMode.of(System.getProperty(PROP_MODE, "loose"));
    }

    /** 兼容旧布尔口径（strict 判定） */
    public static boolean strictMode() {
        return authMode() == AuthMode.STRICT;
    }

    /**
     * ★ 2026-09-27（任务1）：按档位判定"是否放行"。
     * STRICT → 仅 OK/NOT_CONFIGURED；LOOSE → 另放行 UNSIGNED。
     */
    public static boolean acceptByMode(Verdict v) {
        if (v == null) {
            return false;
        }
        switch (authMode()) {
            case STRICT:
                return v.accepted;
            case LOOSE:
            default:
                return v.accepted || v == Verdict.UNSIGNED;
        }
    }

    public static final String HDR_KID = "x-a2a-kid";
    private static final String PROP_AGENT_KEYS = "ooder.a2a.agent-keys";
    private static volatile String cachedKeysRaw = null;
    private static volatile Map<String, String> cachedKeys = java.util.Collections.emptyMap();

    /**
     * ★ 2026-09-27（P2-② per-agent 独立凭证）：节点侧密钥表
     * {@code -Dooder.a2a.agent-keys="agentId:secret,agentId2:secret2"}。
     * 签名按发送方身份（fromAgentId）选钥并携带 {@code x-a2a-kid}；接收端按 kid 查钥验证
     * （本机无该 agent 的钥则回落平面 token，通常判 BAD_SIG）——
     * 密钥泄露影响面从"全平面"收敛到"单 agent"，伪造 TASK_REQUEST/RESPONSE 必须持有对应 agent 的钥。
     */
    private static Map<String, String> agentKeys() {
        String raw = System.getProperty(PROP_AGENT_KEYS, "");
        if (raw == null) {
            raw = "";
        }
        if (!raw.equals(cachedKeysRaw)) {
            Map<String, String> m = new java.util.HashMap<>();
            for (String pair : raw.split(",")) {
                int i = pair.indexOf(':');
                if (i > 0) {
                    String k = pair.substring(0, i).trim();
                    String v = pair.substring(i + 1).trim();
                    if (!k.isEmpty() && !v.isEmpty()) {
                        m.put(k, v);
                    }
                }
            }
            cachedKeys = m;
            cachedKeysRaw = raw;
        }
        return cachedKeys;
    }

    /** 密钥解析：优先 per-agent（kid），回落平面 token */
    static String keyFor(String kid) {
        if (kid != null && !kid.trim().isEmpty()) {
            String k = agentKeys().get(kid.trim());
            if (k != null && !k.isEmpty()) {
                return k;
            }
        }
        return token();
    }

    private static boolean anyKeyConfigured() {
        return !token().isEmpty() || !agentKeys().isEmpty();
    }

    /** 出站签名（本机未配置任何钥时静默跳过 → 兼容存量单机） */
    public static void sign(A2AMessage m) {
        if (m == null || !anyKeyConfigured()) {
            return;
        }
        try {
            String kid = safe(m.getFromAgentId());
            String key = keyFor(kid);
            if (key.isEmpty()) {
                return;
            }
            String sig = hmac(key, canonical(m.getMessageId(), m.getFromAgentId(),
                    typeName(m), m.getTimestamp()));
            m.setHeader(HDR_SIG, sig);
            m.setHeader(HDR_KID, kid);
            String node = m.getHeader(HDR_FROM_NODE) != null ? String.valueOf(m.getHeader(HDR_FROM_NODE)) : null;
            if (node == null || node.isEmpty()) {
                m.setHeader(HDR_FROM_NODE, safe(System.getProperty("ooder.a2a.node-id", "unknown")));
            }
        } catch (Throwable t) {
            // 签名失败绝不阻断发送主链（接收端按 UNSIGNED 策略判定）
        }
    }

    /** 入站判定（L2 A2AMessage 缝隙；P2-②：按 kid 选钥——per-agent 钥优先，回落平面 token） */
    public static Verdict accept(A2AMessage m) {
        if (m == null) {
            return Verdict.BAD_SIG;
        }
        if (!anyKeyConfigured()) {
            return Verdict.NOT_CONFIGURED;
        }
        Object sig = m.getHeader(HDR_SIG);
        if (sig == null || String.valueOf(sig).trim().isEmpty()) {
            return Verdict.UNSIGNED;
        }
        String kid = String.valueOf(m.getHeader(HDR_KID) == null ? "" : m.getHeader(HDR_KID)).trim();
        String key = keyFor(kid.isEmpty() ? safe(m.getFromAgentId()) : kid);
        String expect = hmac(key, canonical(m.getMessageId(), m.getFromAgentId(),
                typeName(m), m.getTimestamp()));
        return constantEquals(String.valueOf(sig).trim(), expect) ? Verdict.OK : Verdict.BAD_SIG;
    }

    /** 入站判定（E4-1 JSONObject 缝隙：msg 为 L2 信封 message 字段同名 JSON；P2-② 按 kid 选钥） */
    @SuppressWarnings("unchecked")
    public static Verdict acceptJson(Map<String, Object> msg) {
        if (msg == null) {
            return Verdict.BAD_SIG;
        }
        if (!anyKeyConfigured()) {
            return Verdict.NOT_CONFIGURED;
        }
        Map<String, Object> headers = msg.get("headers") instanceof Map
                ? (Map<String, Object>) msg.get("headers") : null;
        Object sig = headers != null ? headers.get(HDR_SIG) : null;
        if (sig == null || String.valueOf(sig).trim().isEmpty()) {
            return Verdict.UNSIGNED;
        }
        Object kidObj = headers != null ? headers.get(HDR_KID) : null;
        String kid = kidObj != null ? String.valueOf(kidObj).trim() : "";
        String key = keyFor(kid.isEmpty() ? str(msg.get("fromAgentId")) : kid);
        Object ts = msg.get("timestamp");
        long tsVal = ts instanceof Number ? ((Number) ts).longValue() : 0L;
        String expect = hmac(key, canonical(str(msg.get("messageId")), str(msg.get("fromAgentId")),
                str(msg.get("messageType")), tsVal));
        return constantEquals(String.valueOf(sig).trim(), expect) ? Verdict.OK : Verdict.BAD_SIG;
    }

    /* ---------------- 内部 ---------------- */

    private static String canonical(String messageId, String fromAgentId, String messageType, long ts) {
        return safe(messageId) + "|" + safe(fromAgentId) + "|" + safe(messageType) + "|" + ts;
    }

    private static String typeName(A2AMessage m) {
        try {
            return m.getMessageType() != null ? m.getMessageType().name() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static String hmac(String token, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) {
                    sb.append('0');
                }
                sb.append(h);
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean constantEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int r = 0;
        for (int i = 0; i < a.length(); i++) {
            r |= a.charAt(i) ^ b.charAt(i);
        }
        return r == 0;
    }

    private static String safe(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    /** 入站判定结论 */
    public enum Verdict {
        /** 验证通过 */
        OK(true),
        /** 本节点未配置 token（存量兼容，放行） */
        NOT_CONFIGURED(true),
        /** 消息无签名（loose 放行 / strict 拒绝） */
        UNSIGNED(false),
        /** 签名错误（一律拒绝） */
        BAD_SIG(false);

        public final boolean accepted;

        Verdict(boolean accepted) {
            this.accepted = accepted;
        }
    }
}
