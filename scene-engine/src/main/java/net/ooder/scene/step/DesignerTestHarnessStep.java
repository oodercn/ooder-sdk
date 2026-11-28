package net.ooder.scene.step;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Designer模式专项测试Harness步骤
 *
 * <p>特性：</p>
 * <ul>
 *   <li>只生成.cls文件，不触发AggRootBuild编译</li>
 *   <li>基于领域模板库加载测试输入</li>
 *   <li>使用ConversionScoreCard进行6维度评分</li>
 *   <li>支持loop回滚（评分<阈值时触发）</li>
 * </ul>
 */
public class DesignerTestHarnessStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(DesignerTestHarnessStep.class);

    public static final String EVENT_DESIGNER_TEST_SCORE = "FLOW_DESIGNER_TEST_SCORE";
    public static final String EVENT_DESIGNER_TEST_RESULT = "FLOW_DESIGNER_TEST_RESULT";

    /** 评分通过阈值（★ T36-④：public 供质量环事件发布方复用，避免阈值双份定义） */
    public static final float PASS_THRESHOLD = 0.75f;
    /** 最大loop回滚次数（★ T36-④：public 同上） */
    public static final int MAX_LOOPS = 3;

    @Override
    public String getStepName() {
        return "designer_test_harness";
    }

    @Override
    public int getOrder() {
        // 位于ClsValidation(48)和CrudAudit(55)之后，ModuleIntegration之前 — Designer专项测试评分
        return 58;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        if (context == null) return false;
        // 1. 显式Designer测试模式
        if (Boolean.TRUE.equals(context.getExtension("_designerTestMode"))) return true;
        // 2. CREATE类意图自动启用（Designer模式下通常是CREATE_FORM/CREATE_GRID等）
        String intent = context.getIntent();
        if (intent == null) return false;
        String upper = intent.toUpperCase();
        return upper.startsWith("CREATE_") || upper.startsWith("BUILD_");
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        if (previousResult == null) {
            log.warn("[DesignerTestHarness] previousResult为空，跳过");
            return previousResult;
        }

        log.info("[DesignerTestHarness] 开始Designer专项测试评分");

        // 1. 加载领域模板期望值
        Map<String, Object> templateData = loadTemplateExpectation(context);
        if (templateData == null) {
            log.warn("[DesignerTestHarness] 未找到领域模板，跳过评分");
            return previousResult;
        }

        // 2. 提取实际生成的组件数据
        List<Map<String, Object>> actualComponents = extractActualComponents(previousResult);
        List<Map<String, Object>> actualFields = extractActualFields(previousResult);
        Map<String, Object> actualStyles = extractActualStyles(previousResult);
        List<Map<String, Object>> actualEvents = extractActualEvents(previousResult);
        Map<String, Object> actualBehaviors = extractActualBehaviors(previousResult);

        // 3. 构建评分卡
        ConversionScoreCard scoreCard = new ConversionScoreCard();
        scoreCard.setTemplateId((String) templateData.get("templateId"));
        scoreCard.setDomain((String) templateData.get("domain"));
        scoreCard.setFormat((String) templateData.get("format"));
        scoreCard.setExpectedScores((Map<String, Object>) templateData.get("expectedScore"));

        // 4. 执行6维度评分
        scoreCard.evaluateProperties(actualComponents);
        scoreCard.evaluateStyles(actualStyles);
        scoreCard.evaluateEvents(actualEvents);
        scoreCard.evaluateBehaviors(actualBehaviors);

        // 布局评分（需要col参数和字段列表）
        int col = extractColFromLayout(templateData);
        List<Map<String, Object>> expectedFields = (List<Map<String, Object>>) templateData.get("fields");
        scoreCard.evaluateLayout(actualFields, col);
        scoreCard.evaluateFieldTypes(actualFields, expectedFields);

        // 5. 生成评分报告
        Map<String, Object> report = scoreCard.toReport();
        float finalScore = scoreCard.calculateFinalScore();

        log.info("[DesignerTestHarness] 评分完成: finalScore={}, passed={}",
            String.format("%.2f", finalScore), report.get("passed"));

        // 6. 发布评分事件
        context.putExtension(EVENT_DESIGNER_TEST_SCORE, report);
        previousResult.putExtension(EVENT_DESIGNER_TEST_SCORE, report);

        // 7. 评分不通过时触发loop回滚
        if (finalScore < PASS_THRESHOLD) {
            int loopCount = getLoopCount(context);
            if (loopCount < MAX_LOOPS) {
                log.warn("[DesignerTestHarness] 评分{}<阈值{}，触发loop回滚(第{}次)",
                    String.format("%.2f", finalScore), PASS_THRESHOLD, loopCount + 1);
                previousResult.getQualityResult().setNeedLlmFallback(true);
                previousResult.getQualityResult().setLlmFallbackReason(
                    "designer_test_score_below_threshold: " + String.format("%.2f", finalScore));
                context.putExtension("_designerTestLoopCount", loopCount + 1);
                // 注入失败信息供下一轮使用
                context.putExtension("_previousScoreCard", report);
            } else {
                log.error("[DesignerTestHarness] loop回滚次数耗尽({}), 最终评分={}", MAX_LOOPS, finalScore);
                context.putExtension("_designerTestLoopExhausted", true);
            }
        }

        // 8. 记录测试结果
        Map<String, Object> testResult = new LinkedHashMap<>();
        testResult.put("templateId", scoreCard.getTemplateId());
        testResult.put("finalScore", finalScore);
        testResult.put("passed", finalScore >= PASS_THRESHOLD);
        testResult.put("loopCount", getLoopCount(context));
        testResult.put("scoreCard", report);
        context.putExtension(EVENT_DESIGNER_TEST_RESULT, testResult);

        return previousResult;
    }

    // ===== 辅助方法 =====

    private Map<String, Object> loadTemplateExpectation(PipelineContext context) {
        Object template = context.getExtension("_domainTemplate");
        if (template instanceof Map) {
            return (Map<String, Object>) template;
        }
        return null;
    }

    private List<Map<String, Object>> extractActualComponents(PipelineResult result) {
        // 从genJson中提取组件列表
        String genJson = result.getGenJson();
        if (genJson == null || genJson.isEmpty()) return Collections.emptyList();
        try {
            JSONObject json = JSON.parseObject(genJson);
            List<Map<String, Object>> components = new ArrayList<>();
            extractComponentsRecursive(json, components);
            return components;
        } catch (Exception e) {
            log.warn("[DesignerTestHarness] 解析genJson失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private void extractComponentsRecursive(JSONObject json, List<Map<String, Object>> components) {
        if (json == null) return;
        components.add(new LinkedHashMap<>(json));
        // 递归提取children
        Object children = json.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof JSONObject) {
                    extractComponentsRecursive((JSONObject) child, components);
                }
            }
        }
    }

    private List<Map<String, Object>> extractActualFields(PipelineResult result) {
        // 从genJson中提取字段列表
        String genJson = result.getGenJson();
        if (genJson == null || genJson.isEmpty()) return Collections.emptyList();
        try {
            JSONObject json = JSON.parseObject(genJson);
            List<Map<String, Object>> fields = new ArrayList<>();
            extractFieldsRecursive(json, fields);
            return fields;
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private void extractFieldsRecursive(JSONObject json, List<Map<String, Object>> fields) {
        if (json == null) return;
        // 检查是否是字段组件（有key=INPUT/COMBOINPUT/LABEL等）
        String key = json.getString("key");
        if (key != null && isFieldComponent(key)) {
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("fieldType", key);
            field.put("target", json.get("target"));
            field.put("colSpan", json.get("colSpan"));
            field.put("caption", json.getString("caption"));
            field.put("alias", json.getString("alias"));
            fields.add(field);
        }
        Object children = json.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof JSONObject) {
                    extractFieldsRecursive((JSONObject) child, fields);
                }
            }
        }
    }

    private boolean isFieldComponent(String key) {
        return "INPUT".equals(key) || "COMBOINPUT".equals(key) || "LABEL".equals(key)
            || "CHECKBOX".equals(key) || "TEXTAREA".equals(key) || "DATEPICKER".equals(key);
    }

    private Map<String, Object> extractActualStyles(PipelineResult result) {
        Object styles = result.getExtension("_actualStyles");
        if (styles instanceof Map) return (Map<String, Object>) styles;
        return Collections.emptyMap();
    }

    private List<Map<String, Object>> extractActualEvents(PipelineResult result) {
        Object events = result.getExtension("_actualEvents");
        if (events instanceof List) return (List<Map<String, Object>>) events;
        return Collections.emptyList();
    }

    private Map<String, Object> extractActualBehaviors(PipelineResult result) {
        Object behaviors = result.getExtension("_actualBehaviors");
        if (behaviors instanceof Map) return (Map<String, Object>) behaviors;
        return Collections.emptyMap();
    }

    private int extractColFromLayout(Map<String, Object> templateData) {
        Object layout = templateData.get("layout");
        if (layout instanceof Map) {
            Object col = ((Map<String, Object>) layout).get("col");
            if (col instanceof Number) return ((Number) col).intValue();
        }
        return 2; // 默认双列
    }

    private int getLoopCount(PipelineContext context) {
        Object count = context.getExtension("_designerTestLoopCount");
        if (count instanceof Number) return ((Number) count).intValue();
        return 0;
    }
}
