package net.ooder.scene.skill.entity;

import net.ooder.sdk.context.ContextEvent;
import net.ooder.scene.core.context.event.ContextEventBus;
import net.ooder.scene.flow.persistence.UnifiedVFSManager;
import net.ooder.scene.knowledge.AttachmentRuleConfig;
import net.ooder.scene.skill.NlpSkillAdapter;
import net.ooder.scene.skill.entity.axure.AxureComponentMapper;
import net.ooder.scene.skill.entity.axure.AxureComponentMapper.ComponentMappingResult;
import net.ooder.scene.skill.entity.axure.AxureStyleConverter;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.AxureWidgetNode;
import net.ooder.scene.skill.entity.axure.AxureWidgetParser.PageWidgetTree;
import net.ooder.scene.skill.entity.figma.FigmaDesignReader;
import net.ooder.scene.skill.entity.lanhu.LanhuDesignReader;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.*;

/**
 * 附件解析Skill — 解析用户上传的附件(word/pdf/html/excel/csv/figma)，提取表单字段、布局、样式信息。
 *
 * <p>支持格式：</p>
 * <ul>
 *   <li>HTML (.html/.htm) — 含Axure/Mockplus原型导出</li>
 *   <li>Word (.docx/.doc)</li>
 *   <li>PDF (.pdf)</li>
 *   <li>Excel (.xlsx/.xls) — 使用Apache POI解析</li>
 *   <li>CSV (.csv)</li>
 *   <li>Figma JSON (.json) — 原型工具导出</li>
 *   <li>纯文本 (.txt)</li>
 * </ul>
 *
 * <p>解析流程：</p>
 * <ol>
 *   <li>检测附件格式</li>
 *   <li>根据格式调用对应解析器，提取原始字段候选</li>
 *   <li>★ 字段有效甄别：区分真实字段/标题/填写说明/装饰文本</li>
 *   <li>★ 发布ATTACHMENT_ANALYZED事件（SSE推送分析结果到前端）</li>
 *   <li>★ 发布FIELD_SUGGESTION事件（SSE推送甄别建议，用户决定是否采纳）</li>
 *   <li>将甄别后的真实字段注入EntityResult</li>
 * </ol>
 *
 * <p>当无附件时直接返回success（SKIP语义），不影响后续流程。</p>
 */
@Component
public class AttachmentParseSkill extends NlpSkillAdapter {
    @Override
    public String getSkillId() { return "ee_attachment_parse"; }


    private static final Logger log = LoggerFactory.getLogger(AttachmentParseSkill.class);

    /** ★ 统一VFS管理器 — 优先从VFS读取附件内容（可能不可用） */
    @Autowired(required = false)
    private UnifiedVFSManager unifiedVFSManager;
    @Override
    protected NodeResult executeNlp(PipelineContext ctx, PipelineResult res) {
        Map<String, Object> extensions = ctx.getExtensions();
        EntityResult entityResult = res.getEntityResult();
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();

        // ★ 检测是否有附件数据 — 前端通过metadata或extensions传入
        Object attachmentContent = extensions.get("attachmentContent");
        Object attachmentFormat = extensions.get("attachmentFormat");
        Object attachmentName = extensions.get("attachmentName");
        String contextId = (String) extensions.getOrDefault("_processInstId",
            extensions.getOrDefault("_conversationId", ruleConfig.getContextIdPrefix() + System.currentTimeMillis()));

        if (attachmentContent == null) {
            log.debug("[AttachmentParseSkill] 无附件数据，跳过解析");
            // ★★★ 修复(2026-07-25): 标记附件跳过, 供前端隐藏空 "附件解析 (0s)" 阶段
            //   根因: ee_attachment_parse 活动 pushStep=true, 即使无附件也推送 done(0s) 步骤事件,
            //         前端隐藏规则因 step.description 非空(活动定义描述)未隐藏 → 误展示空阶段。
            extensions.put("_attachmentSkipped", true);
            return success();
        }

        // ★ VFS路径消费：检查extensions中是否有vfsPath，优先从VFS读取附件内容
        Object vfsPathObj = extensions.get("vfsPath");
        Object contentHashObj = extensions.get("contentHash");
        if (vfsPathObj != null && unifiedVFSManager != null && unifiedVFSManager.isVfsAvailable()) {
            String vfsPath = vfsPathObj.toString();
            try {
                String vfsContent = unifiedVFSManager.readFileString(vfsPath);
                if (vfsContent != null && !vfsContent.isEmpty()) {
                    log.info("[AttachmentParseSkill] 从VFS读取附件内容: vfsPath={}, chars={}", vfsPath, vfsContent.length());
                    // 用VFS内容覆盖attachmentContent（优先消费VFS）
                    attachmentContent = vfsContent;
                }
            } catch (Exception e) {
                log.warn("[AttachmentParseSkill] VFS读取失败，降级使用原始attachmentContent: vfsPath={}, error={}",
                    vfsPath, e.getMessage());
            }
        }

        // ★ 将vfsPath和contentHash注入到extensions供下游消费
        if (vfsPathObj != null) {
            extensions.put("_attachmentVfsPath", vfsPathObj.toString());
        }
        if (contentHashObj != null) {
            extensions.put("_attachmentContentHash", contentHashObj.toString());
        }

        String content = attachmentContent.toString();
        String format = attachmentFormat != null ? attachmentFormat.toString() : detectFormat(content, attachmentName);
        log.info("[AttachmentParseSkill] 开始解析附件: format={}, contentLength={}, fileName={}",
            format, content.length(), attachmentName);

        try {
            // ★ Step1: 根据格式解析附件，提取原始字段候选
            Map<String, Object> parsedResult = parseAttachment(content, format, attachmentName);

            List<String> rawFields = (List<String>) parsedResult.get("fields");
            Map<String, Object> parsedLayout = (Map<String, Object>) parsedResult.get("layout");
            Map<String, Object> parsedStyles = (Map<String, Object>) parsedResult.get("styles");
            String detectedComponentType = (String) parsedResult.get("componentType");

            // ★ Step2: 字段有效甄别 — 区分真实字段/标题/填写说明/装饰文本
            Map<String, List<String>> discrimination = discriminateFields(rawFields);
            List<String> realFields = discrimination.get("realFields");
            List<String> titles = discrimination.get("titles");
            List<String> instructions = discrimination.get("instructions");
            List<String> decorations = discrimination.get("decorations");

            log.info("[AttachmentParseSkill] 字段甄别结果: real={}, titles={}, instructions={}, decorations={}",
                realFields.size(), titles.size(), instructions.size(), decorations.size());

            // ★ Step3: 发布ATTACHMENT_ANALYZED事件 — SSE推送分析结果到前端
            publishAttachmentAnalyzedEvent(contextId, format, content.length(), rawFields.size(),
                realFields.size(), titles.size(), instructions.size(), decorations.size(),
                parsedLayout, detectedComponentType, attachmentName);

            // ★ Step4: 发布FIELD_SUGGESTION事件 — SSE推送甄别建议，用户决定是否采纳
            publishFieldSuggestionEvent(contextId, realFields, titles, instructions, decorations);

            // ★ Step5: 将甄别后的真实字段注入EntityResult
            if (!realFields.isEmpty()) {
                entityResult.setFieldsAsString(realFields);
                extensions.put("_parsedFields", realFields);
                extensions.put("_parsedLayout", parsedLayout);
                extensions.put("_parsedStyles", parsedStyles);
                extensions.put("_attachmentSource", format);
                extensions.put("_discriminatedTitles", titles);
                extensions.put("_discriminatedInstructions", instructions);

                if (detectedComponentType != null) {
                    extensions.put("_attachmentComponentType", detectedComponentType);
                    log.info("[AttachmentParseSkill] 附件检测到组件类型线索: {}", detectedComponentType);
                }

                log.info("[AttachmentParseSkill] 附件解析完成: realFields={}, layout={}, styles={}",
                    realFields.size(),
                    parsedLayout != null ? parsedLayout.keySet() : "null",
                    parsedStyles != null ? parsedStyles.keySet() : "null");
            } else {
                log.warn("[AttachmentParseSkill] 附件甄别后无有效字段，后续将走正常字段推断流程");
            }

            return success();
        } catch (Exception e) {
            log.warn("[AttachmentParseSkill] 附件解析失败: {}, 后续将走正常字段推断流程", e.getMessage(), e);
            return success();
        }
    }

