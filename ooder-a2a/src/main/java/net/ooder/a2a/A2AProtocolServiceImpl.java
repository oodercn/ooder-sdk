package net.ooder.a2a;

import net.ooder.a2a.mcp.MCPAgent;
import net.ooder.a2a.router.RouteAgent;
import net.ooder.a2a.rule.A2ARule;
import net.ooder.a2a.rule.A2ARuleRegistry;
import net.ooder.a2a.spi.A2AEventPort;
import net.ooder.a2a.spi.A2aInboundDedupPort;
import net.ooder.a2a.spi.AgentDescriptor;
import net.ooder.a2a.spi.AgentDirectoryPort;
import net.ooder.a2a.spi.NodeDirectoryPort;
import net.ooder.a2a.store.A2AMessageStore;
import net.ooder.msg.mqtt.event.MqttEventTransport;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * A2A 协议服务实现
 *
 * <p>整合 MCPAgent、RouteAgent 与 L1 传输端口，提供完整的 A2A 通信能力。</p>
 *
 * <p>★ 2026-09-11 A2A 跨层重构：
 * <ul>
 *   <li>切断对 scene 侧消息队列（{@code net.ooder.scene.message.queue.*}）的死路径依赖
 *       —— Spring 走无参构造器，该字段恒 null，属无效路径；</li>
 *   <li>执行体目录倒置为 {@link AgentDirectoryPort}（可选注入），不再直接引用
 *       {@code AgentContextManager}；</li>
 *   <li>传输层类型声明改为 L1 SPI {@code net.ooder.msg.spi.MqttTransportPort}。</li>
 * </ul>
 * </p>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
@Component
public class A2AProtocolServiceImpl implements A2AProtocolService {

    private static final Logger log = LoggerFactory.getLogger(A2AProtocolServiceImpl.class);

    private final Map<String, A2AMessageHandler> handlers = new ConcurrentHashMap<>();
    private final Map<String, A2AConversation> conversations = new ConcurrentHashMap<>();
    private final Map<String, MCPAgent> mcpAgents = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<A2AResponse>> pendingRequests = new ConcurrentHashMap<>();

    /**
     * ★ 2026-11-07（G5 投递确认快速失败）：已收到执行端 {@code TASK_STATUS(ACCEPTED)} 的 requestId。
     *
     * <p><b>用途</b>：{@link #sendRequest} 在 {@code deliveryTimeout>0} 时启动投递确认计时器；
     * 计时器到点时若本集合**不含** requestId ⇒ 对端从未受理 ⇒ 立即 {@code UNDELIVERABLE} 失败，
     * 不再空等到请求超时。收到回执即视为"投递成功"，继续按请求超时等最终结果。</p>
     *
     * <p><b>有界</b>：与 {@link #outboundByRequestId} 同口径，超过上限整体清理（仅影响
     * 投递确认判定的精度，不影响投递本身）。</p>
     */
    private final Set<String> acceptedRequestIds = ConcurrentHashMap.newKeySet();

    private final AtomicInteger messageCounter = new AtomicInteger(0);

    // ==================== ★ P1-9（2026-11-05）：跨节点不可达可观测 ====================

    /** 本进程累计"无法投递"次数（本地无消费者 + 定向投递失败）。 */
    private final java.util.concurrent.atomic.AtomicLong undeliverableCount =
            new java.util.concurrent.atomic.AtomicLong();

    /** 最近一次不可投递原因（含配置修复提示）。 */
    private volatile String lastUndeliverableReason;
    /** 最近一次不可投递时间（ISO-8601）。 */
    private volatile String lastUndeliverableAt;

    /**
     * ★★ 2026-10-01（R1-2 受理回执）：出站请求 {@code requestId → 原始消息} 追踪表。
     *
     * <p><b>为什么需要</b>：收到 TASK_STATUS/ACCEPTED 回执时，只带 {@code requestId}，
     * 而 {@code markSendStatus} 需要原始 {@link A2AMessage}（messageId/direction 才能定位出站行）。
     * 本表把出站请求按 requestId 记住，使回执能把**出站行**从 PUBLISHED 推进到 ACCEPTED。</p>
     *
     * <p><b>有界</b>：TASK_RESPONSE 回填即移除；另按 {@link #OUTBOUND_TRACK_MAX} 上限 +
     * {@link #OUTBOUND_TRACK_TTL_MS} 保留期裁剪，防长跑无限增长（fail-soft，不做强一致）。</p>
     */
    private final Map<String, A2AMessage> outboundByRequestId = new ConcurrentHashMap<>();

    /** 出站请求追踪表条目上限（超出先按保留期裁剪，仍超则整表清理最旧——见 {@link #trackOutboundRequest}）。 */
    private static final int OUTBOUND_TRACK_MAX = 5000;

    /** 出站请求追踪保留期（ms）：超过视为"请求早已结束"，允许裁剪。 */
    private static final long OUTBOUND_TRACK_TTL_MS = 10 * 60 * 1000L;
    
    private RouteAgent routeAgent;

    /**
     * ★ 2026-09-11 A2A 跨层重构：执行体目录端口（倒置依赖）。
     * 可选注入 —— 无实现时协议栈降级为"无目录"模式（不注册执行端 handler）。
     * 注入入口见 {@link #setAgentDirectoryPort(AgentDirectoryPort)}（唯一注入点，避免重复注册）。
     */
    private AgentDirectoryPort agentDirectoryPort;

    /**
     * ★ 2026-10-11（SC_NODE 接入）：**节点坐标目录端口**（可选注入，SPI 倒置）。
     *
     * <p>本地 {@link AgentDirectoryPort} 无 {@code nodeId} 时，回落**中心权威**（{@code SC_NODE}）解析
     * 执行体的承载节点，避免定向投递落 {@code UNDELIVERABLE}。无实现时保持现状（仅本地目录）。</p>
     */
    @Autowired(required = false)
    private NodeDirectoryPort nodeDirectoryPort;

    /**
     * ★ 2026-10-11（负载占位修复）：路由器（可选注入）—— 用于**执行端在办计数**。
     *
     * <p>原 {@code increment/decrementAgentLoad} 全仓仅 {@code CoordinatorAgent} 一处调用，
     * 节点执行端不占位 ⇒ 本地在办计数恒 0 ⇒ 「选负载最低」退化为取首个。
     * 现于定向入站的 handler 执行前后成对增减，使本节点 {@code agentLoad} 反映真实并发执行数。</p>
     */
    @Autowired(required = false)
    private A2AMessageRouter a2aMessageRouter;

    /**
     * ★★ 2026-10-01（R1-1 入站幂等）：入站去重端口（SPI 倒置，可选注入）。
     *
     * <p>协议栈主入站 {@link #dispatchMqttMessage(A2AMessage)} 此前无去重 → QoS1 重投 / 双订阅重复执行。
     * 现通过本端口把宿主落盘台账（ooder-pro {@code A2aInboundLedger}）能力接入主链；
     * 无实现时降级为"无去重"（与修复前一致）。注入入口见 {@link #setInboundDedupPort(A2aInboundDedupPort)}。</p>
     */
    private A2aInboundDedupPort inboundDedupPort;

    /**
     * ★ 2026-10-17（域权限 P3）：A2A 入站**域门阀**（可选注入）。
     *
     * <p>与来源验证（{@link A2aAgentIdentity}）正交：身份验真之后，再按
     * 「调用方域 + 目标专业域 + 操作」做授权；无 Bean 时降级放行（仅身份验证生效）。</p>
     */
    @Autowired(required = false)
    private A2aAuthzGuard a2aAuthzGuard;

    /**
     * ★ 2026-10-17（域权限 P5）：A2A **响应**字段脱敏（数据出口 PEP，可选注入）。
     */
    @Autowired(required = false)
    private A2aResponseMasker a2aResponseMasker;

    /**
     * ★ 2026-09-12（A2A 落地 Step 3）：埋线规则登记簿（可选注入）。
     * 缺失时 {@link #fireBuryPoint} 返回 0 并 WARN —— 不静默假装成功。
     */
    @Autowired(required = false)
    private A2ARuleRegistry a2aRuleRegistry;

    /**
     * ★ 2026-09-12（A2A 落地 Step 4）：消息持久化（可选注入）。
     * 缺失或落库失败时**只降级**（WARN），绝不影响协议主链。
     */
    @Autowired(required = false)
    private A2AMessageStore messageStore;

    /**
     * ★ 2026-09-12（A2A 落地 Step 4）：SSE 事件出口端口（可选注入，SPI 倒置）。
     * 缺失时只 debug（L2 不依赖 scene-engine / 不依赖宿主 web 层）。
     */
    @Autowired(required = false)
    private A2AEventPort a2aEventPort;

    // ==================== ★ Step 4：消息方向 / 状态常量 ====================
    /** 出站方向 */
    private static final String DIR_SEND = "SEND";
    /** 入站方向 */
    private static final String DIR_RECV = "RECV";
    /** 出站初始态 */
    private static final String STATUS_SENT = "SENT";
    /** 入站初始态（与 direction=RECV 成对；入站不推进，故 direction 与 status 同值） */
    private static final String STATUS_RECV = "RECV";
    /** 本地已消费（本地 handler / 惰性注册命中） */
    private static final String STATUS_LOCAL_CONSUMED = "LOCAL_CONSUMED";
    /** 已发布集群总线（跨节点定向投递成功） */
    private static final String STATUS_PUBLISHED = "PUBLISHED";
    /**
     * ★★ 2026-10-01（R1-2 受理回执）：对端已受理（TASK_STATUS/ACCEPTED 回执到达）。
     *
     * <p><b>为什么新增这个状态</b>：此前 PUBLISHED 是出站的"最深"可见状态，
     * 但对端是否真的拿到任务、是否开始处理完全不可见 —— 只能等 TASK_RESPONSE 或超时。
     * 现补一层轻量应用层回执：执行端收到 TASK_REQUEST 立即回 TASK_STATUS(state=ACCEPTED)，
     * 发送端据此把出站行推进到 ACCEPTED，形成 <b>SENT → PUBLISHED → ACCEPTED → (TASK_RESPONSE 回填)</b>
     * 的单调可观测链。</p>
     *
     * <p><b>与既有契约的关系</b>：这是出站状态集的**受控扩展**（不改变既有五个取值的语义，
     * 只在 PUBLISHED 与终态之间插入一个"已受理"观测点）。LOCAL_CONSUMED / UNDELIVERABLE / FAILED
     * 语义与判定完全不变。</p>
     */
    private static final String STATUS_ACCEPTED = "ACCEPTED";
    /** 无法投递（本地无消费者 + 定向投递失败） */
    private static final String STATUS_UNDELIVERABLE = "UNDELIVERABLE";
    /** 异常 */
    private static final String STATUS_FAILED = "FAILED";

    // ==================== A2A MQTT 桥（E4 消息体系介入） ====================
    // 对齐设计文档 §4A.3 topic 规划：ooder/node/{nodeId}/inbox 定向、ooder/event/A2A/{group} 组播。
    @Value("${ooder.a2a.mqtt.enabled:false}")
    private boolean a2aMqttEnabled;

    @Value("${ooder.a2a.mqtt.broker-url:}")
    private String a2aMqttBrokerUrl;

    @Value("${ooder.a2a.mqtt.username:}")
    private String a2aMqttUsername;

    @Value("${ooder.a2a.mqtt.password:}")
    private String a2aMqttPassword;

    @Value("${ooder.a2a.mqtt.client-id:}")
    private String a2aMqttClientId;

