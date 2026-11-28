package net.ooder.scene.step;

import java.util.*;

/**
 * NLP转换效果评分卡
 *
 * 评估附件→字段→组件→布局转换的6维度质量：
 * 1. propertiesScore - 属性完整性(caption/dock/字段属性)
 * 2. stylesScore - 样式完整性(CS样式/主题/颜色)
 * 3. eventsScore - 事件完整性(eventClass+eventValue配对)
 * 4. behaviorsScore - 行为配置完整性(autoSave/cache/dynLoad)
 * 5. layoutScore - 布局准确性(target/colSpan/autoPaint/双列配对)
 * 6. fieldTypeScore - LLM字段类型准确性(fieldType推断正确率)
 *
 * 最终评分 = 各维度加权平均
 */
public class ConversionScoreCard {

    // ===== 6维度评分(0-1) =====
    private float propertiesScore;
    private float stylesScore;
    private float eventsScore;
    private float behaviorsScore;
    private float layoutScore;
    private float fieldTypeScore;

    // ===== 权重配置 =====
    private static final float PROPERTIES_WEIGHT = 0.20f;
    private static final float STYLES_WEIGHT = 0.15f;
    private static final float EVENTS_WEIGHT = 0.20f;
    private static final float BEHAVIORS_WEIGHT = 0.10f;
    private static final float LAYOUT_WEIGHT = 0.20f;
    private static final float FIELD_TYPE_WEIGHT = 0.15f;

    // ===== 评分明细 =====
    private List<String> propertiesIssues = new ArrayList<>();
    private List<String> stylesIssues = new ArrayList<>();
    private List<String> eventsIssues = new ArrayList<>();
    private List<String> behaviorsIssues = new ArrayList<>();
    private List<String> layoutIssues = new ArrayList<>();
    private List<String> fieldTypeIssues = new ArrayList<>();

    // ===== 期望值（来自领域模板） =====
    private Map<String, Object> expectedScores;
    private String templateId;
    private String domain;
    private String format;

    // ===== 计算方法 =====
    public float calculateFinalScore() {
        return propertiesScore * PROPERTIES_WEIGHT
             + stylesScore * STYLES_WEIGHT
             + eventsScore * EVENTS_WEIGHT
             + behaviorsScore * BEHAVIORS_WEIGHT
             + layoutScore * LAYOUT_WEIGHT
             + fieldTypeScore * FIELD_TYPE_WEIGHT;
    }

    // 评估属性完整性
    public void evaluateProperties(List<Map<String, Object>> components) {
        if (components == null || components.isEmpty()) {
            propertiesScore = 0f;
            propertiesIssues.add("组件列表为空");
            return;
        }
        int pass = 0, total = 0;
        for (Map<String, Object> comp : components) {
            total++;
            if (comp.containsKey("caption") || comp.containsKey("text")) pass++;
            // 检查dock属性
            if (!comp.containsKey("dock")) {
                propertiesIssues.add("组件缺少dock属性: " + comp.get("alias"));
            }
        }
        propertiesScore = total > 0 ? (float) pass / total : 0f;
        // dock属性扣分
        if (!propertiesIssues.isEmpty()) {
            propertiesScore *= 0.8f;
        }
    }

    // 评估样式完整性
    public void evaluateStyles(Map<String, Object> styles) {
        if (styles == null || styles.isEmpty()) {
            stylesScore = 0.3f;
            stylesIssues.add("无样式配置");
            return;
        }
        int score = 0;
        if (styles.containsKey("theme")) score += 0.3f;
        if (styles.containsKey("titleStyle")) score += 0.2f;
        if (styles.containsKey("fieldLabelStyle")) score += 0.2f;
        // 检查是否使用CSS变量
        Object cs = styles.get("cs");
        if (cs != null && cs.toString().contains("var(--ood-")) score += 0.3f;
        stylesScore = Math.min(score, 1.0f);
    }

