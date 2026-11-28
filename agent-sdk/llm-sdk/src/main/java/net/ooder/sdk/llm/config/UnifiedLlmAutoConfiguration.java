package net.ooder.sdk.llm.config;

import net.ooder.sdk.llm.nlp.NlpService;
import net.ooder.sdk.llm.nlp.impl.NlpServiceImpl;
import net.ooder.sdk.llm.service.UnifiedLlmService;
import net.ooder.sdk.llm.service.impl.UnifiedLlmServiceImpl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnClass(UnifiedLlmService.class)
@EnableConfigurationProperties(UnifiedLlmProperties.class)
public class UnifiedLlmAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(UnifiedLlmAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean(UnifiedLlmService.class)
    @ConditionalOnProperty(prefix = "ooder.llm", name = "enabled", havingValue = "true", matchIfMissing = true)
    public UnifiedLlmService unifiedLlmService(UnifiedLlmProperties properties) {
        log.info("[UnifiedLlmAutoConfiguration] creating UnifiedLlmService, model={}", properties.getModel());
        LlmSdkConfig sdkConfig = properties.toSdkConfig();
        return new UnifiedLlmServiceImpl(sdkConfig);
    }

    @Bean
    @ConditionalOnMissingBean(NlpService.class)
    @ConditionalOnBean(UnifiedLlmService.class)
    public NlpService nlpService(UnifiedLlmService llmService) {
        log.info("[UnifiedLlmAutoConfiguration] creating NlpService");
        return new NlpServiceImpl(llmService);
    }
}
