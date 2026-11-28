package net.ooder.a2a;

import net.ooder.a2a.spi.A2aAuthzAuditEvent;
import net.ooder.a2a.spi.A2aAuthzAuditPort;
import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzCodes;
import net.ooder.domain.spi.authz.AuthzDecision;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.AuthzRequest;
import net.ooder.domain.spi.authz.RuntimeDomain;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A2A 入站域门阀（★ 2026-10-17 P3）—— 域权限架构的**入口 PEP**。
 *
 * <h3>职责</h3>
 * <p>在消息进入本地 handler **之前**，按「调用方域 + 目标专业域 + 操作」调用 PDP
 * （{@link AuthzPort}），不通过则拒绝并回 {@code TASK_RESPONSE(error)}。
 * 与 {@link A2aAgentIdentity}（HMAC 来源验证）正交：
 * 后者回答"这条消息是不是它声称的发送方发的"，前者回答"这个发送方有没有权限做这件事"。</p>
 *
 * <h3>请求头（调用方写入）</h3>
 * <table border="1">
 *   <tr><th>头</th><th>含义</th><th>必填</th></tr>
 *   <tr><td>{@code x-ooder-domain}</td><td>调用方运行域（decision/maintain/assistant）；
 *       若填专业域 id 则等价于 {@code x-ooder-caller}</td><td>与 caller 至少一个</td></tr>
 *   <tr><td>{@code x-ooder-caller}</td><td>调用方专业域（finance/hr/…），用于跨专业域调用</td><td>否</td></tr>
 *   <tr><td>{@code x-ooder-subject}</td><td>用户主体（PDP 主体）</td><td>enforce 下必填</td></tr>
 *   <tr><td>{@code x-ooder-operation}</td><td>操作 id（query/write/deploy/…）</td><td>enforce 下必填</td></tr>
 *   <tr><td>{@code x-ooder-data-domain}</td><td>目标数据域（可选）</td><td>否</td></tr>
 *   <tr><td>{@code x-ooder-trace}</td><td>链路标识（仅审计）</td><td>否</td></tr>
 * </table>
 *
 * <h3>目标域来源</h3>
 * <p>目标专业域由**接收方**按 {@code toAgentId} 的命名空间解析（{@link AgentDomainPort}），
 * <b>不读取调用方自报的目标域</b> —— 否则可伪造成低保护域绕过门阀。</p>
 *
 * <h3>信任边界</h3>
 * <p>本门阀防的是**误调用/越权调用**，不是恶意节点：调用方域/主体头位于已由
 * {@link A2aAgentIdentity} 验真的节点消息内（节点间共享/按 agent 分钥），
 * 与现有 A2A 信任模型同级。P6 独立群落时按域下发独立密钥，可进一步收敛同平面互信。</p>
 *
 * <h3>强制模式</h3>
 * <p>P6 起固定 **enforce**（observe 分支已删除）：缺头/越权一律拒绝并回执；
 * 请求类消息必须携带调用维度与主体，操作 id 由派发点声明。</p>
 */
public final class A2aAuthzGuard {

    private static final Logger log = LoggerFactory.getLogger(A2aAuthzGuard.class);

    /** 调用方运行域 / 专业域（单头写法：先按运行域解析，否则按专业域）。 */
    public static final String HDR_DOMAIN = "x-ooder-domain";
    /** 调用方专业域（与运行域同时存在时显式区分）。 */
    public static final String HDR_CALLER = "x-ooder-caller";
    /** 用户主体。 */
    public static final String HDR_SUBJECT = "x-ooder-subject";
    /** 操作 id。 */
    public static final String HDR_OPERATION = "x-ooder-operation";
    /** 目标数据域。 */
    public static final String HDR_DATA_DOMAIN = "x-ooder-data-domain";
    /** 链路标识（审计）。 */
    public static final String HDR_TRACE = "x-ooder-trace";
    /**
     * ★ 2026-10-19（域权限闭环）：并行组播标记。
     *
     * <p>A2A-PARALLEL 是**组播**：同一 TASK_REQUEST 会到达所有节点。非持能节点无法解析
     * 目标执行体的专业域（本地未装载该域声明），若按"默认拒绝"回执，会把组播结果污染成
     * DOMAIN_FORBIDDEN（实测：fin.* 请求被无财务声明的节点抢先拒绝）。
     * 标记存在且目标域无法解析时，本节点应"非我职责 → 忽略"，而不是回拒绝回执。</p>
     */
    public static final String HDR_MULTICAST = "x-ooder-multicast";
    /** 拒绝响应：结果码。 */
    public static final String HDR_ERROR = "x-ooder-error";
    /** 拒绝响应：原因。 */
    public static final String HDR_REASON = "x-ooder-reason";
    /**
     * ★ P0-7：租户头。宿主配置 {@code ooder.tenant.id} 后，入站消息的租户必须与本地一致，
     * 防止跨租户的 A2A 消息进入本地执行体。
     */
    public static final String HDR_TENANT = "x-ooder-tenant";

