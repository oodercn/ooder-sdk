package net.ooder.sdk.nlp.design;

import net.ooder.sdk.nlp.context.PipelineResult;

import java.util.*;

/**
 * 设计输出结果（简化版，用于Stage层传递）
 * 完整版 NlpDesignResult 在 ooder-pro 模块中
 */
public class DesignOutput {
    private boolean success;
    private String error;
    private String query;
    private String intent;
    private double confidence;
    private String componentType;
    private String moduleName;
    private String caption;
    private List<String> fields = new ArrayList<>();
    private String systemName;
    private boolean multiModule;
    private String buildLevel;
    private Map<String, Object> llmMeta = new LinkedHashMap<>();
    private Map<String, Object> metadata = new LinkedHashMap<>();

    public DesignOutput() {}

    /**
     * 从PipelineResult构建DesignOutput
     */
    public static DesignOutput fromPipelineResult(PipelineResult result) {
        DesignOutput output = new DesignOutput();
        output.setSuccess(result.isSuccess());
        output.setQuery(""); // query需从PipelineContext获取，此处留空
        output.setIntent(result.getIntent());
        output.setConfidence(result.getConfidence());
        output.setComponentType(result.getComponentType());
        output.setModuleName(result.getModuleName());
        output.setCaption(result.getCaption());
        output.setFields(result.getFields());
        output.setSystemName(result.getSystemName());
        // buildLevel在PipelineContext上，不从result获取
        output.setMultiModule(result.isMultiModule());
        return output;
    }

    // getter/setter
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }
    public String getIntent() { return intent; }
    public void setIntent(String intent) { this.intent = intent; }
    public double getConfidence() { return confidence; }
    public void setConfidence(double confidence) { this.confidence = confidence; }
    public String getComponentType() { return componentType; }
    public void setComponentType(String componentType) { this.componentType = componentType; }
    public String getModuleName() { return moduleName; }
    public void setModuleName(String moduleName) { this.moduleName = moduleName; }
    public String getCaption() { return caption; }
    public void setCaption(String caption) { this.caption = caption; }
    public List<String> getFields() { return fields; }
    public void setFields(List<String> fields) { this.fields = fields; }
    public String getSystemName() { return systemName; }
    public void setSystemName(String systemName) { this.systemName = systemName; }
    public boolean isMultiModule() { return multiModule; }
    public void setMultiModule(boolean multiModule) { this.multiModule = multiModule; }
    public String getBuildLevel() { return buildLevel; }
    public void setBuildLevel(String buildLevel) { this.buildLevel = buildLevel; }
    public Map<String, Object> getLlmMeta() { return llmMeta; }
    public void setLlmMeta(Map<String, Object> llmMeta) { this.llmMeta = llmMeta; }
    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }
}
