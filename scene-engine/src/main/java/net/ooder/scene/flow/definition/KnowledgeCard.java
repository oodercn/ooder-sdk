package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 知识卡片定义 - LLM知识库的最小知识单元。
 *
 * <p>按流程设计领域分为5大类别，每类包含若干知识卡片：</p>
 * <ul>
 *   <li>PROCESS_CLASSIFICATION - 流程分类知识：各分类的最佳编排模式、守卫配置、监听器推荐</li>
 *   <li>PROCESS_CONFIG - 流程配置知识：泳道策略、知识绑定、上下文装载、工具绑定</li>
 *   <li>ACTIVITY_CONFIG - 活动基础配置知识：6核心类型+子模式的属性最佳实践</li>
 *   <li>PLUGIN_LIBRARY - 插件库配置知识：LLM插件、能力插件、MCP工具的推荐配置</li>
 *   <li>SCENE_CONFIG - 场景配置知识：场景组编排、domain配置、工作模式适配</li>
 * </ul>
 *
 * <p>知识卡片可由前端"添加到对话"功能注入NLP上下文，供LLM参考进行智能属性填充。</p>
 */
public class KnowledgeCard {

    /** 卡片唯一ID，如 "act_llm_agent_harness" */
    @BpmField(label = "卡片ID", type = "text", section = "基本信息", order = 1, required = true)
    private String cardId;

    /** 卡片显示名称，如 "LLM_AGENT Harness校验循环 最佳实践" */
    @BpmField(label = "卡片名称", type = "text", section = "基本信息", order = 2, required = true)
    private String displayName;

    /** 知识类别 */
    @BpmField(label = "知识类别", type = "select", section = "基本信息", order = 3, required = true,
              enumClass = "net.ooder.scene.flow.definition.KnowledgeCard$KnowledgeCategory")
    private KnowledgeCategory category;

    /** 适用范围 — 哪些活动类型/流程分类可匹配此卡片 */
    @BpmField(label = "适用范围", type = "grid", section = "基本信息", order = 4,
              description = "匹配条件，如 activityType=LLM_AGENT, llmMode=HARNESS")
    private List<ScopeMatcher> scopeMatchers = new ArrayList<>();

    /** 知识内容 — Markdown格式的最佳实践说明 */
    @BpmField(label = "知识内容", type = "textarea", section = "知识内容", order = 1,
              description = "Markdown格式的最佳实践描述")
    private String contentMd;

    /** 推荐属性值 — 可供智能填充的属性键值对 */
    @BpmField(label = "推荐属性", type = "keyvalue", section = "推荐配置", order = 1,
              description = "LLM可参考/填充的推荐属性值")
    private Map<String, Object> recommendedProperties = new HashMap<>();

    /** 推荐的config扩展配置 */
    @BpmField(label = "推荐扩展配置", type = "keyvalue", section = "推荐配置", order = 2,
              description = "推荐的ActivityExtensionConfig配置值")
    private Map<String, Object> recommendedConfig = new HashMap<>();

    /** 关联的BpmField路径列表 — 标识此卡片可填充哪些属性面板字段 */
    @BpmField(label = "可填充字段", type = "grid", section = "推荐配置", order = 3,
              description = "此卡片可智能填充的属性字段路径列表")
    private List<String> fillableFieldPaths = new ArrayList<>();

    /** 优先级（数值越小越优先匹配） */
    @BpmField(label = "优先级", type = "number", section = "基本信息", order = 5,
              defaultValue = "50", min = "0", max = "100")
    private int priority = 50;

    /** 标签列表 */
    @BpmField(label = "标签", type = "grid", section = "基本信息", order = 6)
    private List<String> tags = new ArrayList<>();

    /** 版本号 */
    private String version = "1.0";

    /** 是否启用 */
    private boolean enabled = true;

    /** 创建时间 */
    private long createdAt;

    /** 更新时间 */
    private long updatedAt;

    public KnowledgeCard() {
        this.createdAt = System.currentTimeMillis();
        this.updatedAt = this.createdAt;
    }

    // ===== Getters & Setters =====

