package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * LLM增强设置配置 - 允许LLM为流程相关属性设计最佳属性实践。
 *
 * <p>配置流程：</p>
 * <ol>
 *   <li>用户在属性面板点击"LLM增强设置"按钮</li>
 *   <li>系统根据当前活动类型和上下文，从KnowledgeCard库匹配最佳实践卡片</li>
 *   <li>LLM基于卡片知识+当前上下文，生成推荐属性配置</li>
 *   <li>用户预览推荐配置，选择性应用（支持单字段/全量应用）</li>
 * </ol>
 *
 * <p>增强模式：</p>
 * <ul>
 *   <li>QUICK_FILL - 快速填充：直接从KnowledgeCard推荐值填充，无LLM调用</li>
 *   <li>LLM_SUGGEST - LLM建议：调用LLM基于知识卡片+上下文生成建议</li>
 *   <li>LLM_DESIGN - LLM设计：LLM从零设计完整属性配置（高级模式）</li>
 * </ul>
 */
public class LlmEnhancementConfig {

    /** 配置唯一ID */
    private String configId;

    /** 增强模式 */
    @BpmField(label = "增强模式", type = "select", section = "基本设置", order = 1,
              path = "config.llmEnhancement.mode",
              enumClass = "net.ooder.scene.flow.definition.LlmEnhancementConfig$EnhancementMode",
              description = "QUICK_FILL=快速填充 / LLM_SUGGEST=LLM建议 / LLM_DESIGN=LLM设计")
    private EnhancementMode mode = EnhancementMode.LLM_SUGGEST;

    /** 是否自动匹配知识卡片 */
    @BpmField(label = "自动匹配知识卡片", type = "checkbox", defaultValue = "true", section = "基本设置", order = 2,
              path = "config.llmEnhancement.autoMatchCards")
    private boolean autoMatchCards = true;

    /** 手动指定的知识卡片ID列表（autoMatchCards=false时使用） */
    @BpmField(label = "指定知识卡片", type = "grid", section = "基本设置", order = 3,
              path = "config.llmEnhancement.specifiedCardIds",
              description = "手动指定的知识卡片ID列表")
    private List<String> specifiedCardIds = new ArrayList<>();

    /** LLM增强提示词前缀 — 追加到系统提示词之前 */
    @BpmField(label = "增强提示词", type = "textarea", section = "LLM设置", order = 1,
              path = "config.llmEnhancement.enhancementPrompt",
              placeholder = "如: 请基于最佳实践为当前活动推荐属性配置...")
    private String enhancementPrompt;

    /** 是否包含当前活动上下文 */
    @BpmField(label = "包含活动上下文", type = "checkbox", defaultValue = "true", section = "LLM设置", order = 2,
              path = "config.llmEnhancement.includeActivityContext")
    private boolean includeActivityContext = true;

    /** 是否包含流程定义上下文 */
    @BpmField(label = "包含流程上下文", type = "checkbox", defaultValue = "true", section = "LLM设置", order = 3,
              path = "config.llmEnhancement.includeProcessContext")
    private boolean includeProcessContext = true;

    /** 排除字段列表 — 这些字段不参与LLM增强推荐 */
    @BpmField(label = "排除字段", type = "grid", section = "高级设置", order = 1,
              path = "config.llmEnhancement.excludedFields",
              description = "排除的字段路径列表（这些字段不参与增强）")
    private List<String> excludedFields = new ArrayList<>();

    /** 只读字段列表 — 这些字段仅展示推荐值但不允许自动填充 */
    @BpmField(label = "只读字段", type = "grid", section = "高级设置", order = 2,
              path = "config.llmEnhancement.readonlyFields",
              description = "只读字段路径列表（仅展示推荐值不自动填充）")
    private List<String> readonlyFields = new ArrayList<>();

    /** 最大推荐字段数 */
    @BpmField(label = "最大推荐字段数", type = "number", defaultValue = "20", min = "1", max = "50",
              section = "高级设置", order = 3,
              path = "config.llmEnhancement.maxRecommendedFields")
    private int maxRecommendedFields = 20;

    /** 自定义扩展参数 */
    private Map<String, Object> extensions = new HashMap<>();

    public LlmEnhancementConfig() {}

    // ===== Getters & Setters =====

    public String getConfigId() { return configId; }
    public void setConfigId(String configId) { this.configId = configId; }

    public EnhancementMode getMode() { return mode; }
    public void setMode(EnhancementMode mode) { this.mode = mode != null ? mode : EnhancementMode.LLM_SUGGEST; }

    public boolean isAutoMatchCards() { return autoMatchCards; }
    public void setAutoMatchCards(boolean autoMatchCards) { this.autoMatchCards = autoMatchCards; }

    public List<String> getSpecifiedCardIds() { return specifiedCardIds; }
    public void setSpecifiedCardIds(List<String> specifiedCardIds) {
        this.specifiedCardIds = specifiedCardIds != null ? specifiedCardIds : new ArrayList<>();
    }

    public String getEnhancementPrompt() { return enhancementPrompt; }
    public void setEnhancementPrompt(String enhancementPrompt) { this.enhancementPrompt = enhancementPrompt; }

    public boolean isIncludeActivityContext() { return includeActivityContext; }
    public void setIncludeActivityContext(boolean includeActivityContext) { this.includeActivityContext = includeActivityContext; }

    public boolean isIncludeProcessContext() { return includeProcessContext; }
    public void setIncludeProcessContext(boolean includeProcessContext) { this.includeProcessContext = includeProcessContext; }

    public List<String> getExcludedFields() { return excludedFields; }
    public void setExcludedFields(List<String> excludedFields) {
        this.excludedFields = excludedFields != null ? excludedFields : new ArrayList<>();
    }

    public List<String> getReadonlyFields() { return readonlyFields; }
    public void setReadonlyFields(List<String> readonlyFields) {
        this.readonlyFields = readonlyFields != null ? readonlyFields : new ArrayList<>();
    }

    public int getMaxRecommendedFields() { return maxRecommendedFields; }
    public void setMaxRecommendedFields(int maxRecommendedFields) { this.maxRecommendedFields = maxRecommendedFields; }

    public Map<String, Object> getExtensions() { return extensions; }
    public void setExtensions(Map<String, Object> extensions) {
        this.extensions = extensions != null ? extensions : new HashMap<>();
    }

    // ===== 枚举 =====

    /** 增强模式 */
    public enum EnhancementMode {
        QUICK_FILL("QUICK_FILL", "快速填充"),
        LLM_SUGGEST("LLM_SUGGEST", "LLM建议"),
        LLM_DESIGN("LLM_DESIGN", "LLM设计");

        private final String code;
        private final String label;
        EnhancementMode(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final LlmEnhancementConfig instance = new LlmEnhancementConfig();

        public Builder configId(String configId) { instance.configId = configId; return this; }
        public Builder mode(EnhancementMode mode) { instance.mode = mode; return this; }
        public Builder autoMatchCards(boolean autoMatchCards) { instance.autoMatchCards = autoMatchCards; return this; }
        public Builder enhancementPrompt(String prompt) { instance.enhancementPrompt = prompt; return this; }
        public Builder includeActivityContext(boolean v) { instance.includeActivityContext = v; return this; }
        public Builder includeProcessContext(boolean v) { instance.includeProcessContext = v; return this; }

        public LlmEnhancementConfig build() { return instance; }
    }

    @Override
    public String toString() {
        return "LlmEnhancementConfig{" +
                "configId='" + configId + '\'' +
                ", mode=" + mode +
                '}';
    }
}
