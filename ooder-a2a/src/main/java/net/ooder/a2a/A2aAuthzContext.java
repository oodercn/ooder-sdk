package net.ooder.a2a;

import java.util.Map;

/**
 * A2A 调用身份上下文（★ 2026-10-17 P3）—— 出站消息的**身份传播**。
 *
 * <p>为什么需要：域门阀要求每条请求带「调用方域 + 主体 + 操作」，但调用链上游
 * （同步入站 handler、本地会话）已经在某个身份下执行；逐处手工塞头易漏、易漂移。
 * 本类用 ThreadLocal 承载当前身份，由 {@link A2AProtocolServiceImpl} 的两个唯一出站口
 * （{@code publishTargeted} / {@code publishGroup}）统一补头 —— 消息自带头优先，缺省才补。</p>
 *
 * <p><b>线程纪律</b>：只在同步调用范围内 set/clear（入站 handler 执行前后），
 * 不做跨线程继承，避免线程池串身份。</p>
 */
public final class A2aAuthzContext {

    /**
     * 当前调用身份。
     *
     * @param domain     运行域 id（可空）
     * @param caller     专业域 id（可空）
     * @param subject    用户主体（可空）
     * @param operation  操作 id（可空）
     * @param dataDomain 数据域（可空）
     * @param trace      链路标识（可空）
     */
    public record Identity(String domain, String caller, String subject,
                           String operation, String dataDomain, String trace) {
    }

    private static final ThreadLocal<Identity> CURRENT = new ThreadLocal<>();

    private A2aAuthzContext() {
    }

    public static void set(Identity identity) {
        if (identity == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(identity);
        }
    }

    public static Identity get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }

    /**
     * 从入站消息头提取身份（用于回复传播）。
     *
     * @return 全部头皆空时返回 {@code null}
     */
    public static Identity from(A2AMessage message) {
        if (message == null) {
            return null;
        }
        Map<String, Object> h = message.getHeaders();
        String domain = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_DOMAIN);
        String caller = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_CALLER);
        String subject = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_SUBJECT);
        String operation = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_OPERATION);
        String dataDomain = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_DATA_DOMAIN);
        String trace = A2aAuthzGuard.header(h, A2aAuthzGuard.HDR_TRACE);
        if (domain == null && caller == null && subject == null
                && operation == null && dataDomain == null && trace == null) {
            return null;
        }
        return new Identity(domain, caller, subject, operation, dataDomain, trace);
    }

    /**
     * 用当前身份补齐消息头（已有同名头的不覆盖）。
     */
    public static void stamp(A2AMessage message) {
        Identity id = CURRENT.get();
        if (message == null || id == null) {
            return;
        }
        putIfAbsent(message, A2aAuthzGuard.HDR_DOMAIN, id.domain());
        putIfAbsent(message, A2aAuthzGuard.HDR_CALLER, id.caller());
        putIfAbsent(message, A2aAuthzGuard.HDR_SUBJECT, id.subject());
        putIfAbsent(message, A2aAuthzGuard.HDR_OPERATION, id.operation());
        putIfAbsent(message, A2aAuthzGuard.HDR_DATA_DOMAIN, id.dataDomain());
        putIfAbsent(message, A2aAuthzGuard.HDR_TRACE, id.trace());
    }

    private static void putIfAbsent(A2AMessage message, String name, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (A2aAuthzGuard.header(message.getHeaders(), name) == null) {
            message.setHeader(name, value);
        }
    }
}
