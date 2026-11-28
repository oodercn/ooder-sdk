package net.ooder.scene.skill.entity;

import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ★ 通用字段提取 Skill — 从文本中按配置规则提取结构化字段，替代专利专用 PatentFieldExtractor。
 *
 * <p><b>架构声明：</b></p>
 * <blockquote>
 *   <b>不绑定任何特定业务（如专利）</b>，所有提取规则通过以下优先级加载：
 *   <ol>
 *     <li>从流程定义 config.fieldExtractionRules 加载（活动级配置）</li>
 *     <li>从流程定义 knowledgeBindings.fieldExtraction 引用加载（公共规则库）</li>
 *     <li>降级到内置通用规则（按文本结构特征提取）</li>
 *   </ol>
 *   支持的提取策略：REGEX（正则匹配）/ KEYWORD（关键词定位）/ SECTION（章节提取）/ HYBRID（混合）。
 * </blockquote>
 *
 * <p><b>与 PatentFieldExtractor 的区别：</b></p>
 * <table>
 *   <tr><th>维度</th><th>PatentFieldExtractor</th><th>FieldExtractorSkill（通用）</th></tr>
 *   <tr><td>类型</td><td>普通 Component</td><td>NlpSkill（可注册到流程）</td></tr>
 *   <tr><td>规则来源</td><td>DomainRegistryService + 硬编码专利字段</td><td>流程定义 config + knowledgeBindings + 内置通用</td></tr>
 *   <tr><td>适用场景</td><td>仅专利字段（title/abstract/claims/...）</td><td>任意业务字段（按规则配置）</td></tr>
 *   <tr><td>输出</td><td>ExtractedFields 强类型</td><td>Map&lt;String,Object&gt; 通用结构</td></tr>
 * </table>
 *
 * <p><b>规则配置格式（流程定义 config.fieldExtractionRules）：</b></p>
 * <pre>
 * "config": {
 *   "fieldExtractionRules": [
 *     {
 *       "fieldName": "title",
 *       "strategy": "REGEX",
 *       "pattern": "(?:标题|名称|Title)[:：\\\\s]*(.+?)(?:\\\\n|$)",
 *       "groupIndex": 1,
 *       "required": true
 *     },
 *     {
 *       "fieldName": "applicant",
 *       "strategy": "KEYWORD",
 *       "keywords": ["申请人", "申请方", "Applicant"],
 *       "valueExtractor": "(?:.+?)(?:是|为|:|：)\\\\s*(.+?)(?:\\\\n|$)",
 *       "required": false
 *     }
 *   ]
 * }
 * </pre>
 *
 * @author ooder
 * @since 3.2.0
 */
