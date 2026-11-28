package net.ooder.scene.step;

import net.ooder.scene.layout.LayoutSceneRecognizer;
import net.ooder.scene.svg.SVGSceneRecognizer;
import net.ooder.sdk.nlp.pipeline.NlpConfigGenerator;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.scene.SceneServiceLocator;
import net.ooder.scene.registry.ComponentTypeRegistry;
import net.ooder.scene.component.ComponentPipelineDispatcher;
import net.ooder.scene.component.ComponentPipelineDispatcher.DispatchContext;
import net.ooder.scene.component.ComponentPipelineDispatcher.DispatchResult;
import net.ooder.scene.workflow.NlpStepWorkflow;
import net.ooder.scene.workflow.ActionNode;
import net.ooder.scene.workflow.DecisionGateway;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import net.ooder.scene.validation.ValidationResult;

/**
 * 配置生成步骤 - NlpStepWorkflow DAG 模式
 *
 * <p>DAG结构：</p>
 * <pre>
 * T1:ComponentTypeFallback → T2:ComponentPipelineDispatch → G1:SceneRoute
 *   ├─ SVGPaper       → T3a:SVGScene
 *   ├─ DEEP_LAYOUT    → T3b:DeepDesign
 *   ├─ CHART_REPORT   → T3c:ChartReport
 *   └─ default        → T3d:LayoutRecognize
 * T4:ConfigGenerate → T5:PostProcess
 * </pre>
 */
