package net.ooder.scene.step;

import net.ooder.common.util.CnToSpell;
import net.ooder.scene.registry.ComponentTypeRegistry;
import net.ooder.sdk.nlp.SlotFiller;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.scene.SceneServiceLocator;
import net.ooder.scene.NlpTextPatterns;
import net.ooder.scene.workflow.ActionNode;
import net.ooder.scene.workflow.NlpStepWorkflow;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 实体提取步骤 - NlpStepWorkflow DAG 模式
 *
 * <p>DAG结构：</p>
 * <pre>
 * T1:SlotFillerExtract → T2:ComponentTypeResolution(5级优先级)
 * → T3:ModuleInfoExtract → T4:FieldInference → T5:ChartEngineRoute
 * </pre>
 */
public class EntityExtractionStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(EntityExtractionStep.class);

    private static final String DEFAULT_COMPONENT_TYPE = "FormLayout";

    /** 步骤内部工作流DAG - 延迟初始化(DCL) */
    private volatile NlpStepWorkflow workflow;
    private final Object workflowLock = new Object();

    @Override
    public String getStepName() {
        return "entity_extraction";
    }

    @Override
    public int getOrder() {
        return 20;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String query = context.getQuery();
        String intent = previousResult.getIntent();
        log.info("[EntityExtractionStep] 提取实体: intent={}", intent);

        // 将中间变量注入context.extensions供节点使用
        context.getExtensions().put("_query", query);
        context.getExtensions().put("_intent", intent);

        NlpStepWorkflow wf = getOrCreateWorkflow();
        return wf.execute(context, previousResult);
    }

    private NlpStepWorkflow getOrCreateWorkflow() {
        if (workflow == null) {
            synchronized (workflowLock) {
                if (workflow == null) {
                    workflow = buildWorkflow();
                }
            }
        }
        return workflow;
    }

    private NlpStepWorkflow buildWorkflow() {
        return NlpStepWorkflow.builder("entity_extraction")

            // === T1: SlotFiller提取（有intent/无intent两条路径） ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "slot_filler_extract"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String query = (String) ext.get("_query");
                    String intent = (String) ext.get("_intent");

                    EntityResult entityResult = result.getEntityResult();
                    SceneServiceLocator pipeline = new SceneServiceLocator();
                    SlotFiller slotFiller = pipeline.getBestSlotFiller();

                    // 有intent路径
                    if (slotFiller != null && intent != null && !"unknown".equals(intent)) {
                        Map<String, Object> slots = slotFiller.fill(query, intent);
                        if (slots != null && !slots.isEmpty()) {
                            if (entityResult.getEntities() == null) {
                                entityResult.setEntities(new HashMap<>());
                            }
                            entityResult.getEntities().putAll(slots);
                            log.info("[EntityExtractionStep] T1:SlotFillerExtract 提取到 {} 个实体", slots.size());
                        }
                    }

                    // 无intent路径（关键词匹配）
                    if (slotFiller != null && (intent == null || "unknown".equals(intent))) {
                        log.info("[EntityExtractionStep] T1:SlotFillerExtract intent=unknown，尝试关键词匹配提取实体");
                        Map<String, Object> slots = slotFiller.fill(query, "CREATE_FORM");
                        if (slots != null && !slots.isEmpty()) {
                            if (entityResult.getEntities() == null) {
                                entityResult.setEntities(new HashMap<>());
                            }
                            for (Map.Entry<String, Object> entry : slots.entrySet()) {
                                if (entry.getValue() != null && !entry.getValue().toString().isEmpty()) {
                                    entityResult.getEntities().putIfAbsent(entry.getKey(), entry.getValue());
                                }
                            }
                            log.info("[EntityExtractionStep] T1:SlotFillerExtract 关键词匹配提取到 {} 个实体", slots.size());
                        }
                    }

                    entityResult.setOriginalQuery(query);
                    return NodeResult.success("slot_filler_extract");
                }
            })

            // === T2: 组件类型5级优先级推断 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "component_type_resolution"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    // ★ Level 0: 附件解析检测到的组件类型（如附件含<table>→TreeGrid）优先级最高
                    Map<String, Object> ext = context.getExtensions();
                    Object attachmentComponentType = ext.get("_attachmentComponentType");
                    if (attachmentComponentType != null) {
                        String attType = attachmentComponentType.toString();
                        result.setComponentType(attType);
                        result.getIntentResult().setInjectedComponentType(attType);
                        log.info("[EntityExtractionStep] T2:ComponentTypeResolution Level0附件组件类型: {} (来源:附件解析)", attType);
                        // 附件组件类型已确定，跳过关键词映射覆盖
                        return NodeResult.success("component_type_resolution");
                    }
                    // ★ Level -1: componentHint从工具调用预注入（如RadChatScene检测到模板上传→FormLayout）
                    // 优先级高于关键词映射，避免表单模板因含"表格"关键词被误判为TreeGrid
                    String hintType = context.getComponentType();
                    if (hintType != null && !hintType.isEmpty()) {
                        // FormLayout → Form (ConfigGenerator注册名)
                        String resolvedType = "FormLayout".equals(hintType) ? "Form" : hintType;
                        result.setComponentType(resolvedType);
                        result.getIntentResult().setInjectedComponentType(resolvedType);
                        log.info("[EntityExtractionStep] T2:ComponentTypeResolution componentHint组件类型: {} → {} (来源:工具调用预注入，跳过关键词覆盖)", hintType, resolvedType);
                        return NodeResult.success("component_type_resolution");
                    }
                    resolveComponentType(result);
                    return NodeResult.success("component_type_resolution");
                }
            })

            // === T3: 模块信息提取(entity→moduleName/caption/fields) ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "module_info_extract"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = (String) context.getExtensions().get("_query");
                    extractModuleInfo(result, query);
                    return NodeResult.success("module_info_extract");
                }
            })

            // === T4: 字段推断降级逻辑（附件解析字段优先） ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "field_inference"; }

                @Override
                @SuppressWarnings("unchecked")
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    EntityResult entityResult = result.getEntityResult();

                    // ★ 优先使用附件解析出的字段（由AttachmentParseSkill注入）
                    Object parsedFieldsObj = ext.get("_parsedFields");
                    if (parsedFieldsObj instanceof List) {
                        List<String> parsedFields = (List<String>) parsedFieldsObj;
                        if (!parsedFields.isEmpty()
                            && (entityResult.getFieldsAsString() == null
                                || entityResult.getFieldsAsString().isEmpty()
                                || isLowQualityFields(entityResult.getFieldsAsString()))) {
                            entityResult.setFieldsAsString(parsedFields);
                            log.info("[EntityExtractionStep] T4:FieldInference 使用附件解析字段: {} 个字段", parsedFields.size());
                            // 消费布局和样式信息，注入到entities供生成阶段使用
                            Map<String, Object> parsedLayout = (Map<String, Object>) ext.get("_parsedLayout");
                            Map<String, Object> parsedStyles = (Map<String, Object>) ext.get("_parsedStyles");
                            if (parsedLayout != null || parsedStyles != null) {
                                if (entityResult.getEntities() == null) {
                                    entityResult.setEntities(new HashMap<>());
                                }
                                if (parsedLayout != null) entityResult.getEntities().put("_attachmentLayout", parsedLayout);
                                if (parsedStyles != null) entityResult.getEntities().put("_attachmentStyles", parsedStyles);
                                log.info("[EntityExtractionStep] T4:FieldInference 附件布局/样式已注入: layout={}, styles={}",
                                    parsedLayout != null ? parsedLayout.keySet() : "null",
                                    parsedStyles != null ? parsedStyles.keySet() : "null");
                            }
                            return NodeResult.success("field_inference");
                        }
                    }

                    // 无附件字段时走正常推断逻辑
                    String query = (String) ext.get("_query");
                    inferFieldsIfNeeded(result, query);
                    return NodeResult.success("field_inference");
                }
            })

            // === T5: 图表引擎路由(ECharts/FChart) ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "chart_engine_route"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = (String) context.getExtensions().get("_query");
                    resolveChartEngineType(result, query);
                    return NodeResult.success("chart_engine_route");
                }
            })

            .build();
    }

    // ==================== Helper方法（完整保留） ====================

    public void resolveComponentType(PipelineResult result) {
        ComponentTypeRegistry registry = ComponentTypeRegistry.getInstance();
        IntentResult intentResult = result.getIntentResult();
        EntityResult entityResult = result.getEntityResult();

        // ★ 保护 Level 1 注入组件类型
        String injectedComponentType = intentResult.getInjectedComponentType();
        if (injectedComponentType != null) {
            log.info("[EntityExtractionStep] Level 1注入组件类型已确定: {}, 跳过关键词映射覆盖", injectedComponentType);
            return;
        }

        String intentBasedType = registry.resolveComponentTypeByIntent(result.getIntent());

        if (intentBasedType != null) {
            result.setComponentType(intentBasedType);
            log.info("[EntityExtractionStep] intent映射确定组件类型: intent={} → componentType={}", result.getIntent(), intentBasedType);
        }
        log.info("[EntityExtractionStep] ★DIAG-AFTER-INTENT: componentType={}, intentBasedType={}", result.getComponentType(), intentBasedType);

        Map<String, Object> entities = entityResult.getEntities();
        String query = entityResult.getOriginalQuery();
        if (query == null || query.isEmpty()) query = "";
        if (query.isEmpty() && entities != null) {
            Object q = entities.get("query");
            if (q != null) query = q.toString();
        }

        if ("Layout".equals(result.getComponentType()) && hasFieldSignals(result, query)) {
            String overrideType = resolveFieldTypeFromQuery(query, registry);
            if (overrideType != null) {
                log.info("[EntityExtractionStep] 字段信号覆盖Layout: {} → {} (query='{}')",
                    result.getComponentType(), overrideType, query);
                result.setComponentType(overrideType);
            }
        }

        if (entities != null && result.getComponentType() == null) {
            Object typeFromEntity = entities.get("componentType");
            if (typeFromEntity != null) {
                result.setComponentType(typeFromEntity.toString());
                log.info("[EntityExtractionStep] 实体提取确定组件类型: {}", typeFromEntity);
            }
        }

        String keywordBasedType = registry.resolveTypeFromKeywords(query);
        log.info("[EntityExtractionStep] 关键词诊断: query='{}', keywordBasedType='{}', currentComponentType='{}', intentBasedType='{}'",
            query, keywordBasedType, result.getComponentType(), intentBasedType);
        if (keywordBasedType != null) {
            if (result.getComponentType() == null) {
                result.setComponentType(keywordBasedType);
                log.info("[EntityExtractionStep] 关键词映射确定组件类型: keyword → {}", keywordBasedType);
            } else if (!keywordBasedType.equals(result.getComponentType())) {
                if (!keywordBasedType.equals(intentBasedType) && registry.isHighConfidenceKeyword(query, keywordBasedType)) {
                    boolean keywordStronger = registry.isKeywordTypeMoreSpecific(query, keywordBasedType, result.getComponentType());
                    if (!keywordStronger && "NavTree".equals(result.getComponentType())
                        && ("NavTabs".equals(keywordBasedType) || "NavGroup".equals(keywordBasedType))) {
                        keywordStronger = true;
                    }
                    if (keywordStronger) {
                        log.info("[EntityExtractionStep] 中文关键词覆盖intent推断: {} → {} (query='{}')",
                            result.getComponentType(), keywordBasedType, query);
                        result.setComponentType(keywordBasedType);
                    }
                }
            }
        }

        if (result.getComponentType() == null) {
            result.setComponentType(DEFAULT_COMPONENT_TYPE);
            log.info("[EntityExtractionStep] 无法确定组件类型，默认使用 {}", DEFAULT_COMPONENT_TYPE);
        }
    }

    public void extractModuleInfo(PipelineResult result, String query) {
        ComponentTypeRegistry registry = ComponentTypeRegistry.getInstance();
        EntityResult entityResult = result.getEntityResult();
        Map<String, Object> entities = entityResult.getEntities();

        log.info("[EntityExtractionStep.extractModuleInfo] entry: entities={}, caption={}, moduleName={}, query={}",
            entities != null ? "size=" + entities.size() + " keys=" + entities.keySet() : "null",
            result.getCaption(), result.getModuleName(), query);

        if (entities != null) {
            if (result.getModuleName() == null && entities.get("moduleName") != null) {
                String rawModuleName = entities.get("moduleName").toString();
                String cleanedModuleName = cleanCaption(rawModuleName);
                // ★ opt6: 缩写检测 — 如果moduleName是全大写缩写（如EIR、CRUD），不直接使用
                // 避免LLM推断的缩写作为最终moduleName，后续会由caption重新生成完整英文名称
                if (isAbbreviation(cleanedModuleName)) {
                    log.info("[EntityExtractionStep] opt6: 检测到缩写moduleName='{}', 跳过LLM推断值，将由caption重新生成", cleanedModuleName);
                } else {
                    result.setModuleName(cleanedModuleName);
                }
            }
            if (result.getCaption() == null && entities.get("caption") != null) {
                String rawCaption = entities.get("caption").toString();
                String cleanedCaption = cleanCaption(rawCaption);
                result.setCaption(cleanedCaption);
            }
            if (entityResult.getFieldsAsString() == null || entityResult.getFieldsAsString().isEmpty()) {
                Object fieldsObj = entities.get("fields");
                if (fieldsObj != null) {
                    List<String> fields;
                    if (fieldsObj instanceof List) {
                        fields = (List<String>) fieldsObj;
                    } else {
                        String fieldsStr = fieldsObj.toString();
                        fields = new ArrayList<>(Arrays.asList(fieldsStr.split("[,，、]+")));
                        fields.replaceAll(String::trim);
                        fields.removeIf(String::isEmpty);
                    }
                    if (!fields.isEmpty()) {
                        entityResult.setFieldsAsString(fields);
                        log.info("[EntityExtractionStep] 提取到 {} 个字段", fields.size());
                    }
                }
            }
        }

        if (result.getCaption() == null && query != null && !query.trim().isEmpty()) {
            String caption = extractCaptionFromQuery(query);
            log.info("[EntityExtractionStep.extractModuleInfo] extractCaptionFromQuery: query='{}' → caption='{}'", query, caption);
            if (caption != null) {
                result.setCaption(caption);
                log.info("[EntityExtractionStep] 从查询中提取标题: {}", caption);
            }
        }

        log.info("[EntityExtractionStep.extractModuleInfo] before captionToModuleName: caption='{}', moduleName='{}'", result.getCaption(), result.getModuleName());

        if (result.getModuleName() == null && result.getCaption() != null) {
            String moduleName = captionToModuleName(result.getCaption());
            log.info("[EntityExtractionStep.extractModuleInfo] captionToModuleName: caption='{}' → moduleName='{}'", result.getCaption(), moduleName);
            if (moduleName != null) {
                result.setModuleName(moduleName);
                log.info("[EntityExtractionStep] 从标题生成模块名: {}", moduleName);
            }
        }

        if (result.getModuleName() == null && query != null && !query.trim().isEmpty()) {
            String moduleName = captionToModuleName(query.trim());
            if (moduleName != null) {
                result.setModuleName(moduleName);
                log.info("[EntityExtractionStep] 从查询生成模块名: {}", moduleName);
            }
        }
    }

    /**
     * T4: 字段推断降级逻辑 - 从extractModuleInfo中拆出的推断字段部分
     */
    public void inferFieldsIfNeeded(PipelineResult result, String query) {
        ComponentTypeRegistry registry = ComponentTypeRegistry.getInstance();
        EntityResult entityResult = result.getEntityResult();

        if ((entityResult.getFieldsAsString() == null || entityResult.getFieldsAsString().isEmpty() || isLowQualityFields(entityResult.getFieldsAsString())) && query != null) {
            List<String> inferredFields = registry.inferFields(query, result.getComponentType());
            if (inferredFields != null && !inferredFields.isEmpty() && inferredFields.size() > (entityResult.getFieldsAsString() != null ? entityResult.getFieldsAsString().size() : 0)) {
                entityResult.setFieldsAsString(inferredFields);
                log.info("[EntityExtractionStep] T4:FieldInference 推断字段覆盖: componentType={}, fields={}", result.getComponentType(), inferredFields);
            }
        }
    }

    private String cleanCaption(String caption) {
        return NlpTextPatterns.cleanCaption(caption);
    }

    private String extractCaptionFromQuery(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        String trimmed = NlpTextPatterns.stripVerbPrefix(query.trim());
        trimmed = NlpTextPatterns.cleanCaption(trimmed);
        if (trimmed.isEmpty()) return null;
        return trimmed;
    }

    private boolean isLowQualityFields(List<String> fields) {
        if (fields == null || fields.isEmpty()) return true;
        if (fields.size() == 1) {
            String f = fields.get(0);
            if (f.length() <= 1) return true;
            String[] singleCharFields = {"表", "图", "列", "行", "项", "号", "名"};
            for (String scf : singleCharFields) {
                if (scf.equals(f)) return true;
            }
        }
        return false;
    }

    public void resolveChartEngineType(PipelineResult result, String query) {
         String ct = result.getComponentType();
         if (!"ECharts".equals(ct) && !"FChart".equals(ct) && !"Chart".equals(ct)) return;
         String lowerQuery = query.toLowerCase();
         boolean isFChart = lowerQuery.contains("fchart") || lowerQuery.contains("fusioncharts")
                 || lowerQuery.contains("fusion") || lowerQuery.contains("环形图");
         if (isFChart) {
             result.getEntityResult().setChartEngineType("FCHART");
             log.info("[EntityExtractionStep] T5:ChartEngineRoute 图表引擎路由: ECharts → FChart (query='{}')", query);
         } else {
             result.getEntityResult().setChartEngineType("ECHART");
             log.info("[EntityExtractionStep] T5:ChartEngineRoute 图表引擎路由: ECharts (default)");
         }
         if ("Chart".equals(ct)) {
             result.setComponentType("ECharts");
         }
     }

    /**
     * SVG 引擎选择 — 对齐 resolveChartEngineType
     *
     * 决策矩阵:
     * - SVG: 复杂交互(点击/拖拽/导出)、可编辑画布、自定义图形(custom)、架构图、组织架构图
     * - MERMAID: 简单流程图(flowchart)、思维导图(mindmap)、快速生成、无交互需求
     * - PLANTUML: UML 类图(class)、时序图(sequence)、ER图(erd)
     * - JSON: 网络拓扑图(network/topology)、结构化数据交换、程序化生成
     */
    public void resolveSvgEngineType(PipelineResult result, String query) {
        String ct = result.getComponentType();
        if (!"SVGPaper".equals(ct) && !"SVG".equals(ct)) return;

        DesignResult design = result.getDesignResult();
        String diagramType = design != null ? design.getSvgDiagramType() : null;
        String lowerQuery = query != null ? query.toLowerCase() : "";

        // 默认 SVG
        String engineType = "SVG";

        // Mermaid: 简单流程图/思维导图(无交互关键词)
        if ("flowchart".equals(diagramType) || "mindmap".equals(diagramType)) {
            if (!lowerQuery.contains("交互") && !lowerQuery.contains("点击")
                && !lowerQuery.contains("拖拽") && !lowerQuery.contains("导出")
                && !lowerQuery.contains("编辑")) {
                engineType = "MERMAID";
            }
        }
        // PlantUML: UML 类图/时序图/ER图
        else if ("sequence".equals(diagramType) || "class".equals(diagramType)
                 || "erd".equals(diagramType)) {
            engineType = "PLANTUML";
        }
        // JSON: 网络拓扑/程序化
        else if ("network".equals(diagramType) || "topology".equals(diagramType)) {
            if (lowerQuery.contains("数据") || lowerQuery.contains("json")
                || lowerQuery.contains("程序") || lowerQuery.contains("结构化")) {
                engineType = "JSON";
            }
        }
        // SVG: 复杂交互/架构图/组织架构图/custom(默认)
        else if ("architecture".equals(diagramType) || "orgchart".equals(diagramType)
                 || "custom".equals(diagramType)) {
            engineType = "SVG";
        }

        result.getEntityResult().setSvgEngineType(engineType);
        log.info("[EntityExtractionStep] T5:SvgEngineRoute SVG引擎路由: diagramType={}, engine={} (query='{}')",
            diagramType, engineType, query);
    }

    private boolean hasFieldSignals(PipelineResult result, String query) {
        EntityResult entityResult = result.getEntityResult();
        List<String> fields = entityResult.getFieldsAsString();
        if (fields != null && !fields.isEmpty()) return true;
        Map<String, Object> entities = entityResult.getEntities();
        if (entities != null && entities.containsKey("fields")) {
            Object f = entities.get("fields");
            if (f instanceof List && !((List<?>)f).isEmpty()) return true;
            if (f instanceof String && !((String)f).trim().isEmpty()) return true;
        }
        if (query != null && !query.isEmpty()) {
            String lower = query.toLowerCase();
            if ((lower.contains("字段") && (lower.contains("包含") || lower.contains("有") || lower.contains("包括"))) ||
                lower.contains("属性") && (lower.contains("包含") || lower.contains("有")) ||
                lower.matches(".*[姓名|名称|标题|编号|代码|日期|时间|电话|手机|邮箱|地址|部门|职位|金额|数量|状态|备注].*[，,、].*") ||
                lower.matches(".*[姓名|名称|编号|日期|手机|邮箱|部门|职位|金额|状态].*等.*")) {
                log.info("[EntityExtractionStep] 检测到字段信号: query='{}'", query);
                return true;
            }
        }
        return false;
    }

    private String resolveFieldTypeFromQuery(String query, ComponentTypeRegistry registry) {
        if (query == null || query.isEmpty()) return null;
        String lower = query.toLowerCase();
        if (lower.contains("列表") || lower.contains("表格") || lower.contains("记录") ||
            lower.contains("查询") || lower.contains("搜索") || lower.contains("筛选") ||
            (lower.contains("管理") && !lower.contains("表单"))) {
            return "TreeGrid";
        }
        if (lower.contains("表单") || lower.contains("录入") || lower.contains("填写") ||
            lower.contains("申请") || lower.contains("登记") || lower.contains("编辑") ||
            lower.contains("详情") || lower.contains("信息")) {
            return "FormLayout";
        }
        return "FormLayout";
    }

    private static final int FULL_SPELL_MAX_LENGTH = 12;

    /**
     * ★ opt5: 非业务语义通用词黑名单 — 这些词作为caption时不应转拼音生成moduleName
     * 例如：附件解析时query='附件：\n[表格开始...]' → caption='附件' → moduleName='Fujian'（误识别）
     */
    private static final java.util.Set<String> NON_BUSINESS_CAPTION_BLACKLIST = java.util.Set.of(
        "附件", "上传", "模板", "文件", "文档", "内容", "数据", "信息", "记录", "表单", "表格", "列表",
        "attachment", "upload", "template", "file", "document", "content", "data", "info", "record"
    );

    /**
     * ★ opt6: 检测字符串是否为缩写（全大写、长度2-5个字母）
     * 用于过滤LLM推断的缩写moduleName（如EIR、CRUD、BPM），避免缩写作为最终模块名
     * @param s 待检测字符串
     * @return true=是缩写，应跳过；false=正常名称，可使用
     */
    private boolean isAbbreviation(String s) {
        if (s == null || s.isEmpty()) return false;
        // 长度2-5的纯字母全大写字符串视为缩写
        if (s.length() < 2 || s.length() > 5) return false;
        if (!s.matches("^[A-Z]+$")) return false;
        // 排除常见技术术语（这些是合法的模块名前缀）
        java.util.Set<String> whitelist = java.util.Set.of("UI", "API", "CSS", "SVG", "XML", "JSON", "HTTP", "URL");
        if (whitelist.contains(s)) return false;
        return true;
    }

    private String captionToModuleName(String caption) {
        if (caption == null || caption.trim().isEmpty()) return null;
        String trimmed = caption.trim();

        // ★ opt5: 非业务语义通用词过滤 — 避免"附件"等通用词被误转换为moduleName（如Fujian）
        if (NON_BUSINESS_CAPTION_BLACKLIST.contains(trimmed.toLowerCase())) {
            log.info("[EntityExtractionStep.captionToModuleName] 跳过非业务语义通用词: caption='{}'", trimmed);
            return null;
        }

        // ★ 关键修复：先截取caption的简短部分（到第一个标点/换行/括号），避免整段描述文本被转拼音
        // 例如："员工信息录入表单页面（FormLayout），表单标题为..." → "员工信息录入表单页面"
        int cutIndex = trimmed.length();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '\n' || c == '\r' || c == '，' || c == ',' || c == '。' || c == '.'
                || c == '（' || c == '(' || c == '：' || c == ':' || c == '；' || c == ';'
                || c == '—' || c == '-' || c == '—') {
                cutIndex = i;
                break;
            }
        }
        String shortCaption = trimmed.substring(0, cutIndex).trim();
        if (shortCaption.isEmpty()) shortCaption = trimmed;

        // 进一步截取：最多取前12个字符用于生成moduleName
        if (shortCaption.length() > 12) {
            shortCaption = shortCaption.substring(0, 12);
        }

        boolean hasChinese = containsChinese(shortCaption);
        log.info("[EntityExtractionStep.captionToModuleName] shortCaption='{}', containsChinese={}", shortCaption, hasChinese);
        if (hasChinese) {
            try {
                String moduleName = CnToSpell.getSmartSpell(shortCaption, 20);
                log.info("[EntityExtractionStep.captionToModuleName] getSmartSpell: shortCaption='{}' → moduleName='{}'", shortCaption, moduleName);
                if (moduleName != null && !moduleName.isEmpty()) {
                    return moduleName;
                }
            } catch (Throwable e) {
                log.warn("[EntityExtractionStep.captionToModuleName] 拼音转换失败: caption='{}', errorType={}, error={}", shortCaption, e.getClass().getName(), e.getMessage());
            }
        }

        StringBuilder sb = new StringBuilder();
        boolean capitalizeNext = true;
        for (char c : trimmed.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                if (capitalizeNext) {
                    sb.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    sb.append(c);
                }
            } else if (c == ' ' || c == '_' || c == '-') {
                capitalizeNext = true;
            } else {
                capitalizeNext = true;
            }
        }
        String res = sb.toString();
        if (res.isEmpty()) return null;
        if (Character.isLowerCase(res.charAt(0))) {
            res = Character.toUpperCase(res.charAt(0)) + res.substring(1);
        }
        return res;
    }

    private boolean containsChinese(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= 0x4E00 && ch <= 0x9FFF) return true;
        }
        return false;
    }

    private String toPascalCaseFromPinyin(String pinyin) {
        if (pinyin == null || pinyin.trim().isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        boolean capitalizeNext = true;
        for (char c : pinyin.toCharArray()) {
            if (Character.isLetterOrDigit(c)) {
                if (capitalizeNext) {
                    sb.append(Character.toUpperCase(c));
                    capitalizeNext = false;
                } else {
                    sb.append(c);
                }
            } else {
                capitalizeNext = true;
            }
        }
        String res = sb.toString();
        if (res.isEmpty()) return null;
        return res;
    }
}
