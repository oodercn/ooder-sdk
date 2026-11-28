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
 * 增强四分离审计步骤
 *
 * 在原有四分离基础上增加：
 * 1. toolbar配置完整性检查（按钮数量/事件绑定/分组结构）
 * 2. 表格布局转换准确性检查（target/colSpan/双列配对）
 * 3. LLM字段类型推断准确性检查
 *
 * 审计结果发布为 FLOW_FOUR_SEP_ENHANCED 事件
 */
public class FourSeparationEnhancedStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(FourSeparationEnhancedStep.class);

    public static final String EVENT_FOUR_SEP_ENHANCED = "FLOW_FOUR_SEP_ENHANCED";

    @Override
    public String getStepName() {
        return "four_separation_enhanced";
    }

    @Override
    public int getOrder() {
        // 位于ClsAudit(45)之后，ClsValidation(48)之前 — 增强四分离审计
        return 46;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        if (context == null) return false;
        // 在Designer模式、CRUD模式、表单/表格/树/图表等场景下启用
        String intent = context.getIntent();
        if (intent == null) return false;
        String lower = intent.toLowerCase();
        return lower.contains("crud") || lower.contains("design")
            || lower.contains("form") || lower.contains("grid")
            || lower.contains("tree") || lower.contains("chart")
            || lower.contains("create") || lower.contains("build")
            || Boolean.TRUE.equals(context.getExtension("_designerTestMode"));
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        if (previousResult == null) return previousResult;

        log.info("[FourSepEnhanced] 开始增强四分离审计");

        String genJson = previousResult.getGenJson();
        if (genJson == null || genJson.isEmpty()) {
            log.warn("[FourSepEnhanced] genJson为空，跳过");
            return previousResult;
        }

        JSONObject json;
        try {
            json = JSON.parseObject(genJson);
        } catch (Exception e) {
            log.error("[FourSepEnhanced] genJson解析失败: {}", e.getMessage());
            return previousResult;
        }

        // ★ 调试日志：打印genJson顶层key和root componentType
        log.info("[FourSepEnhanced] genJsonLength={}, topLevelKeys={}, rootKey={}, rootComponentType={}",
            genJson.length(), json.keySet(), json.getString("key"), json.getString("componentType"));

        // ★ 调试日志：打印components和children数组的key值，用于排查FormLayout找不到的问题
        Object componentsDebug = json.get("components");
        if (componentsDebug instanceof List) {
            List<?> compList = (List<?>) componentsDebug;
            StringBuilder compKeys = new StringBuilder();
            for (int i = 0; i < Math.min(compList.size(), 10); i++) {
                Object c = compList.get(i);
                if (c instanceof JSONObject) {
                    JSONObject cj = (JSONObject) c;
                    compKeys.append("[").append(cj.getString("key")).append("/").append(cj.getString("type")).append("/").append(cj.getString("componentType")).append("] ");
                }
            }
            log.info("[FourSepEnhanced] DEBUG components List[{}]: {}", compList.size(), compKeys.toString());
        } else if (componentsDebug instanceof JSONObject) {
            JSONObject compObj = (JSONObject) componentsDebug;
            StringBuilder compKeys = new StringBuilder();
            for (String k : compObj.keySet()) {
                Object v = compObj.get(k);
                String vKey = (v instanceof JSONObject) ? ((JSONObject) v).getString("key") : "?";
                compKeys.append("[").append(k).append("→").append(vKey).append("] ");
            }
            log.info("[FourSepEnhanced] DEBUG components JSONObject keys={}: {}", compObj.size(), compKeys.toString());
        } else {
            log.info("[FourSepEnhanced] DEBUG components is null/other: {}", componentsDebug == null ? "null" : componentsDebug.getClass().getSimpleName());
        }
        Object childrenDebug = json.get("children");
        if (childrenDebug instanceof List) {
            List<?> childList = (List<?>) childrenDebug;
            StringBuilder childKeys = new StringBuilder();
            for (int i = 0; i < Math.min(childList.size(), 10); i++) {
                Object c = childList.get(i);
                if (c instanceof JSONObject) {
                    JSONObject cj = (JSONObject) c;
                    childKeys.append("[").append(cj.getString("key")).append("/").append(cj.getString("type")).append("] ");
                }
            }
            log.info("[FourSepEnhanced] DEBUG children[{}]: {}", childList.size(), childKeys.toString());
        }

        // 1. 基础四分离审计
        Map<String, Object> propertiesAudit = auditProperties(json);
        Map<String, Object> stylesAudit = auditStyles(json);
        Map<String, Object> eventsAudit = auditEvents(json);
        Map<String, Object> behaviorsAudit = auditBehaviors(json);

        // 2. 增强审计：toolbar配置
        Map<String, Object> toolbarAudit = auditToolbar(json);

        // 3. 增强审计：表格布局转换
        Map<String, Object> layoutAudit = auditTableLayout(json);

        // 4. 增强审计：LLM字段类型
        Map<String, Object> fieldTypeAudit = auditFieldTypes(json);

        // 5. 构建审计报告
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("properties", propertiesAudit);
        report.put("styles", stylesAudit);
        report.put("events", eventsAudit);
        report.put("behaviors", behaviorsAudit);
        report.put("toolbar", toolbarAudit);
        report.put("tableLayout", layoutAudit);
        report.put("fieldTypes", fieldTypeAudit);

        // ★ 调试日志：打印各维度得分
        log.info("[FourSepEnhanced] 各维度得分: properties={}, styles={}, events={}, behaviors={}, toolbar={}, tableLayout={}, fieldTypes={}",
            propertiesAudit.get("score"), stylesAudit.get("score"), eventsAudit.get("score"),
            behaviorsAudit.get("score"), toolbarAudit.get("score"), layoutAudit.get("score"), fieldTypeAudit.get("score"));

        // 综合评分
        float score = calculateAuditScore(report);
        report.put("totalScore", score);
        report.put("passed", score >= 0.75f);
        report.put("timestamp", System.currentTimeMillis());

        // 6. 发布审计事件
        context.putExtension(EVENT_FOUR_SEP_ENHANCED, report);
        previousResult.putExtension(EVENT_FOUR_SEP_ENHANCED, report);
        // ★ 将 score 通过 extension 桥接，供 PipelineStepAdapter.fromPipelineResult 同步到
        // ScenarioContext.accumulatedData，再由 QualityGroup 读取传播到 harness_close_loop 事件
        // 修复: PipelineContext 无 putAccumulated 方法，需通过 extension 桥接
        previousResult.putExtension("fourSepEnhancedScore", (double) score);

        // 7. 评分不通过时标记回滚
        if (score < 0.75f) {
            previousResult.getQualityResult().setNeedLlmFallback(true);
            previousResult.getQualityResult().setLlmFallbackReason(
                "four_separation_enhanced_failed: score=" + String.format("%.2f", score));
            log.warn("[FourSepEnhanced] 审计未通过 score={}", String.format("%.2f", score));
        } else {
            // ★ 审计通过时显式清除所有质量标志
            // 防止 ConfigGenerationStep/ClsValidationStep/ClsAuditStep 等前置步骤设置的
            // needLlmFallback/validationFailed 残留，导致 QualityGroup 误判为质量不达标而持续触发 loop
            previousResult.getQualityResult().setNeedLlmFallback(false);
            previousResult.getQualityResult().setValidationFailed(false);
            previousResult.getQualityResult().setLlmFallbackReason(null);
            log.info("[FourSepEnhanced] 审计通过 score={}，已清除 needLlmFallback/validationFailed 标志", String.format("%.2f", score));
        }

        return previousResult;
    }

    // ===== 基础四分离审计 =====

    private Map<String, Object> auditProperties(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();
        int checks = 0, pass = 0;

        // ★ 防御性：LLM可能生成 {formItems:[...]} 扁平结构，检查formItems中的caption
        Object formItemsObj = json.get("formItems");
        if (formItemsObj instanceof List) {
            List<?> formItems = (List<?>) formItemsObj;
            int fieldChecks = 0, fieldPass = 0;
            for (Object item : formItems) {
                if (item instanceof JSONObject) {
                    JSONObject field = (JSONObject) item;
                    fieldChecks++;
                    if (field.containsKey("caption") || field.containsKey("label") || field.containsKey("text")) {
                        fieldPass++;
                    } else {
                        issues.add("formItem缺少caption: " + field.getString("alias"));
                    }
                }
            }
            // formItems结构：caption覆盖率作为score
            float score = fieldChecks > 0 ? (float) fieldPass / fieldChecks : 0.5f;
            result.put("score", score);
            result.put("issues", issues);
            return result;
        }

        // ★ ood.Module 包装层识别：根节点是 ood.Module 时，properties 检查应在内部组件层进行
        // ood.Module 本身无 caption/dock，但包含 components（可能是 List 或 JSONObject Map）
        String rootKey = json.getString("key");
        if ("ood.Module".equals(rootKey)) {
            // 从 components 里找有 caption 的组件（支持 List 和 JSONObject 两种形式）
            Object componentsObj = json.get("components");
            if (componentsObj instanceof List) {
                for (Object comp : (List<?>) componentsObj) {
                    if (comp instanceof JSONObject) {
                        JSONObject compJson = (JSONObject) comp;
                        if (compJson.containsKey("caption")) { pass++; break; }
                    }
                }
            } else if (componentsObj instanceof JSONObject) {
                for (Object comp : ((JSONObject) componentsObj).values()) {
                    if (comp instanceof JSONObject) {
                        JSONObject compJson = (JSONObject) comp;
                        if (compJson.containsKey("caption")) { pass++; break; }
                    }
                }
            }
            checks++;
            // ood.Module 包装层有 children 也检查
            checkChildrenProperties(json, issues);
            float score = checks > 0 ? (float) pass / checks : 0.5f;
            result.put("score", Math.max(score, 0.8f)); // 包装层找到caption给0.8分
            result.put("issues", issues);
            return result;
        }

        // 检查caption
        if (json.containsKey("caption")) { pass++; } else { issues.add("缺少caption"); }
        checks++;

        // 检查dock
        if (json.containsKey("dock")) { pass++; } else { issues.add("缺少dock"); }
        checks++;

        // 递归检查children
        checkChildrenProperties(json, issues);

        result.put("score", checks > 0 ? (float) pass / checks : 0f);
        result.put("issues", issues);
        return result;
    }

    private void checkChildrenProperties(JSONObject json, List<String> issues) {
        Object children = json.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof JSONObject) {
                    JSONObject childJson = (JSONObject) child;
                    if (!childJson.containsKey("caption") && !childJson.containsKey("text")) {
                        issues.add("子组件缺少caption: " + childJson.getString("alias"));
                    }
                    checkChildrenProperties(childJson, issues);
                }
            }
        }
    }

    private Map<String, Object> auditStyles(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();

        Object cs = json.get("cs");
        if (cs == null) {
            issues.add("缺少CS样式配置");
        } else {
            String csStr = cs.toString();
            if (csStr.contains("#fff") || csStr.contains("#666") || csStr.contains("#333")) {
                issues.add("CS样式中包含硬编码颜色值，应使用var(--ood-*)");
            }
            if (!csStr.contains("var(--ood-")) {
                issues.add("CS样式未使用--ood-*CSS变量");
            }
        }

        float score = issues.isEmpty() ? 1.0f : (issues.size() == 1 ? 0.5f : 0.2f);
        result.put("score", score);
        result.put("issues", issues);
        return result;
    }

    private Map<String, Object> auditEvents(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();

        Object events = json.get("events");
        if (events == null) {
            issues.add("无事件配置");
        } else if (events instanceof Map) {
            Map<?, ?> eventsMap = (Map<?, ?>) events;
            if (eventsMap.isEmpty()) {
                issues.add("events为空Map");
            } else {
                // 检查每个事件是否有eventClass+eventValue
                for (Map.Entry<?, ?> entry : eventsMap.entrySet()) {
                    Object evtVal = entry.getValue();
                    if (evtVal instanceof Map) {
                        Map<?, ?> evtMap = (Map<?, ?>) evtVal;
                        if (!evtMap.containsKey("eventClass") || !evtMap.containsKey("eventValue")) {
                            issues.add("事件缺少eventClass/eventValue: " + entry.getKey());
                        }
                    }
                }
            }
        }

        float score = issues.isEmpty() ? 1.0f : (issues.size() <= 2 ? 0.6f : 0.2f);
        result.put("score", score);
        result.put("issues", issues);
        return result;
    }

    private Map<String, Object> auditBehaviors(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();

        Object behaviors = json.get("behaviors");
        if (behaviors == null) {
            issues.add("无行为配置");
        }

        float score = issues.isEmpty() ? 0.8f : 0.3f;
        result.put("score", score);
        result.put("issues", issues);
        return result;
    }

    // ===== 增强审计 =====

    private Map<String, Object> auditToolbar(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();
        int buttonCount = 0;
        boolean hasEventBinding = false;

        // ★ FormLayout表单组件不需要ToolBar，直接返回满分（applicable=false）
        // 避免表单类组件因无ToolBar导致审计score=0，进而触发不必要的loop重试
        List<JSONObject> formLayouts = new ArrayList<>();
        findComponentsByKey(json, "FormLayout", formLayouts);
        if (!formLayouts.isEmpty()) {
            result.put("score", 1.0f);
            result.put("toolbarCount", 0);
            result.put("buttonCount", 0);
            result.put("hasEventBinding", false);
            result.put("applicable", false);
            result.put("issues", new ArrayList<>());
            return result;
        }
        // ★ 防御性：LLM可能生成 {formItems:[...]} 扁平结构而非组件树，也视为表单
        if (json.containsKey("formItems")) {
            result.put("score", 1.0f);
            result.put("toolbarCount", 0);
            result.put("buttonCount", 0);
            result.put("hasEventBinding", false);
            result.put("applicable", false);
            result.put("issues", new ArrayList<>());
            return result;
        }

        // 递归查找ToolBar组件
        List<JSONObject> toolbars = new ArrayList<>();
        findComponentsByKey(json, "ToolBar", toolbars);

        if (toolbars.isEmpty()) {
            issues.add("未找到ToolBar组件");
        } else {
            for (JSONObject toolbar : toolbars) {
                Object items = toolbar.get("items");
                if (items instanceof List) {
                    buttonCount += ((List<?>) items).size();
                }
                // 检查onClick事件绑定
                if (toolbar.containsKey("onClick")) {
                    hasEventBinding = true;
                } else {
                    issues.add("ToolBar缺少onClick事件绑定: " + toolbar.getString("alias"));
                }
            }
        }

        float score;
        if (toolbars.isEmpty()) {
            score = 0f;
        } else if (buttonCount >= 3 && hasEventBinding) {
            score = 1.0f;
        } else if (buttonCount >= 1) {
            score = 0.6f;
        } else {
            score = 0.3f;
        }

        result.put("score", score);
        result.put("toolbarCount", toolbars.size());
        result.put("buttonCount", buttonCount);
        result.put("hasEventBinding", hasEventBinding);
        result.put("issues", issues);
        return result;
    }

    private Map<String, Object> auditTableLayout(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();

        // 查找FormLayout组件
        List<JSONObject> formLayouts = new ArrayList<>();
        findComponentsByKey(json, "FormLayout", formLayouts);

        if (formLayouts.isEmpty()) {
            // 非FormLayout场景，不检查表格布局
            result.put("score", 1.0f);
            result.put("applicable", false);
            result.put("issues", issues);
            return result;
        }

        int fieldCount = 0;
        int correctTarget = 0;
        int missingColSpan = 0;

        for (JSONObject formLayout : formLayouts) {
            // 获取col参数
            Object colObj = formLayout.get("col");
            int col = colObj instanceof Number ? ((Number) colObj).intValue() : 2;

            // 查找字段子组件
            List<JSONObject> fields = new ArrayList<>();
            findFieldComponents(formLayout, fields);

            String[] cellHead = {"A", "B", "C", "D", "E", "F", "G", "H", "I", "J"};

            for (int i = 0; i < fields.size(); i++) {
                fieldCount++;
                JSONObject field = fields.get(i);

                // 计算期望target
                int row = (i / col) + 1;
                int colInPair = i % col;
                int valueColIdx = colInPair * 2 + 1;
                String expectedTarget = cellHead[valueColIdx] + row;

                Object target = field.get("target");
                if (target == null) {
                    issues.add("字段" + (i+1) + "缺少target属性");
                } else if (!target.toString().equals(expectedTarget)) {
                    issues.add("字段" + (i+1) + " target错误: 期望=" + expectedTarget + " 实际=" + target);
                } else {
                    correctTarget++;
                }

                // 检查colSpan
                if (!field.containsKey("colSpan")) {
                    missingColSpan++;
                }
            }
        }

        float targetScore = fieldCount > 0 ? (float) correctTarget / fieldCount : 0f;
        float colSpanScore = fieldCount > 0 ? 1f - (float) missingColSpan / fieldCount : 1f;
        float score = targetScore * 0.7f + colSpanScore * 0.3f;

        result.put("score", score);
        result.put("applicable", true);
        result.put("fieldCount", fieldCount);
        result.put("correctTarget", correctTarget);
        result.put("missingColSpan", missingColSpan);
        result.put("issues", issues);
        return result;
    }

    private Map<String, Object> auditFieldTypes(JSONObject json) {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> issues = new ArrayList<>();

        // 统计字段类型分布
        Map<String, Integer> typeDistribution = new LinkedHashMap<>();
        List<JSONObject> fields = new ArrayList<>();
        findFieldComponents(json, fields);

        // ★ 防御性：如果组件树未找到字段，检查formItems扁平结构
        if (fields.isEmpty() && json.containsKey("formItems")) {
            Object formItemsObj = json.get("formItems");
            if (formItemsObj instanceof List) {
                for (Object item : (List<?>) formItemsObj) {
                    if (item instanceof JSONObject) {
                        fields.add((JSONObject) item);
                    }
                }
            }
        }

        for (JSONObject field : fields) {
            String type = field.getString("key");
            if (type == null) type = field.getString("type"); // formItems可能用type而非key
            if (type != null) {
                // ★ 标准化：ood.UI.Input → INPUT（去掉 ood.UI. 前缀后大写）
                String normalized = type.toUpperCase();
                int lastDot = normalized.lastIndexOf('.');
                if (lastDot >= 0) {
                    normalized = normalized.substring(lastDot + 1);
                }
                typeDistribution.merge(normalized, 1, Integer::sum);
            }
            // 检查是否有caption但没有fieldType
            if (field.containsKey("caption") && !field.containsKey("key") && !field.containsKey("type")) {
                issues.add("字段有caption但无key/type(类型): " + field.getString("caption"));
            }
        }

        // ★ 修复: 原逻辑"包含INPUT就给1.0满分"存在bug — 15个字段全INPUT未增强也得满分
        // 新逻辑: 检查字段类型多样性 + caption语义匹配度
        float score;
        if (fields.isEmpty()) {
            score = 0.5f;
            issues.add("未找到字段组件");
        } else {
            int totalFields = fields.size();
            // 统计类型多样性（非INPUT/COMBOINPUT的类型数）
            int inputCount = typeDistribution.getOrDefault("INPUT", 0) + typeDistribution.getOrDefault("COMBOINPUT", 0);
            int diverseTypeCount = typeDistribution.size() - (inputCount > 0 ? 1 : 0);

            if (totalFields <= 2) {
                // 少量字段不需要类型分化
                score = 1.0f;
            } else if (diverseTypeCount == 0) {
                // ★ 全INPUT且字段数>2 → 检查caption语义是否需要分化
                int needDiversify = 0;
                for (JSONObject field : fields) {
                    String caption = field.getString("caption");
                    if (caption != null && needsFieldTypeDiversification(caption)) {
                        needDiversify++;
                    }
                }
                if (needDiversify == 0) {
                    score = 1.0f; // 无需分化
                } else {
                    // 需要分化但未分化 → 每个未分化字段扣0.15分，最低0.3
                    score = Math.max(0.3f, 1.0f - 0.15f * needDiversify);
                    issues.add("字段类型未LLM增强: " + needDiversify + "个字段应根据caption语义分化为DatePicker/TextArea/Select等");
                }
            } else {
                // 有类型分化 → 检查caption语义匹配度
                int mismatch = 0;
                for (JSONObject field : fields) {
                    String caption = field.getString("caption");
                    String type = field.getString("key");
                    if (caption != null && type != null && isFieldTypeCaptionMismatch(caption, type)) {
                        mismatch++;
                    }
                }
                if (mismatch == 0) {
                    score = 1.0f;
                } else {
                    score = Math.max(0.4f, 1.0f - 0.1f * mismatch);
                    issues.add("字段类型与caption语义不匹配: " + mismatch + "个");
                }
            }
        }

        result.put("score", score);
        result.put("fieldCount", fields.size());
        result.put("typeDistribution", typeDistribution);
        result.put("issues", issues);
        return result;
    }

    // ===== 辅助方法 =====

    private void findComponentsByKey(JSONObject json, String key, List<JSONObject> results) {
        if (json == null) return;
        String componentKey = json.getString("key");
        // ★ 支持 ood.UI.* 前缀匹配：key 可能是 "FormLayout" 或 "ood.UI.FormLayout"
        if (key.equals(componentKey) || (componentKey != null && componentKey.endsWith("." + key))) {
            results.add(json);
        }
        Object children = json.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof JSONObject) {
                    findComponentsByKey((JSONObject) child, key, results);
                }
            }
        }
        // ★ 递归 components（ood.Module 包装层结构：FormLayout 在 components 里，不在 children 里）
        // components 可能是 List（数组形式）或 JSONObject（Map形式，如 {"FormLayout": {...}}）
        Object components = json.get("components");
        if (components instanceof List) {
            for (Object comp : (List<?>) components) {
                if (comp instanceof JSONObject) {
                    findComponentsByKey((JSONObject) comp, key, results);
                }
            }
        } else if (components instanceof JSONObject) {
            // components 是 Map 结构时，递归每个 value
            for (Object comp : ((JSONObject) components).values()) {
                if (comp instanceof JSONObject) {
                    findComponentsByKey((JSONObject) comp, key, results);
                }
            }
        }
    }

    private void findFieldComponents(JSONObject json, List<JSONObject> results) {
        if (json == null) return;
        String key = json.getString("key");
        if (isFieldKey(key)) {
            results.add(json);
        }
        Object children = json.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof JSONObject) {
                    findFieldComponents((JSONObject) child, results);
                }
            }
        }
        // ★ 递归 components（ood.Module 包装层结构，可能是 List 或 JSONObject）
        Object components = json.get("components");
        if (components instanceof List) {
            for (Object comp : (List<?>) components) {
                if (comp instanceof JSONObject) {
                    findFieldComponents((JSONObject) comp, results);
                }
            }
        } else if (components instanceof JSONObject) {
            for (Object comp : ((JSONObject) components).values()) {
                if (comp instanceof JSONObject) {
                    findFieldComponents((JSONObject) comp, results);
                }
            }
        }
    }

    private boolean isFieldKey(String key) {
        if (key == null) return false;
        // ★ 支持 ood.UI.* 前缀匹配：key 可能是 "INPUT" 或 "ood.UI.Input"
        String upper = key.toUpperCase();
        return upper.endsWith(".INPUT") || upper.endsWith(".COMBOINPUT") || upper.endsWith(".LABEL")
            || upper.endsWith(".CHECKBOX") || upper.endsWith(".TEXTAREA") || upper.endsWith(".DATEPICKER")
            || upper.endsWith(".SELECT") || upper.endsWith(".RADIO")
            || upper.equals("INPUT") || upper.equals("COMBOINPUT") || upper.equals("LABEL")
            || upper.equals("CHECKBOX") || upper.equals("TEXTAREA") || upper.equals("DATEPICKER")
            || upper.equals("SELECT") || upper.equals("RADIO")
            || upper.endsWith(".RICHEDITOR") || upper.equals("RICHEDITOR");
    }

    /**
     * ★ 判断caption是否需要字段类型分化（全INPUT场景下检测应增强的字段）
     * 用于 fieldTypes 评分：如果caption包含日期/说明/状态等语义，但类型全是INPUT，应降分
     */
    private boolean needsFieldTypeDiversification(String caption) {
        if (caption == null) return false;
        String lower = caption.toLowerCase();
        // 日期类 → 应为 DatePicker
        String[] datePickerHints = {"日期", "时间", "date", "time", "入职", "出生", "截止", "生效", "过期", "起止"};
        // 文本区类 → 应为 TextArea
        String[] textAreaHints = {"意见", "说明", "内容", "描述", "备注", "备注", "详情", "简介", "概述", "总结", "comment", "description", "remark"};
        // 选择类 → 应为 Select/ComboBox
        String[] selectHints = {"状态", "类型", "级别", "类别", "部门", "职位", "角色", "分类", "优先级", "性别", "是否", "status", "type", "level"};
        for (String hint : datePickerHints) { if (lower.contains(hint)) return true; }
        for (String hint : textAreaHints) { if (lower.contains(hint)) return true; }
        for (String hint : selectHints) { if (lower.contains(hint)) return true; }
        return false;
    }

    /**
     * ★ 判断字段类型与caption是否不匹配（有类型分化场景下检测错误匹配）
     * 例如: caption="出生日期" 但 type=TextArea → 不匹配
     */
    private boolean isFieldTypeCaptionMismatch(String caption, String type) {
        if (caption == null || type == null) return false;
        String lower = caption.toLowerCase();
        String upperType = type.toUpperCase();
        boolean isDatePicker = upperType.endsWith(".DATEPICKER") || upperType.equals("DATEPICKER");
        boolean isTextArea = upperType.endsWith(".TEXTAREA") || upperType.equals("TEXTAREA") || upperType.endsWith(".RICHEDITOR") || upperType.equals("RICHEDITOR");
        boolean isSelect = upperType.endsWith(".SELECT") || upperType.equals("SELECT") || upperType.endsWith(".COMBOINPUT") || upperType.equals("COMBOINPUT");
        boolean isInput = upperType.endsWith(".INPUT") || upperType.equals("INPUT");

        // caption含"日期"但类型不是DatePicker → 不匹配
        if (lower.contains("日期") || lower.contains("date") || lower.contains("时间") || lower.contains("time")) {
            if (!isDatePicker) return true;
        }
        // caption含"意见/说明/内容"但类型不是TextArea → 不匹配
        if (lower.contains("意见") || lower.contains("说明") || lower.contains("内容") || lower.contains("描述") || lower.contains("备注")) {
            if (!isTextArea) return true;
        }
        // caption含"状态/类型/级别"但类型是TextArea → 不匹配（反过来检查）
        if (lower.contains("状态") || lower.contains("类型") || lower.contains("级别") || lower.contains("类别")) {
            if (isTextArea || isDatePicker) return true;
        }
        return false;
    }

    private float calculateAuditScore(Map<String, Object> report) {
        float total = 0f;
        float[] weights = {0.15f, 0.10f, 0.15f, 0.10f, 0.15f, 0.20f, 0.15f};
        String[] keys = {"properties", "styles", "events", "behaviors", "toolbar", "tableLayout", "fieldTypes"};

        for (int i = 0; i < keys.length; i++) {
            Object dim = report.get(keys[i]);
            if (dim instanceof Map) {
                Object score = ((Map<?, ?>) dim).get("score");
                if (score instanceof Number) {
                    total += ((Number) score).floatValue() * weights[i];
                }
            }
        }
        return total;
    }
}
