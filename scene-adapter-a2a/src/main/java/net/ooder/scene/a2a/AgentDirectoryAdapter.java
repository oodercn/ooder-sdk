package net.ooder.scene.a2a;

import net.ooder.a2a.spi.AgentDescriptor;
import net.ooder.a2a.spi.AgentDirectoryPort;
import net.ooder.scene.agent.context.AgentContextManager;
import net.ooder.scene.agent.context.AgentProfile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ★ L2 执行体目录适配器（2026-09-11 A2A 跨层重构）—— scene 侧对
 * {@link AgentDirectoryPort} 的实现。
 *
 * <p>把 scene 的 {@link AgentContextManager}/{@link AgentProfile} 适配成协议层可识别的
 * {@link AgentDescriptor}，从而让 L2 协议层（{@code ooder-a2a}）无需依赖 scene 类型
 * 即可获得"有哪些执行体、谁在线、能力是什么"。</p>
 *
 * <p><b>容错铁律</b>：目录未装配或查询异常时，一律返回空集合 / {@code null} / {@code false}，
 * 不得抛异常拖垮协议栈。</p>
 */
@Component
public class AgentDirectoryAdapter implements AgentDirectoryPort {

    private static final Logger log = LoggerFactory.getLogger(AgentDirectoryAdapter.class);

    /**
     * ★ 2026-09-12 修复：改为 {@link ObjectProvider} **延迟解析**。
     *
     * <p>原构造器注入（{@code @Autowired(required=false) AgentContextManager}）在启动期解析为 {@code null}
     * —— {@code AgentContextManager} 由 {@code UnifiedInterfaceAutoConfiguration} 的 {@code @Bean} 提供，
     * 与组件扫描的构造时序不保证先于本适配器；一旦为 null，目录**永久为空**，
     * 导致 B′ 的"按执行体注册 TASK_REQUEST 消费者"与"路由 capability/role 索引填充"静默不发生。</p>
     */
    private final org.springframework.beans.factory.ObjectProvider<AgentContextManager> agentContextManagerProvider;

    @Autowired
    public AgentDirectoryAdapter(
            org.springframework.beans.factory.ObjectProvider<AgentContextManager> agentContextManagerProvider) {
        this.agentContextManagerProvider = agentContextManagerProvider;
        log.info("[AgentDirectoryAdapter] 初始化（ObjectProvider 延迟解析，避免构造时序导致目录恒空）");
    }

    /** 每次调用实时取（避免启动时序问题导致永久 null）。 */
    private AgentContextManager acm() {
        try {
            return agentContextManagerProvider != null ? agentContextManagerProvider.getIfAvailable() : null;
        } catch (Exception e) {
            log.debug("[AgentDirectoryAdapter] 获取 AgentContextManager 失败（视为无目录）: {}", e.getMessage());
            return null;
        }
    }

    @Override
    public List<AgentDescriptor> listAgents() {
        AgentContextManager acm = acm();
        if (acm == null) {
            return Collections.emptyList();
        }
        try {
            List<AgentProfile> profiles = acm.getAllAgents();
            if (profiles == null || profiles.isEmpty()) {
                return Collections.emptyList();
            }
            List<AgentDescriptor> descriptors = new ArrayList<>(profiles.size());
            for (AgentProfile profile : profiles) {
                AgentDescriptor descriptor = toDescriptor(profile);
                if (descriptor != null) {
                    descriptors.add(descriptor);
                }
            }
            return descriptors;
        } catch (Exception e) {
            log.warn("[AgentDirectoryAdapter] listAgents 失败（降级为空集合）: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public AgentDescriptor find(String agentId) {
        AgentContextManager acm = acm();
        if (acm == null || agentId == null || agentId.isEmpty()) {
            return null;
        }
        try {
            return toDescriptor(acm.getAgentProfile(agentId));
        } catch (Exception e) {
            log.warn("[AgentDirectoryAdapter] find 失败（降级为 null）: agentId={}, err={}", agentId, e.getMessage());
            return null;
        }
    }

    @Override
    public boolean isOnline(String agentId) {
        AgentContextManager acm = acm();
        if (acm == null || agentId == null || agentId.isEmpty()) {
            return false;
        }
        try {
            return acm.isAgentOnline(agentId);
        } catch (Exception e) {
            log.warn("[AgentDirectoryAdapter] isOnline 失败（降级为 false）: agentId={}, err={}", agentId, e.getMessage());
            return false;
        }
    }

    /** AgentProfile → AgentDescriptor（同义异构档案模型的唯一转换点）。 */
    private AgentDescriptor toDescriptor(AgentProfile profile) {
        if (profile == null || profile.getAgentId() == null) {
            return null;
        }
        AgentDescriptor descriptor = new AgentDescriptor();
        descriptor.setAgentId(profile.getAgentId());
        descriptor.setName(profile.getName());
        descriptor.setRole(profile.getRole());
        descriptor.setSceneGroupId(profile.getSceneGroupId());
        descriptor.setType(profile.getType() != null ? profile.getType().name() : null);
        descriptor.setOnline(profile.isOnline());
        if (profile.getCapabilities() != null && !profile.getCapabilities().isEmpty()) {
            descriptor.setCapabilities(new ArrayList<>(profile.getCapabilities().keySet()));
        }
        // ★ C′(2026-09-11): 执行体所在节点 —— 由 AgentProfile.metadata.nodeId 透传。
        //   留空即"节点未知"，协议栈此时会**跳过定向发布并 WARN**（不再静默丢到无人订阅的 topic）。
        if (profile.getMetadata() != null) {
            Object nodeId = profile.getMetadata().get("nodeId");
            if (nodeId != null && !String.valueOf(nodeId).isEmpty()) {
                descriptor.setNodeId(String.valueOf(nodeId));
            }
        }
        return descriptor;
    }
}
