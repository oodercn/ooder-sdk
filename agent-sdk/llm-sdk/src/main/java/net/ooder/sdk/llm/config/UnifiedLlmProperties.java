package net.ooder.sdk.llm.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

@ConfigurationProperties(prefix = "ooder.llm")
public class UnifiedLlmProperties {

    private boolean enabled = true;
    private String apiKey;
    private String endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions";
    private String model = "qwen-plus";
    private double temperature = 0.7;
    private int maxTokens = 4096;
    private int timeout = 60000;
    private int maxRetries = 3;
    private boolean thinking = false;
    private int maxToolCallRounds = 5;
    private int maxContextMessages = 20;

    public LlmSdkConfig toSdkConfig() {
        LlmSdkConfig sdkConfig = new LlmSdkConfig();
        sdkConfig.setDefaultEndpoint(endpoint);
        sdkConfig.setApiKey(apiKey);
        sdkConfig.setDefaultModel(model);
        sdkConfig.setConnectionTimeout(timeout);
        sdkConfig.setReadTimeout(timeout * 2);
        sdkConfig.setMaxRetries(maxRetries);
        Map<String, Object> customConfig = new HashMap<>();
        customConfig.put("temperature", temperature);
        customConfig.put("maxTokens", maxTokens);
        customConfig.put("thinking", thinking);
        customConfig.put("maxToolCallRounds", maxToolCallRounds);
        customConfig.put("maxContextMessages", maxContextMessages);
        sdkConfig.setCustomConfig(customConfig);
        return sdkConfig;
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public double getTemperature() { return temperature; }
    public void setTemperature(double temperature) { this.temperature = temperature; }
    public int getMaxTokens() { return maxTokens; }
    public void setMaxTokens(int maxTokens) { this.maxTokens = maxTokens; }
    public int getTimeout() { return timeout; }
    public void setTimeout(int timeout) { this.timeout = timeout; }
    public int getMaxRetries() { return maxRetries; }
    public void setMaxRetries(int maxRetries) { this.maxRetries = maxRetries; }
    public boolean isThinking() { return thinking; }
    public void setThinking(boolean thinking) { this.thinking = thinking; }
    public int getMaxToolCallRounds() { return maxToolCallRounds; }
    public void setMaxToolCallRounds(int maxToolCallRounds) { this.maxToolCallRounds = maxToolCallRounds; }
    public int getMaxContextMessages() { return maxContextMessages; }
    public void setMaxContextMessages(int maxContextMessages) { this.maxContextMessages = maxContextMessages; }
}
