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
 * ★ 知识库分解建库 Skill — 知识库初始化流程的 kie_knowledge_build 活动执行器。
 *
 * <p><b>职责：</b></p>
 * <ul>
 *   <li>从 ctx.extensions 读取上游 kie_classify_parse 产出的 classifiedDocs</li>
 *   <li>将每个文档分解为知识条目（item），按 selectedCategory/subCategory 归类</li>
 *   <li>构造知识库元数据 knowledgeConfig（含 categories/chapters/items 结构）</li>
 *   <li>产出 knowledgeBasePath 和 itemCount 到 extensions</li>
 *   <li>发布 KNOWLEDGE_DECOMPOSED 事件（SSE 推送分解进度到前端）</li>
 * </ul>
 *
 * <p><b>分解策略（按 category 不同采用不同策略）：</b></p>
 * <ul>
 *   <li>regulations → 按章节分解（第X章/第X条）</li>
 *   <li>internal-rules → 按条款分解（第X条/第X点）</li>
 *   <li>org-structure → 按部门分解（部门名/汇报关系）</li>
 *   <li>employee-roster → 按人员分解（每人一条）</li>
 *   <li>business-glossary → 按术语分解（术语名/定义）</li>
 * </ul>
 *
 * <p><b>通用化设计：</b></p>
 * <blockquote>
 *   不绑定具体业务，所有分解策略从流程定义 config.decomposeStrategy 读取（可选），
 *   若无配置则使用内置默认策略。支持任意 selectedCategory，新增分类只需扩展策略映射。
 * </blockquote>
 */