    // 评估事件完整性
    public void evaluateEvents(List<Map<String, Object>> events) {
        if (events == null || events.isEmpty()) {
            eventsScore = 0f;
            eventsIssues.add("无事件配置");
            return;
        }
        int paired = 0;
        for (Map<String, Object> evt : events) {
            boolean hasClass = evt.containsKey("eventClass");
            boolean hasValue = evt.containsKey("eventValue");
            if (hasClass && hasValue) {
                paired++;
            } else {
                String missing = !hasClass ? "eventClass" : "eventValue";
                eventsIssues.add("事件缺少" + missing + ": " + evt);
            }
        }
        eventsScore = events.size() > 0 ? (float) paired / events.size() : 0f;
    }

    // 评估行为配置
    public void evaluateBehaviors(Map<String, Object> behaviors) {
        if (behaviors == null || behaviors.isEmpty()) {
            behaviorsScore = 0.3f;
            behaviorsIssues.add("无行为配置");
            return;
        }
        int score = 0;
        if (behaviors.containsKey("autoSave")) score += 0.3f;
        if (behaviors.containsKey("cache")) score += 0.3f;
        if (behaviors.containsKey("dynLoad")) score += 0.4f;
        behaviorsScore = score;
    }

    // 评估布局准确性（关键：target/colSpan/双列配对）
    public void evaluateLayout(List<Map<String, Object>> fields, int col) {
        if (fields == null || fields.isEmpty()) {
            layoutScore = 0f;
            layoutIssues.add("字段列表为空");
            return;
        }
        int correctTarget = 0;
        int totalFields = fields.size();

        // 计算期望的target序列
        // col=2时: B1, D1, B2, D2, B3, D3...
        // col=1时: B1, B2, B3...
        String[] cellHead = {"A", "B", "C", "D", "E", "F", "G", "H", "I", "J"};

        for (int i = 0; i < totalFields; i++) {
            int row = (i / col) + 1;
            int colInPair = i % col;
            int valueColIdx = colInPair * 2 + 1;
            String expectedTarget = cellHead[valueColIdx] + row;

            Map<String, Object> field = fields.get(i);
            Object actualTarget = field.get("target");

            if (actualTarget != null && actualTarget.toString().equals(expectedTarget)) {
                correctTarget++;
            } else {
                layoutIssues.add("字段" + (i+1) + " target错误: 期望=" + expectedTarget + " 实际=" + actualTarget);
            }

            // 检查colSpan
            Object colSpan = field.get("colSpan");
            if (colSpan == null) {
                layoutIssues.add("字段" + (i+1) + " 缺少colSpan属性");
            }
        }

        // target正确率
        float targetAccuracy = (float) correctTarget / totalFields;

        // colSpan完整性
        float colSpanScore = layoutIssues.stream().anyMatch(s -> s.contains("colSpan")) ? 0.7f : 1.0f;

        layoutScore = targetAccuracy * 0.7f + colSpanScore * 0.3f;
    }

    // 评估LLM字段类型准确性
    public void evaluateFieldTypes(List<Map<String, Object>> actualFields, List<Map<String, Object>> expectedFields) {
        if (actualFields == null || expectedFields == null || actualFields.isEmpty()) {
            fieldTypeScore = 0f;
            fieldTypeIssues.add("字段列表为空");
            return;
        }
        int correct = 0;
        int total = Math.min(actualFields.size(), expectedFields.size());

        for (int i = 0; i < total; i++) {
            Map<String, Object> actual = actualFields.get(i);
            Map<String, Object> expected = expectedFields.get(i);

            Object actualType = actual.get("fieldType");
            Object expectedType = expected.get("fieldType");

            if (actualType != null && actualType.equals(expectedType)) {
                correct++;
            } else {
                fieldTypeIssues.add("字段" + (i+1) + " 类型不匹配: 期望=" + expectedType + " 实际=" + actualType);
            }
        }

        fieldTypeScore = total > 0 ? (float) correct / total : 0f;
    }

