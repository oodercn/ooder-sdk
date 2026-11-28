package net.ooder.scene.config;

import net.ooder.scene.core.activation.executor.BindKnowledgeExecutor;
import net.ooder.scene.core.activation.executor.ConfigConditionsExecutor;
import net.ooder.scene.core.activation.executor.ConfigPrivateCapabilitiesExecutor;
import net.ooder.scene.core.activation.executor.ConfigWorkflowExecutor;
import net.ooder.scene.core.activation.executor.ConfirmParticipantsExecutor;
import net.ooder.scene.core.activation.executor.SelectPushTargetsExecutor;
import net.ooder.scene.core.spi.ServiceLocator;
import net.ooder.scene.core.spi.org.OrganizationService;
import net.ooder.scene.core.spi.user.UserService;
import net.ooder.sdk.api.agent.EnhancedActivationStepExecutor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "scene.engine", name = "enabled", havingValue = "true", matchIfMissing = false)
public class ExecutorAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(ExecutorAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public ConfirmParticipantsExecutor confirmParticipantsExecutor(
            @Autowired(required = false) UserService userService) {
        ConfirmParticipantsExecutor executor = new ConfirmParticipantsExecutor();
        if (userService != null) {
            executor.setUserService(userService);
        }
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean
    public SelectPushTargetsExecutor selectPushTargetsExecutor(
            @Autowired(required = false) OrganizationService organizationService) {
        SelectPushTargetsExecutor executor = new SelectPushTargetsExecutor();
        if (organizationService != null) {
            executor.setOrganizationService(organizationService);
        }
        return executor;
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfigWorkflowExecutor configWorkflowExecutor() {
        return new ConfigWorkflowExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfigPrivateCapabilitiesExecutor configPrivateCapabilitiesExecutor() {
        return new ConfigPrivateCapabilitiesExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public ConfigConditionsExecutor configConditionsExecutor() {
        return new ConfigConditionsExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public BindKnowledgeExecutor bindKnowledgeExecutor() {
        return new BindKnowledgeExecutor();
    }

    @Bean
    @ConditionalOnMissingBean
    public ServiceLocator serviceLocator(
            @Autowired(required = false) UserService userService,
            @Autowired(required = false) OrganizationService organizationService) {
        return new DefaultServiceLocator(userService, organizationService);
    }

    @Bean
    public ExecutorRegistrationInitializer executorRegistrationInitializer(
            @Autowired(required = false) java.util.List<EnhancedActivationStepExecutor> enhancedExecutors) {
        return new ExecutorRegistrationInitializer(enhancedExecutors);
    }

    public static class ExecutorRegistrationInitializer {

        private static final Logger log = LoggerFactory.getLogger(ExecutorRegistrationInitializer.class);

        ExecutorRegistrationInitializer(java.util.List<EnhancedActivationStepExecutor> enhancedExecutors) {
            ExtensionPointRegistry registry = ExtensionPointRegistry.getInstance();
            int registered = 0;

            if (enhancedExecutors != null) {
                for (EnhancedActivationStepExecutor executor : enhancedExecutors) {
                    registry.register(EnhancedActivationStepExecutor.class, executor, executor.getStepType());
                    registered++;
                }
            }

            log.info("[ExecutorAutoConfiguration] Registered {} EnhancedActivationStepExecutor instances into ExtensionPointRegistry", registered);
        }
    }

    private static class DefaultServiceLocator implements ServiceLocator {
        private final UserService userService;
        private final OrganizationService organizationService;

        DefaultServiceLocator(UserService userService, OrganizationService organizationService) {
            this.userService = userService;
            this.organizationService = organizationService;
        }

        @Override
        public UserService getUserService() {
            return userService;
        }

        @Override
        public OrganizationService getOrganizationService() {
            return organizationService;
        }
    }
}