    /**
     * ★ C′(2026-09-11) 本节点 ID —— 跨节点定向投递的"收件地址"。
     *
     * <p>缺省取 {@code ooder.a2a.node-id}，再回落 {@code ooder.event.mqtt.client-id}
     * （部署脚本注入，形如 {@code studio-8104}）。为空时：</p>
     * <ul>
     *   <li>订阅降级为通配 {@code ooder/node/+/inbox}，并**打 WARN**（不再静默）；</li>
     *   <li>出站定向消息因无法判定"是否本节点"而走"目标节点解析"路径（见 {@link #publishTargeted}）。</li>
     * </ul>
     */
    // ★ 2026-10-10（归一 第1步）：取值链补齐 `ooder.cluster.node-name`（平台规范名），
    //   使协议层 nodeId 与 CLUSTER_NODE / SC_NODE 同源同值（原仅 a2a.node-id → mqtt client-id）。
    @Value("${ooder.a2a.node-id:${ooder.cluster.node-name:${ooder.event.mqtt.client-id:}}}")
    private String localNodeId;

    /**
     * ★ 2026-10-10（A2A 审计任务 T12）：分发策略开关 —— 本地优先/本地短路。
     *
     * <p><b>true（默认，=现状）</b>：{@link #sendMessage} 中本地 handler 优先消费；
     * 本地无消费者才按目录解析目标节点定向投递（线上表现为 682 条 LOCAL_CONSUMED / 0 PUBLISHED）。</p>
     * <p><b>false</b>：改为"目录解析目标节点优先"——当显式 {@code targetNodeId} 或目录解析出的目标节点
     * 非本节点时，跳过本地短路、直接定向投递远端（不因本机也存在同名执行体而本地消费）。</p>
     * <p>默认值 true 保证线上行为完全不变；仅新增可配能力与决策日志。</p>
     */
    @Value("${ooder.a2a.dispatch.local-first:true}")
    private boolean dispatchLocalFirst = true;

    /** ★ C′: 无法解析目标节点时按 agentId 只告警一次，避免刷屏 */
    private final java.util.Set<String> unresolvedTargetWarned =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** ★ 2026-10-10（P2 审计 #7）：目录端口**异常**按 agentId 只告警一次（区分"目录故障"与"条目缺失"） */
    private final java.util.Set<String> dirResolveErrorWarned =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** ★ 2026-09-11: 类型声明为 L1 SPI（实现类仅保留唯一一处实例化）。 */
    private net.ooder.msg.spi.MqttTransportPort mqttTransport;
    private volatile boolean mqttConnected;

    public A2AProtocolServiceImpl() {
        this.routeAgent = new RouteAgent();
    }

    /**
     * ★ 2026-09-11 A2A 跨层重构：原两参构造器
     * {@code (AgentContextManager, MessageQueueService)} 已删除 —— 消息队列依赖为死路径，
     * 目录依赖改由 {@link AgentDirectoryPort} 字段/setter 以 Spring 可选注入方式进入。
     *
     * <p>目录就绪后调用 {@link #initHandlersFromAgentManager()} 为每个执行体注册默认
     * TASK_REQUEST 消费者（B′ 执行端落地）。</p>
     */
    /** ★ 2026-09-12: 供宿主在 ApplicationReadyEvent 阶段按目录**重新**注册本地执行端（返回新增数）。 */
    @Override
    public int refreshHandlersFromDirectory() {
        int before = handlers.size();
        try {
            initHandlersFromAgentManager();
        } catch (Exception e) {
            log.warn("[A2A] 按目录刷新执行端失败(非致命): {}", e.getMessage());
        }
        int added = handlers.size() - before;
        log.info("[A2A] 按目录刷新执行端完成: 新增={}, 当前 handler 总数={}", added, handlers.size());
        return added;
    }

    /**
     * ★ 2026-09-12（A2A 落地 Step 3）：埋点触发 —— 预定义 {@code a2aRules} 的运行期消费。
     *
     * <p>取匹配规则 → 逐条构造 {@link A2AMessage}（{@code toAgentId=rule.toScene}；payload =
     * payloadTemplate ∪ {flowId, activityId, event, context}；{@code headers.buryRuleId}；
     * {@code WAIT_NOTIFY} 额外 {@code headers.await=true}）→ {@link #sendMessage(A2AMessage)}。
     * 单条失败不影响其余；返回**成功派发条数**。</p>
     */
    @Override
    public int fireBuryPoint(String flowId, String activityId, String event, Map<String, Object> context) {
        A2ARuleRegistry registry = a2aRuleRegistry;
        if (registry == null) {
            log.warn("[A2A-Bury] A2ARuleRegistry 缺失，埋点未消费: flowId={}, activityId={}, event={}",
                    flowId, activityId, event);
            return 0;
        }
        List<A2ARule> matched;
        try {
            matched = registry.match(flowId, activityId, event, context);
        } catch (Exception e) {
            log.warn("[A2A-Bury] 埋线匹配异常(降级为不派发): flowId={}, activityId={}, err={}",
                    flowId, activityId, e.toString());
            return 0;
        }
        if (matched == null || matched.isEmpty()) {
            log.info("[A2A-Bury] 无匹配埋线规则: flowId={}, activityId={}, event={}", flowId, activityId, event);
            return 0;
        }
        int dispatched = 0;
        for (A2ARule rule : matched) {
            try {
                A2AMessage msg = buildBuryMessage(rule, flowId, activityId, event, context);
                String messageId = sendMessage(msg);
                dispatched++;
                log.info("[A2A-Bury] flowId={}, activityId={}, event={}, rule={}, to={}, messageId={}",
                        flowId, activityId, event, rule.getRuleId(), rule.getToScene(), messageId);
            } catch (Exception e) {
                log.warn("[A2A-Bury] 埋线派发失败(不影响其余规则): rule={}, to={}, err={}",
                        rule != null ? rule.getRuleId() : null,
                        rule != null ? rule.getToScene() : null, e.toString());
            }
        }
        return dispatched;
    }

    /** ★ 2026-09-12: 由埋线规则构造定向 A2A 消息（payload = 模板 ∪ 触发上下文）。 */
    private A2AMessage buildBuryMessage(A2ARule rule, String flowId, String activityId,
                                        String event, Map<String, Object> context) {
        A2AMessage msg = new A2AMessage();
        msg.setToAgentId(rule.getToScene());
        msg.setMessageType(rule.getMessageType() != null
                ? rule.getMessageType() : A2AMessageType.TASK_REQUEST);
        // fromAgentId 取本节点 ID，使组播回声可被自环过滤；未知时用稳定伪源
        msg.setFromAgentId(localNodeId != null && !localNodeId.isEmpty() ? localNodeId : "a2a-bury");

        Map<String, Object> payload = new LinkedHashMap<>();
        if (rule.getPayloadTemplate() != null) {
            payload.putAll(rule.getPayloadTemplate());
        }
        payload.put("flowId", flowId);
        payload.put("activityId", activityId);
        payload.put("event", event);
        payload.put("context", context);
        msg.setPayload(payload);

        msg.setHeader("buryRuleId", rule.getRuleId());
        if (A2ARule.Action.WAIT_NOTIFY == rule.getAction()) {
            msg.setHeader("await", true);
        } else if (A2ARule.Action.HANDOFF == rule.getAction()) {
            msg.setHeader("handoff", true);
        }
        return msg;
    }

    private void initHandlersFromAgentManager() {
        if (agentDirectoryPort == null) {
            log.warn("[A2A] AgentDirectoryPort 缺失，协议栈降级为无目录模式（不注册执行端 handler）");
            return;
        }
        List<AgentDescriptor> agents;
        try {
            agents = agentDirectoryPort.listAgents();
        } catch (Exception e) {
            log.warn("[A2A] 目录查询失败（降级为无目录模式）: {}", e.getMessage());
            return;
        }
        if (agents == null || agents.isEmpty()) {
            log.warn("[A2A] 目录为空，未注册任何执行端 handler");
            return;
        }
        int registered = 0;
        int skippedRemote = 0;
        for (AgentDescriptor descriptor : agents) {
            if (descriptor == null || descriptor.getAgentId() == null || descriptor.getAgentId().isEmpty()) {
                continue;
            }
            // ★ P3(2026-09-13): 显式注册保护 —— 宿主业务执行端（如 FinanceTaskRequestHandler 于 Runner 期
            //   注册的 fin.* 执行端）不得被目录扫批的 LocalAgentTaskHandler 占位覆盖（否则 ApplicationReady
            //   刷新会把业务执行端打回占位，TASK_REQUEST 退化为只回填不执行）。显式注册优先于目录兜底。
            if (handlers.containsKey(descriptor.getAgentId())) {
                continue;
            }
            // ★ C(2026-09-27) **远端执行体不得被本地占位消费**（跨节点派发闭环的前提）。
            //   此前对目录内**每个** agentId 都注册本地占位 handler（含 nodeId 属他节点的执行体），
            //   导致 sendMessage 的本地闭环判定 `handlers.containsKey/可见 canHandle=true` 为真 →
            //   消息被本节点 no-op 占位"消费"，永不经 MQTT 定向投递给真正持能节点
            //   （实测：8018 派发 fin.bank-statement 被本地虚体吞掉，8017 从不消费）。
            //   nodeId 明确且非本节点 → 跳过（由对端消费）；nodeId 未知（空）保持存量行为（单机/未接集群）。
            if (localNodeId != null && !localNodeId.isEmpty()
                    && descriptor.getNodeId() != null && !descriptor.getNodeId().isEmpty()
                    && !localNodeId.equals(descriptor.getNodeId())) {
                skippedRemote++;
                continue;
            }
            // registerHandler 内部同时登记到 RouteAgent，使定向消息可被路由到本执行端。
            registerHandler(descriptor.getAgentId(), new LocalAgentTaskHandler(descriptor.getAgentId()));
            registered++;
        }
        log.info("[A2A] 已从 AgentDirectoryPort 注册 {} 个执行端 handler（TASK_REQUEST 消费者），跳过他节点 {} 个",
                registered, skippedRemote);
    }

    /**
     * ★ 2026-09-11 B′ 执行端：本地执行体默认任务处理器。
     *
     * <p>消费发往本节点某 {@code agentId} 的 {@code TASK_REQUEST}，回填
     * {@code TASK_RESPONSE}，使 A2A 派发链路在本进程闭环（此前 TASK_REQUEST 无消费者）。</p>
     */
    static class LocalAgentTaskHandler implements A2AMessageHandler {

        private final String agentId;

        LocalAgentTaskHandler(String agentId) {
            this.agentId = agentId;
        }

        @Override
        public void handle(A2AMessage message) {
            if (message == null) {
                return;
            }
            log.info("[A2A-Local] 执行体消费任务: agentId={}, messageId={}, from={}",
                    agentId, message.getMessageId(), message.getFromAgentId());
        }

        @Override
        public boolean canHandle(A2AMessage message) {
            return message != null && A2AMessageType.TASK_REQUEST.equals(message.getMessageType());
        }

        @Override
        public String getHandlerId() {
            return "LocalAgentTaskHandler-" + agentId;
        }
    }

    // ==================== A2A MQTT 桥：连接 / 订阅 / 分发 ====================

    /**
     * ★ 2026-10-17（域权限 P3）：把域门阀织入内部路由（RouteAgent 是第二条本地消费路径）。
     *
     * <p>由 {@link #initMqttBridge()} 在字段注入完成后调用；守卫为空时 RouteAgent 降级放行。</p>
     */
    public void wireAuthzGuard() {
        if (routeAgent != null) {
            routeAgent.setAuthzGuard(a2aAuthzGuard);
        }
    }