@Component
public class FieldExtractorSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_field_extract"; }

    private static final Logger log = LoggerFactory.getLogger(FieldExtractorSkill.class);

    @Override
    @SuppressWarnings("unchecked")
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        // ★ Step1: 获取待提取文本 — 优先从附件解析结果获取
        String text = getSourceText(extensions);
        if (text == null || text.isEmpty()) {
            log.warn("[FieldExtractor] 无源文本，跳过字段提取");
            return success();
        }

        // 统一行尾
        text = text.replace("\r\n", "\n").replace("\r", "\n");
        log.info("[FieldExtractor] 开始字段提取: textLength={}", text.length());

        // ★ Step2: 加载提取规则（按优先级）
        List<Map<String, Object>> rules = loadExtractionRules(extensions);
        log.info("[FieldExtractor] 加载规则数: {}", rules.size());

        // ★ Step3: 执行规则提取
        Map<String, Object> extractedFields = new LinkedHashMap<>();
        int successCount = 0;
        int failureCount = 0;

        for (Map<String, Object> rule : rules) {
            String fieldName = (String) rule.get("fieldName");
            String strategy = (String) rule.getOrDefault("strategy", "REGEX");
            boolean required = Boolean.TRUE.equals(rule.get("required"));

            try {
                String value = extractByStrategy(text, rule, strategy);
                if (value != null && !value.isEmpty()) {
                    extractedFields.put(fieldName, value);
                    successCount++;
                    log.info("[FieldExtractor] 字段 {} 提取成功: {} chars", fieldName, value.length());
                } else {
                    if (required) {
                        log.warn("[FieldExtractor] 必填字段 {} 提取失败", fieldName);
                    }
                    failureCount++;
                }
            } catch (Exception e) {
                log.warn("[FieldExtractor] 字段 {} 提取异常: {}", fieldName, e.getMessage());
                failureCount++;
            }
        }

        // ★ Step4: 产出 extractedFields 到 extensions
        extensions.put("extractedFields", extractedFields);
        extensions.put("_extractedFields", extractedFields); // ★ 兼容下游 _parsedFields 读取
        extensions.put("extractedFieldCount", successCount);

        // ★ Step5: 同步到 EntityResult.fields 供下游消费
        if (res != null && res.getEntityResult() != null && !extractedFields.isEmpty()) {
            res.getEntityResult().setFieldsAsString(new ArrayList<>(extractedFields.keySet()));
        }

        // ★ Step6: 发布 FIELD_EXTRACTED 事件
        publishFieldExtractedEvent(extensions, extractedFields.size(), successCount, failureCount);

        log.info("[FieldExtractor] 字段提取完成: success={}, failure={}, total={}",
            successCount, failureCount, extractedFields.size());
        return success();
    }

    /**
     * 获取源文本 — 优先从附件解析结果读取
     */
    private String getSourceText(Map<String, Object> extensions) {
        // 优先级1: rawText（来自附件上传）
        Object rawTextObj = extensions.get("rawText");
        if (rawTextObj instanceof String && !((String) rawTextObj).isEmpty()) {
            return (String) rawTextObj;
        }
        // 优先级2: attachmentContent
        Object attachmentContent = extensions.get("attachmentContent");
        if (attachmentContent instanceof String && !((String) attachmentContent).isEmpty()) {
            return (String) attachmentContent;
        }
        // 优先级3: query（用户输入）
        Object queryObj = extensions.get("query");
        if (queryObj instanceof String && !((String) queryObj).isEmpty()) {
            String query = (String) queryObj;
            // 仅当 query 较长时才作为提取源
            if (query.length() > 50) return query;
        }
        return null;
    }

    /**
     * 按优先级加载提取规则
     */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadExtractionRules(Map<String, Object> extensions) {
        // 优先级1：从流程定义 config.fieldExtractionRules 加载
        Object rulesObj = extensions.get("fieldExtractionRules");
        if (rulesObj instanceof List) {
            try {
                List<Map<String, Object>> rules = (List<Map<String, Object>>) rulesObj;
                if (!rules.isEmpty()) return rules;
            } catch (ClassCastException ignored) {}
        }

        // 优先级2：从 knowledgeBindings.fieldExtraction 引用加载（暂未实现 VFS 集成）
        Object bindingRef = extensions.get("fieldExtractionRef");
        if (bindingRef != null) {
            // TODO: 从 knowledge/shared/{bindingRef}.json 加载
            log.info("[FieldExtractor] fieldExtractionRef={} 暂未实现 VFS 加载，降级到内置规则", bindingRef);
        }

        // 优先级3：内置通用规则
        return getBuiltinRules();
    }

    /**
     * 内置通用规则 — 基于常见文档结构提取
     */
    private List<Map<String, Object>> getBuiltinRules() {
        List<Map<String, Object>> rules = new ArrayList<>();

        // 标题
        Map<String, Object> titleRule = new LinkedHashMap<>();
        titleRule.put("fieldName", "title");
        titleRule.put("strategy", "REGEX");
        titleRule.put("pattern", "(?:标题|名称|Title|Subject)[:：\\s]*(.+?)(?:\\n|$)");
        titleRule.put("groupIndex", 1);
        titleRule.put("required", false);
        rules.add(titleRule);

        // 摘要
        Map<String, Object> abstractRule = new LinkedHashMap<>();
        abstractRule.put("fieldName", "abstract");
        abstractRule.put("strategy", "REGEX");
        abstractRule.put("pattern", "(?:摘要|简介|Abstract|Summary)[:：\\s]*([\\s\\S]+?)(?=(?:关键词|关键字|Keywords|正文|主体|第[一二三四五]部分|$))");
        abstractRule.put("groupIndex", 1);
        abstractRule.put("required", false);
        rules.add(abstractRule);

        // 日期
        Map<String, Object> dateRule = new LinkedHashMap<>();
        dateRule.put("fieldName", "date");
        dateRule.put("strategy", "REGEX");
        dateRule.put("pattern", "(\\d{4}[年/-]\\d{1,2}[月/-]\\d{1,2}[日]?)");
        dateRule.put("groupIndex", 1);
        dateRule.put("required", false);
        rules.add(dateRule);

        // 编号
        Map<String, Object> idRule = new LinkedHashMap<>();
        idRule.put("fieldName", "docId");
        idRule.put("strategy", "REGEX");
        idRule.put("pattern", "(?:编号|文号|No\\.|ID)[:：\\s]*([A-Za-z0-9\\-]+)");
        idRule.put("groupIndex", 1);
        idRule.put("required", false);
        rules.add(idRule);

        // 作者/负责人
        Map<String, Object> authorRule = new LinkedHashMap<>();
        authorRule.put("fieldName", "author");
        authorRule.put("strategy", "KEYWORD");
        authorRule.put("keywords", Arrays.asList("作者", "负责人", "撰写人", "Author"));
        authorRule.put("valueExtractor", "(?:.+?)(?:是|为|:|：|填)\\s*(.+?)(?:\\n|$)");
        authorRule.put("required", false);
        rules.add(authorRule);

        return rules;
    }

    /**
     * 按策略执行字段提取
     */
    private String extractByStrategy(String text, Map<String, Object> rule, String strategy) {
        switch (strategy.toUpperCase()) {
            case "REGEX":
                return extractByRegex(text, rule);
            case "KEYWORD":
                return extractByKeyword(text, rule);
            case "SECTION":
                return extractBySection(text, rule);
            case "HYBRID":
                // HYBRID: 先 REGEX，失败后 KEYWORD
                String result = extractByRegex(text, rule);
                if (result == null || result.isEmpty()) {
                    result = extractByKeyword(text, rule);
                }
                return result;
            default:
                log.warn("[FieldExtractor] 未知策略: {}", strategy);
                return null;
        }
    }

    /**
     * REGEX 策略 — 按正则表达式提取
     */
    private String extractByRegex(String text, Map<String, Object> rule) {
        String patternStr = (String) rule.get("pattern");
        if (patternStr == null) return null;

        int groupIndex = rule.get("groupIndex") instanceof Number
            ? ((Number) rule.get("groupIndex")).intValue() : 1;

        try {
            Pattern pattern = Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE);
            Matcher m = pattern.matcher(text);
            if (m.find()) {
                if (m.groupCount() >= groupIndex) {
                    String value = m.group(groupIndex);
                    return value != null ? value.trim() : null;
                }
            }
        } catch (Exception e) {
            log.warn("[FieldExtractor] REGEX 提取失败: pattern={}, error={}", patternStr, e.getMessage());
        }
        return null;
    }

    /**
     * KEYWORD 策略 — 按关键词定位，再用 valueExtractor 提取值
     */
    private String extractByKeyword(String text, Map<String, Object> rule) {
        Object keywordsObj = rule.get("keywords");
        if (keywordsObj == null) return null;

        List<String> keywords;
        if (keywordsObj instanceof List) {
            keywords = (List<String>) keywordsObj;
        } else if (keywordsObj instanceof String[]) {
            keywords = Arrays.asList((String[]) keywordsObj);
        } else {
            return null;
        }

        String valueExtractor = (String) rule.get("valueExtractor");
        Pattern valuePattern = null;
        if (valueExtractor != null) {
            try {
                valuePattern = Pattern.compile(valueExtractor);
            } catch (Exception e) {
                log.warn("[FieldExtractor] valueExtractor 正则错误: {}", e.getMessage());
            }
        }

        for (String kw : keywords) {
            int idx = text.indexOf(kw);
            if (idx < 0) continue;

            // 找到关键词，提取从关键词开始的下一行或同行的剩余内容
            int lineEnd = text.indexOf('\n', idx);
            if (lineEnd < 0) lineEnd = Math.min(text.length(), idx + 200);
            String context = text.substring(idx, lineEnd);

            if (valuePattern != null) {
                Matcher m = valuePattern.matcher(context);
                if (m.find() && m.groupCount() >= 1) {
                    String value = m.group(1);
                    return value != null ? value.trim() : null;
                }
            }

            // 无 valueExtractor：提取关键词后面的内容
            int kwEnd = idx + kw.length();
            if (kwEnd < lineEnd) {
                String after = text.substring(kwEnd, lineEnd).trim();
                // 去除前导的 :/：/为/是
                after = after.replaceAll("^[：:为是\\s]+", "").trim();
                if (!after.isEmpty()) return after;
            }
        }
        return null;
    }

    /**
     * SECTION 策略 — 按章节标题提取整段内容
     */
    private String extractBySection(String text, Map<String, Object> rule) {
        Object sectionHeadersObj = rule.get("sectionHeaders");
        if (sectionHeadersObj == null) return null;

        List<String> headers;
        if (sectionHeadersObj instanceof List) {
            headers = (List<String>) sectionHeadersObj;
        } else if (sectionHeadersObj instanceof String[]) {
            headers = Arrays.asList((String[]) sectionHeadersObj);
        } else {
            return null;
        }

        Object endHeadersObj = rule.getOrDefault("endHeaders", Collections.emptyList());
        List<String> endHeaders = endHeadersObj instanceof List
            ? (List<String>) endHeadersObj
            : (endHeadersObj instanceof String[] ? Arrays.asList((String[]) endHeadersObj) : Collections.emptyList());

        for (String header : headers) {
            int startIdx = text.indexOf(header);
            if (startIdx < 0) continue;
            startIdx += header.length();

            int endIdx = text.length();
            for (String endH : endHeaders) {
                int eIdx = text.indexOf(endH, startIdx);
                if (eIdx >= 0 && eIdx < endIdx) endIdx = eIdx;
            }
            // 限制最大长度
            int maxLen = rule.get("maxLength") instanceof Number
                ? ((Number) rule.get("maxLength")).intValue() : 5000;
            if (startIdx + maxLen < endIdx) endIdx = startIdx + maxLen;

            return text.substring(startIdx, endIdx).trim();
        }
        return null;
    }

    /**
     * 发布 FIELD_EXTRACTED 事件
     */
    private void publishFieldExtractedEvent(Map<String, Object> extensions,
                                             int totalFields, int successCount, int failureCount) {
        try {
            String contextId = (String) extensions.getOrDefault("_processInstId",
                extensions.getOrDefault("_conversationId", "field-extract-" + System.currentTimeMillis()));
            ContextEvent event = new ContextEvent(ContextEvent.Type.ATTACHMENT_ANALYZED, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("phase", "field_extracted");
            data.put("totalFields", totalFields);
            data.put("successCount", successCount);
            data.put("failureCount", failureCount);
            data.put("message", "字段提取完成: " + successCount + "个字段提取成功, " + failureCount + "个失败");
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
        } catch (Exception e) {
            log.warn("[FieldExtractor] 发布事件失败: {}", e.getMessage());
        }
    }
}