    private final AuthzPort authzPort;
    private final AgentDomainPort agentDomainPort;
    /** ★ 2026-10-18（P0 越权审计）：拒绝事件出口（可空 ⇒ 仅日志）。 */
    private final A2aAuthzAuditPort auditPort;
    /** ★ P0-7：本地租户（空 = 不校验，兼容单租户/未配置部署）。 */
    private final String localTenant;
    /** ★ P0-7：严格模式（true ⇒ 缺租户头也拒绝）。 */
    private final boolean tenantStrict;
    private final AtomicBoolean warnedDegraded = new AtomicBoolean(false);

    public A2aAuthzGuard(AuthzPort authzPort, AgentDomainPort agentDomainPort) {
        this(authzPort, agentDomainPort, null, "", false);
    }

    public A2aAuthzGuard(AuthzPort authzPort, AgentDomainPort agentDomainPort, A2aAuthzAuditPort auditPort) {
        this(authzPort, agentDomainPort, auditPort, "", false);
    }

    public A2aAuthzGuard(AuthzPort authzPort, AgentDomainPort agentDomainPort,
                         A2aAuthzAuditPort auditPort, String localTenant, boolean tenantStrict) {
        this.authzPort = authzPort;
        this.agentDomainPort = agentDomainPort;
        this.auditPort = auditPort;
        this.localTenant = localTenant == null ? "" : localTenant.trim();
        this.tenantStrict = tenantStrict;
    }

    /** 门阀判定结果。 */
    public record Result(boolean allowed, String code, String reason) {

        public static Result allow() {
            return new Result(true, AuthzCodes.ALLOWED, "");
        }

        public static Result deny(String code, String reason) {
            return new Result(false, code == null ? AuthzCodes.DENIED : code,
                    reason == null ? "" : reason);
        }
    }

    /**
     * 判定一条 A2A 消息是否允许进入本地执行端。
     *
     * @param message 入站消息
     * @return 判定结果（永不为 null）
     */
    public Result check(A2AMessage message) {
        if (message == null) {
            return Result.allow();
        }
        return check(message.getToAgentId(), message.getHeaders(), message.getMessageId(),
                message.getMessageType() == null ? null : message.getMessageType().name());
    }

    /**
     * 判定（JSON 入站缝隙用，如 E4-1 {@code A2aParallelCoordinator}）。
     *
     * @param toAgentId   目标执行体
     * @param headers     消息头
     * @param messageId   消息 id（审计定位）
     * @param messageType 消息类型名
     */
    public Result check(String toAgentId, Map<String, Object> headers, String messageId, String messageType) {
        if (!gated(messageType)) {
            return Result.allow();
        }
        // ★ P0-7：租户一致性（配置了本地租户才生效；缺头在严格模式下拒绝）
        Result tenantResult = checkTenant(headers, messageId, messageType, toAgentId);
        if (!tenantResult.allowed()) {
            return tenantResult;
        }
        if (authzPort == null || agentDomainPort == null) {
            if (warnedDegraded.compareAndSet(false, true)) {
                log.warn("[A2A-AUTHZ] 未装配 AuthzPort/AgentDomainPort，域门阀降级为放行（仅身份验证生效）");
            }
            return Result.allow();
        }
        String domainRaw = header(headers, HDR_DOMAIN);
        String callerRaw = header(headers, HDR_CALLER);
        // ★ 2026-10-19（域权限闭环）：兼容旧调用方误把维度串写进 domain 头（rt:decision / pd:finance）。
        //   契约应为 domain=运行域 id、caller=专业域 id；此处做一次归一，避免历史客户端恒被拒绝。
        if (domainRaw != null) {
            if (domainRaw.startsWith("rt:")) {
                domainRaw = domainRaw.substring(3).trim();
            } else if (domainRaw.startsWith("pd:")) {
                if (isBlank(callerRaw)) {
                    callerRaw = domainRaw.substring(3).trim();
                }
                domainRaw = null;
            }
        }
        RuntimeDomain runtime = RuntimeDomain.of(domainRaw);
        String caller = !isBlank(callerRaw) ? callerRaw : (runtime == null ? domainRaw : null);
        String target = agentDomainPort.domainOfAgent(toAgentId);
        // ★ 2026-10-19：组播消息 + 本节点无法解析目标域 ⇒ 本节点不持能（非我职责），放行给持能节点处理。
        //   仅对显式带 x-ooder-multicast=1 的消息生效；单播缺目标域仍按默认拒绝。
        if (target == null && "1".equals(header(headers, HDR_MULTICAST))) {
            log.info("[A2A-AUTHZ] 组播目标域未解析(本节点不持能，忽略): to={}, messageId={}, domain={}, caller={}",
                    toAgentId, messageId, domainRaw, callerRaw);
            return Result.allow();
        }
        AuthzRequest request = new AuthzRequest(
                header(headers, HDR_SUBJECT),
                runtime,
                caller,
                target,
                header(headers, HDR_OPERATION),
                header(headers, HDR_DATA_DOMAIN),
                messageId,
                toAgentId);
        AuthzDecision decision = authzPort.decide(request);
        if (decision.allowed()) {
            return Result.allow();
        }
        log.warn("[A2A-AUTHZ][deny] type={}, messageId={}, to={}, target={}, domain={}, caller={}, subject={},"
                        + " op={}, dataDomain={}, trace={}, code={}, reason={}",
                messageType, messageId, toAgentId, target, domainRaw, caller, request.subject(),
                request.operation(), request.dataDomain(), header(headers, HDR_TRACE),
                decision.code(), decision.reason());
        // ★ 2026-10-18（P0 越权审计回传）：拒绝事件交给宿主落库/上报（自吞异常，不影响主链）。
        auditDeny(messageId, messageType, toAgentId, target, domainRaw, caller, request, headers, decision);
        return Result.deny(decision.code(), decision.reason());
    }