    /**
     * 连接集群 MQTT broker（EMQX）并订阅 A2A 通道：
     * <ul>
     *   <li>{@code ooder/p2p/+/inbox} — 跨节点 agent 定向消息（P2A/A2A/P2P）</li>
     *   <li>{@code ooder/event/A2A/#} — 场景组组播广播</li>
     * </ul>
     * 失败不抛出、不阻断本地 A2A（降级进程内/队列路由）。
     *
     * <p>注意：本组件被 {@code UnifiedInterfaceAutoConfiguration} 以 {@code new} 方式创建时
     * 不走 Spring 生命周期（@Value/@PostConstruct 不生效），需显式调用
     * {@link #initMqttBridge(String, String, String, String, boolean)}。</p>
     */
    @PostConstruct
    public void initMqttBridge() {
        wireAuthzGuard();
        initMqttBridge(a2aMqttBrokerUrl, a2aMqttUsername, a2aMqttPassword, a2aMqttClientId, a2aMqttEnabled);
    }

    /**
     * 显式初始化 A2A MQTT 桥（供 @Bean new 方式创建的实例注入配置后调用）。
     *
     * @param brokerUrl broker 地址，如 {@code tcp://127.0.0.1:1883} 或 {@code ws://mqtt.example.com:81/mqtt}
     * @param username  账号（可为 null/空）
     * @param password  密码（可为 null/空）
     * @param clientId  客户端标识（可为 null/空，自动生成）
     * @param enabled   是否启用
     */
    public void initMqttBridge(String brokerUrl, String username, String password, String clientId, boolean enabled) {
        if (!enabled || brokerUrl == null || brokerUrl.isEmpty()) {
            log.info("[A2A-MQTT] disabled (enabled={}, broker={}), local-only A2A", enabled, brokerUrl);
            return;
        }
        // ★ F4(2026-09-19) 幂等保护：同一实例可能被初始化两次 ——
        //   ① Spring 组件扫描路径的 @PostConstruct；② 宿主（Studio）在 ContextRefreshedEvent 里
        //   复用已有 bean 再显式调一次（为覆盖"new 方式创建、不走生命周期"的场景）。
        //   前缀统一后两次取参一致，若不拦，第二次会**再建一个客户端**并把旧客户端变成孤儿：
        //   旧连接仍在订阅 → 同一消息被分发两次（HEARTBEAT 无害，但 TASK_REQUEST 会双消费）。
        if (mqttConnected && mqttTransport != null) {
            log.info("[A2A-MQTT] already connected, skip re-init (broker={}, clientId={})",
                    brokerUrl, clientId);
            return;
        }
        try {
            mqttTransport = new net.ooder.msg.mqtt.event.MqttEventTransport();
            String cid = (clientId == null || clientId.isEmpty())
                    ? "scene-a2a-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12)
                    : clientId;
            boolean ok = mqttTransport.connect(brokerUrl, cid, username, password);
            if (!ok) {
                log.warn("[A2A-MQTT] broker connect failed, A2A stays local-only: {}", brokerUrl);
                mqttTransport = null;
                return;
            }
            mqttTransport.addHandler(this::onMqttMessage);
            // ★ C22(2026-09-10) 修复: 定向消息发布在 ooder/node/{id}/inbox（publishTargeted → targetedTopic），
            //   原先此处订阅 ooder/user/+/inbox → 订阅前缀与发布前缀不匹配，定向 A2A 消息无人接收（静默丢失）。
            // ★ C′(2026-09-11) 收口: 改为**只订阅本节点 inbox**（真正定向）；节点 ID 未知时才降级通配 + WARN。
            if (localNodeId != null && !localNodeId.isEmpty()) {
                mqttTransport.subscribe(MqttEventTransport.targetedTopic(localNodeId));
                log.info("[A2A-MQTT] connected: broker={}, clientId={}, localNodeId={}, subscribed node({}) + event/A2A",
                        brokerUrl, cid, localNodeId, localNodeId);
            } else {
                mqttTransport.subscribe(MqttEventTransport.allNodeInboxTopicFilter());
                log.warn("[A2A-MQTT] connected: broker={}, clientId={}, localNodeId=**空** → 降级订阅通配 {}"
                        + "（无法真正定向，且可能收到他人消息；请注入 -Dooder.a2a.node-id= 或 -Dooder.event.mqtt.client-id=）",
                        brokerUrl, cid, MqttEventTransport.allNodeInboxTopicFilter());
            }
            // ★★ 2026-10-01（R3-3 定论）：**不用 MQTT 共享订阅（$share）**，此处记录决策依据。
            //   审计曾把"组播重复消费"归因于"通配双订阅"，并建议改用 $share 消费组。
            //   但两者语义不同：$share/{group}/topic 是**负载均衡**（组内任一订阅者收到，其余收不到），
            //   而 ooder/event/A2A/# 承载的是**广播语义**（心跳、流程中继等要求所有节点各自可见）。
            //   改用 $share 会让"只有一个节点收到组播"，直接破坏广播语义 —— 治错了病。
            //   真正需要的是"同一条消息在本节点只被消费一次"：该问题源于同客户端上的
            //   E4-1(ooder/event/#) 与 E4-2(ooder/event/A2A/#) 双订阅，已由入站幂等台账（R1-1）收口。
            //   故此处保持通配广播订阅不变，不再引入 $share。
            mqttTransport.subscribe("ooder/event/A2A/#");
            mqttConnected = true;
        } catch (Throwable e) {
            mqttTransport = null;
            mqttConnected = false;
            log.warn("[A2A-MQTT] init failed (non-fatal, local-only A2A): {}", e.getMessage());
        }
    }

    /**
     * MQTT 消息入口：仅处理 {@code protocol=a2a} 的负载（其余集群事件/命令被忽略）。
     * 响应按 requestId 回填 pendingRequests，其余按定向/组播路由到本地 handler。
     */
    private void onMqttMessage(String topic, String payload) {
        try {
            JSONObject wrapper = JSON.parseObject(payload);
            if (wrapper == null || !"a2a".equals(wrapper.getString("protocol"))) {
                return;
            }
            A2AMessage message = wrapper.getObject("message", A2AMessage.class);
            if (message == null) {
                return;
            }
            dispatchMqttMessage(message);
        } catch (Exception e) {
            log.debug("[A2A-MQTT] message parse failed on topic {}: {}", topic, e.getMessage());
        }
    }

    /**
     * ★ 2026-09-12: 本地 handler 解析 —— 未注册时按目录**惰性注册**。
     *
     * <p><b>为什么需要</b>：B′ 的批量注册在 {@code ApplicationRunner} 阶段执行，而执行体（Agent）
     * 通常是**运行期**才注册进目录的 → 启动期目录恒空（实测日志 {@code [A2A] 目录为空，未注册任何执行端 handler}），
     * 导致只有协调者一个消费者命中；真实 agentId 的 {@code TASK_REQUEST} 仍无消费者。</p>
     *
     * <p><b>安全边界</b>：仅当目录能查到该 agentId、且（节点未知或就是本节点）时才注册为本地执行端，
     * 避免把远端执行体误当作本地消费。</p>
     */
    private A2AMessageHandler resolveOrRegisterHandler(String agentId) {
        if (agentId == null || agentId.isEmpty()) {
            return null;
        }
        A2AMessageHandler existing = handlers.get(agentId);
        if (existing != null) {
            return existing;
        }
        AgentDirectoryPort dir = agentDirectoryPort;
        if (dir == null) {
            return null;
        }
        try {
            AgentDescriptor d = dir.find(agentId);
            if (d == null) {
                return null;
            }
            if (localNodeId != null && !localNodeId.isEmpty()
                    && d.getNodeId() != null && !d.getNodeId().isEmpty()
                    && !localNodeId.equals(d.getNodeId())) {
                return null; // 归属其它节点，由对端消费
            }
            A2AMessageHandler created = new LocalAgentTaskHandler(agentId);
            registerHandler(agentId, created);
            log.info("[A2A] 惰性注册本地执行端 handler: agentId={}, nodeId={}", agentId, d.getNodeId());
            return created;
        } catch (Exception e) {
            log.debug("[A2A] 惰性注册执行端失败(非致命): agentId={}, err={}", agentId, e.getMessage());
            return null;
        }
    }

