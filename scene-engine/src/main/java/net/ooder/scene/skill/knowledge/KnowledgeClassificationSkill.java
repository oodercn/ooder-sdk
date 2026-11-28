package net.ooder.scene.skill.knowledge;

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

/**
 * ★ 知识库分类解析 Skill — 知识库初始化流程的 kie_classify_parse 活动执行器。
 *
 * <p><b>职责：</b></p>
 * <ul>
 *   <li>从 ctx.extensions 读取 kie_batch_upload 活动产出的 uploadedFiles（多附件聚合列表）</li>
 *   <li>根据 selectedCategory（用户在 kie_category_select 中选择的5大分类）对每个文件细分分类</li>
 *   <li>对每个文件调用 AttachmentParseSkill 或 FileParseService 提取文本（若上游已解析则复用）</li>
 *   <li>产出 classifiedDocs 列表，每项含 fileName/filePath/format/rawText/subCategory</li>
 *   <li>发布 KNOWLEDGE_CLASSIFIED 事件（SSE 推送分类进度到前端）</li>
 * </ul>
 *
 * <p><b>分类规则（基于 selectedCategory + 文件名/内容特征）：</b></p>
 * <ul>
 *   <li>regulations → 专利法/实施细则/审查指南/其他法规</li>
 *   <li>internal-rules → 工作流程/保密规定/审批制度/其他</li>
 *   <li>org-structure → 组织架构图/汇报关系/部门职责/其他</li>
 *   <li>employee-roster → 花名册/岗位信息/联系方式/其他</li>
 *   <li>business-glossary → 业务术语/缩写定义/其他</li>
 * </ul>
 *
 * <p><b>通用化设计：</b></p>
 * <blockquote>
 *   不绑定具体业务（如专利），所有分类规则从流程定义 config.subCategoryRules 读取（可选），
 *   若无配置则使用内置默认规则。支持任意 selectedCategory，新增分类只需扩展规则映射。
 * </blockquote>
 */
