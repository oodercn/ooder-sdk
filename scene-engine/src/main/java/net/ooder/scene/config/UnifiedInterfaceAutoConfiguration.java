package net.ooder.scene.config;

import net.ooder.scene.agent.AgentMessageBus;
import net.ooder.scene.agent.context.AgentContextManager;
import net.ooder.scene.agent.context.AgentContextManagerImpl;
import net.ooder.scene.agent.persistence.MessagePersistence;
import net.ooder.scene.message.queue.MessageQueueService;
import net.ooder.scene.message.queue.MessageQueueServiceImpl;
import net.ooder.scene.session.unified.JsonSessionStorage;
import net.ooder.scene.session.unified.UnifiedSessionManager;
import net.ooder.scene.session.unified.UnifiedSessionManagerImpl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 统一接口自动配置
 *
 * <p>自动配置 SE SDK 统一接口的所有组件。</p>
 * <p>复用现有组件：AgentMessageBus、MessagePersistence</p>
 *
 * @author Ooder Team
 * @version 3.0.1
 * @since 3.0.1
 */
@Configuration
@EnableConfigurationProperties(UnifiedInterfaceProperties.class)
@ConditionalOnProperty(prefix = "scene.engine", name = "enabled", havingValue = "true", matchIfMissing = false)
public class UnifiedInterfaceAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(UnifiedInterfaceAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "scene.session", name = "enabled", havingValue = "true", matchIfMissing = true)
    public UnifiedSessionManager unifiedSessionManager(UnifiedInterfaceProperties properties) {
        log.info("Initializing UnifiedSessionManager");

        JsonSessionStorage storage = new JsonSessionStorage(properties.getSession().getStorageRoot());
        // ★ 会话存储归一：配置 scene.session.vfs-enabled=true 时，会话持久化走 CtVfsService 统一驱动（sessions 私有盘）
        if (properties.getSession().isVfsEnabled()) {
            storage.setVfsUserId(properties.getSession().getVfsUserId());
            storage.setVfsPreferred(true);
            log.info("[JsonSessionStorage] 会话存储已启用 VFS 优先 (userId={})", properties.getSession().getVfsUserId());
        }
        storage.init();
        
        UnifiedSessionManagerImpl manager = new UnifiedSessionManagerImpl(storage);
        manager.setDefaultTtl(properties.getSession().getDefaultTtl());
        
        return manager;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "scene.agent", name = "enabled", havingValue = "true", matchIfMissing = true)
    public AgentContextManager agentContextManager(UnifiedInterfaceProperties properties) {
        log.info("Initializing AgentContextManager");
        
        AgentContextManagerImpl manager = new AgentContextManagerImpl();
        
        return manager;
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "scene.message", name = "enabled", havingValue = "true", matchIfMissing = true)
    public MessageQueueService messageQueueService(
            @Autowired(required = false) AgentMessageBus agentMessageBus,
            @Autowired(required = false) MessagePersistence messagePersistence,
            UnifiedInterfaceProperties properties) {
        log.info("Initializing MessageQueueService");
        
        if (agentMessageBus != null && messagePersistence != null) {
            log.info("Using existing AgentMessageBus and MessagePersistence");
            return new MessageQueueServiceImpl(agentMessageBus, messagePersistence);
        } else {
            log.info("Using standalone MessageQueueService");
            return new MessageQueueServiceImpl();
        }
    }
}