    private void dispatchMqttMessage(A2AMessage message) {
        // ★ 2026-09-27（Agent 可信身份闭环 P1）：入站统一来源验证（闭环审计 #11 修复）。
        //   NOT_CONFIGURED=存量兼容放行；UNSIGNED=strict 拒 / loose 放行告警；BAD_SIG=一律拒绝。
        A2aAgentIdentity.Verdict verdict = A2aAgentIdentity.accept(message);
        boolean pass = A2aAgentIdentity.acceptByMode(verdict);
        if (!pass) {
            log.warn("[A2A-MQTT] 来源验证未通过，消息丢弃: verdict={}, messageId={}, type={}, from={}",
                    verdict, message.getMessageId(), message.getMessageType(), message.getFromAgentId());
            return;
        }
        // ★ 2026-09-27（任务1）：身份识别结果必须留痕（放行不等于失明）
        if (verdict != A2aAgentIdentity.Verdict.OK && verdict != A2aAgentIdentity.Verdict.NOT_CONFIGURED) {
            log.warn("[A2A-AUTH] 身份识别(放行留痕): verdict={}, messageId={}, type={}, from={}",
                    verdict, message.getMessageId(), message.getMessageType(), message.getFromAgentId());
        }
        // ★ 2026-10-17（域权限 P3）：身份验真之后做**域授权**（入口 PEP）。
        //   只拦请求类消息；observe 模式由 PDP 内部放行并留痕，enforce 模式拒绝并回执 error。
        A2aAuthzGuard.Result authz = a2aAuthzGuard != null
                ? a2aAuthzGuard.check(message) : A2aAuthzGuard.Result.allow();
        if (!authz.allowed()) {
            log.warn("[A2A-AUTHZ] 域授权未通过，消息丢弃并回执: to={}, type={}, messageId={}, from={}, code={}, reason={}",
                    message.getToAgentId(), message.getMessageType(), message.getMessageId(),
                    message.getFromAgentId(), authz.code(), authz.reason());
            sendAuthzReject(message, authz);
            return;
        }
        boolean selfEcho = isSelfOriginated(message);
        // ★★ 2026-10-01（R1-1 入站幂等）：把落盘台账接入协议栈主入站路径。
        //   此前 dispatchMqttMessage 无去重 —— QoS1 重投 / E4-1+E4-2 双订阅会让同一条消息
        //   被重复执行（TASK_REQUEST 执行两次、PARALLEL_AGGREGATED 聚合两次，审计 C4/R1-1 点名）。
        //   去重范围严格限定：① 非 HEARTBEAT（心跳本就不落库，且由 F6 分支单独处理语义）；
        //   ② 非自环（自环消息随后立即 return，无重复执行风险）；
        //   ③ messageId 非空（键才有意义，宁可漏判也绝不误杀）。key 带 "RECV|" 前缀，
        //   与落盘台账中其它语义键区分，避免跨语义误判。
        if (A2AMessageType.HEARTBEAT != message.getMessageType()
                && !selfEcho
                && message.getMessageId() != null
                && !message.getMessageId().isEmpty()) {
            A2aInboundDedupPort dedup = inboundDedupPort;
            if (dedup != null) {
                String dedupKey = "RECV|" + message.getMessageId();
                boolean duplicated;
                try {
                    duplicated = dedup.seenAndRecord(dedupKey);
                } catch (Exception e) {
                    // 端口契约要求实现自吞异常；此处再兜底一层，绝不因去重故障中断 A2A 主链。
                    log.debug("[A2A-MQTT] 入站去重判定异常(按未重复处理): key={}, err={}", dedupKey, e.getMessage());
                    duplicated = false;
                }
                if (duplicated) {
                    log.debug("[A2A-MQTT] 入站重复消息，已丢弃: key={}, type={}, from={}",
                            dedupKey, message.getMessageType(), message.getFromAgentId());
                    return;
                }
            }
        }
        // ★ F6(2026-09-19): **自环心跳不入库**。
        //   本节点组播的心跳会经 broker 回声回来，它不是真正的"入站消息"；若照常落 RECV，
        //   每个节点每心跳周期都会多一行 a2a_message（规模化后是无意义增长）。
        //   其余消息保持"入站先落 RECV/RECV"的既有审计口径不变。
        boolean selfHeartbeat = selfEcho && A2AMessageType.HEARTBEAT.equals(message.getMessageType());
        if (selfHeartbeat) {
            log.debug("[A2A-MQTT] 自环心跳不入库: messageId={}, from={}",
                    message.getMessageId(), message.getFromAgentId());
        } else {
            // ★ Step 4: 入站先落 RECV/RECV（status 采用独立取值 RECV，靠 direction 区分入站；
            //   与出站状态集 SENT/LOCAL_CONSUMED/PUBLISHED/UNDELIVERABLE/FAILED 不混淆）
            persist(message, DIR_RECV, STATUS_RECV, null);
            emitMessage(message, DIR_RECV, STATUS_RECV);
        }
        // 1) 响应回填（请求-响应跨节点闭环）
        if (A2AMessageType.TASK_RESPONSE.equals(message.getMessageType())
                && message.getHeader("requestId") != null) {
            completePendingResponse(message);
            // ★★ 2026-10-01（R1-2）：请求已终态回填，出站追踪使命完成 → 移除，保持追踪表有界。
            outboundByRequestId.remove(message.getHeader("requestId"));
        }
        // ★★ 2026-10-01（R1-2 受理回执）：收到对端 TASK_STATUS → 把本端对应出站行推进到 ACCEPTED。
        //   仅当载荷 state=ACCEPTED 才推进；其余 state（如 RUNNING/DONE）不改变出站状态集语义。
        if (A2AMessageType.TASK_STATUS.equals(message.getMessageType())) {
            onTaskStatusReceipt(message);
        }
        // ★ C′(2026-09-11) 自环过滤：自己发出的消息（含组播回声）不再做本地 handler 分发，
        //   避免"自己发→自己收→自己执行"的重复执行与回声放大。响应回填已在上一步完成，故不受影响。
        //   ★ 2026-10-19（并行回执闭环修复）：TASK_RESPONSE 例外 —— 多实例可注册**同名执行体**
        //   （如 8014/8104 都有 fin.bank-statement），isSelfOriginated() 会因 handlers.containsKey(from)
        //   把**远端节点**的真实回执误判为自环而丢弃；且本节点的执行体回执同样需要回填协调器 pending。
        //   回执本身无副作用（只按 requestId 完成等待），故继续走定向分发（toAgentId=请求方 A2A id）。
        if (selfEcho && !A2AMessageType.TASK_RESPONSE.equals(message.getMessageType())) {
            log.debug("[A2A-MQTT] 跳过自环消息分发: messageId={}, type={}, from={}",
                    message.getMessageId(), message.getMessageType(), message.getFromAgentId());
            return;
        }
        // 2) 定向投递：本节点注册了目标 agent（★ 2026-09-12: 未注册则按目录惰性注册）
        if (message.getToAgentId() != null) {
            A2AMessageHandler handler = resolveOrRegisterHandler(message.getToAgentId());
            if (handler != null && handler.canHandle(message)) {
                // ★★ 2026-10-01（R1-2）：受理即回执 —— 在执行之前先回 TASK_STATUS(ACCEPTED)，
                //   让请求方在"任务已受理"这一步就有确定观测点（无需等到 TASK_RESPONSE 或超时）。
                sendAcceptAck(message);
                // ★ 2026-10-11（负载占位修复）：执行端在办计数（执行前 +1，执行后 finally -1，保证平衡）。
                String loadKey = message.getToAgentId();
                if (a2aMessageRouter != null) {
                    a2aMessageRouter.incrementAgentLoad(loadKey);
                }
                A2aAuthzContext.set(A2aAuthzContext.from(message));
                try {
                    handler.handle(message);
                    log.debug("[A2A-MQTT] targeted message handled: to={}, type={}",
                            message.getToAgentId(), message.getMessageType());
                } catch (Exception e) {
                    log.warn("[A2A-MQTT] handler error: to={}, err={}", message.getToAgentId(), e.getMessage());
                } finally {
                    A2aAuthzContext.clear();
                    if (a2aMessageRouter != null) {
                        a2aMessageRouter.decrementAgentLoad(loadKey);
                    }
                }
            }
            return;
        }
        // 3) 组播广播：分发给全部本地 handler
        A2aAuthzContext.set(A2aAuthzContext.from(message));
        try {
            for (A2AMessageHandler handler : handlers.values()) {
                try {
                    if (handler.canHandle(message)) {
                        handler.handle(message);
                    }
                } catch (Exception e) {
                    log.warn("[A2A-MQTT] broadcast handler error: {}", e.getMessage());
                }
            }
        } finally {
            A2aAuthzContext.clear();
        }
    }

    /**
     * ★ 2026-10-17（域权限 P3）：域授权拒绝回执。
     *
     * <p>以 {@code TASK_RESPONSE} 承载：headers 带 {@code x-ooder-error}/{@code x-ooder-reason}，
     * payload 带 {@code {success:false, error:{code, reason}}}；{@code requestId} 优先取请求头，
     * 缺失时用请求 {@code messageId}，保证调用方 pending 能闭合而不是干等超时。</p>
     */
    private void sendAuthzReject(A2AMessage request, A2aAuthzGuard.Result result) {
        try {
            String replyTo = request.getFromAgentId();
            if (replyTo == null || replyTo.isEmpty()) {
                return;
            }
            A2AMessage resp = new A2AMessage(request.getToAgentId(), replyTo, A2AMessageType.TASK_RESPONSE);
            resp.setConversationId(request.getConversationId());
            resp.setSceneGroupId(request.getSceneGroupId());
            resp.setTraceId(request.getTraceId());
            Object requestId = request.getHeader("requestId");
            resp.setHeader("requestId", requestId != null ? requestId : request.getMessageId());
            resp.setHeader(A2aAuthzGuard.HDR_ERROR, result.code());
            resp.setHeader(A2aAuthzGuard.HDR_REASON, result.reason());
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", result.code());
            error.put("reason", result.reason());
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("success", false);
            payload.put("error", error);
            resp.setPayload(payload);
            PublishOutcome outcome = publishTargeted(resp);
            if (!outcome.published) {
                publishGroup(resp);
            }
        } catch (Exception e) {
            log.warn("[A2A-AUTHZ] 拒绝回执发送失败(非致命): messageId={}, err={}",
                    request.getMessageId(), e.getMessage());
        }
    }

    /** ★ P3(2026-09-13): 返回是否实际完成了一个 pendingRequest（供 sendMessage 本地闭环判定）。 */
    private boolean completePendingResponse(A2AMessage message) {
        String requestId = message.getHeader("requestId");
        if (requestId == null) {
            return false;
        }
        CompletableFuture<A2AResponse> future = pendingRequests.remove(requestId);
        // ★ 2026-11-07（G5）：终态已到，投递确认标记不再需要（避免长期占用）。
        acceptedRequestIds.remove(requestId);
        if (future == null || future.isDone()) {
            return false;
        }
        boolean success = false;
        Object result = null;
        String errorMessage = null;
        Object payloadObj = message.getPayload();
        if (payloadObj instanceof Map) {
            Map<?, ?> p = (Map<?, ?>) payloadObj;
            Object s = p.get("success");
            success = s instanceof Boolean && (Boolean) s;
            result = p.get("result");
            Object err = p.get("errorMessage");
            if (err != null) {
                errorMessage = String.valueOf(err);
            }
        }
        if (success) {
            A2AResponse resp = A2AResponse.success(requestId, message.getFromAgentId(), result);
            // ★ 2026-10-10（A2A 审计任务 T7）：追加解析 status/selectedBranch/humanConfirmed/replyNodeId
            //   并保留**结构化 result**（result 原样挂在 A2AResponse，不被 humanize）。
            applyExtendedFields(resp, payloadObj);
            future.complete(resp);
        } else {
            A2AResponse resp = A2AResponse.failure(requestId, message.getFromAgentId(), errorMessage);
            applyExtendedFields(resp, payloadObj);
            future.complete(resp);
        }
        log.info("[A2A-MQTT] pending request completed: requestId={}, success={}", requestId, success);
        return true;
    }

    /**
     * ★ 2026-10-13（不可投递 fail-fast，缺陷修复）：请求-响应模式下，出站消息在本地无消费者、
     * 且定向投递失败（{@link #STATUS_UNDELIVERABLE}）是**终态** —— 不存在任何消费者会回 TASK_RESPONSE，
     * 调用方的 pending future 只会空等到 {@code request.getTimeout()}。此处据这一**同步可早知**的信号
     * 立即以 {@code UNDELIVERABLE} 失败完成 future，使调用方（如 A 层生成派发）无需等满超时即可
     * 回退或明确失败。
     *
     * <p><b>生效范围最小</b>：仅当 {@code message.messageId} 命中 {@link #pendingRequests}
     * （即确由 {@link #sendRequest} 发起，其 {@code messageId == requestId}）时生效；
     * 普通 {@link #sendMessage} 调用零影响。既有投递逻辑（目标节点解析顺序 / 发布 / 状态取值）
     * <b>不做任何改动</b>；超时兜底（TIMEOUT）仍保留，仅不再被此类终态触发。</p>
     */
    private void completePendingUndeliverable(A2AMessage message, String reason) {
        if (message == null || message.getMessageId() == null) {
            return;
        }
        CompletableFuture<A2AResponse> pending = pendingRequests.remove(message.getMessageId());
        if (pending != null && !pending.isDone()) {
            pending.complete(A2AResponse.failure(
                    message.getMessageId(),
                    message.getFromAgentId(),
                    STATUS_UNDELIVERABLE,
                    "UNDELIVERABLE: " + (reason == null ? "" : reason)));
            log.info("[A2A-MQTT] pending request 因不可投递即时失败(不再等超时): requestId={}, reason={}",
                    message.getMessageId(), reason);
        }
    }

    /**
     * ★ 2026-10-17（域权限 P3）：本地派发被门阀拒绝时，立即完成调用方 pending（不再等超时）。
     */
    private void completePendingAuthzDenied(A2AMessage message, A2aAuthzGuard.Result result) {
        if (message == null || message.getMessageId() == null) {
            return;
        }
        CompletableFuture<A2AResponse> pending = pendingRequests.remove(message.getMessageId());
        if (pending != null && !pending.isDone()) {
            pending.complete(A2AResponse.failure(
                    message.getMessageId(),
                    message.getFromAgentId(),
                    result.code(),
                    result.reason()));
            log.info("[A2A-AUTHZ] pending request 因域授权拒绝即时失败: requestId={}, code={}",
                    message.getMessageId(), result.code());
        }
    }

