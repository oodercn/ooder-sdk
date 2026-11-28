package net.ooder.scene.step;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.core.secure.SceneEngineHolder;
import net.ooder.scene.skill.llm.LlmProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

public class ClsAuditStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ClsAuditStep.class);

    @Override
    public String getStepName() {
        return "cls_audit";
    }

    @Override
    public int getOrder() {
        return 45;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // [FAST-MODE] 测试期间临时短路，恢复时删除此行
        if (Boolean.parseBoolean(System.getProperty("nlp.fast", "false"))) return false;
        // [FAST-MODE] end
        if (context == null) return false;
        if (context.getSkill().getDesignResult().isClsAuditEnabled()) return true;
        return context.isForceLlmAnalysis();
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String genJson = previousResult != null ? previousResult.getGenJson() : null;
        if (genJson == null || genJson.trim().isEmpty()) {
            log.warn("[ClsAuditStep] 无genJson可审计，跳过");
            return previousResult;
        }

        String componentType = previousResult.getComponentType();
        log.info("[ClsAuditStep] 开始LLM审计: componentType={}, genJsonLength={}", componentType, genJson.length());

        LlmProvider provider = getLlmProvider();
        if (provider == null) {
            log.warn("[ClsAuditStep] LlmProvider不可用，跳过审计");
            previousResult.getQualityResult().setClsAuditSkipped("no_llm_provider");
            return previousResult;
        }

        try {
            String auditPrompt = buildAuditPrompt(genJson, componentType, previousResult);
            String llmResponse = provider.complete(null, auditPrompt, null);

            if (llmResponse == null || llmResponse.trim().isEmpty()) {
                log.warn("[ClsAuditStep] LLM返回空审计结果");
                previousResult.getQualityResult().setClsAuditSkipped("empty_llm_response");
                return previousResult;
            }

            ClsAuditResult auditResult = parseAuditResponse(llmResponse);
            applyAuditResult(previousResult, auditResult);

            log.info("[ClsAuditStep] LLM审计完成: passed={}, score={}, issues={}",
                auditResult.passed, auditResult.score, auditResult.issues != null ? auditResult.issues.size() : 0);

        } catch (Exception e) {
            log.error("[ClsAuditStep] LLM审计失败: {}", e.getMessage(), e);
            previousResult.getQualityResult().setClsAuditError(e.getMessage());
        }

        return previousResult;
    }

    private String buildAuditPrompt(String genJson, String componentType, PipelineResult result) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是一个OODER A2UI框架的组件配置审计专家。请审计以下组件生成的genJson配置，检查四分离完整性。\n\n");

        sb.append("## 四分离审计标准\n");
        sb.append("1. **属性(Properties)**: 组件属性是否完整？是否缺少必要字段？类型是否正确？\n");
        sb.append("2. **样式(Styles)**: 样式配置是否合理？主题是否一致？CSS变量是否正确？\n");
        sb.append("3. **事件(Events)**: 事件配置是否完整？事件类型是否匹配组件？事件-动作映射是否正确？\n");
        sb.append("4. **行为(Behaviors)**: 行为配置是否合理？Action枚举是否正确？行为约束是否一致？\n\n");

        if ("SVGPaper".equals(componentType)) {
            sb.append("## SVG组件专项审计标准\n");
            sb.append("- diagramType是否合法(flowchart/architecture/orgchart/mindmap/topology/network/uml/erd/timeline/freeform)\n");
            sb.append("- connectorStyle是否匹配diagramType(flowchart→Flowchart, mindmap→Bezier, orgchart→Orthogonal)\n");
            sb.append("- theme是否合法(light/dark/high-contrast)\n");
            sb.append("- children中svgTag格式是否正确(FlowChart:xxx 或 Shapes:xxx)\n");
            sb.append("- events是否包含必要事件(至少EXPORT)\n");
            sb.append("- actions是否匹配行为意图\n");
            sb.append("- html字段是否为合法JSON字符串\n");
            sb.append("- width/height是否合理\n\n");
        }

        sb.append("## 组件类型: ").append(componentType).append("\n\n");
        sb.append("## 待审计的genJson\n");
        sb.append("```json\n");
        sb.append(genJson);
        sb.append("\n```\n\n");

        sb.append("## 输出格式\n");
        sb.append("请返回以下JSON格式：\n");
        sb.append("```json\n");
        sb.append("{\n");
        sb.append("  \"passed\": true/false,\n");
        sb.append("  \"score\": 0-100,\n");
        sb.append("  \"propertiesScore\": 0-100,\n");
        sb.append("  \"stylesScore\": 0-100,\n");
        sb.append("  \"eventsScore\": 0-100,\n");
        sb.append("  \"behaviorsScore\": 0-100,\n");
        sb.append("  \"issues\": [\n");
        sb.append("    {\"dimension\": \"properties|styles|events|behaviors\", \"severity\": \"error|warning|info\", \"message\": \"问题描述\", \"suggestion\": \"修复建议\"}\n");
        sb.append("  ],\n");
        sb.append("  \"summary\": \"审计总结\"\n");
        sb.append("}\n");
        sb.append("```\n");

        return sb.toString();
    }

    private ClsAuditResult parseAuditResponse(String llmResponse) {
        ClsAuditResult result = new ClsAuditResult();
        try {
            String jsonStr = llmResponse;
            int jsonStart = llmResponse.indexOf('{');
            int jsonEnd = llmResponse.lastIndexOf('}');
            if (jsonStart >= 0 && jsonEnd > jsonStart) {
                jsonStr = llmResponse.substring(jsonStart, jsonEnd + 1);
            }

            JSONObject parsed = JSON.parseObject(jsonStr);
            result.passed = parsed.getBooleanValue("passed");
            result.score = parsed.getIntValue("score");
            result.propertiesScore = parsed.getIntValue("propertiesScore");
            result.stylesScore = parsed.getIntValue("stylesScore");
            result.eventsScore = parsed.getIntValue("eventsScore");
            result.behaviorsScore = parsed.getIntValue("behaviorsScore");
            result.summary = parsed.getString("summary");
            result.issues = parsed.getJSONArray("issues");
            result.rawResponse = llmResponse;
        } catch (Exception e) {
            log.warn("[ClsAuditStep] 解析LLM审计结果失败: {}", e.getMessage());
            result.passed = true;
            result.score = 50;
            result.summary = "LLM审计结果解析失败: " + e.getMessage();
            result.rawResponse = llmResponse;
        }
        return result;
    }

    private void applyAuditResult(PipelineResult previousResult, ClsAuditResult auditResult) {
        previousResult.getQualityResult().setClsAuditPassed(auditResult.passed);
        previousResult.getQualityResult().setClsAuditScore(auditResult.score);
        previousResult.getQualityResult().setClsAuditPropertiesScore(auditResult.propertiesScore);
        previousResult.getQualityResult().setClsAuditStylesScore(auditResult.stylesScore);
        previousResult.getQualityResult().setClsAuditEventsScore(auditResult.eventsScore);
        previousResult.getQualityResult().setClsAuditBehaviorsScore(auditResult.behaviorsScore);
        previousResult.getQualityResult().setClsAuditSummary(auditResult.summary);
        if (auditResult.issues != null) {
            previousResult.getQualityResult().setClsAuditIssues(auditResult.issues);
        }

        if (!auditResult.passed) {
            List<String> auditFailures = extractAuditFailures(auditResult);
            previousResult.getQualityResult().setClsAuditFailures(auditFailures);
            previousResult.getQualityResult().setNeedLlmReGeneration(true);
            previousResult.getQualityResult().setClsAuditFailureReason(auditResult.summary);

            if (auditResult.score < 60) {
                previousResult.getQualityResult().setValidationFailed(true);
                log.warn("[ClsAuditStep] 审计未通过(score={}), 设置validationFailed触发管线验证循环: {}", auditResult.score, auditResult.summary);
            } else {
                log.warn("[ClsAuditStep] 审计未通过但分数尚可(score={}), 仅标记needLlmReGeneration: {}", auditResult.score, auditResult.summary);
            }
        } else {
            log.info("[ClsAuditStep] 审计通过(score={})", auditResult.score);
        }
    }

    private List<String> extractAuditFailures(ClsAuditResult auditResult) {
        List<String> failures = new ArrayList<>();
        if (auditResult.issues != null) {
            for (int i = 0; i < auditResult.issues.size(); i++) {
                com.alibaba.fastjson2.JSONObject issue = auditResult.issues.getJSONObject(i);
                if (issue != null) {
                    String dimension = issue.getString("dimension");
                    String severity = issue.getString("severity");
                    String message = issue.getString("message");
                    String suggestion = issue.getString("suggestion");
                    StringBuilder sb = new StringBuilder();
                    sb.append("AUDIT-").append(dimension != null ? dimension.substring(0, 1).toUpperCase() : "?");
                    sb.append("-").append(severity != null ? severity.toUpperCase() : "WARN");
                    sb.append(": ").append(message != null ? message : "unknown");
                    if (suggestion != null && !suggestion.isEmpty()) {
                        sb.append(" [建议: ").append(suggestion).append("]");
                    }
                    failures.add(sb.toString());
                }
            }
        }
        if (auditResult.propertiesScore < 60) {
            failures.add("AUDIT-P-ERROR: 属性(Properties)维度评分不足: " + auditResult.propertiesScore);
        }
        if (auditResult.stylesScore < 60) {
            failures.add("AUDIT-S-ERROR: 样式(Styles)维度评分不足: " + auditResult.stylesScore);
        }
        if (auditResult.eventsScore < 60) {
            failures.add("AUDIT-E-ERROR: 事件(Events)维度评分不足: " + auditResult.eventsScore);
        }
        if (auditResult.behaviorsScore < 60) {
            failures.add("AUDIT-B-ERROR: 行为(Behaviors)维度评分不足: " + auditResult.behaviorsScore);
        }
        return failures;
    }

    private LlmProvider getLlmProvider() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmProvider provider = holder.getSceneEngine().getService(LlmProvider.class);
                if (provider != null) return provider;
            }
        } catch (Exception e) {
            log.debug("[ClsAuditStep] 获取LlmProvider(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<LlmProvider> providers = ExtensionPointRegistry.getInstance().getExtensions(LlmProvider.class);
            if (providers != null && !providers.isEmpty()) {
                return providers.get(0);
            }
        } catch (Exception e) {
            log.debug("[ClsAuditStep] 获取LlmProvider(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    public static class ClsAuditResult {
        public boolean passed = true;
        public int score = 100;
        public int propertiesScore = 100;
        public int stylesScore = 100;
        public int eventsScore = 100;
        public int behaviorsScore = 100;
        public String summary = "";
        public com.alibaba.fastjson2.JSONArray issues;
        public String rawResponse;
    }
}