    // 与期望评分对比
    public Map<String, Object> compareWithExpected() {
        Map<String, Object> comparison = new LinkedHashMap<>();
        if (expectedScores == null) return comparison;

        comparison.put("propertiesDelta", propertiesScore - getExpected("propertiesScore"));
        comparison.put("stylesDelta", stylesScore - getExpected("stylesScore"));
        comparison.put("eventsDelta", eventsScore - getExpected("eventsScore"));
        comparison.put("behaviorsDelta", behaviorsScore - getExpected("behaviorsScore"));
        comparison.put("layoutDelta", layoutScore - getExpected("layoutScore"));
        comparison.put("fieldTypeDelta", fieldTypeScore - getExpected("fieldTypeScore"));
        comparison.put("finalDelta", calculateFinalScore() - getExpected("finalScore"));
        return comparison;
    }

    private float getExpected(String key) {
        if (expectedScores == null) return 0f;
        Object val = expectedScores.get(key);
        if (val instanceof Number) return ((Number) val).floatValue();
        return 0f;
    }

    // 生成评分报告
    public Map<String, Object> toReport() {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("templateId", templateId);
        report.put("domain", domain);
        report.put("format", format);
        report.put("finalScore", calculateFinalScore());

        Map<String, Object> dimensions = new LinkedHashMap<>();
        dimensions.put("properties", scoreDetail(propertiesScore, propertiesIssues));
        dimensions.put("styles", scoreDetail(stylesScore, stylesIssues));
        dimensions.put("events", scoreDetail(eventsScore, eventsIssues));
        dimensions.put("behaviors", scoreDetail(behaviorsScore, behaviorsIssues));
        dimensions.put("layout", scoreDetail(layoutScore, layoutIssues));
        dimensions.put("fieldType", scoreDetail(fieldTypeScore, fieldTypeIssues));
        report.put("dimensions", dimensions);

        report.put("comparison", compareWithExpected());
        report.put("passThreshold", 0.75f);
        report.put("passed", calculateFinalScore() >= 0.75f);
        report.put("timestamp", System.currentTimeMillis());

        return report;
    }

    private Map<String, Object> scoreDetail(float score, List<String> issues) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("score", score);
        detail.put("issues", issues);
        return detail;
    }

    // ===== Getter/Setter =====
    // 为所有字段生成getter/setter
    // propertiesScore, stylesScore, eventsScore, behaviorsScore, layoutScore, fieldTypeScore
    // expectedScores, templateId, domain, format
    // propertiesIssues, stylesIssues, eventsIssues, behaviorsIssues, layoutIssues, fieldTypeIssues

    public float getPropertiesScore() { return propertiesScore; }
    public void setPropertiesScore(float v) { this.propertiesScore = v; }

    public float getStylesScore() { return stylesScore; }
    public void setStylesScore(float v) { this.stylesScore = v; }

    public float getEventsScore() { return eventsScore; }
    public void setEventsScore(float v) { this.eventsScore = v; }

    public float getBehaviorsScore() { return behaviorsScore; }
    public void setBehaviorsScore(float v) { this.behaviorsScore = v; }

    public float getLayoutScore() { return layoutScore; }
    public void setLayoutScore(float v) { this.layoutScore = v; }

    public float getFieldTypeScore() { return fieldTypeScore; }
    public void setFieldTypeScore(float v) { this.fieldTypeScore = v; }

    public Map<String, Object> getExpectedScores() { return expectedScores; }
    public void setExpectedScores(Map<String, Object> v) { this.expectedScores = v; }

    public String getTemplateId() { return templateId; }
    public void setTemplateId(String v) { this.templateId = v; }

    public String getDomain() { return domain; }
    public void setDomain(String v) { this.domain = v; }

    public String getFormat() { return format; }
    public void setFormat(String v) { this.format = v; }

    public List<String> getPropertiesIssues() { return propertiesIssues; }
    public List<String> getStylesIssues() { return stylesIssues; }
    public List<String> getEventsIssues() { return eventsIssues; }
    public List<String> getBehaviorsIssues() { return behaviorsIssues; }
    public List<String> getLayoutIssues() { return layoutIssues; }
    public List<String> getFieldTypeIssues() { return fieldTypeIssues; }
}