public class ConfigGenerationStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ConfigGenerationStep.class);
    private final ComponentPipelineDispatcher componentDispatcher = new ComponentPipelineDispatcher();

    /** 步骤内部工作流DAG - 延迟初始化(DCL) */
    private volatile NlpStepWorkflow workflow;
    private final Object workflowLock = new Object();

    /** ★ 修复(2026-09-10): 用于 sceneType 兜底反查（sceneDispatch 配置表） */
    private final net.ooder.scene.knowledge.IntentKnowledgeConfig intentConfig =
        net.ooder.scene.knowledge.IntentKnowledgeConfig.getInstance();

    @Override
    public String getStepName() {
        return "config_generation";
    }

    @Override
    public int getOrder() {
        return 30;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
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
        return NlpStepWorkflow.builder("config_generation")

            // === T1: ComponentType降级逻辑 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "component_type_fallback"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String componentType = result.getComponentType();
                    if ("Form".equals(componentType)) {
                        componentType = "FormLayout";
                        result.setComponentType(componentType);
                    }

                    // ★ 降级0: 如果 result.componentType 为空，从 context.componentType 恢复
                    // （SceneGroup切换时result可能未传播componentType，但context.componentType由
                    // PipelineStepAdapter.propagateAccumulatedToContext从ScenarioContext复制，始终可用）
                    if ((componentType == null || componentType.trim().isEmpty()) && context.getComponentType() != null) {
                        componentType = context.getComponentType();
                        if ("Form".equals(componentType)) {
                            componentType = "FormLayout";
                        }
                        result.setComponentType(componentType);
                        log.info("[ConfigGenerationStep] 从context.componentType恢复: componentType={}", componentType);
                    }

                    String sceneGroupId = context.getSceneGroupId();
                    log.info("[ConfigGenerationStep] 生成配置: componentType={}, sceneGroupId={}", componentType, sceneGroupId);

                    // 降级：如果 componentType 为空，从 intent 推断
                    if ((componentType == null || componentType.trim().isEmpty()) && result.getIntent() != null) {
                        ComponentTypeRegistry registry = ComponentTypeRegistry.getInstance();
                        String inferredType = registry.resolveComponentTypeByIntent(result.getIntent());
                        if (inferredType != null && !inferredType.isEmpty()) {
                            componentType = inferredType;
                            result.setComponentType(componentType);
                            log.info("[ConfigGenerationStep] 从intent降级推断componentType: intent={} → componentType={}", result.getIntent(), componentType);
                        }
                    }

                    // 将componentType存入extensions供后续节点使用
                    context.getExtensions().put("_componentType", componentType);

                    // 降级：如果 fields 为空但 entities 中有字段信息，尝试恢复
                    if ((result.getFields() == null || result.getFields().isEmpty())
                            && result.getEntities() != null) {
                        Object fieldsObj = result.getEntities().get("fields");
                        if (fieldsObj instanceof java.util.List) {
                            @SuppressWarnings("unchecked")
                            java.util.List<String> fieldsList = (java.util.List<String>) fieldsObj;
                            if (!fieldsList.isEmpty()) {
                                result.setFields(fieldsList);
                                log.info("[ConfigGenerationStep] 从entities恢复fields: fieldsCount={}", fieldsList.size());
                            }
                        }
                    }

                    // ★ 2026-11-22 R2：EntityResult 兜底（FormLayout 空壳）
                    // 现象：字段只存在于 EntityResult.fields(List<Map>)，未同步到 entities.fields，
                    //       下游 FormLayoutConfigGenerator 读到空 fields → 只产出 PAGECTX+HIDDENINPUT。
                    // 口径：仅当 result.fields 仍为空时兜底，不覆盖已有字段。
                    if ((result.getFields() == null || result.getFields().isEmpty())) {
                        java.util.List<String> recovered = recoverFieldsFromEntityResult(result.getEntityResult());
                        if (recovered != null && !recovered.isEmpty()) {
                            result.setFields(recovered);
                            log.info("[ConfigGenerationStep] R2兜底: 从EntityResult.fields恢复fields, count={}, sample={}",
                                    recovered.size(), recovered.subList(0, Math.min(3, recovered.size())));
                        }
                    }

                    // 消费 SkillExecutionStep 产出的 Skill 结果
                    Object skillResults = context.getExtension("_skillExecutionResults");
                    if (skillResults != null) {
                        result.putExtension("_skillExecutionResults", skillResults);
                        log.debug("[ConfigGenerationStep] 已注入 Skill 结果到 extensions");
                    }

                    log.info("[ConfigGenerationStep] T1:ComponentTypeFallback → componentType={}", componentType);
                    return NodeResult.success("component_type_fallback");
                }
            })

            // === T2: 组件级管线分发 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "component_pipeline_dispatch"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String componentType = (String) context.getExtensions().get("_componentType");

                    if (componentType != null && !componentType.trim().isEmpty()) {
                        DispatchContext dispatchCtx = new DispatchContext();
                        dispatchCtx.setGenJson(result.getGenJson());
                        dispatchCtx.setUserQuery(context.getQuery());
                        dispatchCtx.setSceneType(result.getIntentResult().getSceneType());
                        dispatchCtx.setWorkMode(context.getWorkMode());
                        dispatchCtx.setPhase("generation");
                        DispatchResult dispatchResult = componentDispatcher.dispatch(componentType, dispatchCtx);
                        // 将组件知识文档写入designResult供后续步骤消费
                        if (dispatchResult.getKnowledgeDocument() != null) {
                            result.getDesignResult().setComponentKnowledgeDoc(dispatchResult.getKnowledgeDocument());
                        }
                        if (dispatchResult.getCallbackMapping() != null) {
                            Map<String, Object> callbackMap = new java.util.LinkedHashMap<>(dispatchResult.getCallbackMapping());
                            result.getDesignResult().setCallbackMapping(callbackMap);
                        }
                        if (dispatchResult.getActionMapping() != null) {
                            Map<String, Object> actionMap = new java.util.LinkedHashMap<>();
                            actionMap.put("actions", dispatchResult.getActionMapping());
                            result.getDesignResult().setActionMapping(actionMap);
                        }
                    }

                    log.info("[ConfigGenerationStep] T2:ComponentPipelineDispatch → done");
                    return NodeResult.success("component_pipeline_dispatch");
                }
            })

            // === G1: 场景路由决策网关 ===
            .addGateway("scene_route", new DecisionGateway() {
                @Override
                public String getNodeId() { return "scene_route"; }

                @Override
                public String[] getBranchNames() { return new String[]{"SVGPaper", "DEEP_LAYOUT", "CHART_REPORT", "default"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String componentType = (String) context.getExtensions().get("_componentType");

                    if (componentType == null || componentType.trim().isEmpty()) {
                        log.warn("[ConfigGenerationStep] 无组件类型，标记需要 LLM 降级");
                        result.getQualityResult().setNeedLlmFallback(true);
                        result.getQualityResult().setConfigGenSkipReason("missing_componentType");
                        return NodeResult.branch("scene_route", "default");
                    }

                    // 解析query存入extensions
                    String query = resolveOriginalQuery(context);
                    context.getExtensions().put("_query", query);

                    if ("SVGPaper".equals(componentType)) {
                        return NodeResult.branch("scene_route", "SVGPaper");
                    }

                    String sceneType = resolveSceneType(result);
                    context.getExtensions().put("_sceneType", sceneType);
                    log.info("[ConfigGenerationStep] 布局场景识别: query='{}', componentType={}, sceneType={}", query, componentType, sceneType);

                    if ("DEEP_LAYOUT".equals(sceneType) && !ComponentTypeRegistry.getInstance().isExcludeFromLayoutUpgrade(componentType)) {
                        return NodeResult.branch("scene_route", "DEEP_LAYOUT");
                    }

                    if ("CHART_REPORT".equals(sceneType)) {
                        return NodeResult.branch("scene_route", "CHART_REPORT");
                    }

                    return NodeResult.branch("scene_route", "default");
                }
            })

            // === T3a: SVG场景分支 ===
            .addNode("scene_route:SVGPaper", new ActionNode() {
                @Override
                public String getNodeId() { return "svg_scene"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = (String) context.getExtensions().get("_query");
                    log.info("[ConfigGenerationStep] SVG专用分支: query='{}'", query);

                    SVGSceneRecognizer.SVGSceneResult svgScene = SVGSceneRecognizer.getInstance().recognize(query, "SVGPaper");
                    log.info("[ConfigGenerationStep] SVG场景识别: diagramType={}, styleIntent={}, eventIntent={}, behaviorIntent={}, confidence={}",
                        svgScene.diagramType, svgScene.styleIntent, svgScene.eventIntent, svgScene.behaviorIntent, svgScene.confidence);

                    result.getDesignResult().setSvgDiagramType(svgScene.diagramType);
                    result.getDesignResult().setSvgStyleIntent(svgScene.styleIntent);
                    result.getDesignResult().setSvgEventIntent(svgScene.eventIntent);
                    result.getDesignResult().setSvgBehaviorIntent(svgScene.behaviorIntent);
                    result.getDesignResult().setSvgConfidence(svgScene.confidence);

                    // ★ SVG 引擎选择(对齐 Chart 的 resolveChartEngineType)
                    new EntityExtractionStep().resolveSvgEngineType(result, query);
                    String svgEngine = result.getEntityResult().getSvgEngineType();
                    log.info("[ConfigGenerationStep] T3a:SVGScene SVG引擎选择: {}", svgEngine);

                    // 记录当前分支的componentType用于后续ConfigGenerate
                    context.getExtensions().put("_configComponentType", "SVGPaper");

                    log.info("[ConfigGenerationStep] T3a:SVGScene → done");
                    return NodeResult.success("svg_scene");
                }
            })

            // === T3b: DEEP_LAYOUT深度设计分支 ===
            .addNode("scene_route:DEEP_LAYOUT", new ActionNode() {
                @Override
                public String getNodeId() { return "deep_design"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = (String) context.getExtensions().get("_query");
                    String componentType = (String) context.getExtensions().get("_componentType");
                    log.info("[ConfigGenerationStep] DEEP_LAYOUT深度设计分支: query='{}', originalType={}", query, componentType);

                    LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
                        .recognize(query, "Layout", result.getFields(), "PORTAL");

                    result.getDesignResult().setLayoutSceneId(layoutScene.scenarioId != null ? layoutScene.scenarioId : "portal");
                    result.getDesignResult().setLayoutTemplateId(layoutScene.templateId != null ? layoutScene.templateId : "portal-default");
                    result.getDesignResult().setLayoutConfidence(Math.max(layoutScene.score, 25));
                    result.getIntentResult().setOriginalComponentType(componentType);
                    result.getDesignResult().setDeepDesignMode(true);
                    result.getDesignResult().setNeedsFourSeparationAudit(true);
                    result.getIntentResult().setTargetScene("deep-design");
                    result.getDesignResult().setClsAuditEnabled(true);
                    result.getDesignResult().setForceLlmAnalysis(true);

                    String originalType = componentType;
                    // ★★★ Loop修复#15 (2026-07-28): DEEP_LAYOUT不再将componentType改为Layout
                    // 根因: 与CHART_REPORT同理，升级为Layout导致空壳。
                    // 保留原始componentType（如NavTree），让NlpMetaBuilder直接构建对应组件。
                    // 深度设计模式仍通过DesignResult.deepDesignMode/fourSeparationAudit传递。
                    // result.setComponentType("Layout"); // ← 旧逻辑：升级为Layout（导致空壳）
                    log.info("[ConfigGenerationStep] DEEP_LAYOUT场景保持: {} (不升级Layout, 场景={}, 深度设计模式=true, 四分离审计=强制)",
                        originalType, layoutScene.scenarioId);

                    context.getExtensions().put("_configComponentType", componentType);

                    log.info("[ConfigGenerationStep] T3b:DeepDesign → done");
                    return NodeResult.success("deep_design");
                }
            })

            // === T3c: CHART_REPORT图表分支 ===
            .addNode("scene_route:CHART_REPORT", new ActionNode() {
                @Override
                public String getNodeId() { return "chart_report"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = (String) context.getExtensions().get("_query");
                    String componentType = (String) context.getExtensions().get("_componentType");
                    String sceneType = (String) context.getExtensions().get("_sceneType");
                    log.info("[ConfigGenerationStep] CHART_REPORT专用分支: query='{}', originalType={}", query, componentType);

                    LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
                        .recognize(query, componentType, result.getFields(), sceneType);

                    String templateId = layoutScene.scenarioId.equals("chart-report") ? layoutScene.templateId : "vertical-chart-report";
                    double confidence = layoutScene.score;

                    result.getDesignResult().setLayoutSceneId("chart-report");
                    result.getDesignResult().setLayoutTemplateId(templateId);
                    result.getDesignResult().setLayoutConfidence(Math.max(confidence, 20));
                    result.getIntentResult().setOriginalComponentType(componentType);
                    result.getDesignResult().setChartReportScene(true);

                    String chartCategory = resolveChartCategory(result);
                    String engineType = resolveChartEngine(result);
                    result.getDesignResult().setChartCategory(chartCategory);
                    result.getDesignResult().setChartEngineType(engineType);

                    boolean needsDataBinding = result.getDesignResult().isNeedsDataBinding();
                    boolean needsGrid = result.getDesignResult().isNeedsGrid();
                    result.getDesignResult().setNeedsDataBinding(needsDataBinding);
                    result.getDesignResult().setNeedsGrid(needsGrid);

                    String originalType = componentType;
                    // ★★★ Loop修复#15 (2026-07-28): CHART_REPORT不再将componentType改为Layout
                    // 根因: Chart→Layout升级导致NlpMetaBuilder.buildLayout()生成空壳(无ECharts子组件)，
                    // 而buildECharts()能正确生成Chart组件。保留原始componentType让下游直接构建Chart。
                    // Layout容器信息仍通过DesignResult.layoutSceneId/layoutTemplateId传递，
                    // 供四分离审计和前端使用。
                    // result.setComponentType("Layout"); // ← 旧逻辑：升级为Layout（导致空壳）
                    log.info("[ConfigGenerationStep] CHART_REPORT场景保持: {} (不升级Layout, 模板={}, chartCategory={}, engine={})",
                        originalType, templateId, chartCategory, engineType);

                    context.getExtensions().put("_configComponentType", componentType);

                    log.info("[ConfigGenerationStep] T3c:ChartReport → done");
                    return NodeResult.success("chart_report");
                }
            })

            // === T3d: 默认分支 - 布局场景识别 ===
            .addNode("scene_route:default", new ActionNode() {
                @Override
                public String getNodeId() { return "layout_recognize"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String componentType = (String) context.getExtensions().get("_componentType");

                    // 无组件类型时已在G1标记降级，直接跳过
                    if (componentType == null || componentType.trim().isEmpty()) {
                        log.info("[ConfigGenerationStep] T3d:LayoutRecognize → skip (no componentType)");
                        return NodeResult.success("layout_recognize");
                    }

                    String query = (String) context.getExtensions().get("_query");

                    // ★★★ 2026-11-04（D04）：纯表单语义优先 —— 禁止 FormLayout 被误降级成 NavTree。
                    //   实测：需求里写「每行一个字段」的垂直表单 + 「费用明细子表」，因 query 含表格类
                    //   词被 Loop#16b 判成 CRUD → NavTree，字段最终只生成到 Grid，表单画布 0 组件。
                    //   判据：出现「录入/填写表单」「每行一个字段」「必填校验」且没有"管理页面/增删改查/列表页"
                    //   这类复合页面语义时，锁定 FormLayout。
                    boolean pureFormIntent = false;
                    if (query != null) {
                        String lower = query.toLowerCase();
                        boolean formSemantics = lower.contains("表单") || lower.contains("录入")
                            || lower.contains("填写") || lower.contains("form");
                        boolean explicitFormLayout = lower.contains("每行一个字段") || lower.contains("垂直布局")
                            || lower.contains("垂直排列") || lower.contains("必填校验");
                        boolean managementSemantics = lower.contains("管理页面") || lower.contains("增删改查")
                            || lower.contains("列表页") || lower.contains("查询列表") || lower.contains("crud");
                        pureFormIntent = formSemantics && explicitFormLayout && !managementSemantics;
                    }

                    // ★★★ Loop修复#16b (2026-07-28): CRUD场景降级 — FormLayout → NavTree
                    // 根因: CRUD意图被分类为FormLayout(仅表单)而非NavTree(导航+表单+表格复合)
                    // 修复: 检测CRUD语义(query含CRUD+表格关键词)，将FormLayout降级为NavTree
                    if ("FormLayout".equals(componentType) || "Form".equals(componentType)) {
                        if (query != null) {
                            String lower = query.toLowerCase();
                            boolean hasCrudKeywords = lower.contains("crud") || lower.contains("增删改查")
                                || lower.contains("管理页面") || lower.contains("完整管理");
                            boolean hasGridKeywords = lower.contains("表格") || lower.contains("列表")
                                || lower.contains("grid") || lower.contains("treegrid")
                                || lower.contains("数据表");
                            // CRUD + 表格 = 复合组件，需要NavTree而非纯Form
                            // ★ 2026-11-04：纯表单语义不做降级（见上 pureFormIntent 说明）
                            if ((hasCrudKeywords || hasGridKeywords) && !pureFormIntent) {
                                String originalType = componentType;
                                componentType = "NavTree";
                                result.setComponentType("NavTree");
                                result.getIntentResult().setOriginalComponentType(originalType);
                                log.info("[ConfigGenerationStep] Loop#16b CRUD降级: {} → NavTree (query='{}', reason=CRUD+表格需复合组件)",
                                    originalType, query);
                            } else if (pureFormIntent) {
                                log.info("[ConfigGenerationStep] Loop#16b 表单优先: 保留 FormLayout（query 含垂直表单语义）");
                            }
                        }
                    }

                    LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
                        .recognize(query, componentType, result.getFields(), (String) context.getExtensions().get("_sceneType"));
                    log.info("[ConfigGenerationStep] 场景识别结果: scenario={}, template={}, score={}",
                        layoutScene.scenarioId, layoutScene.templateId, layoutScene.score);

                    if (layoutScene.score >= 15 && !"crud-list".equals(layoutScene.scenarioId)
                        && !pureFormIntent
                        && !ComponentTypeRegistry.getInstance().isExcludeFromLayoutUpgrade(componentType)) {
                        String originalType = componentType;

                        // ★★★ Loop修复#16 (2026-07-28): CRUD场景降级 — Layout → NavTree
                        // 根因: CRUD页面使用Layout作为componentType时，buildLayout()生成空壳(无NavTree/Form/Grid子组件)
                        // 而buildNavTree()能正确生成NavTree+Form+Grid复合结构。
                        // 修复: 检测CRUD语义(query含CRUD/增删改查/管理页面+表格+表单)，将Layout降级为NavTree
                        boolean isCrudIntent = false;
                        if (query != null) {
                            String lower = query.toLowerCase();
                            boolean hasCrudKeywords = lower.contains("crud") || lower.contains("增删改查")
                                || lower.contains("管理页面") || lower.contains("搜索表单")
                                || lower.contains("完整管理");
                            boolean hasGridKeywords = lower.contains("表格") || lower.contains("列表")
                                || lower.contains("grid") || lower.contains("treegrid")
                                || lower.contains("数据表");
                            boolean hasFormKeywords = lower.contains("表单") || lower.contains("编辑")
                                || lower.contains("form") || lower.contains("新增");
                            // CRUD = 显式CRUD关键词 OR (表格+表单组合)
                            isCrudIntent = hasCrudKeywords || (hasGridKeywords && hasFormKeywords);
                        }

                        if (isCrudIntent) {
                            componentType = "NavTree";
                            result.setComponentType("NavTree");
                            result.getDesignResult().setLayoutSceneId(layoutScene.scenarioId);
                            result.getDesignResult().setLayoutTemplateId(layoutScene.templateId);
                            result.getDesignResult().setLayoutConfidence(layoutScene.score);
                            result.getIntentResult().setOriginalComponentType(originalType);
                            log.info("[ConfigGenerationStep] Loop#16 CRUD降级: {} → NavTree (query='{}', 场景={}, score={})",
                                originalType, query, layoutScene.scenarioId, layoutScene.score);
                        } else {
                            componentType = "Layout";
                            result.setComponentType("Layout");
                            result.getDesignResult().setLayoutSceneId(layoutScene.scenarioId);
                            result.getDesignResult().setLayoutTemplateId(layoutScene.templateId);
                            result.getDesignResult().setLayoutConfidence(layoutScene.score);
                            result.getIntentResult().setOriginalComponentType(originalType);
                            log.info("[ConfigGenerationStep] 布局场景识别: {} → Layout (场景={}, 模板={}, score={})",
                                originalType, layoutScene.scenarioId, layoutScene.templateId, layoutScene.score);
                        }
                    }

                    context.getExtensions().put("_configComponentType", componentType);

                    log.info("[ConfigGenerationStep] T3d:LayoutRecognize → componentType={}", componentType);
                    return NodeResult.success("layout_recognize");
                }
            })

            // === T4: 配置生成（NlpConfigGenerator.generate） ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "config_generate"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String componentType = (String) context.getExtensions().get("_configComponentType");
                    if (componentType == null) {
                        componentType = (String) context.getExtensions().get("_componentType");
                    }

                    // 无组件类型时已在G1标记降级，直接返回
                    if (componentType == null || componentType.trim().isEmpty()) {
                        log.info("[ConfigGenerationStep] T4:ConfigGenerate → skip (no componentType)");
                        return NodeResult.success("config_generate");
                    }

                    String query = (String) context.getExtensions().get("_query");

                    SceneServiceLocator pipeline = new SceneServiceLocator();
                    NlpConfigGenerator generator = pipeline.getConfigGenerator(componentType);

                    if (generator == null) {
                        log.warn("[ConfigGenerationStep] 无匹配的配置生成器: {}，标记需要 LLM 降级", componentType);
                        result.getQualityResult().setNeedLlmFallback(true);
                        result.getQualityResult().setConfigGenSkipReason("no_generator_for_" + componentType);
                        return NodeResult.success("config_generate");
                    }

                    NlpConfigGenerator.NlpEntityExtraction extraction = new NlpConfigGenerator.NlpEntityExtraction();
                    extraction.setIntent(result.getIntent());
                    extraction.setComponentType(componentType);
                    extraction.setModuleName(result.getModuleName());
                    extraction.setCaption(result.getCaption());
                    extraction.setFields(result.getFields());
                    // ★ DEBUG: 追踪fieldEnglishNames传递
                    log.info("[ConfigGenerationStep] EntityResult fieldEnglishNames={}, moduleEnglishName={}, fieldTypes={}",
                        result.getEntityResult().getFieldEnglishNames(),
                        result.getEntityResult().getModuleEnglishName(),
                        result.getEntityResult().getFieldTypes() != null ? result.getEntityResult().getFieldTypes().size() : 0);
                    Map<String, Object> extractionEntities = result.getEntities() != null ? new HashMap<>(result.getEntities()) : new HashMap<>();
                    // 从 designResult 注入布局/SVG/图表场景信息到 extractionEntities
                    if (result.getDesignResult().getLayoutSceneId() != null) {
                        extractionEntities.put("_layoutSceneId", result.getDesignResult().getLayoutSceneId());
                    }
                    if (result.getDesignResult().getLayoutTemplateId() != null) {
                        extractionEntities.put("_layoutTemplateId", result.getDesignResult().getLayoutTemplateId());
                    }
                    if (result.getIntentResult().getOriginalComponentType() != null) {
                        extractionEntities.put("_originalComponentType", result.getIntentResult().getOriginalComponentType());
                    }
                    if (result.getDesignResult().getSvgDiagramType() != null) {
                        extractionEntities.put("_svgDiagramType", result.getDesignResult().getSvgDiagramType());
                    }
                    if (result.getDesignResult().getSvgStyleIntent() != null) {
                        extractionEntities.put("_svgStyleIntent", result.getDesignResult().getSvgStyleIntent());
                    }
                    if (result.getDesignResult().getSvgEventIntent() != null) {
                        extractionEntities.put("_svgEventIntent", result.getDesignResult().getSvgEventIntent());
                    }
                    if (result.getDesignResult().getSvgBehaviorIntent() != null) {
                        extractionEntities.put("_svgBehaviorIntent", result.getDesignResult().getSvgBehaviorIntent());
                    }
                    if (result.getDesignResult().isChartReportScene()) {
                        extractionEntities.put("_chartReportScene", true);
                    }
                    if (result.getDesignResult().getChartCategory() != null) {
                        extractionEntities.put("_chartCategory", result.getDesignResult().getChartCategory());
                    }
                    if (result.getDesignResult().isNeedsDataBinding()) {
                        extractionEntities.put("_needsDataBinding", true);
                    }
                    if (result.getDesignResult().isNeedsGrid()) {
                        extractionEntities.put("_needsGrid", true);
                    }

                    // ★ 关键修复：将EntityResult专有字段注入extractionEntities
                    // EntityResolutionStep设置了fieldEnglishNames/fieldTypes/moduleEnglishName到EntityResult
                    // 但ConfigGenerationStep只从result.getEntities()构建extraction
                    // 需要注入到extractionEntities以便FormLayoutConfigGenerator能读取到
                    if (result.getEntityResult().getFieldEnglishNames() != null && !result.getEntityResult().getFieldEnglishNames().isEmpty()) {
                        extractionEntities.put("fieldEnglishNames", result.getEntityResult().getFieldEnglishNames());
                    }
                    if (result.getEntityResult().getFieldTypes() != null && !result.getEntityResult().getFieldTypes().isEmpty()) {
                        extractionEntities.put("fieldTypes", result.getEntityResult().getFieldTypes());
                    }
                    if (result.getEntityResult().getModuleEnglishName() != null) {
                        extractionEntities.put("moduleEnglishName", result.getEntityResult().getModuleEnglishName());
                    }
                    if (result.getEntityResult().getApiBaseUrl() != null) {
                        extractionEntities.put("apiBaseUrl", result.getEntityResult().getApiBaseUrl());
                    }
                    // ★ 2026-11-22 NavTree 子视图修复：contentModules/navInteractions/navContainer
                    // 只存在 EntityResult，未进入 result.entities ⇒ 下游 llmMeta 缺键 ⇒
                    // TreeView items 退化为 Void、Tabs items 为空、右侧子视图不渲染。
                    if (result.getEntityResult().getContentModules() != null
                            && !result.getEntityResult().getContentModules().isEmpty()) {
                        extractionEntities.put("contentModules", result.getEntityResult().getContentModules());
                    }
                    if (result.getEntityResult().getNavInteractions() != null
                            && !result.getEntityResult().getNavInteractions().isEmpty()) {
                        extractionEntities.put("navInteractions", result.getEntityResult().getNavInteractions());
                    }
                    if (result.getEntityResult().getNavContainer() != null
                            && !result.getEntityResult().getNavContainer().isEmpty()) {
                        extractionEntities.put("navContainer", result.getEntityResult().getNavContainer());
                    }

                    extraction.setEntities(extractionEntities);
                    extraction.setOriginalQuery(query);

                    Map<String, Object> config = new HashMap<>();
                    if (result.getDesignResult().getChartEngineType() != null) {
                        config.put("engineType", result.getDesignResult().getChartEngineType());
                    }
                    if (result.getDesignResult().isChartReportScene()) {
                        config.put("chartReportScene", true);
                        if (result.getDesignResult().getChartCategory() != null) {
                            config.put("chartCategory", result.getDesignResult().getChartCategory());
                        }
                        if (result.getDesignResult().isNeedsDataBinding()) {
                            config.put("needsDataBinding", true);
                        }
                        if (result.getDesignResult().isNeedsGrid()) {
                            config.put("needsGrid", true);
                        }
                    }

                    String genJson = generator.generate(extraction, config);
                    result.setGenJson(genJson);

                    // 将config存入extensions供PostProcess使用
                    context.getExtensions().put("_generatorConfig", config);
                    context.getExtensions().put("_extractionFields", extraction.getFields());

                    log.info("[ConfigGenerationStep] T4:ConfigGenerate → done");
                    return NodeResult.success("config_generate");
                }
            })

            // === T5: 后处理（模板覆盖回写 + forceLlmAnalysis标记） ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "post_process"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> config = (Map<String, Object>) context.getExtensions().get("_generatorConfig");
                    Object extractionFieldsObj = context.getExtensions().get("_extractionFields");

                    // 如果generator通过模板覆盖了fields，回写到previousResult以供下游使用
                    if (config != null && config.containsKey("overriddenFields")) {
                        @SuppressWarnings("unchecked")
                        List<String> overriddenFields = (List<String>) config.get("overriddenFields");
                        if (overriddenFields != null && !overriddenFields.isEmpty()) {
                            int originalCount = 0;
                            if (extractionFieldsObj instanceof List) {
                                originalCount = ((List<?>) extractionFieldsObj).size();
                            }
                            result.setFields(overriddenFields);
                            log.info("[ConfigGenerationStep] 模板覆盖fields回写: originalCount={}, overriddenCount={}",
                                originalCount, overriddenFields.size());
                        }
                    }

                    if (context.isForceLlmAnalysis()) {
                        result.getQualityResult().setNeedLlmFallback(true);
                        log.info("[ConfigGenerationStep] 生成器标记需要LLM降级: reason=forceLlmAnalysis");
                    }
                    if (result.getDesignResult().isUsedDefaultFields()) {
                        // already set by upstream
                    }

                    log.info("[ConfigGenerationStep] T5:PostProcess → done");
                    return NodeResult.success("post_process");
                }
            })

            .build();
    }

    public String resolveSceneType(PipelineResult previousResult) {
        return resolveSceneType(previousResult, null);
    }

    /**
     * 解析场景类型（带兜底）。
     * <p>★ 修复(2026-09-10)：上游 intent 分类的 sceneType 可能未传递到组件生成子流程
     * （不同 PipelineResult 实例），导致此处恒为 null → CHART_REPORT/DEEP_LAYOUT 分支不可达，
     * 图表请求落入 default 布局装配，生成 Layout+TreeView+Form 组件树，
     * 与 moduleViewType=ECHARTCONFIG 不一致（后续 AggRootBuild.updateModule 类型不匹配）。
     * <p>兜底顺序：intentResult.sceneType → sceneDispatch[intent].sceneType → 组件类型映射。
     */
    public String resolveSceneType(PipelineResult previousResult, String componentType) {
        String sceneType = previousResult != null && previousResult.getIntentResult() != null
            ? previousResult.getIntentResult().getSceneType() : null;
        if (sceneType != null && !sceneType.isEmpty() && !"UNKNOWN".equals(sceneType)) {
            return sceneType;
        }
        try {
            String intent = previousResult != null ? previousResult.getIntent() : null;
            if (intent != null && !intent.isEmpty()) {
                java.util.Map<String, Object> entry = intentConfig.getSceneDispatch().get(intent);
                if (entry != null && entry.get("sceneType") != null) {
                    String resolved = entry.get("sceneType").toString();
                    log.info("[ConfigGenerationStep] resolveSceneType 兜底(按intent={}反查): {}", intent, resolved);
                    return resolved;
                }
            }
        } catch (Exception e) {
            log.debug("[ConfigGenerationStep] resolveSceneType兜底(intent反查)失败: {}", e.getMessage());
        }
        if ("ECharts".equals(componentType) || "FChart".equals(componentType)) {
            log.info("[ConfigGenerationStep] resolveSceneType 兜底(按componentType={}映射): CHART_REPORT", componentType);
            return "CHART_REPORT";
        }
        return sceneType;
    }

    String resolveChartCategory(PipelineResult previousResult) {
        String category = previousResult.getDesignResult().getChartCategory();
        if (category != null) return category;
        if (previousResult.getEntities() != null) {
            Object catObj = previousResult.getEntities().get("chartCategory");
            if (catObj instanceof String) return (String) catObj;
        }
        return "bar";
    }

    public String resolveChartEngine(PipelineResult previousResult) {
        String engine = previousResult.getDesignResult().getChartEngineType();
        if (engine != null) return engine;
        if (previousResult.getEntityResult().getChartEngineType() != null) {
            return previousResult.getEntityResult().getChartEngineType();
        }
        if (previousResult.getEntities() != null) {
            Object engineObj = previousResult.getEntities().get("engineType");
            if (engineObj instanceof String) return (String) engineObj;
        }
        return "ECHART";
    }

    public String resolveOriginalQuery(PipelineContext context) {
        String originalQuery = context.getOriginalQuery();
        if (originalQuery != null && !originalQuery.trim().isEmpty()) {
            return originalQuery;
        }
        return context.getQuery();
    }

    private void validateSVGPaperGenJson(String genJson, PipelineResult previousResult) {
        try {
            com.alibaba.fastjson2.JSONObject parsed = com.alibaba.fastjson2.JSON.parseObject(genJson);
            if (parsed == null) return;
            Class<?> validatorClass = Class.forName("net.ooder.engine.llm.svg.SVGPaperValidator");
            java.lang.reflect.Method validateMethod = validatorClass.getMethod("validateGenJson", com.alibaba.fastjson2.JSONObject.class);
            Object validationResult = validateMethod.invoke(null, parsed);
            Class<?> resultClass = validationResult.getClass();
            java.lang.reflect.Method isValidMethod = resultClass.getMethod("isValid");
            java.lang.reflect.Method getErrorsMethod = resultClass.getMethod("getErrors");
            java.lang.reflect.Method getWarningsMethod = resultClass.getMethod("getWarnings");
            boolean valid = (boolean) isValidMethod.invoke(validationResult);
            previousResult.getDesignResult().setSvgValidationValid(valid);
            Object errors = getErrorsMethod.invoke(validationResult);
            if (errors instanceof java.util.List && !((java.util.List<?>) errors).isEmpty()) {
                @SuppressWarnings("unchecked")
                List<String> errorList = (List<String>) errors;
                previousResult.getDesignResult().setSvgValidationErrors(errorList);
                log.warn("[ConfigGenerationStep] SVG校验错误: {}", errors);
            }
            Object warnings = getWarningsMethod.invoke(validationResult);
            if (warnings instanceof java.util.List && !((java.util.List<?>) warnings).isEmpty()) {
                @SuppressWarnings("unchecked")
                List<String> warningList = (List<String>) warnings;
                previousResult.getDesignResult().setSvgValidationWarnings(warningList);
            }
            log.info("[ConfigGenerationStep] SVG校验结果: valid={}", valid);
        } catch (ClassNotFoundException e) {
            log.debug("[ConfigGenerationStep] SVGPaperValidator不可用，跳过SVG校验");
        } catch (Exception e) {
            log.warn("[ConfigGenerationStep] SVG校验异常: {}", e.getMessage());
        }
    }

    // ==================== SkillFlow节点暴露方法 ====================

    /**
     * T1: ComponentType降级逻辑
     */
    public void componentTypeFallback(PipelineContext context, PipelineResult result) {
        String componentType = result.getComponentType();
        if ("Form".equals(componentType)) {
            componentType = "FormLayout";
            result.setComponentType(componentType);
        }

        String sceneGroupId = context.getSceneGroupId();
        log.info("[ConfigGenerationStep] 生成配置: componentType={}, sceneGroupId={}", componentType, sceneGroupId);

        if ((componentType == null || componentType.trim().isEmpty()) && result.getIntent() != null) {
            ComponentTypeRegistry registry = ComponentTypeRegistry.getInstance();
            String inferredType = registry.resolveComponentTypeByIntent(result.getIntent());
            if (inferredType != null && !inferredType.isEmpty()) {
                componentType = inferredType;
                result.setComponentType(componentType);
                log.info("[ConfigGenerationStep] 从intent降级推断componentType: intent={} → componentType={}", result.getIntent(), componentType);
            }
        }

        context.getExtensions().put("_componentType", componentType);

        if ((result.getFields() == null || result.getFields().isEmpty())
                && result.getEntities() != null) {
            Object fieldsObj = result.getEntities().get("fields");
            if (fieldsObj instanceof java.util.List) {
                @SuppressWarnings("unchecked")
                java.util.List<String> fieldsList = (java.util.List<String>) fieldsObj;
                if (!fieldsList.isEmpty()) {
                    result.setFields(fieldsList);
                    log.info("[ConfigGenerationStep] 从entities恢复fields: fieldsCount={}", fieldsList.size());
                }
            }
        }

        Object skillResults = context.getExtension("_skillExecutionResults");
        if (skillResults != null) {
            result.putExtension("_skillExecutionResults", skillResults);
            log.debug("[ConfigGenerationStep] 已注入 Skill 结果到 extensions");
        }

        log.info("[ConfigGenerationStep] T1:ComponentTypeFallback → componentType={}", componentType);
    }

    /**
     * T2: 组件管线分发
     */
    public void componentPipelineDispatch(PipelineContext context, PipelineResult result) {
        String componentType = (String) context.getExtensions().get("_componentType");

        if (componentType != null && !componentType.trim().isEmpty()) {
            DispatchContext dispatchCtx = new DispatchContext();
            dispatchCtx.setGenJson(result.getGenJson());
            dispatchCtx.setUserQuery(context.getQuery());
            dispatchCtx.setSceneType(result.getIntentResult().getSceneType());
            dispatchCtx.setWorkMode(context.getWorkMode());
            dispatchCtx.setPhase("generation");
            DispatchResult dispatchResult = componentDispatcher.dispatch(componentType, dispatchCtx);
            if (dispatchResult.getKnowledgeDocument() != null) {
                result.getDesignResult().setComponentKnowledgeDoc(dispatchResult.getKnowledgeDocument());
            }
            if (dispatchResult.getCallbackMapping() != null) {
                Map<String, Object> callbackMap = new java.util.LinkedHashMap<>(dispatchResult.getCallbackMapping());
                result.getDesignResult().setCallbackMapping(callbackMap);
            }
            if (dispatchResult.getActionMapping() != null) {
                Map<String, Object> actionMap = new java.util.LinkedHashMap<>();
                actionMap.put("actions", dispatchResult.getActionMapping());
                result.getDesignResult().setActionMapping(actionMap);
            }
        }

        log.info("[ConfigGenerationStep] T2:ComponentPipelineDispatch → done");
    }

    /**
     * G1: 场景路由决策
     */
    public String resolveSceneRoute(PipelineContext context, PipelineResult result) {
        String componentType = (String) context.getExtensions().get("_componentType");

        if (componentType == null || componentType.trim().isEmpty()) {
            log.warn("[ConfigGenerationStep] 无组件类型，标记需要 LLM 降级");
            result.getQualityResult().setNeedLlmFallback(true);
            result.getQualityResult().setConfigGenSkipReason("missing_componentType");
            return "default";
        }

        String query = resolveOriginalQuery(context);
        context.getExtensions().put("_query", query);

        if ("SVGPaper".equals(componentType)) {
            return "SVGPaper";
        }

        String sceneType = resolveSceneType(result, componentType);
        context.getExtensions().put("_sceneType", sceneType);
        log.info("[ConfigGenerationStep] 布局场景识别: query='{}', componentType={}, sceneType={}", query, componentType, sceneType);

        if ("DEEP_LAYOUT".equals(sceneType) && !ComponentTypeRegistry.getInstance().isExcludeFromLayoutUpgrade(componentType)) {
            return "DEEP_LAYOUT";
        }

        if ("CHART_REPORT".equals(sceneType) || "CHART_ONLY".equals(sceneType)) {
            // ★ 修复(2026-09-10): 与 scene_route 网关保持一致，CREATE_CHART(CHART_ONLY) 复用图表分支
            return "CHART_REPORT";
        }

        return "default";
    }

    /**
     * T3a: SVG场景分支
     */
    public void svgScene(PipelineContext context, PipelineResult result) {
        String query = (String) context.getExtensions().get("_query");
        log.info("[ConfigGenerationStep] SVG专用分支: query='{}'", query);

        SVGSceneRecognizer.SVGSceneResult svgScene = SVGSceneRecognizer.getInstance().recognize(query, "SVGPaper");
        result.getDesignResult().setSvgDiagramType(svgScene.diagramType);
        result.getDesignResult().setSvgStyleIntent(svgScene.styleIntent);
        result.getDesignResult().setSvgEventIntent(svgScene.eventIntent);
        result.getDesignResult().setSvgBehaviorIntent(svgScene.behaviorIntent);
        result.getDesignResult().setSvgConfidence(svgScene.confidence);

        context.getExtensions().put("_configComponentType", "SVGPaper");
        log.info("[ConfigGenerationStep] T3a:SVGScene → done");
    }

    /**
     * T3b: DEEP_LAYOUT深度设计分支
     */
    public void deepDesign(PipelineContext context, PipelineResult result) {
        String query = (String) context.getExtensions().get("_query");
        String componentType = (String) context.getExtensions().get("_componentType");
        log.info("[ConfigGenerationStep] DEEP_LAYOUT深度设计分支: query='{}', originalType={}", query, componentType);

        LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
            .recognize(query, "Layout", result.getFields(), "PORTAL");

        result.getDesignResult().setLayoutSceneId(layoutScene.scenarioId != null ? layoutScene.scenarioId : "portal");
        result.getDesignResult().setLayoutTemplateId(layoutScene.templateId != null ? layoutScene.templateId : "portal-default");
        result.getDesignResult().setLayoutConfidence(Math.max(layoutScene.score, 25));
        result.getIntentResult().setOriginalComponentType(componentType);
        result.getDesignResult().setDeepDesignMode(true);
        result.getDesignResult().setNeedsFourSeparationAudit(true);
        result.getIntentResult().setTargetScene("deep-design");
        result.getDesignResult().setClsAuditEnabled(true);
        result.getDesignResult().setForceLlmAnalysis(true);

        String originalType = componentType;
        result.setComponentType("Layout");
        log.info("[ConfigGenerationStep] DEEP_LAYOUT场景升级: {} → Layout (场景={}, 深度设计模式=true, 四分离审计=强制)", originalType, layoutScene.scenarioId);

        context.getExtensions().put("_configComponentType", "Layout");
    }

    /**
     * T3c: CHART_REPORT图表分支
     */
    public void chartReport(PipelineContext context, PipelineResult result) {
        String query = (String) context.getExtensions().get("_query");
        String componentType = (String) context.getExtensions().get("_componentType");
        String sceneType = (String) context.getExtensions().get("_sceneType");
        log.info("[ConfigGenerationStep] CHART_REPORT专用分支: query='{}', originalType={}", query, componentType);

        LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
            .recognize(query, componentType, result.getFields(), sceneType);

        String templateId = layoutScene.scenarioId.equals("chart-report") ? layoutScene.templateId : "vertical-chart-report";
        double confidence = layoutScene.score;

        result.getDesignResult().setLayoutSceneId("chart-report");
        result.getDesignResult().setLayoutTemplateId(templateId);
        result.getDesignResult().setLayoutConfidence(Math.max(confidence, 20));
        result.getIntentResult().setOriginalComponentType(componentType);
        result.getDesignResult().setChartReportScene(true);

        String chartCategory = resolveChartCategory(result);
        String engineType = resolveChartEngine(result);
        result.getDesignResult().setChartCategory(chartCategory);
        result.getDesignResult().setChartEngineType(engineType);

        String originalType = componentType;
        result.setComponentType("Layout");
        log.info("[ConfigGenerationStep] CHART_REPORT场景升级: {} → Layout (模板={}, chartCategory={}, engine={})",
            originalType, templateId, chartCategory, engineType);

        context.getExtensions().put("_configComponentType", "Layout");
    }

    /**
     * T3d: 默认分支 - 布局场景识别
     */
    public void layoutRecognize(PipelineContext context, PipelineResult result) {
        String componentType = (String) context.getExtensions().get("_componentType");

        if (componentType == null || componentType.trim().isEmpty()) {
            log.info("[ConfigGenerationStep] T3d:LayoutRecognize → skip (no componentType)");
            return;
        }

        String query = (String) context.getExtensions().get("_query");

        LayoutSceneRecognizer.SceneResult layoutScene = LayoutSceneRecognizer.getInstance()
            .recognize(query, componentType, result.getFields(), (String) context.getExtensions().get("_sceneType"));

        if (layoutScene.score >= 15 && !"crud-list".equals(layoutScene.scenarioId)
            && !ComponentTypeRegistry.getInstance().isExcludeFromLayoutUpgrade(componentType)) {
            String originalType = componentType;
            componentType = "Layout";
            result.setComponentType("Layout");
            result.getDesignResult().setLayoutSceneId(layoutScene.scenarioId);
            result.getDesignResult().setLayoutTemplateId(layoutScene.templateId);
            result.getDesignResult().setLayoutConfidence(layoutScene.score);
            result.getIntentResult().setOriginalComponentType(originalType);
            log.info("[ConfigGenerationStep] 布局场景识别: {} → Layout (场景={}, 模板={}, score={})",
                originalType, layoutScene.scenarioId, layoutScene.templateId, layoutScene.score);
        }

        context.getExtensions().put("_configComponentType", componentType);
    }

    /**
     * T4: 配置生成
     */
    public void configGenerate(PipelineContext context, PipelineResult result) {
        String componentType = (String) context.getExtensions().get("_configComponentType");
        if (componentType == null) {
            componentType = (String) context.getExtensions().get("_componentType");
        }

        if (componentType == null || componentType.trim().isEmpty()) {
            log.info("[ConfigGenerationStep] T4:ConfigGenerate → skip (no componentType)");
            return;
        }

        String query = (String) context.getExtensions().get("_query");

        SceneServiceLocator pipeline = new SceneServiceLocator();
        NlpConfigGenerator generator = pipeline.getConfigGenerator(componentType);

        if (generator == null) {
            log.warn("[ConfigGenerationStep] 无匹配的配置生成器: {}，标记需要 LLM 降级", componentType);
            result.getQualityResult().setNeedLlmFallback(true);
            result.getQualityResult().setConfigGenSkipReason("no_generator_for_" + componentType);
            return;
        }

        NlpConfigGenerator.NlpEntityExtraction extraction = new NlpConfigGenerator.NlpEntityExtraction();
        extraction.setIntent(result.getIntent());
        extraction.setComponentType(componentType);
        extraction.setModuleName(result.getModuleName());
        extraction.setCaption(result.getCaption());
        extraction.setFields(result.getFields());
        // ★ DEBUG: 追踪fieldEnglishNames传递
        log.info("[ConfigGenerationStep] EntityResult fieldEnglishNames={}, moduleEnglishName={}, entities.keys={}",
            result.getEntityResult().getFieldEnglishNames(),
            result.getEntityResult().getModuleEnglishName(),
            result.getEntities() != null ? result.getEntities().keySet() : "null");
        Map<String, Object> extractionEntities = result.getEntities() != null ? new HashMap<>(result.getEntities()) : new HashMap<>();
        // 从 designResult 注入布局/SVG/图表场景信息到 extractionEntities
        if (result.getDesignResult().getLayoutSceneId() != null) {
            extractionEntities.put("_layoutSceneId", result.getDesignResult().getLayoutSceneId());
        }
        if (result.getDesignResult().getLayoutTemplateId() != null) {
            extractionEntities.put("_layoutTemplateId", result.getDesignResult().getLayoutTemplateId());
        }
        if (result.getIntentResult().getOriginalComponentType() != null) {
            extractionEntities.put("_originalComponentType", result.getIntentResult().getOriginalComponentType());
        }
        if (result.getDesignResult().getSvgDiagramType() != null) {
            extractionEntities.put("_svgDiagramType", result.getDesignResult().getSvgDiagramType());
        }
        if (result.getDesignResult().getSvgStyleIntent() != null) {
            extractionEntities.put("_svgStyleIntent", result.getDesignResult().getSvgStyleIntent());
        }
        if (result.getDesignResult().getSvgEventIntent() != null) {
            extractionEntities.put("_svgEventIntent", result.getDesignResult().getSvgEventIntent());
        }
        if (result.getDesignResult().getSvgBehaviorIntent() != null) {
            extractionEntities.put("_svgBehaviorIntent", result.getDesignResult().getSvgBehaviorIntent());
        }
        if (result.getDesignResult().isChartReportScene()) {
            extractionEntities.put("_chartReportScene", true);
        }
        if (result.getDesignResult().getChartCategory() != null) {
            extractionEntities.put("_chartCategory", result.getDesignResult().getChartCategory());
        }
        if (result.getDesignResult().isNeedsDataBinding()) {
            extractionEntities.put("_needsDataBinding", true);
        }
        if (result.getDesignResult().isNeedsGrid()) {
            extractionEntities.put("_needsGrid", true);
        }

        // ★ 关键修复：将EntityResult专有字段注入extractionEntities
        if (result.getEntityResult().getFieldEnglishNames() != null && !result.getEntityResult().getFieldEnglishNames().isEmpty()) {
            extractionEntities.put("fieldEnglishNames", result.getEntityResult().getFieldEnglishNames());
        }
        if (result.getEntityResult().getFieldTypes() != null && !result.getEntityResult().getFieldTypes().isEmpty()) {
            extractionEntities.put("fieldTypes", result.getEntityResult().getFieldTypes());
        }
        if (result.getEntityResult().getModuleEnglishName() != null) {
            extractionEntities.put("moduleEnglishName", result.getEntityResult().getModuleEnglishName());
        }
        if (result.getEntityResult().getApiBaseUrl() != null) {
            extractionEntities.put("apiBaseUrl", result.getEntityResult().getApiBaseUrl());
        }

        extraction.setEntities(extractionEntities);
        extraction.setOriginalQuery(query);

        Map<String, Object> config = new HashMap<>();
        if (result.getDesignResult().getChartEngineType() != null) {
            config.put("engineType", result.getDesignResult().getChartEngineType());
        }
        if (result.getDesignResult().isChartReportScene()) {
            config.put("chartReportScene", true);
            if (result.getDesignResult().getChartCategory() != null) {
                config.put("chartCategory", result.getDesignResult().getChartCategory());
            }
            if (result.getDesignResult().isNeedsDataBinding()) {
                config.put("needsDataBinding", true);
            }
            if (result.getDesignResult().isNeedsGrid()) {
                config.put("needsGrid", true);
            }
        }

        String genJson = generator.generate(extraction, config);
        result.setGenJson(genJson);

        context.getExtensions().put("_generatorConfig", config);
        context.getExtensions().put("_extractionFields", extraction.getFields());

        log.info("[ConfigGenerationStep] T4:ConfigGenerate → done");
    }

    /**
     * T5: 后处理
     */
    public void postProcess(PipelineContext context, PipelineResult result) {
        @SuppressWarnings("unchecked")
        Map<String, Object> config = (Map<String, Object>) context.getExtensions().get("_generatorConfig");
        Object extractionFieldsObj = context.getExtensions().get("_extractionFields");

        if (config != null && config.containsKey("overriddenFields")) {
            @SuppressWarnings("unchecked")
            List<String> overriddenFields = (List<String>) config.get("overriddenFields");
            if (overriddenFields != null && !overriddenFields.isEmpty()) {
                int originalCount = 0;
                if (extractionFieldsObj instanceof List) {
                    originalCount = ((List<?>) extractionFieldsObj).size();
                }
                result.setFields(overriddenFields);
                log.info("[ConfigGenerationStep] 模板覆盖fields回写: originalCount={}, overriddenCount={}",
                    originalCount, overriddenFields.size());
            }
        }

        if (context.isForceLlmAnalysis()) {
            result.getQualityResult().setNeedLlmFallback(true);
            log.info("[ConfigGenerationStep] 生成器标记需要LLM降级: reason=forceLlmAnalysis");
        }
    }

    /**
     * 从 EntityResult.fields(List&lt;Map&gt;) 恢复字段名列表。
     * <p>R2（2026-11-22）：FormLayout 空壳的兜底路径——字段只落在 EntityResult.fields 时也能继续生成。</p>
     * <p>只读取 label/name/caption/fieldName/title 等常见键，去空去重，保持原顺序。</p>
     */
    @SuppressWarnings("unchecked")
    private java.util.List<String> recoverFieldsFromEntityResult(
            net.ooder.sdk.nlp.context.skill.EntityResult entityResult) {
        if (entityResult == null || entityResult.getFields() == null || entityResult.getFields().isEmpty()) {
            return null;
        }
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        for (Object item : entityResult.getFields()) {
            if (!(item instanceof java.util.Map)) {
                continue;
            }
            java.util.Map<String, Object> m = (java.util.Map<String, Object>) item;
            String name = null;
            for (String key : new String[]{"label", "caption", "name", "fieldName", "title", "field"}) {
                Object v = m.get(key);
                if (v != null && !String.valueOf(v).trim().isEmpty()) {
                    name = String.valueOf(v).trim();
                    break;
                }
            }
            if (name != null && seen.add(name)) {
                out.add(name);
            }
        }
        return out.isEmpty() ? null : out;
    }
}
