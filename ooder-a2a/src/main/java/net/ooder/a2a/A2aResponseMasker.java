package net.ooder.a2a;

import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzDecision;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.AuthzRequest;
import net.ooder.domain.spi.authz.FieldMaskPort;
import net.ooder.domain.spi.authz.RuntimeDomain;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A2A 响应字段脱敏（★ 2026-10-17 P5）—— A2A 数据出口的字段 PEP。
 *
 * <h3>为什么在出站口做</h3>
 * <p>入站门阀（{@link A2aAuthzGuard}）只回答"能否调用"；响应体里的**字段可见性**必须
 * 在同一信任链上补齐：调用方域已知（头随入站上下文传播）、目标域由接收方解析、
 * 字段计划由 PDP 统一给出。这样业务 handler 不必各自记得脱敏。</p>
 *
 * <h3>适用范围</h3>
 * <ul>
 *   <li>仅 {@link A2AMessageType#TASK_RESPONSE}（数据承载响应）；请求/状态/心跳不处理；</li>
 *   <li>仅 {@code Map} 载荷（A2A 业务载荷约定为对象）；</li>
 *   <li>缺少可信主体/调用维度/目标域 ⇒ **不判定也不脱敏**（迁移期响应头可能不完整，
 *       此路径在 P6 切 enforce 前由调用方补齐头；不猜测身份）；</li>
 *   <li>脱敏失败 ⇒ **fail-closed**：替换为错误载荷，绝不发出未脱敏数据。</li>
 * </ul>
 */
public final class A2aResponseMasker {

    private static final Logger log = LoggerFactory.getLogger(A2aResponseMasker.class);

    private final AuthzPort authzPort;
    private final AgentDomainPort agentDomainPort;
    private final FieldMaskPort fieldMaskPort;

    public A2aResponseMasker(AuthzPort authzPort,
                             AgentDomainPort agentDomainPort,
                             FieldMaskPort fieldMaskPort) {
        this.authzPort = authzPort;
        this.agentDomainPort = agentDomainPort;
        this.fieldMaskPort = fieldMaskPort;
    }

    /** 在出站前就地脱敏（无依赖或非响应消息时静默跳过）。 */
    public void maskOutbound(A2AMessage message) {
        if (message == null || message.getMessageType() != A2AMessageType.TASK_RESPONSE) {
            return;
        }
        if (authzPort == null || agentDomainPort == null || fieldMaskPort == null) {
            return;
        }
        if (!(message.getPayload() instanceof Map)) {
            return;
        }
        Map<String, Object> headers = message.getHeaders();
        String subject = A2aAuthzGuard.header(headers, A2aAuthzGuard.HDR_SUBJECT);
        if (subject == null) {
            return;
        }
        String target = agentDomainPort.domainOfAgent(message.getFromAgentId());
        if (target == null || target.isEmpty()) {
            return;
        }
        String domainRaw = A2aAuthzGuard.header(headers, A2aAuthzGuard.HDR_DOMAIN);
        RuntimeDomain runtime = RuntimeDomain.of(domainRaw);
        String caller = A2aAuthzGuard.header(headers, A2aAuthzGuard.HDR_CALLER);
        if (caller == null && runtime == null) {
            return;
        }
        String operation = A2aAuthzGuard.header(headers, A2aAuthzGuard.HDR_OPERATION);
        AuthzDecision decision = authzPort.decide(new AuthzRequest(
                subject,
                runtime,
                caller,
                target,
                operation == null ? "query" : operation,
                A2aAuthzGuard.header(headers, A2aAuthzGuard.HDR_DATA_DOMAIN),
                message.getMessageId(),
                message.getFromAgentId()));
        if (!decision.allowed()) {
            // ★ 2026-10-18：身份完整但授权被拒 ⇒ fail-closed，绝不把未脱敏响应发出去
            log.warn("[A2A-MASK] 响应授权被拒，阻断输出: messageId={}, target={}, code={}, reason={}",
                    message.getMessageId(), target, decision.code(), decision.reason());
            message.setPayload(errorPayload("AUTHZ_DENIED", "响应授权被拒: " + decision.reason()));
            return;
        }
        if (!decision.hasFieldPlan()) {
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> payload = (Map<String, Object>) message.getPayload();
            fieldMaskPort.maskInPlace(payload, decision, subject, target);
        } catch (Exception e) {
            log.error("[A2A-MASK] 字段脱敏失败，阻断未脱敏输出: messageId={}, target={}",
                    message.getMessageId(), target, e);
            message.setPayload(errorPayload("MASK_FAILED", "字段脱敏失败，已阻断输出"));
        }
    }

    private static Map<String, Object> errorPayload(String code, String reason) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("reason", reason);
        Map<String, Object> safe = new LinkedHashMap<>();
        safe.put("success", false);
        safe.put("error", error);
        return safe;
    }
}