@Component
public class KnowledgeDecompositionSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "kie_knowledge_build"; }

    private static final Logger log = LoggerFactory.getLogger(KnowledgeDecompositionSkill.class);

    @Override
    @SuppressWarnings("unchecked")
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();

        // ★ Step1: 读取上游分类结果
        Object docsObj = extensions.get("classifiedDocs");
        if (docsObj == null || !(docsObj instanceof List)) {
            log.warn("[KnowledgeDecompose] classifiedDocs 为空或类型不匹配，跳过分解");
            extensions.put("knowledgeBasePath", "");
            extensions.put("itemCount", 0);
            return success();
        }

        List<Map<String, Object>> classifiedDocs;
        try {
            classifiedDocs = (List<Map<String, Object>>) docsObj;
        } catch (ClassCastException e) {
            log.warn("[KnowledgeDecompose] classifiedDocs 转换失败: {}", e.getMessage());
            extensions.put("itemCount", 0);
            return success();
        }

        if (classifiedDocs.isEmpty()) {
            log.warn("[KnowledgeDecompose] classifiedDocs 为空列表，跳过分解");
            extensions.put("itemCount", 0);
            return success();
        }

        // ★ Step2: 读取 selectedCategory
        String category = extensions.getOrDefault("selectedCategory", "regulations").toString();

        log.info("[KnowledgeDecompose] 开始分解: category={}, docCount={}",
            category, classifiedDocs.size());

        // ★ Step3: 按文档分解为知识条目
        List<Map<String, Object>> knowledgeItems = new ArrayList<>();
        int totalItemCount = 0;

        for (int i = 0; i < classifiedDocs.size(); i++) {
            Object item = classifiedDocs.get(i);
            if (!(item instanceof Map)) continue;
            try {
                Map<String, Object> doc = (Map<String, Object>) item;
                if (!Boolean.TRUE.equals(doc.get("success"))) continue;

                String fileName = (String) doc.getOrDefault("fileName", "unknown");
                String rawText = (String) doc.getOrDefault("rawText", "");
                String subCategory = (String) doc.getOrDefault("subCategory", category);

                // ★ 按分类选择分解策略
                List<Map<String, Object>> items = decomposeByStrategy(rawText, category, subCategory, fileName);

                for (Map<String, Object> knowledgeItem : items) {
                    knowledgeItem.put("sourceFile", fileName);
                    knowledgeItem.put("category", category);
                    knowledgeItem.put("subCategory", subCategory);
                    knowledgeItems.add(knowledgeItem);
                    totalItemCount++;
                }

                log.info("[KnowledgeDecompose] 文件 [{}/{}] 分解完成: {} → {} 条目",
                    i + 1, classifiedDocs.size(), fileName, items.size());
            } catch (Exception e) {
                log.warn("[KnowledgeDecompose] 文件分解失败: {}", e.getMessage());
            }
        }

        // ★ Step4: 构造知识库元数据 knowledgeConfig
        Map<String, Object> knowledgeConfig = buildKnowledgeConfig(category, knowledgeItems);

        // ★ Step5: 产出 knowledgeBasePath 和 itemCount
        String knowledgeBasePath = "knowledge/" + category;
        extensions.put("knowledgeBasePath", knowledgeBasePath);
        extensions.put("itemCount", totalItemCount);
        extensions.put("knowledgeItems", knowledgeItems);
        extensions.put("knowledgeConfig", knowledgeConfig);

        // ★ Step6: 发布 KNOWLEDGE_DECOMPOSED 事件
        publishKnowledgeDecomposedEvent(extensions, category, classifiedDocs.size(), totalItemCount);

        log.info("[KnowledgeDecompose] 分解完成: category={}, docs={}, items={}",
            category, classifiedDocs.size(), totalItemCount);
        return success();
    }

    /**
     * 按分类选择分解策略 — 通用化设计，支持多种分解规则
     */
    private List<Map<String, Object>> decomposeByStrategy(String text, String category, String subCategory, String fileName) {
        if (text == null || text.isEmpty()) {
            return Collections.emptyList();
        }

        switch (category) {
            case "regulations":
                return decomposeRegulations(text, subCategory, fileName);
            case "internal-rules":
                return decomposeInternalRules(text, subCategory, fileName);
            case "org-structure":
                return decomposeOrgStructure(text, subCategory, fileName);
            case "employee-roster":
                return decomposeEmployeeRoster(text, subCategory, fileName);
            case "business-glossary":
                return decomposeBusinessGlossary(text, subCategory, fileName);
            default:
                return decomposeGeneric(text, subCategory, fileName);
        }
    }

    /**
     * 法规类分解 — 按章节/条款分解
     */
    private List<Map<String, Object>> decomposeRegulations(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        // 按"第X条"或"第X章"分割
        String[] parts = text.split("(?=第[一二三四五六七八九十百零\\d]+[条章节])");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.isEmpty() || part.length() < 5) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_item_" + i);
            item.put("type", "regulation_clause");
            // 提取条款号（如果有）
            if (part.startsWith("第")) {
                int endIdx = part.indexOf("条");
                if (endIdx > 0 && endIdx < 20) {
                    item.put("clauseNo", part.substring(0, endIdx + 1));
                }
            }
            item.put("content", part);
            item.put("contentPreview", part.length() > 200 ? part.substring(0, 200) + "..." : part);
            items.add(item);
        }
        return items;
    }

    /**
     * 内部规则类分解 — 按条款/章节分解
     */
    private List<Map<String, Object>> decomposeInternalRules(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        // 按双换行分段，再按"第X条"/"X."等编号分割
        String[] paragraphs = text.split("\\n\\s*\\n");
        for (int i = 0; i < paragraphs.length; i++) {
            String para = paragraphs[i].trim();
            if (para.isEmpty() || para.length() < 5) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_rule_" + i);
            item.put("type", "internal_rule");
            item.put("content", para);
            item.put("contentPreview", para.length() > 200 ? para.substring(0, 200) + "..." : para);
            items.add(item);
        }
        return items;
    }

    /**
     * 组织架构类分解 — 按部门/汇报关系分解
     */
    private List<Map<String, Object>> decomposeOrgStructure(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        // 按行解析，每行视为一个部门或汇报关系
        String[] lines = text.split("\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.length() < 3) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_org_" + i);
            item.put("type", "org_unit");
            // 尝试提取部门名（首词）
            String[] tokens = line.split("[\\s,，;；:：|]+");
            if (tokens.length > 0) {
                item.put("unitName", tokens[0]);
            }
            item.put("content", line);
            item.put("contentPreview", line.length() > 200 ? line.substring(0, 200) + "..." : line);
            items.add(item);
        }
        return items;
    }

    /**
     * 员工花名册类分解 — 按人员分解（CSV/表格每行一人）
     */
    private List<Map<String, Object>> decomposeEmployeeRoster(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        String[] lines = text.split("\\n");
        String[] headers = null;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;

            // 检测分隔符
            String delimiter = line.contains("\t") ? "\t" : (line.contains(",") ? "," : (line.contains("|") ? "\\|" : ";"));
            String[] fields = line.split(delimiter);

            if (i == 0 && headers == null) {
                // 第一行作为表头
                headers = new String[fields.length];
                for (int j = 0; j < fields.length; j++) {
                    headers[j] = fields[j].trim().replaceAll("^\"|\"$", "");
                }
                continue;
            }

            if (fields.length < 2) continue; // 至少2个字段才算有效记录

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_emp_" + i);
            item.put("type", "employee_record");

            // 按表头映射字段
            Map<String, String> recordFields = new LinkedHashMap<>();
            for (int j = 0; j < fields.length && j < (headers != null ? headers.length : fields.length); j++) {
                String key = headers != null ? headers[j] : "field_" + j;
                String value = fields[j].trim().replaceAll("^\"|\"$", "");
                recordFields.put(key, value);
            }
            item.put("record", recordFields);

            // 提取姓名（如果有"姓名"列）
            String name = recordFields.getOrDefault("姓名", recordFields.getOrDefault("name", recordFields.getOrDefault("Name", "")));
            if (!name.isEmpty()) {
                item.put("name", name);
            }

            String content = recordFields.toString();
            item.put("content", content);
            item.put("contentPreview", content.length() > 200 ? content.substring(0, 200) + "..." : content);
            items.add(item);
        }
        return items;
    }

    /**
     * 业务术语类分解 — 按术语定义分解
     */
    private List<Map<String, Object>> decomposeBusinessGlossary(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        // 按行解析，每行视为一个术语定义
        String[] lines = text.split("\\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty() || line.length() < 3) continue;

            // 检测术语定义格式：术语:定义 / 术语 - 定义 / 术语（缩写）:定义
            String term = null;
            String definition = line;

            int sepIdx = -1;
            for (String sep : new String[]{":", "：", " - ", " -", "- ", "—", "–"}) {
                sepIdx = line.indexOf(sep);
                if (sepIdx > 0 && sepIdx < 30) break;
                sepIdx = -1;
            }
            if (sepIdx > 0) {
                term = line.substring(0, sepIdx).trim();
                definition = line.substring(sepIdx + 1).trim();
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_term_" + i);
            item.put("type", "glossary_term");
            if (term != null) item.put("term", term);
            item.put("definition", definition);
            item.put("content", line);
            item.put("contentPreview", line.length() > 200 ? line.substring(0, 200) + "..." : line);
            items.add(item);
        }
        return items;
    }

    /**
     * 通用分解策略 — 按段落分解
     */
    private List<Map<String, Object>> decomposeGeneric(String text, String subCategory, String fileName) {
        List<Map<String, Object>> items = new ArrayList<>();
        String[] paragraphs = text.split("\\n\\s*\\n");
        for (int i = 0; i < paragraphs.length; i++) {
            String para = paragraphs[i].trim();
            if (para.isEmpty() || para.length() < 5) continue;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", subCategory + "_gen_" + i);
            item.put("type", "generic_item");
            item.put("content", para);
            item.put("contentPreview", para.length() > 200 ? para.substring(0, 200) + "..." : para);
            items.add(item);
        }
        return items;
    }

    /**
     * 构造知识库元数据（与 knowledge-config.json 结构对齐）
     */
    private Map<String, Object> buildKnowledgeConfig(String category, List<Map<String, Object>> items) {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("version", "1.0");
        config.put("description", "知识库配置 - 分类: " + category);
        config.put("createdAt", System.currentTimeMillis());

        Map<String, Object> kbStructure = new LinkedHashMap<>();
        kbStructure.put("name", category);
        kbStructure.put("description", "知识库分类: " + category);
        kbStructure.put("itemCount", items.size());

        // 按 subCategory 分组
        Map<String, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> item : items) {
            String sub = (String) item.getOrDefault("subCategory", category);
            grouped.computeIfAbsent(sub, k -> new ArrayList<>()).add(item);
        }

        List<Map<String, Object>> categories = new ArrayList<>();
        for (Map.Entry<String, List<Map<String, Object>>> entry : grouped.entrySet()) {
            Map<String, Object> cat = new LinkedHashMap<>();
            cat.put("id", entry.getKey());
            cat.put("name", entry.getKey());
            cat.put("itemCount", entry.getValue().size());
            cat.put("items", entry.getValue());
            categories.add(cat);
        }
        kbStructure.put("categories", categories);
        config.put("knowledgeBaseStructure", kbStructure);
        return config;
    }

    /**
     * 发布 KNOWLEDGE_DECOMPOSED 事件
     */
    private void publishKnowledgeDecomposedEvent(Map<String, Object> extensions,
                                                  String category, int docCount, int itemCount) {
        try {
            String contextId = (String) extensions.getOrDefault("_processInstId",
                extensions.getOrDefault("_conversationId", "knowledge-" + System.currentTimeMillis()));
            ContextEvent event = new ContextEvent(ContextEvent.Type.ATTACHMENT_ANALYZED, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("phase", "knowledge_decomposed");
            data.put("category", category);
            data.put("docCount", docCount);
            data.put("itemCount", itemCount);
            data.put("message", "知识库分解完成: 分类=" + category + ", " + docCount + "个文档 → " + itemCount + "条知识条目");
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
        } catch (Exception e) {
            log.warn("[KnowledgeDecompose] 发布事件失败: {}", e.getMessage());
        }
    }
}