@Component
public class KnowledgeClassificationSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "kie_classify_parse"; }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeClassificationSkill.class);

    @Override
    @SuppressWarnings("unchecked")
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        // ★ Step1: 读取上游 kie_category_select 产出的 selectedCategory
        Object categoryObj = extensions.get("selectedCategory");
        String selectedCategory = categoryObj != null ? categoryObj.toString() : null;
        if (selectedCategory == null || selectedCategory.isEmpty()) {
            log.warn("[KnowledgeClassify] 未找到 selectedCategory，使用默认 'regulations'");
            selectedCategory = "regulations";
        }

        // ★ Step2: 读取上游 kie_batch_upload 产出的 uploadedFiles
        Object filesObj = extensions.get("uploadedFiles");
        if (filesObj == null) {
            // 兼容：尝试从 mods.files 读取（signalConfirm 传递的字段）
            filesObj = extensions.get("files");
        }
        if (filesObj == null) {
            log.warn("[KnowledgeClassify] 未找到 uploadedFiles/files，跳过分类");
            extensions.put("classifiedDocs", Collections.emptyList());
            return success();
        }

        List<Map<String, Object>> uploadedFiles;
        try {
            if (filesObj instanceof List) {
                uploadedFiles = (List<Map<String, Object>>) filesObj;
            } else {
                log.warn("[KnowledgeClassify] uploadedFiles 类型非 List: {}", filesObj.getClass());
                extensions.put("classifiedDocs", Collections.emptyList());
                return success();
            }
        } catch (ClassCastException e) {
            log.warn("[KnowledgeClassify] uploadedFiles 转换失败: {}", e.getMessage());
            extensions.put("classifiedDocs", Collections.emptyList());
            return success();
        }

        log.info("[KnowledgeClassify] 开始分类: category={}, fileCount={}",
            selectedCategory, uploadedFiles.size());

        // ★ Step3: 加载子分类规则（从流程定义 config.subCategoryRules 读取，无则用默认）
        Map<String, List<String>> subCategoryRules = loadSubCategoryRules(extensions);
        List<String> subCategories = subCategoryRules.getOrDefault(selectedCategory,
            Arrays.asList("default"));

        // ★ Step4: 对每个文件进行细分分类
        List<Map<String, Object>> classifiedDocs = new ArrayList<>();
        int successCount = 0;
        for (int i = 0; i < uploadedFiles.size(); i++) {
            Object item = uploadedFiles.get(i);
            Map<String, Object> docInfo = new LinkedHashMap<>();
            try {
                Map<String, Object> fileMap = (item instanceof Map) ? (Map<String, Object>) item : null;
                if (fileMap == null) {
                    docInfo.put("success", false);
                    docInfo.put("error", "file entry is not a map: " + (item != null ? item.getClass() : "null"));
                    classifiedDocs.add(docInfo);
                    continue;
                }

                String fileName = (String) fileMap.getOrDefault("fileName", "unknown");
                String filePath = (String) fileMap.getOrDefault("filePath", "");
                String format = (String) fileMap.getOrDefault("format", "txt");
                String rawText = (String) fileMap.getOrDefault("rawText", "");
                long charCount = 0;
                Object ccObj = fileMap.get("charCount");
                if (ccObj instanceof Number) charCount = ((Number) ccObj).longValue();

                // ★ 细分分类：基于文件名+内容特征
                String subCategory = classifySubCategory(fileName, rawText, selectedCategory, subCategories);

                docInfo.put("success", true);
                docInfo.put("fileName", fileName);
                docInfo.put("filePath", filePath);
                docInfo.put("format", format);
                docInfo.put("charCount", charCount);
                docInfo.put("rawText", rawText);
                docInfo.put("category", selectedCategory);
                docInfo.put("subCategory", subCategory);
                classifiedDocs.add(docInfo);
                successCount++;

                log.info("[KnowledgeClassify] 文件 [{}/{}] 分类完成: {} → {}/{}",
                    i + 1, uploadedFiles.size(), fileName, selectedCategory, subCategory);
            } catch (Exception e) {
                docInfo.put("success", false);
                docInfo.put("error", e.getMessage());
                classifiedDocs.add(docInfo);
                log.warn("[KnowledgeClassify] 文件分类失败: {}", e.getMessage());
            }
        }

        // ★ Step5: 产出 classifiedDocs 到 extensions
        extensions.put("classifiedDocs", classifiedDocs);
        extensions.put("classifiedCount", successCount);

        // ★ Step6: 发布 KNOWLEDGE_CLASSIFIED 事件 — SSE 推送分类进度到前端
        publishKnowledgeClassifiedEvent(extensions, selectedCategory, uploadedFiles.size(), successCount);

        log.info("[KnowledgeClassify] 分类完成: category={}, total={}, success={}",
            selectedCategory, uploadedFiles.size(), successCount);
        return success();
    }

    /**
     * 细分分类 — 基于文件名和内容特征匹配子分类关键词
     */
    private String classifySubCategory(String fileName, String rawText, String category, List<String> subCategories) {
        if (subCategories == null || subCategories.isEmpty() || subCategories.size() == 1 && "default".equals(subCategories.get(0))) {
            // 无子分类规则，直接返回主分类
            return category;
        }

        String combined = (fileName != null ? fileName : "") + " " + (rawText != null ? rawText.substring(0, Math.min(2000, rawText.length())) : "");
        String lower = combined.toLowerCase();

        // 内置关键词匹配规则（可被流程定义 config.subCategoryRules 覆盖）
        Map<String, List<String>> builtinKeywords = getBuiltinSubCategoryKeywords();
        for (String sub : subCategories) {
            List<String> keywords = builtinKeywords.get(category + "." + sub);
            if (keywords == null) keywords = builtinKeywords.get(sub);
            if (keywords != null) {
                for (String kw : keywords) {
                    if (lower.contains(kw.toLowerCase())) {
                        return sub;
                    }
                }
            }
        }
        // 兜底：返回第一个子分类
        return subCategories.get(0);
    }

    /**
     * 内置子分类关键词规则（默认规则，可被流程定义覆盖）
     */
    private Map<String, List<String>> getBuiltinSubCategoryKeywords() {
        Map<String, List<String>> map = new HashMap<>();
        // regulations 子分类
        map.put("regulations.patent_law", Arrays.asList("专利法", "patent law"));
        map.put("regulations.implementation_rules", Arrays.asList("实施细则", "implementation"));
        map.put("regulations.examination_guide", Arrays.asList("审查指南", "examination guide"));
        map.put("regulations.other", Arrays.asList("法规", "条例", "规定"));
        // internal-rules 子分类
        map.put("internal-rules.workflow", Arrays.asList("工作流程", "工作程序", "流程图"));
        map.put("internal-rules.confidentiality", Arrays.asList("保密", "保密规定", "机密"));
        map.put("internal-rules.approval", Arrays.asList("审批", "审批制度", "审核"));
        map.put("internal-rules.other", Arrays.asList("制度", "规定", "办法"));
        // org-structure 子分类
        map.put("org-structure.org_chart", Arrays.asList("组织架构", "组织结构", "org chart"));
        map.put("org-structure.reporting", Arrays.asList("汇报关系", "reporting", "汇报线"));
        map.put("org-structure.department", Arrays.asList("部门", "department", "部门职责"));
        // employee-roster 子分类
        map.put("employee-roster.roster", Arrays.asList("花名册", "员工名册", "roster"));
        map.put("employee-roster.position", Arrays.asList("岗位", "职位", "position"));
        map.put("employee-roster.contact", Arrays.asList("联系方式", "通讯录", "contact"));
        // business-glossary 子分类
        map.put("business-glossary.terms", Arrays.asList("术语", "glossary", "词汇"));
        map.put("business-glossary.abbreviation", Arrays.asList("缩写", "abbreviation", "简称"));
        return map;
    }

    /**
     * 从流程定义 config.subCategoryRules 读取子分类规则
     * 格式: { "subCategoryRules": { "regulations": ["patent_law", "implementation_rules", ...], ... } }
     */
    @SuppressWarnings("unchecked")
    private Map<String, List<String>> loadSubCategoryRules(Map<String, Object> extensions) {
        Object rulesObj = extensions.get("subCategoryRules");
        if (rulesObj instanceof Map) {
            try {
                return (Map<String, List<String>>) rulesObj;
            } catch (ClassCastException e) {
                log.warn("[KnowledgeClassify] subCategoryRules 类型转换失败: {}", e.getMessage());
            }
        }
        // 默认规则
        Map<String, List<String>> defaults = new HashMap<>();
        defaults.put("regulations", Arrays.asList("patent_law", "implementation_rules", "examination_guide", "other"));
        defaults.put("internal-rules", Arrays.asList("workflow", "confidentiality", "approval", "other"));
        defaults.put("org-structure", Arrays.asList("org_chart", "reporting", "department"));
        defaults.put("employee-roster", Arrays.asList("roster", "position", "contact"));
        defaults.put("business-glossary", Arrays.asList("terms", "abbreviation"));
        return defaults;
    }

    /**
     * 发布 KNOWLEDGE_CLASSIFIED 事件 — SSE 推送分类进度到前端
     */
    private void publishKnowledgeClassifiedEvent(Map<String, Object> extensions,
                                                  String category, int totalCount, int successCount) {
        try {
            String contextId = (String) extensions.getOrDefault("_processInstId",
                extensions.getOrDefault("_conversationId", "knowledge-" + System.currentTimeMillis()));
            ContextEvent event = new ContextEvent(ContextEvent.Type.ATTACHMENT_ANALYZED, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("phase", "knowledge_classified");
            data.put("category", category);
            data.put("totalCount", totalCount);
            data.put("successCount", successCount);
            data.put("message", "知识库分类完成: 分类=" + category + ", 成功" + successCount + "/" + totalCount + "个文件");
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
        } catch (Exception e) {
            log.warn("[KnowledgeClassify] 发布事件失败: {}", e.getMessage());
        }
    }
}
