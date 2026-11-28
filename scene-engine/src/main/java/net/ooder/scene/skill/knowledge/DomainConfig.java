package net.ooder.scene.skill.knowledge;

import java.util.List;
import java.util.Map;

/**
 * 业务领域配置 POJO — 对应 domain-registry.json 中单个领域的配置。
 * <p>
 * 声明式配置行业领域与技能/知识/流程的绑定，
 * 支持专利审查、法律审查、医疗审查等领域的配置驱动。
 *
 * @since 2.5.0
 */
public class DomainConfig {

    private String domainId;
    private String displayName;
    private String description;
    private String icon;
    private String classification;
    private String workMode;
    private String sceneId;
    private String flowDefId;
    private String roundType;
    private DomainKeywords keywords;
    private List<String> skills;
    private Map<String, String> knowledgeBase;
    private FieldExtractionConfig fieldExtraction;
    private List<FormReviewRuleConfig> formReviewRules;
    private List<QuickResponseConfig> quickResponses;
    private String systemPrompt;
    private String intentDispatchHint;

    public String getDomainId() { return domainId; }
    public void setDomainId(String domainId) { this.domainId = domainId; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getIcon() { return icon; }
    public void setIcon(String icon) { this.icon = icon; }
    public String getClassification() { return classification; }
    public void setClassification(String classification) { this.classification = classification; }
    public String getWorkMode() { return workMode; }
    public void setWorkMode(String workMode) { this.workMode = workMode; }
    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }
    public String getFlowDefId() { return flowDefId; }
    public void setFlowDefId(String flowDefId) { this.flowDefId = flowDefId; }
    public String getRoundType() { return roundType; }
    public void setRoundType(String roundType) { this.roundType = roundType; }
    public DomainKeywords getKeywords() { return keywords; }
    public void setKeywords(DomainKeywords keywords) { this.keywords = keywords; }
    public List<String> getSkills() { return skills; }
    public void setSkills(List<String> skills) { this.skills = skills; }
    public Map<String, String> getKnowledgeBase() { return knowledgeBase; }
    public void setKnowledgeBase(Map<String, String> knowledgeBase) { this.knowledgeBase = knowledgeBase; }
    public FieldExtractionConfig getFieldExtraction() { return fieldExtraction; }
    public void setFieldExtraction(FieldExtractionConfig fieldExtraction) { this.fieldExtraction = fieldExtraction; }
    public List<FormReviewRuleConfig> getFormReviewRules() { return formReviewRules; }
    public void setFormReviewRules(List<FormReviewRuleConfig> formReviewRules) { this.formReviewRules = formReviewRules; }
    public List<QuickResponseConfig> getQuickResponses() { return quickResponses; }
    public void setQuickResponses(List<QuickResponseConfig> quickResponses) { this.quickResponses = quickResponses; }
    public String getSystemPrompt() { return systemPrompt; }
    public void setSystemPrompt(String systemPrompt) { this.systemPrompt = systemPrompt; }
    public String getIntentDispatchHint() { return intentDispatchHint; }
    public void setIntentDispatchHint(String intentDispatchHint) { this.intentDispatchHint = intentDispatchHint; }

    /**
     * 领域关键词配置
     */
    public static class DomainKeywords {
        private List<String> routing;
        private List<String> quickActions;
        private List<String> ruleQuery;
        private List<String> contentIndicators;
        private List<String> knowledgeQueryIndicators;
        private List<MatchScoreRule> matchScoreRules;

        public List<String> getRouting() { return routing; }
        public void setRouting(List<String> routing) { this.routing = routing; }
        public List<String> getQuickActions() { return quickActions; }
        public void setQuickActions(List<String> quickActions) { this.quickActions = quickActions; }
        public List<String> getRuleQuery() { return ruleQuery; }
        public void setRuleQuery(List<String> ruleQuery) { this.ruleQuery = ruleQuery; }
        public List<String> getContentIndicators() { return contentIndicators; }
        public void setContentIndicators(List<String> contentIndicators) { this.contentIndicators = contentIndicators; }
        public List<String> getKnowledgeQueryIndicators() { return knowledgeQueryIndicators; }
        public void setKnowledgeQueryIndicators(List<String> knowledgeQueryIndicators) { this.knowledgeQueryIndicators = knowledgeQueryIndicators; }
        public List<MatchScoreRule> getMatchScoreRules() { return matchScoreRules; }
        public void setMatchScoreRules(List<MatchScoreRule> matchScoreRules) { this.matchScoreRules = matchScoreRules; }
    }

