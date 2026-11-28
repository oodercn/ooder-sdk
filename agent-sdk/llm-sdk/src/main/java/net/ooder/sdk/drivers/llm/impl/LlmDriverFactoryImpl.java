package net.ooder.sdk.drivers.llm.impl;

import lombok.extern.slf4j.Slf4j;
import net.ooder.sdk.drivers.llm.LlmDriver;
import net.ooder.sdk.drivers.llm.LlmDriverFactory;
import net.ooder.sdk.drivers.llm.OpenAiCompatibleDriver;
import net.ooder.sdk.llm.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class LlmDriverFactoryImpl implements LlmDriverFactory {
    private static final Logger log = LoggerFactory.getLogger(LlmDriverFactoryImpl.class);

    private final Map<String, DriverProvider> providers = new ConcurrentHashMap<>();
    private final Map<String, LlmDriver> driverCache = new ConcurrentHashMap<>();

    public LlmDriverFactoryImpl() {
        registerBuiltInProviders();
    }

    @Override
    public LlmDriver createDriver(ModelInfo modelInfo) {
        String modelId = modelInfo.getModelId();
        LlmDriver cachedDriver = driverCache.get(modelId);
        if (cachedDriver != null) {
            log.debug("Using cached driver for model: {}", modelId);
            return cachedDriver;
        }
        for (DriverProvider provider : providers.values()) {
            if (provider.supports(modelId)) {
                LlmDriver driver = provider.createDriver(modelInfo);
                driverCache.put(modelId, driver);
                log.info("Created driver for model: {} using provider: {}", modelId, provider.getName());
                return driver;
            }
        }
        throw new IllegalArgumentException("No provider found for model: " + modelId);
    }

    @Override
    public void registerProvider(DriverProvider provider) {
        providers.put(provider.getName(), provider);
        log.info("Registered driver provider: {}", provider.getName());
    }

    @Override
    public List<String> getSupportedProviders() {
        return new ArrayList<>(providers.keySet());
    }

    @Override
    public boolean supports(String modelId) {
        for (DriverProvider provider : providers.values()) {
            if (provider.supports(modelId)) return true;
        }
        return false;
    }

    private void registerBuiltInProviders() {
        registerOpenAiProvider();
        registerDeepSeekProvider();
        registerXiaomiProvider();
        registerQwenProvider();
        registerMoonshotProvider();
        registerBaiduProvider();
        registerAnthropicProvider();
        registerSparkProvider();
        registerOpenAiCompatibleProvider();
    }

    private void registerOpenAiProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "openai"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("gpt-4", "gpt-4-turbo", "gpt-4o", "gpt-4o-mini", "gpt-3.5-turbo", "o1", "o1-mini", "o3-mini");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("openai", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://api.openai.com/v1/chat/completions",
                        "https://api.openai.com/v1/embeddings");
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && (modelId.startsWith("gpt-") || modelId.startsWith("o1") || modelId.startsWith("o3"));
            }
        });
    }

    private void registerDeepSeekProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "deepseek"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("deepseek-chat", "deepseek-reasoner", "deepseek-coder", "deepseek-v3");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("deepseek", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://api.deepseek.com/v1/chat/completions",
                        null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("deepseek-");
            }
        });
    }

    private void registerXiaomiProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "xiaomi"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("mimo-v2-flash", "mimo-v2.5-pro", "mimo-v2-pro");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("xiaomi-mimo", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://api.xiaomimimo.com/v1/chat/completions",
                        null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("mimo-");
            }
        });
    }

    private void registerQwenProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "qwen"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("qwen-turbo", "qwen-plus", "qwen-max", "qwen-long", "qwen-vl-plus", "qwen-vl-max");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("qwen", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
                        "https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings");
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("qwen-");
            }
        });
    }

    private void registerMoonshotProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "moonshot"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("moonshot-v1-8k", "moonshot-v1-32k", "moonshot-v1-128k");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("moonshot", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://api.moonshot.cn/v1/chat/completions",
                        null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("moonshot-");
            }
        });
    }

    private void registerBaiduProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "baidu"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("ernie-bot", "ernie-bot-turbo", "ernie-speed", "ernie-lite", "ernie-4.0-turbo-8k");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("baidu-wenxin", "2.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://qianfan.baidubce.com/v2/chat/completions",
                        "https://qianfan.baidubce.com/v2/embeddings");
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("ernie-");
            }
        });
    }

    private void registerAnthropicProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "anthropic"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("claude-3-opus", "claude-3-sonnet", "claude-3-haiku",
                        "claude-3.5-sonnet", "claude-3.5-haiku");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("anthropic", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://api.anthropic.com/v1/messages",
                        null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("claude-");
            }
        });
    }

    private void registerSparkProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "spark"; }
            @Override public List<String> getSupportedModels() {
                return Arrays.asList("spark-v3.5", "spark-v3.0", "spark-v2.0", "spark-v4.0-ultra");
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("spark", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo,
                        "https://spark-api-open.xf-yun.com/v1/chat/completions",
                        null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return modelId != null && modelId.startsWith("spark-");
            }
        });
    }

    private void registerOpenAiCompatibleProvider() {
        registerProvider(new DriverProvider() {
            @Override public String getName() { return "openai-compatible"; }
            @Override public List<String> getSupportedModels() {
                return Collections.emptyList();
            }
            @Override public LlmDriver createDriver(ModelInfo modelInfo) {
                OpenAiCompatibleDriver driver = new OpenAiCompatibleDriver("openai-compatible", "1.0.0");
                LlmDriver.LlmConfig config = buildConfig(modelInfo, null, null);
                driver.init(config);
                return driver;
            }
            @Override public boolean supports(String modelId) {
                return false;
            }
        });
    }

    private LlmDriver.LlmConfig buildConfig(ModelInfo modelInfo, String defaultEndpoint, String defaultEmbeddingsEndpoint) {
        LlmDriver.LlmConfig config = new LlmDriver.LlmConfig();
        if (modelInfo.getApiKey() != null) {
            config.setApiKey(modelInfo.getApiKey());
        }
        if (modelInfo.getEndpoint() != null && !modelInfo.getEndpoint().isEmpty()) {
            config.setEndpoint(modelInfo.getEndpoint());
        } else if (defaultEndpoint != null) {
            config.setEndpoint(defaultEndpoint);
        }
        if (modelInfo.getModelId() != null) {
            config.setModel(modelInfo.getModelId());
            config.setDefaultModel(modelInfo.getModelId());
        }
        if (modelInfo.getMaxTokens() != null && modelInfo.getMaxTokens() > 0) {
            config.setMaxTokens(modelInfo.getMaxTokens());
        }
        if (modelInfo.getTemperature() != null && modelInfo.getTemperature() > 0) {
            config.setTemperature(modelInfo.getTemperature());
        }
        if (defaultEmbeddingsEndpoint != null) {
            Map<String, Object> props = new HashMap<>();
            props.put("embeddingsEndpoint", defaultEmbeddingsEndpoint);
            config.setProperties(props);
        }
        if (modelInfo.getThinkingEnabled() != null && modelInfo.getThinkingEnabled()) {
            if (config.getProperties() == null || config.getProperties().isEmpty()) {
                config.setProperties(new HashMap<>());
            }
            config.getProperties().put("thinkingEnabled", "true");
        }
        return config;
    }
}