    // ==================== 字段甄别逻辑 ====================

    /**
     * 字段有效甄别 — 将原始字段候选分类为：真实字段/标题/填写说明/装饰文本
     *
     * <p>甄别规则：</p>
     * <ul>
     *   <li><b>标题</b>：包含"表"/"单"/"页面"/"系统"等关键词，且位于文档前几行</li>
     *   <li><b>填写说明</b>：包含"请填写"/"必填"/"可选"/"注:"/"说明:"等关键词</li>
     *   <li><b>装饰文本</b>：纯符号/数字/长度≤1的文本</li>
     *   <li><b>真实字段</b>：排除以上后剩余的文本，优先保留以冒号结尾或常见字段名</li>
     * </ul>
     */
    private Map<String, List<String>> discriminateFields(List<String> rawFields) {
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();
        Map<String, List<String>> result = new HashMap<>();
        List<String> realFields = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        List<String> instructions = new ArrayList<>();
        List<String> decorations = new ArrayList<>();

        if (rawFields == null || rawFields.isEmpty()) {
            result.put("realFields", realFields);
            result.put("titles", titles);
            result.put("instructions", instructions);
            result.put("decorations", decorations);
            return result;
        }

        Set<String> seen = new HashSet<>(); // 去重
        Set<String> commonFieldNames = ruleConfig.getCommonFieldNames();
        List<String> titleKeywords = ruleConfig.getTitleKeywords();
        List<String> instructionKeywords = ruleConfig.getInstructionKeywords();

        for (int i = 0; i < rawFields.size(); i++) {
            String field = rawFields.get(i).trim();
            if (field.isEmpty() || seen.contains(field)) continue;
            seen.add(field);

            // ★ 装饰文本：纯符号/数字/长度≤1
            if (field.length() <= ruleConfig.getMinFieldLength()) {
                decorations.add(field);
                continue;
            }
            if (field.matches(ruleConfig.getDecorationPattern())) {
                decorations.add(field);
                continue;
            }
            if (field.matches(ruleConfig.getPureNumberPattern()) && field.length() < ruleConfig.getPureNumberMaxLength()) {
                // 纯数字且很短（页码、序号）
                decorations.add(field);
                continue;
            }

            // ★ 填写说明：包含指令性关键词
            String lowerField = field.toLowerCase();
            boolean isInstruction = false;
            for (String kw : instructionKeywords) {
                if (field.contains(kw) || lowerField.contains(kw.toLowerCase())) {
                    instructions.add(field);
                    isInstruction = true;
                    break;
                }
            }
            if (isInstruction) continue;

            // ★ 标题：包含"表"/"单"/"页面"等关键词，且较长或位于前几行
            boolean isTitle = false;
            // 前几行优先检测标题
            if (i < ruleConfig.getTitleDetectionRows()) {
                for (String kw : titleKeywords) {
                    if (field.contains(kw)) {
                        titles.add(field);
                        isTitle = true;
                        break;
                    }
                }
            }
            if (isTitle) continue;

            // 较长文本(>描述最大长度)且不含冒号，可能是描述而非字段
            if (field.length() > ruleConfig.getDescriptionMaxLength() && !field.endsWith(":") && !field.endsWith("：")) {
                // 但如果是常见字段名组合，仍然保留
                boolean isCommon = false;
                for (String cfn : commonFieldNames) {
                    if (field.contains(cfn)) {
                        isCommon = true;
                        break;
                    }
                }
                if (!isCommon) {
                    instructions.add(field);
                    continue;
                }
            }

            // ★ 真实字段：剩余的文本
            realFields.add(field);
        }

        result.put("realFields", realFields);
        result.put("titles", titles);
        result.put("instructions", instructions);
        result.put("decorations", decorations);
        return result;
    }

    // ==================== SSE事件发布 ====================