    /**
     * ★ 2026-10-10（A2A 审计任务 T7）：把 TASK_RESPONSE 载荷里的分支/人工确认语义字段解析到
     * {@link A2AResponse}（**顶层优先**，缺失时回落到结构化 {@code result} 内）。存在才填充；
     * 记录/回填失败非致命（整体 try/catch，绝不阻断请求-响应主链）。
     *
     * <p>结构化 {@code result} 保持原样（调用方可继续读取嵌套字段），本方法只**追加**顶层语义。</p>
     */
    private static void applyExtendedFields(A2AResponse resp, Object payloadObj) {
        if (resp == null || !(payloadObj instanceof Map)) {
            return;
        }
        try {
            Map<?, ?> p = (Map<?, ?>) payloadObj;
            Map<?, ?> nested = p.get("result") instanceof Map ? (Map<?, ?>) p.get("result") : null;
            resp.setStatus(strOrNull(pick(p, nested, "status")));
            Object branch = pick(p, nested, "selectedBranch");
            if (branch == null) {
                branch = pick(p, nested, "branch");
            }
            resp.setSelectedBranch(strOrNull(branch));
            Object hc = pick(p, nested, "humanConfirmed");
            if (hc instanceof Boolean) {
                resp.setHumanConfirmed((Boolean) hc);
            }
            resp.setReplyNodeId(strOrNull(pick(p, nested, "replyNodeId")));
        } catch (Exception ignore) {
            // 解析失败非致命：保持 success/result/errorMessage 既有语义
        }
    }

    /** 顶层优先、其次结构化 result 内取键（T7 解析辅助）。 */
    private static Object pick(Map<?, ?> p, Map<?, ?> nested, String key) {
        Object v = p.get(key);
        if (v == null && nested != null) {
            v = nested.get(key);
        }
        return v;
    }

    /** 非空字符串（去掉首尾空白）；空/null → null（T7 解析辅助）。 */
    private static String strOrNull(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    // ==================== A2A MQTT 桥：发布 ====================

    /**
     * ★ Step 4: 定向投递结果（published + 失败原因）。
     *
     * <p>此前只返回 boolean，失败原因（无法解析目标节点等）只能落日志；现随结果回传，
     * 由 {@link #sendMessage} 写入 {@code a2a_message.error} 并促成 {@code a2a_failed} 事件。</p>
     */
    private static final class PublishOutcome {
        final boolean published;
        final String reason;

        PublishOutcome(boolean published, String reason) {
            this.published = published;
            this.reason = reason;
        }
    }

    /**
     * ★ P1-9（2026-11-05）：**A2A 传输态快照**（只读，供运维面/探针）。
     *
     * <p>把"当前到底能不能跨主机"从日志里搬到接口上：
     * {@code mode=local-only|mqtt}、是否启用/已连接、broker（脱敏）、本机 nodeId、
     * 已订阅主题、累计不可投递次数与最近原因。</p>
     */
    public Map<String, Object> transportStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        boolean connected = mqttConnected && mqttTransport != null;
        boolean nodeIdOk = localNodeId != null && !localNodeId.trim().isEmpty();
        out.put("mode", connected ? "mqtt" : "local-only");
        out.put("mqttEnabled", a2aMqttEnabled);
        out.put("mqttConnected", connected);
        out.put("brokerUrl", maskBroker(a2aMqttBrokerUrl));
        out.put("clientId", a2aMqttClientId);
        out.put("localNodeId", localNodeId);
        out.put("nodeIdConfigured", nodeIdOk);
        List<String> topics = new ArrayList<>();
        if (connected) {
            topics.add(nodeIdOk
                    ? MqttEventTransport.targetedTopic(localNodeId)
                    : MqttEventTransport.allNodeInboxTopicFilter());
            topics.add("ooder/event/A2A/#");
        }
        out.put("subscribedTopics", topics);
        out.put("undeliverableCount", undeliverableCount.get());
        out.put("lastUndeliverableReason", lastUndeliverableReason);
        out.put("lastUndeliverableAt", lastUndeliverableAt);
        out.put("crossNodeReady", connected && nodeIdOk);
        if (!connected) {
            out.put("remedy", a2aMqttEnabled
                    ? "MQTT 已启用但未连接：检查 " + maskBroker(a2aMqttBrokerUrl) + " 的可达性/凭据"
                    : "跨主机需启用 MQTT：-Dooder.a2a.mqtt.enabled=true 且 -Dooder.a2a.mqtt.broker-url=tcp://<host>:1883；"
                      + "并设置 -Dooder.a2a.node-id=<本节点>");
        } else if (!nodeIdOk) {
            out.put("remedy", "已连接 broker 但本机 nodeId 为空：定向消息会退化为通配订阅（可能收到他人消息）；"
                    + "请设置 -Dooder.a2a.node-id");
        }
        return out;
    }

    /** 不可投递原因 + 配置修复提示（仅在 MQTT 未启用/未连接时追加，避免污染正常远端失败）。 */
    String enrichUndeliverableReason(String reason) {
        String base = reason == null ? "" : reason;
        if (!a2aMqttEnabled) {
            String nodeId = (localNodeId == null || localNodeId.trim().isEmpty()) ? "<空>" : localNodeId.trim();
            return base + "；跨主机需要启用 MQTT：-Dooder.a2a.mqtt.enabled=true 且 "
                    + "-Dooder.a2a.mqtt.broker-url=tcp://<host>:1883（或 ws://...）；"
                    + "本机 -Dooder.a2a.node-id=" + nodeId;
        }
        if (!mqttConnected) {
            return base + "；MQTT 已启用但未连接（broker=" + maskBroker(a2aMqttBrokerUrl)
                    + "），检查地址/网络/凭据";
        }
        return base;
    }

    /** broker 地址脱敏：去掉 userinfo。 */
    static String maskBroker(String url) {
        if (url == null || url.isEmpty()) {
            return url;
        }
        return url.replaceAll("//[^/@]*@", "//***@");
    }

    private PublishOutcome publishTargeted(A2AMessage message) {
        if (message.getToAgentId() == null) {
            return new PublishOutcome(false, "toAgentId 为空，无法定向投递");
        }
        // ★ 2026-09-27（Agent 可信身份闭环 P1）：定向投递同样统一签名（与 publishGroup 对齐，
        //   否则 TASK_REQUEST/RESPONSE 定向面无签名 → strict 接收端全部拒绝）。
        // ★ 2026-10-17（域权限 P3）：先补调用身份头（消息自带头优先），再签名。
        A2aAuthzContext.stamp(message);
        // ★ 2026-10-17（域权限 P5）：响应体字段脱敏（只处理 TASK_RESPONSE；失败即阻断输出）
        if (a2aResponseMasker != null) {
            a2aResponseMasker.maskOutbound(message);
        }
        A2aAgentIdentity.sign(message);
        if (mqttTransport == null || !mqttConnected) {
            return new PublishOutcome(false, "MQTT 未启用或未连接，且本节点无该执行体消费者，无法定向投递");
        }
        // ★ C′(2026-09-11): 定向投递必须用「节点 ID」而非「Agent ID」——此前把 toAgentId 当 nodeId 用，
        //   叠加"所有节点都订阅通配 ooder/node/+/inbox"，定向既无效、又可能回声/误投。
        String targetNodeId = resolveTargetNodeId(message);
        if (targetNodeId == null || targetNodeId.isEmpty()) {
            if (unresolvedTargetWarned.add(message.getToAgentId())) {
                log.warn("[A2A-MQTT] 定向投递跳过：无法解析目标节点（agent={}）。请设置 message.targetNodeId，"
                        + "或让 AgentDirectoryPort 的 AgentDescriptor.nodeId 有值"
                        + "（此前会静默丢到 ooder/node/{agentId}/inbox，无任何订阅方能收到）", message.getToAgentId());
            }
            return new PublishOutcome(false, "无法解析目标节点（agent=" + message.getToAgentId()
                    + "）：message.targetNodeId 未设置，且目录中无该执行体的 nodeId");
        }
        if (localNodeId != null && !localNodeId.isEmpty() && localNodeId.equals(targetNodeId)) {
            log.debug("[A2A-MQTT] 目标即本节点({})，跳过 MQTT 定向投递（本地 handler 已消费）", targetNodeId);
            return new PublishOutcome(true, null);
        }
        String topic = MqttEventTransport.targetedTopic(targetNodeId);
        // ★★ 2026-10-01（R3 诚实语义）：PUBLISHED 不应只代表"已写入发送队列"。
        //   审计指出的边界「publish 不等 PUBACK，PUBLISHED 仅代表入发送队列」在此收口：
        //   ackTimeout>0 时同步等待 QoS1 PUBACK，等不到即返回 false → 上层落 UNDELIVERABLE，
        //   失败对运维/面板可见，而不是给一个"看起来成功"的 PUBLISHED。
        //   ackTimeout=0 保留旧行为（不等待），供极端低延迟场景显式关闭。
        long ackTimeout = publishAckTimeoutMs();
        String payload = wrapPayload(message);
        boolean ok = ackTimeout > 0
                ? mqttTransport.publish(topic, payload, ackTimeout)
                : mqttTransport.publish(topic, payload);
        String reason = ok ? null
                : (ackTimeout > 0
                        ? "MQTT 定向投递未获 PUBACK（topic=" + topic + "，timeout=" + ackTimeout + "ms）"
                        : "MQTT 发布失败（topic=" + topic + "）");
        return new PublishOutcome(ok, reason);
    }

    /** 定向投递等待 PUBACK 的超时（ms）；0 = 不等待（旧行为）。 */
    private static final long DEFAULT_PUBLISH_ACK_TIMEOUT_MS = 3000L;

    /**
     * ★★ 2026-10-01（R3）：PUBACK 等待超时读取。
     *
     * <p>走 {@code System.getProperty} 而非 {@code @Value}，以覆盖
     * {@code StudioGossipConfig} 以 {@code new} 方式创建实例（不走 Spring 装配）的路径；
     * 缺失/非法一律回落默认 {@value #DEFAULT_PUBLISH_ACK_TIMEOUT_MS}ms（fail-soft）。</p>
     */
    private static long publishAckTimeoutMs() {
        try {
            String v = System.getProperty("ooder.a2a.mqtt.publish-ack-timeout-ms", "");
            if (v == null || v.trim().isEmpty()) {
                return DEFAULT_PUBLISH_ACK_TIMEOUT_MS;
            }
            long parsed = Long.parseLong(v.trim());
            return parsed >= 0 ? parsed : DEFAULT_PUBLISH_ACK_TIMEOUT_MS;
        } catch (Exception e) {
            return DEFAULT_PUBLISH_ACK_TIMEOUT_MS;
        }
    }

    /** ★ C′: 目标节点解析 —— 显式 {@code targetNodeId} &gt; 本地目录 &gt; 中心 {@code SC_NODE}（端口兜底）。 */
    /**
     * ★ 2026-10-10（A2A 审计任务 T12）：本地优先开关读取。
     *
     * <p>优先 {@code System.getProperty("ooder.a2a.dispatch.local-first")} —— 覆盖以 {@code new} 方式
     * 创建、不走 Spring 装配的路径（{@code StudioGossipConfig}，与 {@link #publishAckTimeoutMs()} 同口径）；
     * 未设置或非法时回落 {@code @Value} 注入的 {@link #dispatchLocalFirst}（默认 {@code true}，=现状）。</p>
     */
    private boolean isLocalFirstDispatch() {
        try {
            String v = System.getProperty("ooder.a2a.dispatch.local-first", "");
            if (v != null && !v.trim().isEmpty()) {
                return Boolean.parseBoolean(v.trim());
            }
        } catch (Exception ignore) {
            // 读取失败回落注入值
        }
        return dispatchLocalFirst;
    }