    /** ★ P0-7：入站租户校验（本地未配置租户 ⇒ 跳过，保持既有行为）。 */
    private Result checkTenant(Map<String, Object> headers, String messageId,
                               String messageType, String toAgentId) {
        if (localTenant.isEmpty()) {
            return Result.allow();
        }
        String msgTenant = header(headers, HDR_TENANT);
        if (isBlank(msgTenant)) {
            if (tenantStrict) {
                log.warn("[A2A-AUTHZ][deny] 缺少租户头: type={}, messageId={}, to={}, local={}",
                        messageType, messageId, toAgentId, localTenant);
                return Result.deny("TENANT_MISSING", "缺少 " + HDR_TENANT + " 头");
            }
            return Result.allow();
        }
        if (!localTenant.equals(msgTenant.trim())) {
            log.warn("[A2A-AUTHZ][deny] 租户不匹配: type={}, messageId={}, to={}, msgTenant={}, local={}",
                    messageType, messageId, toAgentId, msgTenant, localTenant);
            return Result.deny("TENANT_MISMATCH", "租户不匹配: " + msgTenant);
        }
        return Result.allow();
    }

    /** 拒绝审计（best-effort）：任何异常只忽略，绝不影响门阀返回。 */
    private void auditDeny(String messageId, String messageType, String toAgentId, String target,
                           String domainRaw, String caller, AuthzRequest request,
                           Map<String, Object> headers, AuthzDecision decision) {
        A2aAuthzAuditPort port = this.auditPort;
        if (port == null) {
            return;
        }
        try {
            A2aAuthzAuditEvent e = new A2aAuthzAuditEvent();
            e.setMessageId(messageId);
            e.setMessageType(messageType);
            e.setToAgentId(toAgentId);
            e.setTargetDomain(target);
            e.setCallerDomain(domainRaw);
            e.setCaller(caller);
            e.setSubject(request == null ? null : request.subject());
            e.setOperation(request == null ? null : request.operation());
            e.setDataDomain(request == null ? null : request.dataDomain());
            e.setCode(decision.code());
            e.setReason(decision.reason());
            e.setTraceId(header(headers, HDR_TRACE));
            e.setAt(System.currentTimeMillis());
            port.onDeny(e);
        } catch (Exception ignore) {
            // 审计是旁路，不得影响主链
        }
    }

    /** 是否需要域门阀：仅"请求类"消息（响应/状态/心跳不受门阀约束）。 */
    private static boolean gated(String messageType) {
        if (messageType == null) {
            return false;
        }
        return "TASK_REQUEST".equalsIgnoreCase(messageType)
                || "DATA_REQUEST".equalsIgnoreCase(messageType)
                || "QUERY".equalsIgnoreCase(messageType)
                || "COLLABORATION_INVITE".equalsIgnoreCase(messageType);
    }

    /** 头读取（大小写不敏感；缺失返回 null）。 */
    public static String header(Map<String, Object> headers, String name) {
        if (headers == null || name == null) {
            return null;
        }
        Object v = headers.get(name);
        if (v == null) {
            for (Map.Entry<String, Object> e : headers.entrySet()) {
                if (name.equalsIgnoreCase(e.getKey())) {
                    v = e.getValue();
                    break;
                }
            }
        }
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