    /**
     * 匹配评分规则 — 从domain-registry.json的keywords.matchScoreRules加载
     */
    public static class MatchScoreRule {
        private String keyword;
        private double score;
        private String excludePattern;
        private String alias;

        public String getKeyword() { return keyword; }
        public void setKeyword(String keyword) { this.keyword = keyword; }
        public double getScore() { return score; }
        public void setScore(double score) { this.score = score; }
        public String getExcludePattern() { return excludePattern; }
        public void setExcludePattern(String excludePattern) { this.excludePattern = excludePattern; }
        public String getAlias() { return alias; }
        public void setAlias(String alias) { this.alias = alias; }
    }

    /**
     * 字段提取配置
     */
    public static class FieldExtractionConfig {
        private List<FieldPattern> patterns;
        private StructureAnalysis structureAnalysis;

        public List<FieldPattern> getPatterns() { return patterns; }
        public void setPatterns(List<FieldPattern> patterns) { this.patterns = patterns; }
        public StructureAnalysis getStructureAnalysis() { return structureAnalysis; }
        public void setStructureAnalysis(StructureAnalysis structureAnalysis) { this.structureAnalysis = structureAnalysis; }
    }

    /**
     * 单个字段的正则提取配置
     */
    public static class FieldPattern {
        private String field;
        private String regex;
        private String flags;

        public String getField() { return field; }
        public void setField(String field) { this.field = field; }
        public String getRegex() { return regex; }
        public void setRegex(String regex) { this.regex = regex; }
        public String getFlags() { return flags; }
        public void setFlags(String flags) { this.flags = flags; }

        /** 编译为Java Pattern，根据flags设置编译选项 */
        public java.util.regex.Pattern compilePattern() {
            int flags = 0;
            if ("CASE_INSENSITIVE".equals(this.flags)) {
                flags = java.util.regex.Pattern.CASE_INSENSITIVE;
            }
            return java.util.regex.Pattern.compile(regex, flags);
        }
    }

    /**
     * 结构分析配置（fallback提取）
     */
    public static class StructureAnalysis {
        private Map<String, List<String>> sectionHeaders;
        private Map<String, List<String>> typeInference;

        public Map<String, List<String>> getSectionHeaders() { return sectionHeaders; }
        public void setSectionHeaders(Map<String, List<String>> sectionHeaders) { this.sectionHeaders = sectionHeaders; }
        public Map<String, List<String>> getTypeInference() { return typeInference; }
        public void setTypeInference(Map<String, List<String>> typeInference) { this.typeInference = typeInference; }
    }

    /**
     * 形式审查规则配置
     */
    public static class FormReviewRuleConfig {
        private String ruleId;
        private String ruleName;
        private String field;
        private String checkType;
        private Map<String, Object> params;
        private Map<String, String> messages;

        public String getRuleId() { return ruleId; }
        public void setRuleId(String ruleId) { this.ruleId = ruleId; }
        public String getRuleName() { return ruleName; }
        public void setRuleName(String ruleName) { this.ruleName = ruleName; }
        public String getField() { return field; }
        public void setField(String field) { this.field = field; }
        public String getCheckType() { return checkType; }
        public void setCheckType(String checkType) { this.checkType = checkType; }
        public Map<String, Object> getParams() { return params; }
        public void setParams(Map<String, Object> params) { this.params = params; }
        public Map<String, String> getMessages() { return messages; }
        public void setMessages(Map<String, String> messages) { this.messages = messages; }
    }

    /**
     * 快捷响应配置
     */
    public static class QuickResponseConfig {
        private List<String> triggers;
        private String inputType;
        private int maxInputLength;
        private String template;

        public List<String> getTriggers() { return triggers; }
        public void setTriggers(List<String> triggers) { this.triggers = triggers; }
        public String getInputType() { return inputType; }
        public void setInputType(String inputType) { this.inputType = inputType; }
        public int getMaxInputLength() { return maxInputLength; }
        public void setMaxInputLength(int maxInputLength) { this.maxInputLength = maxInputLength; }
        public String getTemplate() { return template; }
        public void setTemplate(String template) { this.template = template; }
    }
}