    public String getCardId() { return cardId; }
    public void setCardId(String cardId) { this.cardId = cardId; }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }

    public KnowledgeCategory getCategory() { return category; }
    public void setCategory(KnowledgeCategory category) { this.category = category; }

    public List<ScopeMatcher> getScopeMatchers() { return scopeMatchers; }
    public void setScopeMatchers(List<ScopeMatcher> scopeMatchers) {
        this.scopeMatchers = scopeMatchers != null ? scopeMatchers : new ArrayList<>();
    }

    public String getContentMd() { return contentMd; }
    public void setContentMd(String contentMd) { this.contentMd = contentMd; }

    public Map<String, Object> getRecommendedProperties() { return recommendedProperties; }
    public void setRecommendedProperties(Map<String, Object> recommendedProperties) {
        this.recommendedProperties = recommendedProperties != null ? recommendedProperties : new HashMap<>();
    }

    public Map<String, Object> getRecommendedConfig() { return recommendedConfig; }
    public void setRecommendedConfig(Map<String, Object> recommendedConfig) {
        this.recommendedConfig = recommendedConfig != null ? recommendedConfig : new HashMap<>();
    }

    public List<String> getFillableFieldPaths() { return fillableFieldPaths; }
    public void setFillableFieldPaths(List<String> fillableFieldPaths) {
        this.fillableFieldPaths = fillableFieldPaths != null ? fillableFieldPaths : new ArrayList<>();
    }

    public int getPriority() { return priority; }
    public void setPriority(int priority) { this.priority = priority; }

    public List<String> getTags() { return tags; }
    public void setTags(List<String> tags) { this.tags = tags != null ? tags : new ArrayList<>(); }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }

    // ===== 匹配方法 =====

    /**
     * 判断此知识卡片是否匹配给定的上下文条件
     * @param context 上下文条件Map，如 {activityType: "LLM_AGENT", llmMode: "HARNESS", classification: "bpm"}
     */
    public boolean matches(Map<String, String> context) {
        if (scopeMatchers == null || scopeMatchers.isEmpty()) return true;
        for (ScopeMatcher matcher : scopeMatchers) {
            String ctxVal = context != null ? context.get(matcher.field) : null;
            if (!matcher.matches(ctxVal)) return false;
        }
        return true;
    }

    // ===== 枚举 =====

    /** 知识类别枚举 */
    public enum KnowledgeCategory {
        PROCESS_CLASSIFICATION("PROCESS_CLASSIFICATION", "流程分类知识"),
        PROCESS_CONFIG("PROCESS_CONFIG", "流程配置知识"),
        ACTIVITY_CONFIG("ACTIVITY_CONFIG", "活动基础配置知识"),
        PLUGIN_LIBRARY("PLUGIN_LIBRARY", "插件库配置知识"),
        SCENE_CONFIG("SCENE_CONFIG", "场景配置知识");

        private final String code;
        private final String label;
        KnowledgeCategory(String code, String label) { this.code = code; this.label = label; }
        public String getCode() { return code; }
        public String getLabel() { return label; }
    }

    /** 范围匹配器 */
    public static class ScopeMatcher {
        /** 匹配字段名，如 "activityType", "llmMode", "classification" */
        private String field;
        /** 匹配操作符：EQ(等于), IN(包含), NE(不等于) */
        private MatchOp operator = MatchOp.EQ;
        /** 匹配值，IN操作符时为逗号分隔 */
        private String value;

        public ScopeMatcher() {}
        public ScopeMatcher(String field, MatchOp operator, String value) {
            this.field = field; this.operator = operator; this.value = value;
        }

        public boolean matches(String ctxValue) {
            if (ctxValue == null) return operator == MatchOp.NE && value != null;
            switch (operator) {
                case EQ: return ctxValue.equals(value);
                case NE: return !ctxValue.equals(value);
                case IN:
                    if (value == null) return false;
                    for (String v : value.split(",")) {
                        if (ctxValue.equals(v.trim())) return true;
                    }
                    return false;
                default: return false;
            }
        }

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }
        public MatchOp getOperator() { return operator; }
        public void setOperator(MatchOp operator) { this.operator = operator != null ? operator : MatchOp.EQ; }
        public String getValue() { return value; }
        public void setValue(String value) { this.value = value; }
    }

    /** 匹配操作符 */
    public enum MatchOp {
        EQ("EQ", "等于"), NE("NE", "不等于"), IN("IN", "包含于");
        private final String code; private final String label;
        MatchOp(String code, String label) { this.code = code; this.label = label; }
    }

    // ===== Builder =====

    public static Builder builder() { return new Builder(); }

    public static class Builder {
        private final KnowledgeCard instance = new KnowledgeCard();

        public Builder cardId(String cardId) { instance.cardId = cardId; return this; }
        public Builder displayName(String displayName) { instance.displayName = displayName; return this; }
        public Builder category(KnowledgeCategory category) { instance.category = category; return this; }
        public Builder addScopeMatcher(ScopeMatcher matcher) { instance.scopeMatchers.add(matcher); return this; }
        public Builder contentMd(String contentMd) { instance.contentMd = contentMd; return this; }
        public Builder recommendedProperties(Map<String, Object> props) { instance.recommendedProperties = props != null ? props : new HashMap<>(); return this; }
        public Builder recommendedConfig(Map<String, Object> config) { instance.recommendedConfig = config != null ? config : new HashMap<>(); return this; }
        public Builder addFillableFieldPath(String path) { instance.fillableFieldPaths.add(path); return this; }
        public Builder priority(int priority) { instance.priority = priority; return this; }
        public Builder addTag(String tag) { instance.tags.add(tag); return this; }
        public Builder version(String version) { instance.version = version; return this; }

        public KnowledgeCard build() { return instance; }
    }

    @Override
    public String toString() {
        return "KnowledgeCard{" +
                "cardId='" + cardId + '\'' +
                ", category=" + category +
                ", displayName='" + displayName + '\'' +
                '}';
    }
}