    private String resolveTargetNodeId(A2AMessage message) {
        if (message.getTargetNodeId() != null && !message.getTargetNodeId().isEmpty()) {
            return message.getTargetNodeId();
        }
        AgentDirectoryPort dir = agentDirectoryPort;
        if (dir != null && message.getToAgentId() != null) {
            try {
                AgentDescriptor d = dir.find(message.getToAgentId());
                if (d != null && d.getNodeId() != null && !d.getNodeId().isEmpty()) {
                    return d.getNodeId();
                }
            } catch (Exception e) {
                // ★ 2026-10-10（P2 审计 #7）：目录端口异常 ⇒ 定向投递将整体落 UNDELIVERABLE，
                //   根因（目录故障 vs 条目缺失）必须可分辨 —— 按 agentId WARN 一次（避免刷屏）。
                if (dirResolveErrorWarned.add(String.valueOf(message.getToAgentId()))) {
                    log.warn("[A2A-MQTT] 目录解析目标节点异常（按 agentId 首次告警）: agent={}, err={}",
                            message.getToAgentId(), e.getMessage());
                }
            }
        }
        // ★ 2026-10-11（SC_NODE 接入）：本地名册无坐标 ⇒ 回落中心权威坐标（best-effort，不阻断）。
        if (nodeDirectoryPort != null && message.getToAgentId() != null
                && !message.getToAgentId().isEmpty()) {
            try {
                String nid = nodeDirectoryPort.nodeIdOfAgent(message.getToAgentId());
                if (nid != null && !nid.trim().isEmpty()) {
                    return nid.trim();
                }
            } catch (Exception e) {
                if (dirResolveErrorWarned.add("center:" + message.getToAgentId())) {
                    log.warn("[A2A-MQTT] 中心节点坐标解析异常（按 agentId 首次告警）: agent={}, err={}",
                            message.getToAgentId(), e.getMessage());
                }
            }
        }
        return null;
    }

    /**
     * ★ C′: 是否本节点自己发出的消息。
     *
     * <p>判据：{@code fromAgentId} 等于本节点 ID，或该 from 是本节点已注册的执行体（本地 Agent）——
     * 后者覆盖"本节点 Agent 发起的组播"，避免回声被本地重复执行。</p>
     *
     * <p>★ F1(2026-09-19) 心跳例外：{@link A2AMessageType#HEARTBEAT} **不能**用判据二 ——
     * {@code handlers} 会包含**名册内远端执行体**的本地 handler（宿主启动期
     * {@code refreshHandlersFromDirectory} 为目录内每个 agentId 注册本地 handler），
     * 用它判自环会把远端心跳全部丢掉，名册永远"静态在线"。</p>
     *
     * <p>★ F6(2026-09-19) 心跳自环改判<b>来源节点</b>：发布方在 header 声明 {@code originNodeId}，
     * 接收方只比较节点身份。这样既不误杀远端心跳（F1），也不会把本节点自己的组播回声
     * 当成本地入站消息重复入库 / 重复分发（实测：豁免 handler 判据后，本节点每周期会多出一行
     * {@code HEARTBEAT/RECV}，且会无意义地刷新自身名册条目）。</p>
     */
    private boolean isSelfOriginated(A2AMessage message) {
        if (A2AMessageType.HEARTBEAT.equals(message.getMessageType())) {
            Object origin = message.getHeader("originNodeId");
            return origin != null
                    && localNodeId != null && !localNodeId.isEmpty()
                    && localNodeId.equals(String.valueOf(origin));
        }
        String from = message.getFromAgentId();
        if (from == null || from.isEmpty()) {
            return false;
        }
        if (localNodeId != null && !localNodeId.isEmpty() && localNodeId.equals(from)) {
            return true;
        }
        return handlers.containsKey(from);
    }

    /** ★ C′: 供宿主（如 StudioGossipConfig 直接 new 实例）显式注入本节点 ID。 */
    public void setLocalNodeId(String localNodeId) {
        this.localNodeId = localNodeId;
    }

    @Override
    public String getLocalNodeId() {
        return localNodeId;
    }

    private boolean publishGroup(A2AMessage message) {
        if (mqttTransport == null || !mqttConnected) {
            return false;
        }
        // ★ 2026-09-27（Agent 可信身份闭环 P1）：跨节点出站统一签名（publishGroup 是全部
        //   组播/定向 MQTT 消息的唯一出口 —— broadcast/broadcastAndReport/sendMessage 均汇聚于此）。
        //   token 未配置时静默跳过（存量单机兼容）。
        // ★ 2026-10-17（域权限 P3）：出站统一补调用身份头（消息自带头优先）。
        A2aAuthzContext.stamp(message);
        // ★ 2026-10-17（域权限 P5）：响应体字段脱敏（唯一组播出站口）
        if (a2aResponseMasker != null) {
            a2aResponseMasker.maskOutbound(message);
        }
        A2aAgentIdentity.sign(message);
        String group = message.getSceneGroupId() != null ? message.getSceneGroupId() : "broadcast";
        return mqttTransport.publish("ooder/event/A2A/" + group, wrapPayload(message));
    }

    private String wrapPayload(A2AMessage message) {
        JSONObject wrapper = new JSONObject();
        wrapper.put("protocol", "a2a");
        wrapper.put("version", message.getProtocolVersion());
        wrapper.put("message", message);
        return wrapper.toJSONString();
    }

    @PreDestroy
    public void destroyMqttBridge() {
        if (mqttTransport != null) {
            mqttTransport.disconnect();
            mqttConnected = false;
            log.info("[A2A-MQTT] disconnected");
        }
    }

    // ==================== ★ Step 4：持久化 + 事件发射（旁路，绝不抛异常） ====================

    /** 落一条新消息（store 缺失即静默跳过）。 */
    private void persist(A2AMessage m, String direction, String status, String error) {
        A2AMessageStore s = messageStore;
        if (s == null) {
            return;
        }
        s.save(m, direction, status, error);
    }

    /** 推进状态（store 缺失即静默跳过）。 */
    private void persistStatus(String messageId, String direction, String status, String error) {
        A2AMessageStore s = messageStore;
        if (s == null) {
            return;
        }
        s.updateStatus(messageId, direction, status, error);
    }

    /** 发射 {@code a2a_message} 事件（port 缺失只 debug）。 */
    private void emitMessage(A2AMessage m, String direction, String status) {
        if (m == null) {
            return;
        }
        A2AEventPort port = a2aEventPort;
        if (port == null) {
            log.debug("[A2A-SSE] A2AEventPort 缺失，事件未发射: type=a2a_message, messageId={}", m.getMessageId());
            return;
        }
        try {
            port.messageEmitted("a2a_message", buildEventData(m, direction, status, null));
        } catch (Exception e) {
            log.debug("[A2A-SSE] a2a_message 发射失败(非致命): messageId={}, err={}", m.getMessageId(), e.getMessage());
        }
    }

    /** 发射 {@code a2a_failed} 事件（UNDELIVERABLE / FAILED 时追加，port 缺失只 debug）。 */
    private void emitFailed(A2AMessage m, String direction, String status, String error) {
        if (m == null) {
            return;
        }
        A2AEventPort port = a2aEventPort;
        if (port == null) {
            log.debug("[A2A-SSE] A2AEventPort 缺失，事件未发射: type=a2a_failed, messageId={}", m.getMessageId());
            return;
        }
        try {
            port.messageEmitted("a2a_failed", buildEventData(m, direction, status, error));
        } catch (Exception e) {
            log.debug("[A2A-SSE] a2a_failed 发射失败(非致命): messageId={}, err={}", m.getMessageId(), e.getMessage());
        }
    }

