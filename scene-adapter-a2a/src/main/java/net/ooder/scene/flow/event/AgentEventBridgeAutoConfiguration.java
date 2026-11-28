package net.ooder.scene.flow.event;

import net.ooder.a2a.A2AProtocolService;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * ★ P0-G5(2026-09-19)：{@link AgentEventBridge} 的装配。
 *
 * <p><b>为什么需要本类</b>：{@code AgentEventBridge} 自身既无 {@code @Component}，
 * 全仓也没有任何 {@code @Bean}/{@code new} 创建点 —— 消费方（{@code ActivityDispatcher} /
 * {@code ResumeService} / {@code RoutingService} / {@code SseEventEmitter} / {@code SkillFlowEngine}）
 * 全部以 {@code @Autowired(required = false)} 注入，因此**字段恒为 null**：
 * AGENT_EVENT 活动能注册订阅、但事件到达后无人匹配，流程永不 resume（A2A↔流程断链）。
 * 本类把"有 A2A + 有流程引擎"的宿主接上这一环。</p>
 *
 * <p><b>条件装配（防启动回归）</b>：{@code A2AProtocolService} 是可选的（见
 * {@code A2AAutoConfiguration} 用 {@code ObjectProvider} 的既有口径），而
 * {@code SkillFlowEngine}/{@code UnifiedVFSManager} 由组件扫描提供。三者齐备才建实例，
 * 缺任一（如未扫描 {@code net.ooder.scene} 的服务）时本配置不生效，**不影响启动**。</p>
 */
@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(name = "net.ooder.a2a.config.A2AAutoConfiguration")
@ConditionalOnBean({A2AProtocolService.class, SkillFlowEngine.class, UnifiedVFSManager.class})
public class AgentEventBridgeAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(AgentEventBridgeAutoConfiguration.class);

    /**
     * A2A ↔ 流程引擎事件桥。
     *
     * <p>使用带 {@link UnifiedVFSManager} 的构造：{@code AgentFactStore} 落到 VFS（事实留存可跨进程读）。</p>
     */
    @Bean
    @ConditionalOnMissingBean(AgentEventBridge.class)
    public AgentEventBridge agentEventBridge(A2AProtocolService a2aService,
                                             SkillFlowEngine flowEngine,
                                             UnifiedVFSManager vfsManager) {
        log.info("[A2A] 装配 AgentEventBridge（A2A 事件 ↔ 流程引擎 resume 桥）");
        return new AgentEventBridge(a2aService, flowEngine, vfsManager);
    }
}