    /**
     * 发布ATTACHMENT_ANALYZED事件 — 推送附件分析结果到前端
     */
    private void publishAttachmentAnalyzedEvent(String contextId, String format, int contentLength,
        int rawFieldCount, int realFieldCount, int titleCount, int instructionCount, int decorationCount,
        Map<String, Object> layout, String componentType, Object fileName) {

        try {
            ContextEvent event = new ContextEvent(ContextEvent.Type.ATTACHMENT_ANALYZED, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("format", format);
            data.put("contentLength", contentLength);
            data.put("fileName", fileName);
            data.put("rawFieldCount", rawFieldCount);
            data.put("realFieldCount", realFieldCount);
            data.put("titleCount", titleCount);
            data.put("instructionCount", instructionCount);
            data.put("decorationCount", decorationCount);
            data.put("layout", layout);
            data.put("suggestedComponentType", componentType);
            data.put("message", "附件解析完成: 格式=" + format + ", 提取" + realFieldCount + "个有效字段"
                + (titleCount > 0 ? ", 识别" + titleCount + "个标题" : "")
                + (instructionCount > 0 ? ", " + instructionCount + "个填写说明" : ""));
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
            log.info("[AttachmentParseSkill] 已发布ATTACHMENT_ANALYZED事件: ctx={}, realFields={}", contextId, realFieldCount);
        } catch (Exception e) {
            log.warn("[AttachmentParseSkill] 发布ATTACHMENT_ANALYZED事件失败: {}", e.getMessage());
        }
    }

    /**
     * 发布FIELD_SUGGESTION事件 — 推送字段甄别建议到前端，用户决定是否采纳
     */
    private void publishFieldSuggestionEvent(String contextId, List<String> realFields,
        List<String> titles, List<String> instructions, List<String> decorations) {

        try {
            ContextEvent event = new ContextEvent(ContextEvent.Type.FIELD_SUGGESTION, contextId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("realFields", realFields);
            data.put("titles", titles);
            data.put("instructions", instructions);
            data.put("decorations", decorations);
            data.put("suggestion", "系统已甄别出" + realFields.size() + "个有效字段"
                + (titles.size() > 0 ? "，" + titles.size() + "个标题被排除" : "")
                + (instructions.size() > 0 ? "，" + instructions.size() + "个填写说明被排除" : "")
                + "。请确认是否使用这些字段创建组件。");
            data.put("needsUserConfirm", true);
            data.put("timestamp", System.currentTimeMillis());
            event.setData(data);
            ContextEventBus.getInstance().publish(event);
            log.info("[AttachmentParseSkill] 已发布FIELD_SUGGESTION事件: ctx={}, realFields={}, titles={}, instructions={}",
                contextId, realFields.size(), titles.size(), instructions.size());
        } catch (Exception e) {
            log.warn("[AttachmentParseSkill] 发布FIELD_SUGGESTION事件失败: {}", e.getMessage());
        }
    }

    // ==================== 格式检测 ====================

    /**
     * 根据附件内容和文件名检测格式
     */
    private String detectFormat(String content, Object attachmentName) {
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();

        // ★ URL检测 — Figma/Lanhu在线设计源URL
        if (content != null) {
            String trimmed = content.trim();
            if (trimmed.startsWith("https://www.figma.com/") || trimmed.startsWith("https://figma.com/")) {
                return "figma_url";
            }
            if (trimmed.startsWith("https://lanhuapp.com/") || trimmed.startsWith("https://www.lanhuapp.com/")) {
                return "lanhu_url";
            }
        }

        // ★ 扩展名检测 — 通过配置的扩展名映射
        if (attachmentName != null) {
            String ext = ruleConfig.detectFormatByExtension(attachmentName.toString());
            if (ext != null) return ext;
        }
        // ★ 内容特征检测 — 遍历配置的内容特征列表
        List<Map<String, Object>> contentFeatures = ruleConfig.getContentFeatures();
        if (contentFeatures != null) {
            for (Map<String, Object> feature : contentFeatures) {
                String fmt = (String) feature.get("format");
                String pattern = (String) feature.get("pattern");
                String matchType = (String) feature.get("matchType");
                if (fmt == null || pattern == null || matchType == null) continue;
                boolean caseInsensitive = Boolean.TRUE.equals(feature.get("caseInsensitive"));
                switch (matchType) {
                    case "contains":
                        if (caseInsensitive) {
                            if (content.toLowerCase().contains(pattern.toLowerCase())) {
                                return fmt;
                            }
                        } else {
                            if (content.contains(pattern)) {
                                return fmt;
                            }
                        }
                        break;
                    case "startsWith":
                        if (content.startsWith(pattern)) {
                            return fmt;
                        }
                        break;
                    case "custom":
                        // CSV特征：多行且每行有相同数量的逗号
                        if ("comma_majority".equals(pattern)) {
                            String[] lines = content.split("\n");
                            int minLines = feature.get("minLines") instanceof Number
                                ? ((Number) feature.get("minLines")).intValue() : 3;
                            double commaRatio = feature.get("commaRatio") instanceof Number
                                ? ((Number) feature.get("commaRatio")).doubleValue() : 0.5;
                            if (lines.length >= minLines) {
                                long commaCounts = Arrays.stream(lines).filter(l -> l.contains(",")).count();
                                if (commaCounts > lines.length * commaRatio) {
                                    return fmt;
                                }
                            }
                        }
                        break;
                    default:
                        break;
                }
            }
        }
        return ruleConfig.getDefaultFormat();
    }

    // ==================== 格式解析器 ====================

    /**
     * 解析附件内容，提取字段/布局/样式
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseAttachment(String content, String format, Object fileName) {
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();
        Map<String, Object> result = new HashMap<>();
        List<String> fields = new ArrayList<>();
        Map<String, Object> layout = new HashMap<>();
        Map<String, Object> styles = new HashMap<>();
        String componentType = null;

        switch (format) {
            case "axure":
                // ★ Axure专用解析：构建Widget树而非平铺字段（对齐P0设计）
                componentType = parseAxure(content, fields, layout, styles, ruleConfig);
                break;
            case "html":
                parseHtml(content, fields, layout, styles);
                // ★ Axure原型导出特征检测：若含axure标记，升级为axure专用解析
                if (content.contains("axure") || content.contains("Axure")
                    || content.contains("axurePrototype")) {
                    layout.put("source", "axure");
                    // 升级为Axure专用解析，构建完整Widget树
                    List<AxureWidgetNode> widgetTree = new AxureWidgetParser().parse(content);
                    AxureComponentMapper mapper = new AxureComponentMapper();
                    List<ComponentMappingResult> mappings = mapper.map(widgetTree);
                    // 从映射结果提取字段（兼容现有字段甄别流程）
                    List<String> axureFields = mapper.extractAllFields(mappings);
                    for (String f : axureFields) {
                        if (!fields.contains(f)) fields.add(f);
                    }
                    // 保留Widget树结构供阶段4使用
                    layout.put("widgetTree", widgetTree);
                    layout.put("componentMappings", mappings);
                    layout.put("axureParsed", true);
                    // 主组件类型
                    String primaryType = mapper.determinePrimaryComponentType(mappings);
                    if (primaryType != null) {
                        componentType = primaryType;
                    }
                    log.info("[AttachmentParseSkill] Axure专用解析完成: widgets={}, fields={}, primaryType={}",
                        widgetTree.size(), axureFields.size(), primaryType);
                } else if (content.contains("<table") || content.contains("<tr") || content.contains("<td")) {
                    componentType = ruleConfig.suggestComponentType("html", "table");
                } else if (content.contains("<form") || content.contains("<input")) {
                    componentType = ruleConfig.suggestComponentType("html", "form");
                }
                break;
            case "excel":
                parseExcel(content, fields, layout, styles, fileName);
                componentType = ruleConfig.suggestComponentType("excel", null); // Excel默认创建Grid
                break;
            case "csv":
                parseCsv(content, fields, layout, styles);
                componentType = ruleConfig.suggestComponentType("csv", null); // CSV默认创建Grid
                break;
            case "docx":
            case "doc":
                parseDocx(content, fields, layout, styles);
                String docxLayoutType = layout.get("type") != null ? layout.get("type").toString() : null;
                componentType = ruleConfig.suggestComponentType("docx", docxLayoutType);
                break;
            case "pdf":
                parsePdf(content, fields, layout, styles);
                componentType = ruleConfig.suggestComponentType("pdf", null);
                break;
            case "figma":
                // ★ Figma JSON导出解析：使用FigmaDesignReader构建完整Widget树
                componentType = parseFigmaExport(content, fields, layout, styles, ruleConfig);
                break;
            case "figma_url":
                // ★ Figma REST API在线读取：通过URL调用Figma API获取设计数据
                componentType = parseFigmaUrl(content, fields, layout, styles, ruleConfig);
                break;
            case "lanhu":
                // ★ 蓝湖JSON导出解析：使用LanhuDesignReader构建Widget树
                componentType = parseLanhuExport(content, fields, layout, styles, ruleConfig);
                break;
            case "lanhu_url":
                // ★ 蓝湖在线API读取：通过URL+Cookie调用蓝湖内部API
                componentType = parseLanhuUrl(content, fields, layout, styles, ruleConfig);
                break;
            case "txt":
            default:
                parseText(content, fields, layout, styles);
                componentType = ruleConfig.suggestComponentType("txt", null);
                break;
        }

        result.put("fields", fields);
        result.put("layout", layout);
        result.put("styles", styles);
        result.put("componentType", componentType);
        return result;
    }

    /**
     * ★ Axure专用解析 — 构建Widget树并映射到ood组件类型
     *
     * <p>对齐P0设计：参考表单/模板导入CRUD构建流程，将Axure原型解析为
     * 结构化的Widget树，再映射到ood ComponentType，保留完整层级结构。</p>
     *
     * @param content    Axure导出的HTML内容
     * @param fields     字段列表（输出，兼容现有字段甄别流程）
     * @param layout     布局信息（输出，含widgetTree/componentMappings）
     * @param styles     样式信息（输出）
     * @param ruleConfig 附件规则配置
     * @return 主组件类型（TREEGRID/FORMLAYOUT/TABS/TREEVIEW）
     */
    @SuppressWarnings("unchecked")
    private String parseAxure(String content, List<String> fields,
                              Map<String, Object> layout, Map<String, Object> styles,
                              AttachmentRuleConfig ruleConfig) {
        // ★ 阶段2: Axure Widget Tree解析（Gap-5: 支持多页面分割）
        AxureWidgetParser parser = new AxureWidgetParser();
        List<AxureWidgetParser.PageWidgetTree> pages = parser.parsePages(content);

        // ★ 多页面判定：pages.size() > 1 时启用多模块派发（Gap-6）
        boolean multiPage = pages != null && pages.size() > 1;
        List<AxureWidgetNode> widgetTree;
        List<Map<String, Object>> subPagesMeta = new ArrayList<>();

        if (multiPage) {
            // 多页面模式：首页作为主模块Widget树，其余页面作为子模块元数据
            widgetTree = pages.get(0).getWidgets();
            log.info("[parseAxure] 检测到多页面Axure原型: {}个页面, 主页面={}",
                pages.size(), pages.get(0).getPageName());

            for (int i = 1; i < pages.size(); i++) {
                AxureWidgetParser.PageWidgetTree pg = pages.get(i);
                Map<String, Object> subMeta = new LinkedHashMap<>();
                subMeta.put("pageName", pg.getPageName());
                subMeta.put("pageId", pg.getPageId());
                subMeta.put("sourceStrategy", pg.getSourceStrategy());
                subMeta.put("widgetTree", pg.getWidgets());
                // 子页面组件类型映射
                try {
                    AxureComponentMapper subMapper = new AxureComponentMapper();
                    List<ComponentMappingResult> subMappings = subMapper.map(pg.getWidgets());
                    subMeta.put("componentMappings", subMappings);
                    String subPrimaryType = subMapper.determinePrimaryComponentType(subMappings);
                    subMeta.put("componentType", subPrimaryType);
                    subMeta.put("fields", subMapper.extractAllFields(subMappings));
                } catch (Exception e) {
                    log.debug("[parseAxure] 子页面{}映射失败: {}", pg.getPageName(), e.getMessage());
                }
                subPagesMeta.add(subMeta);
            }
            layout.put("multiPage", true);
            layout.put("pages", buildPagesMetaList(pages));
            layout.put("subPages", subPagesMeta);
        } else {
            // 单页面模式：兼容现有行为
            widgetTree = pages != null && !pages.isEmpty()
                ? pages.get(0).getWidgets()
                : parser.parse(content);
        }

        // ★ 阶段3: Widget→Component类型映射（主页面）
        AxureComponentMapper mapper = new AxureComponentMapper();
        List<ComponentMappingResult> mappings = mapper.map(widgetTree);

        // ★ 从映射结果提取字段（兼容现有字段甄别流程）
        List<String> axureFields = mapper.extractAllFields(mappings);
        for (String f : axureFields) {
            if (!fields.contains(f)) {
                fields.add(f);
            }
        }

        // ★ 保留Widget树结构和映射结果供阶段4使用
        layout.put("type", "axure");
        layout.put("source", "axure");
        layout.put("widgetTree", widgetTree);
        layout.put("componentMappings", mappings);
        layout.put("axureParsed", true);

        // ★ 提取主组件样式 + AxureStyleConverter转换为CS Map（对齐Gap-4修复）
        for (ComponentMappingResult m : mappings) {
            if (m.isPrimary() && m.getStyle() != null) {
                if (m.getStyle().getFontFamily() != null) {
                    styles.put("fontFamily", m.getStyle().getFontFamily());
                }
                if (m.getStyle().getFontSize() != null) {
                    styles.put("fontSize", m.getStyle().getFontSize());
                }
                if (m.getStyle().getFontColor() != null) {
                    styles.put("fontColor", m.getStyle().getFontColor());
                }
                // ★ 使用AxureStyleConverter生成完整CS Map，供Builder通过setCS()注入
                try {
                    AxureStyleConverter styleConverter = new AxureStyleConverter();
                    Map<String, String> csMap = styleConverter.convert(m.getStyle());
                    if (!csMap.isEmpty()) {
                        styles.put("cs", csMap);
                        styles.put("csNested", styleConverter.toNestedMap(csMap));
                        log.info("[parseAxure] AxureStyleConverter生成CS Map: count={}", csMap.size());
                    }
                } catch (Exception e) {
                    log.debug("[parseAxure] AxureStyleConverter转换失败: {}", e.getMessage());
                }
                break;
            }
        }

        // ★ 主组件类型
        String primaryType = mapper.determinePrimaryComponentType(mappings);
        if (primaryType == null) {
            // 兜底：根据内容特征推断
            if (content.contains("<table")) {
                primaryType = ruleConfig.suggestComponentType("html", "table");
            } else if (content.contains("<form") || content.contains("<input")) {
                primaryType = ruleConfig.suggestComponentType("html", "form");
            } else {
                primaryType = ruleConfig.suggestComponentType("html", null);
            }
        }

        log.info("[parseAxure] Axure专用解析完成: widgets={}, fields={}, primaryType={}, multiPage={}, subPages={}",
            widgetTree.size(), axureFields.size(), primaryType, multiPage, subPagesMeta.size());

        return primaryType;
    }

    /**
     * ★ 构建页面元数据列表（轻量级，仅含pageName/pageId/sourceStrategy/widgetCount）
     * — 用于layout.pages字段，供前端展示多页面结构
     */
    private List<Map<String, Object>> buildPagesMetaList(List<AxureWidgetParser.PageWidgetTree> pages) {
        List<Map<String, Object>> metaList = new ArrayList<>();
        if (pages == null) return metaList;
        for (AxureWidgetParser.PageWidgetTree pg : pages) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("pageName", pg.getPageName());
            meta.put("pageId", pg.getPageId());
            meta.put("sourceStrategy", pg.getSourceStrategy());
            meta.put("widgetCount", pg.getWidgets() != null ? pg.getWidgets().size() : 0);
            metaList.add(meta);
        }
        return metaList;
    }

    // ==================== Figma / Lanhu 设计源解析 ====================

    /**
     * ★ 通用设计源页面处理 — 将PageWidgetTree列表转换为管线所需的layout/fields/styles
     *
     * <p>统一处理Figma/Lanhu/Axure三种设计源的解析结果，复用AxureComponentMapper映射组件类型，
     * 支持多页面（首页为主模块，其余为子模块）。</p>
     *
     * @param pages      设计源解析出的页面Widget树列表
     * @param sourceName 设计源名称（figma/lanhu/axure）
     * @param fields     字段列表（输出）
     * @param layout     布局信息（输出）
     * @param styles     样式信息（输出）
     * @param ruleConfig 附件规则配置
     * @return 主组件类型
     */
    @SuppressWarnings("unchecked")
    private String applyDesignSourcePages(List<PageWidgetTree> pages, String sourceName,
                                           List<String> fields, Map<String, Object> layout,
                                           Map<String, Object> styles, AttachmentRuleConfig ruleConfig) {
        if (pages == null || pages.isEmpty()) {
            log.warn("[applyDesignSourcePages] {}解析结果为空", sourceName);
            layout.put("source", sourceName);
            return ruleConfig.suggestComponentType("html", null);
        }

        boolean multiPage = pages.size() > 1;
        List<AxureWidgetNode> widgetTree = pages.get(0).getWidgets();
        List<Map<String, Object>> subPagesMeta = new ArrayList<>();

        if (multiPage) {
            log.info("[applyDesignSourcePages] {}检测到多页面: {}个页面, 主页面={}",
                sourceName, pages.size(), pages.get(0).getPageName());
            for (int i = 1; i < pages.size(); i++) {
                PageWidgetTree pg = pages.get(i);
                Map<String, Object> subMeta = new LinkedHashMap<>();
                subMeta.put("pageName", pg.getPageName());
                subMeta.put("pageId", pg.getPageId());
                subMeta.put("sourceStrategy", pg.getSourceStrategy());
                subMeta.put("widgetTree", pg.getWidgets());
                try {
                    AxureComponentMapper subMapper = new AxureComponentMapper();
                    List<ComponentMappingResult> subMappings = subMapper.map(pg.getWidgets());
                    subMeta.put("componentMappings", subMappings);
                    String subPrimaryType = subMapper.determinePrimaryComponentType(subMappings);
                    subMeta.put("componentType", subPrimaryType);
                    subMeta.put("fields", subMapper.extractAllFields(subMappings));
                } catch (Exception e) {
                    log.debug("[applyDesignSourcePages] 子页面{}映射失败: {}", pg.getPageName(), e.getMessage());
                }
                subPagesMeta.add(subMeta);
            }
            layout.put("multiPage", true);
            layout.put("pages", buildPagesMetaList(pages));
            layout.put("subPages", subPagesMeta);
        }

        // ★ Widget→Component类型映射（主页面）
        AxureComponentMapper mapper = new AxureComponentMapper();
        List<ComponentMappingResult> mappings = mapper.map(widgetTree);
        List<String> sourceFields = mapper.extractAllFields(mappings);
        for (String f : sourceFields) {
            if (!fields.contains(f)) fields.add(f);
        }

        // ★ 保留Widget树结构和映射结果供阶段4使用
        layout.put("type", sourceName);
        layout.put("source", sourceName);
        layout.put("widgetTree", widgetTree);
        layout.put("componentMappings", mappings);
        layout.put(sourceName + "Parsed", true);

        // ★ 提取主组件样式
        for (ComponentMappingResult m : mappings) {
            if (m.isPrimary() && m.getStyle() != null) {
                if (m.getStyle().getFontFamily() != null) styles.put("fontFamily", m.getStyle().getFontFamily());
                if (m.getStyle().getFontSize() != null) styles.put("fontSize", m.getStyle().getFontSize());
                if (m.getStyle().getFontColor() != null) styles.put("fontColor", m.getStyle().getFontColor());
                try {
                    AxureStyleConverter styleConverter = new AxureStyleConverter();
                    Map<String, String> csMap = styleConverter.convert(m.getStyle());
                    if (!csMap.isEmpty()) {
                        styles.put("cs", csMap);
                        styles.put("csNested", styleConverter.toNestedMap(csMap));
                    }
                } catch (Exception e) {
                    log.debug("[applyDesignSourcePages] 样式转换失败: {}", e.getMessage());
                }
                break;
            }
        }

        String primaryType = mapper.determinePrimaryComponentType(mappings);
        if (primaryType == null) {
            primaryType = ruleConfig.suggestComponentType(sourceName, null);
        }

        log.info("[applyDesignSourcePages] {}解析完成: widgets={}, fields={}, primaryType={}, multiPage={}",
            sourceName, widgetTree.size(), sourceFields.size(), primaryType, multiPage);
        return primaryType;
    }

    /**
     * ★ Figma JSON导出解析 — 使用FigmaDesignReader构建完整Widget树
     */
    private String parseFigmaExport(String jsonContent, List<String> fields,
                                     Map<String, Object> layout, Map<String, Object> styles,
                                     AttachmentRuleConfig ruleConfig) {
        try {
            FigmaDesignReader reader = new FigmaDesignReader();
            List<PageWidgetTree> pages = reader.readFromJson(jsonContent);
            return applyDesignSourcePages(pages, "figma", fields, layout, styles, ruleConfig);
        } catch (Exception e) {
            log.warn("[parseFigmaExport] Figma JSON解析失败，降级到基础文本提取: {}", e.getMessage());
            parseFigmaJson(jsonContent, fields, layout, styles);
            layout.put("source", "figma");
            return ruleConfig.suggestComponentType("figma", null);
        }
    }

    /**
     * ★ Figma URL在线读取 — 通过REST API获取Figma设计数据
     */
    private String parseFigmaUrl(String figmaUrl, List<String> fields,
                                  Map<String, Object> layout, Map<String, Object> styles,
                                  AttachmentRuleConfig ruleConfig) {
        try {
            FigmaDesignReader reader = new FigmaDesignReader();
            List<PageWidgetTree> pages = reader.readFromUrl(figmaUrl);
            return applyDesignSourcePages(pages, "figma", fields, layout, styles, ruleConfig);
        } catch (Exception e) {
            log.warn("[parseFigmaUrl] Figma URL读取失败: {}", e.getMessage());
            layout.put("source", "figma");
            layout.put("error", e.getMessage());
            layout.put("fallbackHint", "请配置figma.token系统属性或FIGMA_TOKEN环境变量，或使用Figma JSON导出模式");
            return ruleConfig.suggestComponentType("figma", null);
        }
    }

    /**
     * ★ 蓝湖JSON导出解析 — 使用LanhuDesignReader构建Widget树
     */
    private String parseLanhuExport(String jsonContent, List<String> fields,
                                     Map<String, Object> layout, Map<String, Object> styles,
                                     AttachmentRuleConfig ruleConfig) {
        try {
            LanhuDesignReader reader = new LanhuDesignReader();
            List<PageWidgetTree> pages = reader.readFromJson(jsonContent);
            return applyDesignSourcePages(pages, "lanhu", fields, layout, styles, ruleConfig);
        } catch (Exception e) {
            log.warn("[parseLanhuExport] 蓝湖JSON解析失败，降级到基础文本提取: {}", e.getMessage());
            parseText(jsonContent, fields, layout, styles);
            layout.put("source", "lanhu");
            return ruleConfig.suggestComponentType("html", null);
        }
    }

    /**
     * ★ 蓝湖URL在线读取 — 通过Cookie调用蓝湖内部API
     */
    private String parseLanhuUrl(String lanhuUrl, List<String> fields,
                                  Map<String, Object> layout, Map<String, Object> styles,
                                  AttachmentRuleConfig ruleConfig) {
        try {
            LanhuDesignReader reader = new LanhuDesignReader();
            List<PageWidgetTree> pages = reader.readFromUrl(lanhuUrl);
            return applyDesignSourcePages(pages, "lanhu", fields, layout, styles, ruleConfig);
        } catch (Exception e) {
            log.warn("[parseLanhuUrl] 蓝湖URL读取失败: {}", e.getMessage());
            layout.put("source", "lanhu");
            layout.put("error", e.getMessage());
            layout.put("fallbackHint", "请配置lanhu.cookie系统属性或LANHU_COOKIE环境变量，或使用蓝湖JSON导出模式");
            return ruleConfig.suggestComponentType("html", null);
        }
    }

    /**
     * HTML格式解析 — 从<table>/<form>/<input>/<label>提取字段（含Axure原型导出）
     */
    private void parseHtml(String html, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        // 提取<input>的name和<label>的文本
        java.util.regex.Pattern inputPattern = java.util.regex.Pattern.compile(
            "<input[^>]*(?:name|id)=[\"']([^\"']+)[\"'][^>]*>", java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher m = inputPattern.matcher(html);
        while (m.find()) {
            String fieldName = m.group(1);
            if (!fieldName.isEmpty()) {
                fields.add(fieldName);
            }
        }

        // 提取<td>单元格文本作为字段
        java.util.regex.Pattern tdPattern = java.util.regex.Pattern.compile(
            "<td[^>]*>([^<]+)</td>", java.util.regex.Pattern.CASE_INSENSITIVE);
        m = tdPattern.matcher(html);
        while (m.find()) {
            String cellText = m.group(1).trim();
            if (!cellText.isEmpty() && cellText.length() < 30) {
                fields.add(cellText);
            }
        }

        // 提取<label>文本
        java.util.regex.Pattern labelPattern = java.util.regex.Pattern.compile(
            "<label[^>]*>([^<]+)</label>", java.util.regex.Pattern.CASE_INSENSITIVE);
        m = labelPattern.matcher(html);
        while (m.find()) {
            String labelText = m.group(1).trim();
            if (!labelText.isEmpty() && labelText.length() < 30) {
                fields.add(labelText);
            }
        }

        // 提取<span>文本（Axure原型常用span显示标签）
        java.util.regex.Pattern spanPattern = java.util.regex.Pattern.compile(
            "<span[^>]*>([^<]{2,20})</span>", java.util.regex.Pattern.CASE_INSENSITIVE);
        m = spanPattern.matcher(html);
        while (m.find()) {
            String spanText = m.group(1).trim();
            if (!spanText.isEmpty()) {
                fields.add(spanText);
            }
        }

        // 布局信息：从<table>和<tr>推断行列数
        int tableCount = countOccurrences(html, "<table");
        int trCount = countOccurrences(html, "<tr");
        int tdCount = countOccurrences(html, "<td");
        if (tableCount > 0) {
            layout.put("type", "table");
            layout.put("tables", tableCount);
            layout.put("rows", trCount);
            layout.put("columns", trCount > 0 ? tdCount / trCount : 0);
        } else {
            layout.put("type", "form");
            layout.put("fields", fields.size());
        }

        // 样式信息
        if (html.contains("width")) {
            java.util.regex.Pattern widthPattern = java.util.regex.Pattern.compile("width[:\\s]+(\\d+)(px|%|em)");
            m = widthPattern.matcher(html);
            if (m.find()) {
                styles.put("labelWidth", m.group(1) + m.group(2));
            }
        }
        styles.put("alignment", html.contains("text-align") ? "custom" : "left");
    }

    /**
     * Excel格式解析 — 使用Apache POI解析xlsx/xls
     */
    private void parseExcel(String content, List<String> fields, Map<String, Object> layout,
                            Map<String, Object> styles, Object fileName) {
        // ★ 尝试使用Apache POI解析真正的Excel文件
        // 如果content是文本化内容（非二进制），降级到CSV解析
        if (content.startsWith("PK")) {
            // xlsx是ZIP格式，以PK开头
            try {
                parseExcelWithPoi(content, fields, layout, styles);
                return;
            } catch (Throwable e) {
                log.warn("[AttachmentParseSkill] POI解析Excel失败，降级到文本解析: {}", e.getMessage());
            }
        }

        // 降级：将内容作为CSV/TSV处理
        if (content.contains("\t") || content.contains(",")) {
            parseCsv(content, fields, layout, styles);
        } else {
            parseText(content, fields, layout, styles);
        }
    }

    /**
     * 使用Apache POI解析Excel
     */
    private void parseExcelWithPoi(String content, List<String> fields,
                                    Map<String, Object> layout, Map<String, Object> styles) throws Exception {
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();
        try (InputStream is = new ByteArrayInputStream(content.getBytes(ruleConfig.getExcelEncoding()))) {
            org.apache.poi.ss.usermodel.Workbook workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(is);
            int sheetCount = workbook.getNumberOfSheets();
            int maxRows = 0;
            int maxCols = 0;
            int excelMaxRows = ruleConfig.getExcelMaxRows();

            for (int s = 0; s < sheetCount; s++) {
                org.apache.poi.ss.usermodel.Sheet sheet = workbook.getSheetAt(s);
                int rowCount = sheet.getPhysicalNumberOfRows();
                maxRows = Math.max(maxRows, rowCount);

                for (int r = 0; r < rowCount && r < excelMaxRows; r++) { // 最多扫描前N行（配置）
                    org.apache.poi.ss.usermodel.Row row = sheet.getRow(r);
                    if (row == null) continue;
                    int colCount = row.getPhysicalNumberOfCells();
                    maxCols = Math.max(maxCols, colCount);

                    for (int c = 0; c < colCount; c++) {
                        org.apache.poi.ss.usermodel.Cell cell = row.getCell(c);
                        if (cell == null) continue;
                        String cellValue = getCellValueAsString(cell);
                        if (cellValue != null && !cellValue.trim().isEmpty() && cellValue.trim().length() < ruleConfig.getMaxFieldLength()) {
                            fields.add(cellValue.trim());
                        }
                    }
                }
            }
            workbook.close();

            layout.put("type", "table");
            layout.put("sheets", sheetCount);
            layout.put("rows", maxRows);
            layout.put("columns", maxCols);
            styles.put("alignment", "left");
            log.info("[AttachmentParseSkill] POI解析Excel完成: sheets={}, rows={}, cols={}, fields={}",
                sheetCount, maxRows, maxCols, fields.size());
        }
    }

    /**
     * 获取单元格值并转换为字符串
     */
    private String getCellValueAsString(org.apache.poi.ss.usermodel.Cell cell) {
        if (cell == null) return null;
        switch (cell.getCellType()) {
            case STRING: return cell.getStringCellValue();
            case NUMERIC:
                double num = cell.getNumericCellValue();
                if (num == Math.floor(num)) {
                    return String.valueOf((long) num);
                }
                return String.valueOf(num);
            case BOOLEAN: return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try { return cell.getStringCellValue(); }
                catch (Exception e) {
                    try { return String.valueOf(cell.getNumericCellValue()); }
                    catch (Exception e2) { return null; }
                }
            default: return null;
        }
    }

    /**
     * CSV格式解析 — 解析逗号分隔值
     */
    private void parseCsv(String content, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        AttachmentRuleConfig ruleConfig = AttachmentRuleConfig.getInstance();
        String[] lines = content.split("\n");
        int maxColumns = 0;
        boolean firstRowAsHeader = false;
        boolean configFirstRowAsHeader = ruleConfig.isCsvFirstRowAsHeader();
        List<String> csvDelimiters = ruleConfig.getCsvDelimiters();

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;

            // 检测分隔符：逗号优先，无逗号时按配置的分隔符列表优先级检测
            String delimiter = ",";
            if (!line.contains(",")) {
                for (String d : csvDelimiters) {
                    if (!d.equals(",") && line.contains(d)) {
                        delimiter = d;
                        break;
                    }
                }
            }

            String[] cells = line.split(delimiter);
            maxColumns = Math.max(maxColumns, cells.length);

            // 第一行通常作为表头（由配置决定）
            if (i == 0) {
                firstRowAsHeader = configFirstRowAsHeader;
                for (String cell : cells) {
                    String c = cell.trim().replaceAll("^\"|\"$", "");
                    if (!c.isEmpty() && c.length() < ruleConfig.getMaxFieldLength()) {
                        fields.add(c);
                    }
                }
            } else {
                // 数据行也提取（用于字段名推断）
                for (String cell : cells) {
                    String c = cell.trim().replaceAll("^\"|\"$", "");
                    if (!c.isEmpty() && c.length() < ruleConfig.getMaxFieldLengthCsv()) {
                        fields.add(c);
                    }
                }
            }
        }

        layout.put("type", "table");
        layout.put("rows", lines.length);
        layout.put("columns", maxColumns);
        layout.put("firstRowAsHeader", firstRowAsHeader);
        styles.put("alignment", "left");
    }

    /**
     * Figma JSON格式解析 — 从Figma导出的JSON中提取文本节点
     */
    private void parseFigmaJson(String content, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        try {
            com.alibaba.fastjson2.JSONReader reader = com.alibaba.fastjson2.JSONReader.of(content);
            Object parsed = reader.readAny();

            if (parsed instanceof Map) {
                extractTextFromFigmaNode((Map<String, Object>) parsed, fields, layout);
            }
        } catch (Exception e) {
            log.warn("[AttachmentParseSkill] Figma JSON解析失败: {}", e.getMessage());
            // 降级到文本解析
            parseText(content, fields, layout, styles);
        }

        layout.put("type", "form");
        layout.put("fields", fields.size());
        styles.put("alignment", "left");
    }

    /**
     * 递归提取Figma节点中的文本
     */
    @SuppressWarnings("unchecked")
    private void extractTextFromFigmaNode(Map<String, Object> node, List<String> fields, Map<String, Object> layout) {
        if (node == null) return;

        // 提取TEXT类型节点的characters
        String type = (String) node.get("type");
        if ("TEXT".equals(type)) {
            Object characters = node.get("characters");
            if (characters != null) {
                String text = characters.toString().trim();
                if (!text.isEmpty() && text.length() < 30) {
                    fields.add(text);
                }
            }
        }

        // 提取name作为字段候选（COMPONENT/INSTANCE类型）
        if ("COMPONENT".equals(type) || "INSTANCE".equals(type) || "FRAME".equals(type)) {
            Object name = node.get("name");
            if (name != null) {
                String nameStr = name.toString().trim();
                if (!nameStr.isEmpty() && nameStr.length() < 30 && !nameStr.startsWith("=")) {
                    fields.add(nameStr);
                }
            }
        }

        // 递归处理子节点
        Object children = node.get("children");
        if (children instanceof List) {
            for (Object child : (List<?>) children) {
                if (child instanceof Map) {
                    extractTextFromFigmaNode((Map<String, Object>) child, fields, layout);
                }
            }
        }
    }

    /**
     * Word/DOCX格式解析 — 从表格和段落提取字段
     */
    private void parseDocx(String content, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        String[] lines = content.split("\n");
        boolean inTable = false;
        int maxColumns = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            // 检测表格行（包含多个制表符或|分隔符）
            if (trimmed.contains("\t") || trimmed.contains("|")) {
                inTable = true;
                String[] cells = trimmed.split("[\t|]");
                for (String cell : cells) {
                    String c = cell.trim();
                    if (!c.isEmpty() && c.length() < 30) {
                        fields.add(c);
                    }
                }
                maxColumns = Math.max(maxColumns, cells.length);
            } else if (trimmed.endsWith(":") || trimmed.endsWith("：")) {
                String fieldName = trimmed.replaceAll("[:：]", "").trim();
                if (!fieldName.isEmpty() && fieldName.length() < 30) {
                    fields.add(fieldName);
                }
            }
        }

        if (inTable) {
            layout.put("type", "table");
            layout.put("columns", maxColumns);
        } else {
            layout.put("type", "form");
            layout.put("fields", fields.size());
        }
        styles.put("alignment", "left");
    }

