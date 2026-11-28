package net.ooder.scene.a2a;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2AMessageHandler;
import net.ooder.a2a.A2AMessageType;
import net.ooder.a2a.A2AProtocolService;
import net.ooder.scene.agent.context.AgentContextManager;
import net.ooder.scene.agent.context.VirtualAgentConfig;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * ★ P0-G6b(2026-09-19)：执行体心跳**入库**（A2A {@code HEARTBEAT} → 名册）。
 *
 * <p><b>为什么需要</b>：名册侧的离线判定其实已具备 ——
 * {@code AgentProfile#isOnline()} 会在 {@code heartbeatTimeout > 0} 时按
 * {@code lastHeartbeatAt} 的时效判定，{@code AgentContextManager#heartbeat(agentId)}
 * 也会把 {@code OFFLINE} 拉回 {@code ONLINE}。缺的是**入口**：
 * {@code AgentContextManager#heartbeat} 全仓无生产者调用（manager 侧），
 * 于是任何远端执行体一旦注册就永久 {@code ONLINE}（"静态在线、无探活"）。
 * 本类把 A2A 心跳接进名册，形成"心跳到 → 续期/上线；心跳断 → 按时效判离线"。</p>
 *
 * <p><b>注册时机为什么用 {@code ApplicationReadyEvent}</b>（★ V7 联调修正，2026-09-19）：
 * 宿主（如 Studio 的 {@code StudioGossipConfig}）可能以 {@code @Bean new} 方式创建
 * {@code A2AProtocolService}，其创建时机不保证早于本组件的 {@code @PostConstruct} ——
 * 早期注册会因 {@code getIfAvailable()==null} 静默失败且不再重试。
 * {@code ApplicationReadyEvent} 发生在所有 Bean 与 Runner 之后，是本仓库既有的稳定注册时机
 * （同 {@code A2AAutoConfiguration#a2aReadyRefresh} 的口径）。</p>
 *
 * <p><b>容错铁律</b>（对齐 {@link AgentDirectoryAdapter} 的既有口径）：协议服务或名册缺失时
 * 只 WARN/跳过，不抛异常、不阻断启动。</p>
 *
 * <p><b>与 {@code AgentTaskA2aHandler} 的分工</b>：后者消费 {@code TASK_REQUEST}/{@code DATA_REQUEST}
 * 执行任务；本类只消费 {@code HEARTBEAT} 维护活性，不触碰任务语义。</p>
 */
@Component
public class A2AHeartbeatHandler implements A2AMessageHandler, ApplicationListener<ApplicationReadyEvent> {

    private static final Logger log = LoggerFactory.getLogger(A2AHeartbeatHandler.class);

    /** 稳定的处理器标识（避免用类名，便于运维在 {@code /api/agent/a2a/status} 中辨识）。 */
    public static final String HANDLER_ID = "scene-heartbeat-handler";

    /**
     * 延迟解析（对齐 {@code AgentDirectoryAdapter} 的实测教训）：构造期解析可能因装配次序拿到 null，
     * 导致注册静默不发生；故每次调用实时取。
     */
    private final ObjectProvider<AgentContextManager> agentContextManagerProvider;
    private final ObjectProvider<A2AProtocolService> a2aProtocolServiceProvider;

    /**
     * ★★ 2026-10-01（R2 目录联邦）：远端执行体**自动建册**开关（默认开启）。
     *
     * <p>开启后，收到来自<b>其它节点</b>的心跳且该执行体尚未在本地名册时，会自动建册
     * （带 metadata.nodeId = 来源节点），实现"远端 nodeId 自动发现"。
     * 关闭则退回旧行为（未注册执行体的心跳只 debug 忽略）。</p>
     */
    @Value("${ooder.a2a.roster.autoregister:true}")
    private boolean autoRegisterRoster;

    @Autowired
    public A2AHeartbeatHandler(ObjectProvider<AgentContextManager> agentContextManagerProvider,
                               ObjectProvider<A2AProtocolService> a2aProtocolServiceProvider) {
        this.agentContextManagerProvider = agentContextManagerProvider;
        this.a2aProtocolServiceProvider = a2aProtocolServiceProvider;
    }

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        register();
    }

    /** 注册到协议服务（所有 Bean 就绪后执行；缺失只 WARN，不阻断启动）。 */
    private void register() {
        A2AProtocolService protocolService = a2aProtocolServiceProvider != null
                ? a2aProtocolServiceProvider.getIfAvailable() : null;
        if (protocolService == null) {
            log.warn("[A2A] A2AProtocolService 缺失，心跳处理器未注册（名册将保持静态在线）");
            return;
        }
        try {
            protocolService.registerHandler(HANDLER_ID, this);
            log.info("[A2A] 心跳处理器已注册: handlerId={}（HEARTBEAT → 名册续期/上线）", HANDLER_ID);
        } catch (Exception e) {
            log.warn("[A2A] 心跳处理器注册失败（非致命，名册保持静态在线）: {}", e.toString());
        }
    }

    @Override
    public String getHandlerId() {
        return HANDLER_ID;
    }

    @Override
    public boolean canHandle(A2AMessage message) {
        return message != null && A2AMessageType.HEARTBEAT.equals(message.getMessageType());
    }

    @Override
    public void handle(A2AMessage message) {
        if (message == null) {
            return;
        }
        String agentId = message.getFromAgentId();
        if (agentId == null || agentId.trim().isEmpty()) {
            log.debug("[A2A] 心跳缺少 fromAgentId，已忽略: messageId={}", message.getMessageId());
            return;
        }

        AgentContextManager manager = agentContextManagerProvider != null
                ? agentContextManagerProvider.getIfAvailable() : null;
        if (manager == null) {
            log.debug("[A2A] 名册不可用，心跳未入库: agentId={}", agentId);
            return;
        }

        // ★★ 2026-10-01（R2 目录联邦）：解析来源节点 —— 优先 header originNodeId，回落 payload nodeId。
        //   发送侧 AgentHeartbeatPublisher 两者都带，取其一即可定位"这个执行体属于哪个节点"。
        String originNodeId = asString(message.getHeader("originNodeId"));
        if (originNodeId == null) {
            originNodeId = asString(payloadMap(message).get("nodeId"));
        }
        // 自环保险：本节点自己的心跳不得触发自动建册（协议栈自环过滤已拦一层，此处再保险一层）。
        boolean selfOrigin = originNodeId != null && originNodeId.equals(localNodeId());

        try {
            if (manager.getAgentProfile(agentId) == null) {
                // 未注册执行体：仅在"开关开启 + 来源节点非空 + 非本节点"时自动建册；
                // 否则维持旧行为（只 debug 忽略，不建册）。
                if (!autoRegisterRoster || selfOrigin || originNodeId == null) {
                    log.debug("[A2A] 收到未注册执行体的心跳，已忽略: agentId={}, nodeId={}, autoRegister={}",
                            agentId, originNodeId, autoRegisterRoster);
                    return;
                }
                if (!autoRegisterRemote(manager, agentId, originNodeId, message)) {
                    // 建册失败：不推进心跳，直接返回（下一条心跳会重试建册）。
                    return;
                }
            }
            manager.heartbeat(agentId);
            // ★ R2：顺带发现该节点在 payload.ownedAgentIds 中声明的其它执行体
            //   —— 一次心跳即可发现该节点全部执行体。
            autoRegisterOwned(manager, message, originNodeId, selfOrigin);
            log.debug("[A2A] 心跳已入库: agentId={}", agentId);
        } catch (Exception e) {
            log.warn("[A2A] 心跳入库失败（非致命）: agentId={}, err={}", agentId, e.toString());
        }
    }

    /**
     * ★★ 2026-10-01（R2 目录联邦）：自动建册远端执行体。
     *
     * <p>用 {@link AgentContextManager#registerVirtualAgent(VirtualAgentConfig)} 建册，
     * 关键是把 {@code metadata.nodeId} 设为来源节点 —— {@code AgentDirectoryAdapter.toDescriptor}
     * 正是从该 metadata 读取节点，从而让 {@code listAgents()} 能读出带 nodeId 的 descriptor，
     * 完成目录联邦。</p>
     *
     * <p><b>容错</b>：建册失败只 WARN，不影响已注册执行体的心跳续期（调用方据此决定是否推进心跳）。</p>
     *
     * @return 是否建册成功
     */
    private boolean autoRegisterRemote(AgentContextManager manager, String agentId, String originNodeId, A2AMessage message) {
        try {
            Map<String, Object> payload = payloadMap(message);
            String role = asString(payload.get("role"));
            String domain = asString(payload.get("domain"));
            // ★ D7(2026-10-14)：透传心跳声明的展示名与能力清单。
            //   此前只取 role/domain，name 回落 agentId、capabilities 直接丢弃 ⇒
            //   GET /api/studio/a2a/agents 的远端执行体恒为 name=<agentId>、capabilities=[]，
            //   与 finance 域条目口径不一致（名册/寻址 UI 无法展示能力与中文名）。
            String name = asString(payload.get("name"));
            VirtualAgentConfig cfg = VirtualAgentConfig.builder()
                    .agentId(agentId)
                    .name(name != null ? name : agentId)
                    .role(role)
                    .sceneGroupId(domain)
                    .description("A2A 心跳自动发现（远端节点 " + originNodeId + "）")
                    .metadata("nodeId", originNodeId)
                    .build();
            Object caps = payload.get("capabilities");
            if (caps instanceof List) {
                List<String> cs = new ArrayList<>();
                for (Object c : (List<?>) caps) {
                    String s = asString(c);
                    if (s != null) {
                        cs.add(s);
                    }
                }
                if (!cs.isEmpty()) {
                    cfg.setCapabilities(cs);
                }
            }
            manager.registerVirtualAgent(cfg);
            log.info("[A2A] 心跳自动建册远端执行体: agentId={}, nodeId={}, role={}, caps={}",
                    agentId, originNodeId, role, cfg.getCapabilities() == null ? 0 : cfg.getCapabilities().size());
            return true;
        } catch (Exception e) {
            log.warn("[A2A] 远端执行体自动建册失败（非致命，不影响已有执行体心跳）: agentId={}, nodeId={}, err={}",
                    agentId, originNodeId, e.toString());
            return false;
        }
    }

    /** 遍历 payload.ownedAgentIds，对尚未注册的 agentId 自动建册（失败逐个 WARN，不中断）。 */
    private void autoRegisterOwned(AgentContextManager manager, A2AMessage message, String originNodeId, boolean selfOrigin) {
        if (!autoRegisterRoster || selfOrigin || originNodeId == null) {
            return;
        }
        Object owned = payloadMap(message).get("ownedAgentIds");
        if (!(owned instanceof List)) {
            return;
        }
        for (Object o : (List<?>) owned) {
            String id = asString(o);
            if (id == null) {
                continue;
            }
            try {
                if (manager.getAgentProfile(id) == null) {
                    autoRegisterRemote(manager, id, originNodeId, message);
                }
            } catch (Exception e) {
                log.warn("[A2A] ownedAgentIds 自动建册失败（非致命）: agentId={}, err={}", id, e.toString());
            }
        }
    }

    /** 心跳 payload 视图（非 Map 时返回空 Map，避免空指针）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> payloadMap(A2AMessage message) {
        Object p = message.getPayload();
        if (p instanceof Map) {
            return (Map<String, Object>) p;
        }
        return Collections.emptyMap();
    }

    /** 空/空白字符串归一为 null。 */
    private static String asString(Object o) {
        if (o == null) {
            return null;
        }
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * 本节点 ID（尽力解析，与 {@code AgentRoster}/{@code A2AProtocolServiceImpl} 取参口径对齐）：
     * {@code ooder.a2a.node-id} → {@code ooder.event.mqtt.client-id} → {@code ooder.a2a.mqtt.client-id}。
     * 解析不到返回 null（此时不启用自环保险，仅依赖协议栈自环过滤）。
     */
    private static String localNodeId() {
        String v = System.getProperty("ooder.a2a.node-id");
        if (v == null || v.trim().isEmpty()) {
            v = System.getProperty("ooder.event.mqtt.client-id");
        }
        if (v == null || v.trim().isEmpty()) {
            v = System.getProperty("ooder.a2a.mqtt.client-id");
        }
        return (v == null || v.trim().isEmpty()) ? null : v.trim();
    }
}
