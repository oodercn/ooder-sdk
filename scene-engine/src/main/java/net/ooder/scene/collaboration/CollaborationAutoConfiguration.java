package net.ooder.scene.collaboration;

import net.ooder.scene.collaboration.spi.AgentDispatcher;
import net.ooder.scene.collaboration.spi.CollaborationTodoService;
import net.ooder.scene.collaboration.spi.LlmInvoker;
import net.ooder.scene.collaboration.spi.RemoteMachineDispatcher;
import net.ooder.scene.todo.TodoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 协同服务自动配置 — 将 UnifiedCollaborationService 注册为 Spring Bean 并注入 4 个 SPI
 *
 * <p>4 个 SPI 已有 @Primary 真实实现（A2ABasedAgentDispatcher / UnifiedLlmInvoker /
 * A2ABasedRemoteMachineDispatcher / CollaborationTodoServiceImpl），
 * Spring 会优先注入这些实现；若 agent-sdk 未启用，则回退到 NoOp 空桩。</p>
 *
 * @author SE Team
 * @version 1.1.0
 * @since 多机多人协同方案 v1.1（不留技术债版本）
 */
@Configuration
public class CollaborationAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CollaborationAutoConfiguration.class);

    @Bean
    public UnifiedCollaborationService unifiedCollaborationService(
            TodoService todoService,
            @Autowired(required = false) AgentDispatcher agentDispatcher,
            @Autowired(required = false) LlmInvoker llmInvoker,
            @Autowired(required = false) RemoteMachineDispatcher remoteMachineDispatcher,
            @Autowired(required = false) CollaborationTodoService collaborationTodoService) {

        UnifiedCollaborationService service = new UnifiedCollaborationService(todoService);

        // 注入 4 个 SPI（@Primary 优先，NoOp 兜底）
        service.setAgentDispatcher(agentDispatcher);
        service.setLlmInvoker(llmInvoker);
        service.setRemoteMachineDispatcher(remoteMachineDispatcher);
        service.setCollaborationTodoService(collaborationTodoService);

        log.info("[CollaborationAutoConfiguration] UnifiedCollaborationService configured: " +
                "agentDispatcher={}, llmInvoker={}, remoteMachineDispatcher={}, collaborationTodoService={}",
            agentDispatcher != null ? agentDispatcher.getClass().getSimpleName() : "null",
            llmInvoker != null ? llmInvoker.getClass().getSimpleName() : "null",
            remoteMachineDispatcher != null ? remoteMachineDispatcher.getClass().getSimpleName() : "null",
            collaborationTodoService != null ? collaborationTodoService.getClass().getSimpleName() : "null");

        return service;
    }
}