    /**
     * PDF格式解析 — 从文本块提取字段
     */
    private void parsePdf(String content, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        String[] lines = content.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            if (trimmed.endsWith(":") || trimmed.endsWith("：")) {
                String fieldName = trimmed.replaceAll("[:：]", "").trim();
                if (!fieldName.isEmpty() && fieldName.length() < 30) {
                    fields.add(fieldName);
                }
            }
        }
        layout.put("type", "form");
        layout.put("fields", fields.size());
        styles.put("alignment", "left");
    }

    /**
     * 纯文本格式解析 — 按行提取字段名
     */
    private void parseText(String content, List<String> fields, Map<String, Object> layout, Map<String, Object> styles) {
        String[] lines = content.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            if (trimmed.endsWith(":") || trimmed.endsWith("：")) {
                String fieldName = trimmed.replaceAll("[:：]", "").trim();
                if (!fieldName.isEmpty() && fieldName.length() < 30) {
                    fields.add(fieldName);
                }
            } else if (trimmed.contains(",") || trimmed.contains("，") || trimmed.contains("、")) {
                String[] parts = trimmed.split("[,，、]");
                for (String part : parts) {
                    String p = part.trim();
                    if (!p.isEmpty() && p.length() < 30) {
                        fields.add(p);
                    }
                }
            } else if (trimmed.length() < 30) {
                fields.add(trimmed);
            }
        }
        layout.put("type", "form");
        layout.put("fields", fields.size());
        styles.put("alignment", "left");
    }

    private int countOccurrences(String text, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(sub, idx)) != -1) {
            count++;
            idx += sub.length();
        }
        return count;
    }
}