    /** 组装事件 data（字段与 ChatBusEvents.contract.json 对齐）。 */
    private Map<String, Object> buildEventData(A2AMessage m, String direction, String status, String error) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messageId", m.getMessageId());
        data.put("direction", direction);
        data.put("messageType", m.getMessageType() != null ? m.getMessageType().name() : null);
        data.put("fromAgentId", m.getFromAgentId());
        data.put("toAgentId", m.getToAgentId());
        data.put("targetNodeId", m.getTargetNodeId());
        data.put("sceneGroupId", m.getSceneGroupId());
        data.put("conversationId", m.getConversationId());
        data.put("status", status);
        // ★ 2026-11-07（SA 交互契约 v1）：把**身份校验结论**带进事件与用户面。
        //   前端据此渲染「未验证」（UNSIGNED），不再用 targetNodeId 非空去"猜"跨节点身份；
        //   OK/NOT_CONFIGURED 视为可信，不显示徽章。判定失败不阻断事件发射。
        try {
            A2aAgentIdentity.Verdict verdict = A2aAgentIdentity.accept(m);
            data.put("identityVerdict", verdict == null ? "UNKNOWN" : verdict.name());
        } catch (Throwable ignore) {
            // 身份判定失败不影响消息发射
        }
        if (error != null) {
            data.put("error", error);
        }
        return data;
    }

    /** 出站状态推进：落库 + a2a_message（UNDELIVERABLE/FAILED 追加 a2a_failed）。 */
    private void markSendStatus(A2AMessage m, String status, String error) {
        persistStatus(m.getMessageId(), DIR_SEND, status, error);
        emitMessage(m, DIR_SEND, status);
        if (STATUS_UNDELIVERABLE.equals(status) || STATUS_FAILED.equals(status)) {
            emitFailed(m, DIR_SEND, status, error);
        }
    }

    // ==================== ★★ 2026-10-01（R1-2）：受理回执（TASK_STATUS / ACCEPTED） ====================

    /**
     * 受理回执异步发送池。
     *
     * <p><b>为什么必须异步</b>：回执在 {@code dispatchMqttMessage}（MQTT 回调线程）里触发，
     * 而定向投递现在会同步等待 PUBACK；若在回调线程上同步等待，会拖慢同一连接后续消息的投递
     * （paho 回调线程长时间占用是典型反模式）。故回执一律投到本池异步发送。</p>
     */
    private final java.util.concurrent.ExecutorService ackExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "a2a-accept-ack");
                t.setDaemon(true);
                return t;
            });

    /** 受理回执开关（默认开）；关闭则完全退回"无回执"行为。 */
    private static boolean ackEnabled() {
        try {
            String v = System.getProperty("ooder.a2a.mqtt.ack-enabled", "");
            return v == null || v.trim().isEmpty() || Boolean.parseBoolean(v.trim());
        } catch (Exception e) {
            return true;
        }
    }

    /** 出站请求登记（仅"携带 requestId 的请求类消息"）；异常不影响主链。 */
    private void trackOutboundRequest(A2AMessage message) {
        try {
            if (message == null || !message.isRequest()) {
                return;
            }
            String requestId = message.getHeader("requestId");
            if (requestId == null || requestId.isEmpty()) {
                return;
            }
            pruneOutboundTrack();
            outboundByRequestId.put(requestId, message);
        } catch (Exception e) {
            log.debug("[A2A-ACK] 出站请求登记失败(非致命): {}", e.getMessage());
        }
    }

    /** 追踪表有界化：先按保留期清理；仍超上限则整体清空（只影响 ACCEPTED 状态推进，不影响投递）。 */
    private void pruneOutboundTrack() {
        if (outboundByRequestId.size() < OUTBOUND_TRACK_MAX) {
            return;
        }
        long now = System.currentTimeMillis();
        outboundByRequestId.entrySet().removeIf(
                e -> now - e.getValue().getTimestamp() >= OUTBOUND_TRACK_TTL_MS);
        if (outboundByRequestId.size() >= OUTBOUND_TRACK_MAX) {
            log.warn("[A2A-ACK] 出站请求追踪表达上限({})，整体清理（仅影响 ACCEPTED 可见性）", OUTBOUND_TRACK_MAX);
            outboundByRequestId.clear();
        }
    }

    /** 收到 TASK_STATUS：仅 state=ACCEPTED 时把对应出站行推进到 ACCEPTED（其余 state 不动出站状态集）。 */
    private void onTaskStatusReceipt(A2AMessage message) {
        try {
            String requestId = message.getHeader("requestId");
            if (requestId == null || requestId.isEmpty()) {
                return;
            }
            Object payload = message.getPayload();
            if (!(payload instanceof Map)) {
                return;
            }
            Object state = ((Map<?, ?>) payload).get("state");
            if (state == null || !"ACCEPTED".equalsIgnoreCase(String.valueOf(state))) {
                return;
            }
            // ★ 2026-11-07（G5）：记录投递凭据 —— sendRequest 的投递确认计时器据此放弃快速失败。
            //   有界：与出站追踪表同上限，超限整体清理（只影响判定精度，不影响投递）。
            if (acceptedRequestIds.size() >= OUTBOUND_TRACK_MAX) {
                acceptedRequestIds.clear();
            }
            acceptedRequestIds.add(requestId);
            A2AMessage origin = outboundByRequestId.get(requestId);
            if (origin == null) {
                log.debug("[A2A-ACK] 收到 ACCEPTED 但无出站追踪（已过期/已重启）: requestId={}", requestId);
                return;
            }
            markSendStatus(origin, STATUS_ACCEPTED, null);
            log.info("[A2A-ACK] 出站请求已受理: requestId={}, messageId={}, to={}",
                    requestId, origin.getMessageId(), origin.getToAgentId());
        } catch (Exception e) {
            log.debug("[A2A-ACK] ACCEPTED 回执处理失败(非致命): {}", e.getMessage());
        }
    }

    /**
     * 执行端受理回执：对 TASK_REQUEST 异步回 {@code TASK_STATUS(state=ACCEPTED)}。
     *
     * <p>缺失 requestId / 开关关闭 / 无 broker 时静默跳过（本地 A2A 无需回执，请求方在同进程）。
     * 回执收件节点取请求方声明的 {@code replyNodeId}，缺失时按目录反查请求方 agentId 的 nodeId；
     * 仍无法解析则跳过（宁可无回执，也不误投）。</p>
     */
    private void sendAcceptAck(A2AMessage request) {
        try {
            if (!ackEnabled() || !A2AMessageType.TASK_REQUEST.equals(request.getMessageType())) {
                return;
            }
            String requestId = request.getHeader("requestId");
            if (requestId == null || requestId.isEmpty()) {
                return;
            }
            if (mqttTransport == null || !mqttConnected) {
                return; // 本地 A2A：请求方与本端同进程，无需跨节点回执
            }
            String replyNodeId = request.getHeader("replyNodeId");
            if (replyNodeId == null || replyNodeId.isEmpty()) {
                replyNodeId = nodeIdOfAgent(request.getFromAgentId());
            }
            if (replyNodeId == null || replyNodeId.isEmpty()) {
                log.debug("[A2A-ACK] 无法解析请求方节点，跳过受理回执: requestId={}, from={}",
                        requestId, request.getFromAgentId());
                return;
            }
            if (localNodeId != null && localNodeId.equals(replyNodeId)) {
                return; // 请求方即本节点（不应发生：本节点消息已被自环过滤），保险跳过
            }
            final String targetNode = replyNodeId;
            ackExecutor.execute(() -> {
                try {
                    Map<String, Object> p = new LinkedHashMap<>();
                    p.put("state", "ACCEPTED");
                    p.put("taskId", requestId);
                    p.put("acceptedAt", System.currentTimeMillis());
                    A2AMessage ack = A2AMessage.builder()
                            .from(request.getToAgentId())
                            .to(request.getFromAgentId())
                            .type(A2AMessageType.TASK_STATUS)
                            .header("requestId", requestId)
                            .payload(p)
                            .build();
                    ack.setTargetNodeId(targetNode);
                    ack.setConversationId(request.getConversationId());
                    ack.setSceneGroupId(request.getSceneGroupId());
                    sendMessage(ack);
                } catch (Exception e) {
                    log.warn("[A2A-ACK] 受理回执发送失败(非致命，不影响任务执行): requestId={}, err={}",
                            requestId, e.toString());
                }
            });
        } catch (Exception e) {
            log.debug("[A2A-ACK] 受理回执调度失败(非致命): {}", e.getMessage());
        }
    }

    /** 按目录反查执行体所在节点（解析不到返回 null）。 */
    private String nodeIdOfAgent(String agentId) {
        AgentDirectoryPort dir = agentDirectoryPort;
        if (dir == null || agentId == null || agentId.isEmpty()) {
            return null;
        }
        try {
            AgentDescriptor d = dir.find(agentId);
            if (d != null && d.getNodeId() != null && !d.getNodeId().isEmpty()) {
                return d.getNodeId();
            }
        } catch (Exception e) {
            log.debug("[A2A-ACK] 目录反查节点失败(非致命): agentId={}, err={}", agentId, e.getMessage());
        }
        return null;
    }

    /** 进程退出：停止回执发送池（发送中的回执允许跑完当前任务）。 */
    @jakarta.annotation.PreDestroy
    public void shutdownAckExecutor() {
        try {
            ackExecutor.shutdown();
        } catch (Exception ignore) {
            // 退出路径不抛
        }
    }

    @Override
    public String sendMessage(A2AMessage message) {
        if (message == null || message.getToAgentId() == null) {
            throw new IllegalArgumentException("Message and target agent are required");
        }

        // ★ 2026-10-18（本地派发身份缺失）：出站身份必须**在本地门阀判定之前**补齐。
        //   原实现只在 publishTargeted（远端出站）stamp；local-first 直接调 handler 时
        //   消息未带 x-ooder-domain/caller/subject ⇒ A2aAuthzGuard 判 SUBJECT_MISSING
        //   （实测：决策域→fin.bank-statement 本地委派被拒）。putIfAbsent 幂等，
        //   远端路径的 publishTargeted 再次 stamp 无副作用。
        A2aAuthzContext.stamp(message);

        String messageId = message.getMessageId();

        // ★ Step 4: 出站先落 SEND/SENT（初始态），后续按主链结果推进
        persist(message, DIR_SEND, STATUS_SENT, null);
        emitMessage(message, DIR_SEND, STATUS_SENT);
        // ★★ 2026-10-01（R1-2）：出站请求登记 requestId → 消息，供 TASK_STATUS/ACCEPTED 回执推进状态。
        trackOutboundRequest(message);

        // ★ P3(2026-09-13): 响应回填本地闭环 —— 本节点发出的 TASK_RESPONSE 若携带 requestId 且命中
        //   pendingRequest，直接完成 future 并视为本地消费（此前仅在 MQTT 入站回环路径回填：
        //   MQTT 未启用或响应被本地 handler 消费时，sendRequest 的 future 永不完成 → 请求-响应假超时）。
        //   pendingRequests.remove 幂等，MQTT 回环重复回填安全。
        if (A2AMessageType.TASK_RESPONSE.equals(message.getMessageType())
                && message.getHeader("requestId") != null) {
            if (completePendingResponse(message)) {
                markSendStatus(message, STATUS_LOCAL_CONSUMED, null);
                messageCounter.incrementAndGet();
                return messageId;
            }
        }

        try {
            // ★ 2026-10-10（A2A 审计任务 T12）：分发策略显式化 —— 默认 local-first=true 时行为与改前完全一致。
            //   local-first=false 且目录/显式 targetNodeId 解析出"非本节点"目标时，优先定向投递远端，
            //   跳过本地 handler 短路（不再因本机同名执行体而本地消费）。
            boolean localFirst = isLocalFirstDispatch();
            String resolvedTargetNode = null;
            boolean preferRemote = false;
            // ★ 2026-10-19（执行体单持能）：显式 targetNodeId 指向"非本节点"时**强制远端优先**，
            //   即使 localFirst=true 也不在本节点直接消费 —— 否则 8014/8104 都注册同名执行体时
            //   会双跑（多实例/多 HUMAN 门）。调用方（并行协调器）按名册 nodeId 定向派发。
            String explicitTarget = message.getTargetNodeId();
            if (explicitTarget != null && !explicitTarget.isEmpty()
                    && (localNodeId == null || localNodeId.isEmpty() || !localNodeId.equals(explicitTarget))) {
                resolvedTargetNode = explicitTarget;
                preferRemote = true;
            }
            if (!localFirst && !preferRemote) {
                try {
                    resolvedTargetNode = resolveTargetNodeId(message);
                    preferRemote = resolvedTargetNode != null && !resolvedTargetNode.isEmpty()
                            && (localNodeId == null || localNodeId.isEmpty()
                                || !localNodeId.equals(resolvedTargetNode));
                } catch (Exception dex) {
                    log.warn("[A2A-Dispatch] 解析目标节点失败(非致命,回落本地优先): agent={}, err={}",
                            message.getToAgentId(), dex.getMessage());
                    preferRemote = false;
                }
            }

            A2AMessageHandler handler = resolveOrRegisterHandler(message.getToAgentId());
            boolean handledLocally = false;
            if (handler != null && !preferRemote) {
                // ★ 2026-10-17（域权限 P3）：**本地派发**同样过门阀。
                //   local-first 会在本进程直接调 handler、不经 MQTT 入站；只拦入站等于本地调用可绕过。
                //   仅在 handler 确实能消费时判定；远端投递由接收方按自己的域声明判定（避免调用方误拒）。
                boolean canHandle = handler.canHandle(message);
                if (canHandle) {
                    A2aAuthzGuard.Result authz = a2aAuthzGuard != null
                            ? a2aAuthzGuard.check(message) : A2aAuthzGuard.Result.allow();
                    if (!authz.allowed()) {
                        log.warn("[A2A-AUTHZ] 本地派发被拒: to={}, type={}, messageId={}, code={}, reason={}",
                                message.getToAgentId(), message.getMessageType(), messageId,
                                authz.code(), authz.reason());
                        markSendStatus(message, STATUS_FAILED, "AUTHZ_" + authz.code() + ": " + authz.reason());
                        completePendingAuthzDenied(message, authz);
                        messageCounter.incrementAndGet();
                        return messageId;
                    }
                    A2aAuthzContext.set(A2aAuthzContext.from(message));
                    try {
                        handler.handle(message);
                        handledLocally = true;
                        log.debug("A2A message handled: messageId={}, to={}", messageId, message.getToAgentId());
                    } catch (Exception e) {
                        log.error("Handler error: agentId={}, error={}", message.getToAgentId(), e.getMessage());
                    } finally {
                        A2aAuthzContext.clear();
                    }
                }
            }

            // ★ 2026-09-12 缺陷修复（Step3 实测发现）：本地 handler 已直接消费时，**不再**交给 RouteAgent 分发。
            //   否则 RouteAgent → MessageRouter → RoutingTable 会命中同一个 handler，导致**单次派发被消费 2 次**
            //   （d22 探针实测 `[A2A-Local]` 计数 0→2），造成执行端重复执行。
            // ★ 2026-10-10（T12）：preferRemote 时同样跳过 RouteAgent（避免其又路由回本地 handler 形成短路）。
            if (!handledLocally && !preferRemote && routeAgent != null) {
                routeAgent.dispatch(message);
            }

            // ★ E4 A2A-MQTT：本地未消费 → 经集群总线定向投递到远端节点（避免回声，跨节点闭环）
            if (handledLocally) {
                // ★ 2026-10-10（T12）：决策可观测 —— 本地消费时打印开关值与依据。
                log.info("[A2A-Dispatch] 决策=本地消费 localFirst={} agent={} messageId={} targetNode={}",
                        localFirst, message.getToAgentId(), messageId, resolvedTargetNode);
                markSendStatus(message, STATUS_LOCAL_CONSUMED, null);
            } else {
                // ★ 2026-10-10（T12）：决策可观测 —— 定向投递时打印开关值、preferRemote 与目标节点。
                log.info("[A2A-Dispatch] 决策=定向投递 localFirst={} preferRemote={} agent={} messageId={} targetNode={}",
                        localFirst, preferRemote, message.getToAgentId(), messageId, resolvedTargetNode);
                PublishOutcome outcome = publishTargeted(message);
                if (outcome.published) {
                    markSendStatus(message, STATUS_PUBLISHED, null);
                } else {
                    // ★ Step 4: 本地无消费者 + 定向投递失败 = 无法投递（失败原因写进 error，供面板/探针可见）
                    // ★ P1-9：原因补上"如何开启跨主机"，并把计数/最近原因暴露到 transportStatus。
                    String reason = enrichUndeliverableReason(outcome.reason);
                    undeliverableCount.incrementAndGet();
                    lastUndeliverableReason = reason;
                    lastUndeliverableAt = java.time.Instant.now().toString();
                    markSendStatus(message, STATUS_UNDELIVERABLE, reason);
                    // ★ 2026-10-13（不可投递 fail-fast）：此判定在 sendMessage 内**同步可早知**，
                    //   若该消息由 sendRequest 发起，则据这一终态信号立即完成其 pending future，
                    //   不再让调用方空等到 request.getTimeout()（A 层派发曾因此白等 120s）。
                    completePendingUndeliverable(message, reason);
                }
            }
        } catch (RuntimeException e) {
            markSendStatus(message, STATUS_FAILED, e.toString());
            throw e;
        }

        messageCounter.incrementAndGet();

        return messageId;
    }

    @Override
    public CompletableFuture<A2AResponse> sendRequest(A2ARequest request) {
        if (request == null || request.getToAgentId() == null) {
            return CompletableFuture.completedFuture(A2AResponse.failure(null, null, "INVALID_REQUEST", "Request is null or target is null"));
        }

        A2AMessage a2aMessage = request.toA2AMessage();
        
        CompletableFuture<A2AResponse> future = new CompletableFuture<>();
        pendingRequests.put(request.getRequestId(), future);
        
        try {
            sendMessage(a2aMessage);

            // ★ 2026-11-07（G5 投递确认快速失败）：对端进程不存在时（如远端节点已停），
            //   MQTT 组播/定向都会"发布成功"，但没有任何消费者回执 ⇒ 只能空等到请求超时。
            //   这里以执行端本就会回的 TASK_STATUS(ACCEPTED) 作为投递凭据：
            //   deliveryTimeout 内没收到凭据也没收到响应 ⇒ 判定 UNDELIVERABLE，立即失败。
            if (request.getDeliveryTimeout() > 0) {
                final String rid = request.getRequestId();
                final long deliveryMs = request.getDeliveryTimeout();
                CompletableFuture.delayedExecutor(deliveryMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                        .execute(() -> {
                            if (acceptedRequestIds.remove(rid)) {
                                return; // 已被受理：继续等 TASK_RESPONSE（长任务不受影响）
                            }
                            CompletableFuture<A2AResponse> pending = pendingRequests.remove(rid);
                            if (pending != null && !pending.isDone()) {
                                log.warn("[A2A-DELIVERY] 投递未获受理回执，快速失败: requestId={}, to={}, wait={}ms",
                                        rid, request.getToAgentId(), deliveryMs);
                                pending.complete(A2AResponse.failure(
                                        rid,
                                        request.getFromAgentId(),
                                        STATUS_UNDELIVERABLE,
                                        "投递未获受理回执(" + deliveryMs + "ms)"));
                            }
                        });
            }

            if (request.getTimeout() > 0) {
                CompletableFuture.delayedExecutor(request.getTimeout(), java.util.concurrent.TimeUnit.MILLISECONDS)
                        .execute(() -> {
                            CompletableFuture<A2AResponse> pending = pendingRequests.remove(request.getRequestId());
                            // ★ 2026-11-07（G5）：请求已到终态，清理投递确认标记。
                            acceptedRequestIds.remove(request.getRequestId());
                            if (pending != null && !pending.isDone()) {
                                pending.complete(A2AResponse.failure(
                                        request.getRequestId(),
                                        request.getFromAgentId(),
                                        "TIMEOUT",
                                        "Request timeout"
                                ));
                            }
                        });
            }
        } catch (Exception e) {
            pendingRequests.remove(request.getRequestId());
            future.complete(A2AResponse.failure(
                    request.getRequestId(),
                    request.getFromAgentId(),
                    "ERROR",
                    e.getMessage()
            ));
        }
        
        return future;
    }

    @Override
    public void registerHandler(String agentId, A2AMessageHandler handler) {
        if (agentId == null || agentId.isEmpty() || handler == null) {
            return;
        }

        handlers.put(agentId, handler);

        if (routeAgent != null) {
            // ★ 2026-09-12: 路由登记失败**不得**影响 handler 注册，更不得让启动引导失败
            //   （此前 RoutingTable 对 sceneGroupId=null 抛 NPE，被上层吞掉后表现为静默注册失败）。
            try {
                routeAgent.registerAgent(agentId, null, handler);
            } catch (Exception e) {
                log.warn("[A2A] 路由登记失败（handler 已注册，非致命）: agentId={}, err={}", agentId, e.getMessage());
            }
        }

        log.info("A2A handler registered: agentId={}", agentId);
    }

    @Override
    public void unregisterHandler(String agentId) {
        if (agentId == null) {
            return;
        }
        
        handlers.remove(agentId);
        
        if (routeAgent != null) {
            routeAgent.unregisterAgent(agentId);
        }
        
        log.info("A2A handler unregistered: agentId={}", agentId);
    }

    @Override
    public A2AConversation createConversation(String sceneGroupId, List<String> agentIds) {
        String conversationId = "conv_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        
        A2AConversation conversation = new A2AConversation(conversationId, sceneGroupId);
        if (agentIds != null) {
            agentIds.forEach(conversation::addParticipant);
        }
        
        conversations.put(conversationId, conversation);
        
        log.info("A2A conversation created: conversationId={}, sceneGroupId={}, participants={}", 
                conversationId, sceneGroupId, agentIds);
        
        return conversation;
    }

    @Override
    public A2AConversation getConversation(String conversationId) {
        if (conversationId == null) {
            return null;
        }
        return conversations.get(conversationId);
    }

    @Override
    public void addToConversation(String conversationId, String agentId) {
        A2AConversation conversation = getConversation(conversationId);
        if (conversation != null) {
            conversation.addParticipant(agentId);
            log.debug("Agent added to conversation: conversationId={}, agentId={}", conversationId, agentId);
        }
    }

    @Override
    public void removeFromConversation(String conversationId, String agentId) {
        A2AConversation conversation = getConversation(conversationId);
        if (conversation != null) {
            conversation.removeParticipant(agentId);
            log.debug("Agent removed from conversation: conversationId={}, agentId={}", conversationId, agentId);
        }
    }

    @Override
    public void sendToConversation(String conversationId, A2AMessage message) {
        A2AConversation conversation = getConversation(conversationId);
        if (conversation == null) {
            log.warn("Conversation not found: {}", conversationId);
            return;
        }
        
        message.setConversationId(conversationId);
        
        conversation.addMessage(message);
        
        for (String participantId : conversation.getParticipantIds()) {
            if (!participantId.equals(message.getFromAgentId())) {
                A2AMessage copy = copyMessage(message, participantId);
                sendMessage(copy);
            }
        }
        
        log.debug("Message sent to conversation: conversationId={}, participants={}", 
                conversationId, conversation.getParticipantIds().size());
    }

    private A2AMessage copyMessage(A2AMessage original, String newToAgentId) {
        return A2AMessage.builder()
                .messageId(UUID.randomUUID().toString().replace("-", ""))
                .conversationId(original.getConversationId())
                .sceneGroupId(original.getSceneGroupId())
                .from(original.getFromAgentId())
                .to(newToAgentId)
                .type(original.getMessageType())
                .payload(original.getPayload())
                .priority(original.getPriority())
                .build();
    }

    @Override
    public List<A2AMessage> getConversationHistory(String conversationId) {
        A2AConversation conversation = getConversation(conversationId);
        return conversation != null ? conversation.getHistory() : new ArrayList<>();
    }

    @Override
    public void addRoutingRule(A2ARoutingRule rule) {
        if (routeAgent != null) {
            routeAgent.addRoutingRule(rule);
        }
    }

    @Override
    public void removeRoutingRule(String ruleId) {
        if (routeAgent != null) {
            routeAgent.removeRoutingRule(ruleId);
        }
    }

    @Override
    public List<A2ARoutingRule> getRoutingRules() {
        return routeAgent != null ? routeAgent.getRoutingRules() : new ArrayList<>();
    }

    @Override
    public String route(A2AMessage message) {
        return routeAgent != null ? routeAgent.route(message) : null;
    }

    @Override
    public void broadcast(String sceneGroupId, A2AMessage message) {
        if (routeAgent != null) {
            routeAgent.broadcast(sceneGroupId, message);
        }
        // ★ E4 A2A-MQTT：场景组组播到集群其它节点
        if (message != null) {
            message.setSceneGroupId(sceneGroupId);
            publishGroup(message);
        }
    }

    /** ★ C′(2026-09-11): 同 {@link #broadcast}，但返回发布结果，供 L4 编排层复用 L2 传输。 */
    @Override
    public boolean broadcastAndReport(String sceneGroupId, A2AMessage message) {
        if (message == null) {
            return false;
        }
        if (routeAgent != null) {
            routeAgent.broadcast(sceneGroupId, message);
        }
        message.setSceneGroupId(sceneGroupId);
        return publishGroup(message);
    }

    @Override
    public List<String> getActiveConversations(String sceneGroupId) {
        return conversations.values().stream()
                .filter(c -> c.isActive())
                .filter(c -> sceneGroupId == null || sceneGroupId.equals(c.getSceneGroupId()))
                .map(A2AConversation::getConversationId)
                .collect(Collectors.toList());
    }

    @Override
    public void endConversation(String conversationId) {
        A2AConversation conversation = getConversation(conversationId);
        if (conversation != null) {
            conversation.end();
            log.info("Conversation ended: conversationId={}", conversationId);
        }
    }

    @Override
    public A2AStats getStats() {
        A2AStats stats = new A2AStats();
        stats.setTotalMessages(messageCounter.get());
        stats.setActiveConversations((int) conversations.values().stream().filter(A2AConversation::isActive).count());
        stats.setRegisteredAgents(handlers.size());
        stats.setRoutingRules(getRoutingRules().size());
        return stats;
    }

    public void registerMCPAgent(String agentId) {
        MCPAgent mcpAgent = new MCPAgent(agentId);
        mcpAgents.put(agentId, mcpAgent);
        registerHandler(agentId, mcpAgent);
        log.info("MCP Agent registered: agentId={}", agentId);
    }

    public MCPAgent getMCPAgent(String agentId) {
        return mcpAgents.get(agentId);
    }

    /**
     * ★ 2026-09-11 A2A 跨层重构：目录端口 setter（供非 Spring 装配方按需注入）。
     */
    @Autowired(required = false)
    public void setAgentDirectoryPort(AgentDirectoryPort agentDirectoryPort) {
        this.agentDirectoryPort = agentDirectoryPort;
        initHandlersFromAgentManager();
    }

    /**
     * ★★ 2026-10-01（R1-1 入站幂等）：入站去重端口 setter（可选注入，SPI 倒置）。
     *
     * <p>宿主侧实现见 ooder-pro 的 {@code A2aInboundDedupAdapter}（适配落盘台账
     * {@code A2aInboundLedger}）。缺失时协议栈退化为"无去重"，主链不受影响。</p>
     */
    @Autowired(required = false)
    public void setInboundDedupPort(A2aInboundDedupPort inboundDedupPort) {
        this.inboundDedupPort = inboundDedupPort;
        log.info("[A2A-MQTT] 入站去重端口已装配: {}", inboundDedupPort != null ? inboundDedupPort.getClass().getSimpleName() : "无(降级无去重)");
    }
}
