package net.ooder.a2a.config;

import net.ooder.a2a.A2AMessageRouter;
import net.ooder.a2a.A2AMessageRouterImpl;
import net.ooder.a2a.A2AProtocolService;
import net.ooder.a2a.A2aAuthzGuard;
import net.ooder.a2a.A2aResponseMasker;
import net.ooder.a2a.coordinator.CoordinatorAgent;
import net.ooder.a2a.coordinator.CoordinatorAgentConfig;
import net.ooder.a2a.rule.A2ARuleRegistry;
import net.ooder.a2a.spi.AgentDescriptor;
import net.ooder.a2a.spi.AgentDirectoryPort;
import net.ooder.domain.spi.authz.AgentDomainPort;
import net.ooder.domain.spi.authz.AuthzPort;
import net.ooder.domain.spi.authz.FieldMaskPort;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * ★ L2 协议层自动装配（2026-09-11 A2A 跨层重构）。
 *
 * <p>职责（B′ 执行端落地）：</p>
 * <ol>
 *   <li>声明 {@link A2AMessageRouter}（能力/角色路由）；</li>
 *   <li>声明 {@link CoordinatorAgent}（{@value #COORDINATOR_AGENT_ID}），并在启动时
 *       经 {@link A2AProtocolService#registerHandler} 注册为 <b>TASK_REQUEST 消费者</b>
 *       —— 修复此前"TASK_REQUEST 无人消费"的执行端空洞；</li>
 *   <li>启动时用 {@link AgentDirectoryPort}（可选注入）填充 MessageRouter 的
 *       capability/role 索引，使 CAPABILITY/ROLE 路由可命中。</li>
 * </ol>
 *
 * <p>所有外部依赖（协议服务、目录端口）均为 <b>可选</b>：缺失时仅告警降级，不阻断启动。</p>
 */
@Configuration
public class A2AAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(A2AAutoConfiguration.class);

    /** 协调者执行体 ID（TASK_REQUEST 消费者的稳定标识）。 */
    public static final String COORDINATOR_AGENT_ID = "a2a-coordinator";

    @Bean
    @ConditionalOnMissingBean(A2AMessageRouter.class)
    public A2AMessageRouter a2aMessageRouter() {
        log.info("[A2A] 装配 A2AMessageRouter (A2AMessageRouterImpl)");
        return new A2AMessageRouterImpl();
    }

    /**
     * ★ 2026-09-12（A2A 落地 Step 3）：埋线规则登记簿。
     *
     * <p>{@link A2ARuleRegistry} 自身已带 {@code @Component}（走组件扫描时由 {@code @PostConstruct}
     * 加载 classpath 规则）；本 {@code @Bean} 作为**非扫描场景的兜底装配**，并用
     * {@code @ConditionalOnMissingBean} 避免与之重复建实例。</p>
     */
    @Bean
    @ConditionalOnMissingBean(A2ARuleRegistry.class)
    public A2ARuleRegistry a2aRuleRegistry() {
        A2ARuleRegistry registry = new A2ARuleRegistry();
        // 启动时可选加载 classpath 资源（读不到只 WARN，不阻断）
        registry.loadBuryRulesFromClasspath(A2ARuleRegistry.DEFAULT_RESOURCE);
        log.info("[A2A] 装配 A2ARuleRegistry（bean 方式），规则数={}", registry.size());
        return registry;
    }

    /**
     * ★ 2026-10-17（域权限 P3）：A2A 入站域门阀。
     *
     * <p>PDP/目标域解析均为**可选**注入：缺失时降级放行（仅身份验证生效），
     * 不阻断协议层启动（与 A2A 现有"依赖可选"口径一致）。</p>
     */
    @Bean
    @ConditionalOnMissingBean
    public A2aAuthzGuard a2aAuthzGuard(ObjectProvider<AuthzPort> authzPort,
                                       ObjectProvider<AgentDomainPort> agentDomainPort,
                                       ObjectProvider<net.ooder.a2a.spi.A2aAuthzAuditPort> auditPort,
                                       @Value("${ooder.tenant.id:}") String localTenant,
                                       @Value("${ooder.a2a.tenant-strict:false}") boolean tenantStrict) {
        return new A2aAuthzGuard(authzPort.getIfAvailable(), agentDomainPort.getIfAvailable(),
                auditPort.getIfAvailable(), localTenant, tenantStrict);
    }

    /**
     * ★ 2026-10-17（域权限 P5）：A2A 响应字段脱敏（数据出口 PEP）。
     *
     * <p>PDP / 目标域解析 / 脱敏执行器任一缺失 ⇒ 降级跳过（只保留身份验证）。</p>
     */
    @Bean
    @ConditionalOnMissingBean
    public A2aResponseMasker a2aResponseMasker(ObjectProvider<AuthzPort> authzPort,
                                               ObjectProvider<AgentDomainPort> agentDomainPort,
                                               ObjectProvider<FieldMaskPort> fieldMaskPort) {
        return new A2aResponseMasker(authzPort.getIfAvailable(),
                agentDomainPort.getIfAvailable(), fieldMaskPort.getIfAvailable());
    }

    @Bean
    public CoordinatorAgent a2aCoordinatorAgent(A2AMessageRouter a2aMessageRouter) {
        CoordinatorAgentConfig config = new CoordinatorAgentConfig();
        config.setCoordinationStrategy("SEQUENTIAL");
        CoordinatorAgent agent = new CoordinatorAgent(COORDINATOR_AGENT_ID, config);
        agent.setMessageRouter(a2aMessageRouter);
        log.info("[A2A] 装配 CoordinatorAgent: agentId={}, strategy={}",
                COORDINATOR_AGENT_ID, config.getCoordinationStrategy());
        return agent;
    }

    /**
     * 启动引导：注册协调者消费 TASK_REQUEST；用目录端口填充路由索引。
     *
     * <p>改为启动期执行（而非 @Bean 方法体内）是为了避免与 A2AProtocolService 的
     * 装配次序耦合；缺失任一协作者时只告警，不影响上下文启动。</p>
     */
    @Bean
    public ApplicationRunner a2aBootstrap(A2AMessageRouter a2aMessageRouter,
                                          CoordinatorAgent a2aCoordinatorAgent,
                                          ObjectProvider<A2AProtocolService> protocolServiceProvider,
                                          ObjectProvider<AgentDirectoryPort> directoryPortProvider) {
        return args -> {
            A2AProtocolService protocolService = protocolServiceProvider.getIfAvailable();
            if (protocolService != null) {
                // ★ 2026-09-12: 启动引导**绝不能让应用起不来** —— 任一步骤异常都降级为 WARN。
                //   （实测教训：registerHandler 内 RoutingTable 对 sceneGroupId=null 抛 NPE，
                //    未捕获 → Failed to execute ApplicationRunner → 应用启动失败）
                try {
                    protocolService.registerHandler(COORDINATOR_AGENT_ID, a2aCoordinatorAgent);
                    log.info("[A2A] CoordinatorAgent 已注册为 TASK_REQUEST 消费者: agentId={}", COORDINATOR_AGENT_ID);
                } catch (Exception e) {
                    log.warn("[A2A] CoordinatorAgent 注册失败（非致命，TASK_REQUEST 暂无消费者）: {}", e.toString(), e);
                }
            } else {
                log.warn("[A2A] A2AProtocolService 缺失，CoordinatorAgent 未注册（TASK_REQUEST 暂无消费者）");
            }

            AgentDirectoryPort directoryPort = directoryPortProvider.getIfAvailable();
            if (directoryPort == null) {
                log.warn("[A2A] AgentDirectoryPort 缺失，路由 capability/role 索引为空（CAPABILITY/ROLE 路由降级）");
                return;
            }
            try {
                List<AgentDescriptor> agents = directoryPort.listAgents();
                if (agents == null || agents.isEmpty()) {
                    log.warn("[A2A] 目录为空，路由索引未填充");
                    return;
                }
                int indexed = 0;
                for (AgentDescriptor descriptor : agents) {
                    if (descriptor == null || descriptor.getAgentId() == null || descriptor.getAgentId().isEmpty()) {
                        continue;
                    }
                    a2aMessageRouter.registerAgent(descriptor);
                    indexed++;
                }
                log.info("[A2A] 已用目录填充路由索引: agents={}", indexed);
            } catch (Exception e) {
                log.warn("[A2A] 路由索引填充失败（非致命）: {}", e.getMessage());
            }
        };
    }

    /**
     * ★ 2026-09-12（loop 第 3 轮）：{@code ApplicationReadyEvent} 阶段**再刷一次**执行端与路由索引。
     *
     * <p><b>为什么不能只在 Runner 里做</b>：宿主（studio）的执行体名册由
     * {@code A2aAgentRosterSeeder}（{@code @Order(0)} 的 ApplicationRunner）在启动期恢复；
     * 而目录驱动的批量注册若在 Bean 创建期或更早的 Runner 执行，目录必然为空
     * （实测日志 {@code [A2A] 目录为空，未注册任何执行端 handler}）。{@code ApplicationReadyEvent}
     * 发生在**所有 Runner 之后**，是唯一稳定可用的时机。</p>
     */
    @Bean
    public org.springframework.context.ApplicationListener<org.springframework.boot.context.event.ApplicationReadyEvent>
            a2aReadyRefresh(ObjectProvider<A2AProtocolService> protocolServiceProvider,
                            ObjectProvider<AgentDirectoryPort> directoryPortProvider,
                            A2AMessageRouter a2aMessageRouter) {
        return evt -> {
            A2AProtocolService ps = protocolServiceProvider.getIfAvailable();
            if (ps != null) {
                try {
                    int added = ps.refreshHandlersFromDirectory();
                    log.info("[A2A] ApplicationReady 按目录刷新执行端: 新增={}", added);
                } catch (Exception e) {
                    log.warn("[A2A] ApplicationReady 刷新执行端失败(非致命): {}", e.toString());
                }
            }
            AgentDirectoryPort dir = directoryPortProvider.getIfAvailable();
            if (dir == null) {
                log.warn("[A2A] ApplicationReady: 目录仍缺失，路由索引未填充");
                return;
            }
            try {
                List<AgentDescriptor> agents = dir.listAgents();
                if (agents == null || agents.isEmpty()) {
                    log.warn("[A2A] ApplicationReady: 目录为空，路由索引未填充");
                    return;
                }
                int indexed = 0;
                for (AgentDescriptor d : agents) {
                    if (d == null || d.getAgentId() == null || d.getAgentId().isEmpty()) {
                        continue;
                    }
                    a2aMessageRouter.registerAgent(d);
                    indexed++;
                }
                log.info("[A2A] ApplicationReady: 已用目录填充路由索引: agents={}", indexed);
            } catch (Exception e) {
                log.warn("[A2A] ApplicationReady 填充路由索引失败(非致命): {}", e.toString());
            }
        };
    }
}
