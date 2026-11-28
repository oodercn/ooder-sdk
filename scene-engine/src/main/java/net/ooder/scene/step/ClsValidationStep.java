package net.ooder.scene.step;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ooder.scene.core.secure.SceneEngineHolder;
import net.ooder.scene.llm.quality.LlmQualityDefaults;
import net.ooder.scene.WorkMode;
import net.ooder.scene.component.ComponentKnowledgeProvider;
import net.ooder.scene.component.ComponentKnowledgeRegistry;
import net.ooder.scene.component.ComponentPipelineDispatcher;
import net.ooder.scene.component.ComponentSchema;
import net.ooder.scene.knowledge.LlmPromptKnowledgeConfig;
import net.ooder.scene.knowledge.QualityKnowledgeConfig;
import net.ooder.scene.validation.HierarchicalValidator;
import net.ooder.scene.validation.ValidationResult;
import net.ooder.scene.workflow.NlpStepWorkflow;
import net.ooder.scene.workflow.ActionNode;
import net.ooder.scene.workflow.DecisionGateway;
import net.ooder.scene.workflow.NodeResult;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.context.skill.QualityResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * 完整性校验步骤 - NlpStepWorkflow DAG 模式
 *
 * <p>DAG结构：</p>
 * <pre>
 * T1:ResolveScenario → T2:RuleBasedValidation → T3:LlmBasedValidation
 * → T4:HierarchicalValidation → G1:OverallPassed
 *   ├─ yes → (passed)
 *   └─ no  → G2:RequestLlm
 *              ├─ yes → T5:LlmRegeneration → revalidate
 *              └─ no  → (failed)
 * </pre>
 */
public class ClsValidationStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(ClsValidationStep.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    /** ★ QC-8(2026-09-11): 重生成总尝试轮次（默认 1 = 与旧行为一致；可用 -Dooder.nlp.cls.maxLlmRetry=N 提升） */
    private static final int MAX_LLM_RETRY = LlmQualityDefaults.intProperty("ooder.nlp.cls.maxLlmRetry", 1);

    /**
     * ★ 修复(2026-09-11): 送 LLM 校验的 genJson 最大字符数。
     *
     * <p>原值 4000 会把 SVGPaper 这类模块（html 图形配置本身可达 3~6KB）截断，
     * 校验器只能看到半截 JSON，于是恒报「JSON被截断，无法确认完整图形内容」（SR-06 假失败）。</p>
     */
    private static final int LLM_VALIDATION_JSON_MAX_CHARS = 16000;

    private final HierarchicalValidator hierarchicalValidator = new HierarchicalValidator();
    private final ComponentPipelineDispatcher componentDispatcher = new ComponentPipelineDispatcher();
    private final boolean clsValidationLlmEnabled = !Boolean.getBoolean("nlp.fast");

    private final QualityKnowledgeConfig qualityConfig = QualityKnowledgeConfig.getInstance();

    /** 硬编码降级数据 - 当QualityKnowledgeConfig不可用时使用 */
    private static final Map<String, ScenarioChecklist> FALLBACK_SCENARIO_CHECKLISTS = new LinkedHashMap<>();
    private static final List<String> FALLBACK_UNIVERSAL_CHECKLIST;

    static {
        FALLBACK_SCENARIO_CHECKLISTS.put("CRUD_FORM", new ScenarioChecklist("CRUD表单场景", Arrays.asList(
                "CF-01: 必须有FormLayout组件，包含完整的字段列表（字段数>=3）",
                "CF-02: 每个字段必须有caption（中文显示名）和name（英文标识）属性",
                "CF-03: 必须有SAVE事件，绑定FormCallBack，用于表单提交",
                "CF-06: 字段类型应合理：日期→DatePicker，状态→ComboInput，原因→TextArea，数字→NumberInput，邮箱→EmailInput",
                "CF-07: 必须有PAGECTX隐藏上下文组件（visibility=collapse）",
                "CF-08: 表单URL路径必须配置（saveUrl/dataUrl/searchUrl至少有saveUrl）",
                "CF-09: 不应使用默认字段[ID,名称,编码,状态]（说明字段提取失败，需LLM重新提取）",
                "CF-10: 按钮区域应有ButtonLayout或Block容器，不应按钮散落无组织",
                "CF-11: 表单字段应与用户需求描述的业务字段一致（如请假单应有请假日期、请假天数、请假原因等）",
                "CF-12: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("CRUD_GRID", new ScenarioChecklist("CRUD列表场景", Arrays.asList(
                "CG-01: 必须有TreeGrid组件，包含完整的header列定义（列数>=3）",
                "CG-02: 每列必须有id、caption、width属性，caption应为中文列名",
                "CG-03: 必须有RELOAD事件，绑定GridCallBack，用于数据刷新",
                "CG-04: 必须有新增按钮（Button组件，caption为'新增'，触发新增操作）",
                "CG-05: 必须有编辑操作（行内编辑按钮或双击编辑，触发编辑操作）",
                "CG-06: 必须有删除操作（删除按钮，触发删除确认和删除操作）",
                "CG-07: 列定义应与用户需求描述的业务列一致（如员工列表应有姓名、部门、职位等）",
                "CG-08: 必须配置dataUrl数据加载路径",
                "CG-09: 必须有PAGECTX隐藏上下文组件",
                "CG-10: 不应只有1列（说明列提取严重失败）",
                "CG-11: 列宽不应全部相同150（说明未做自适应宽度）",
                "CG-12: 操作列应包含完整操作按钮（新增/编辑/删除至少有2个）",
                "CG-13: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("NAVIGATION", new ScenarioChecklist("导航场景", Arrays.asList(
                "NV-01: 必须有NavTree或NavView组件",
                "NV-02: 必须有SELECT事件，绑定NavCallBack，用于节点选择",
                "NV-03: 导航节点应有层级结构（children嵌套），至少2级",
                "NV-04: 必须有PAGECTX隐藏上下文组件",
                "NV-05: 导航应与内容区域联动（SELECT事件触发内容区域切换）",
                "NV-06: 导航节点caption应有明确的中文描述",
                "NV-07: 不应有乱码（???等问号字符）"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("DASHBOARD", new ScenarioChecklist("仪表盘场景", Arrays.asList(
                "DB-01: 必须有Layout组件实现区域划分（至少2个区域）",
                "DB-02: 必须有KPI指标展示组件（Gallery/Label，显示关键数值）",
                "DB-03: 必须有图表展示区域（ECharts/SVGPaper，至少1个图表）",
                "DB-04: 必须有数据明细表格（TreeGrid，展示详细数据）",
                "DB-05: 必须有工具栏区域（ButtonLayout/Block，包含筛选/刷新等操作）",
                "DB-06: 必须有PAGECTX隐藏上下文组件",
                "DB-07: Layout应有TOGGLE事件，绑定LayoutCallBack",
                "DB-08: KPI指标应与用户需求描述的业务指标一致",
                "DB-09: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("CHART_REPORT", new ScenarioChecklist("图表报表场景", Arrays.asList(
                "CR-01: 必须有ECharts或FusionChartsXT图表组件",
                "CR-02: 图表组件必须有chartOption(ECharts)或JSONData(FChart)核心数据配置",
                "CR-03: 图表必须有RELOAD事件，绑定ChartCallBack，用于数据刷新",
                "CR-04: 图表应有CLICK事件，绑定ChartCallBack，支持数据点点击交互",
                "CR-05: 图表必须配置数据绑定(JSONUrl或dataUrl)，确保数据可加载",
                "CR-06: 图表类型(chartCategory)应与用户需求一致(柱状图→bar, 折线图→line, 饼图→pie等)",
                "CR-07: chartOption中应有title/tooltip/legend完整配置",
                "CR-08: 多系列图表应配置多个series项",
                "CR-09: 如用户要求统计后做报表，应有Layout布局包含图表+表格+筛选区域",
                "CR-10: 必须有PAGECTX隐藏上下文组件",
                "CR-11: 不应有乱码（???等问号字符），caption不应为空或仅1个字符",
                "CR-12: actionMapping应包含CustomChartAction.RELOAD和CustomChartAction.EXPORTIMAGE"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("SVG_REPORT", new ScenarioChecklist("SVG图形场景", Arrays.asList(
                "SR-01: 必须有SVGPaper组件，key为ood.UI.SVGPaper",
                "SR-02: 组件树结构应完整，SVGPaper应挂载在模块children/components中",
                "SR-03: moduleViewType必须为SVGPAPERCONFIG（SVG图形场景专属视图类型）",
                "SR-04: caption不应为空或仅1个字符，且应与用户需求描述的图形主题一致",
                "SR-05: 不应有乱码（???等问号字符）",
                "SR-06: SVGPaper画布应有图形内容（diagramType或childrens/html配置，避免空壳）"
        )));


        FALLBACK_SCENARIO_CHECKLISTS.put("LAYOUT", new ScenarioChecklist("布局场景", Arrays.asList(
                "LT-01: 必须有Layout组件，type为vertical或horizontal",
                "LT-02: Layout必须有至少2个子区域（beforeArea/mainArea/afterArea等）",
                "LT-03: 每个区域应有明确的caption描述",
                "LT-04: 必须有PAGECTX隐藏上下文组件",
                "LT-05: Layout应有TOGGLE事件，绑定LayoutCallBack",
                "LT-06: 子区域内容应与用户需求描述一致",
                "LT-07: 不应有乱码（???等问号字符）"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("PORTAL", new ScenarioChecklist("门户首页场景", Arrays.asList(
                "PT-01: 必须有Layout组件，type为vertical",
                "PT-02: 必须有Hero/Banner展示区域（Gallery/SVGPaper/TitleBlock，含大标题和副标题）",
                "PT-03: 必须有特色展示区域（Gallery，展示多个特色卡片/功能入口）",
                "PT-04: 必须有Footer区域（Label，包含版权信息或底部链接）",
                "PT-05: Hero区域应有明确的标题文字（caption不为空）",
                "PT-06: 特色展示区域应有多个子项（Gallery children数量>=3）",
                "PT-07: 必须有PAGECTX隐藏上下文组件",
                "PT-08: Layout应有TOGGLE事件，绑定LayoutCallBack",
                "PT-09: 整体布局应与用户描述的门户首页一致",
                "PT-10: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("WORKFLOW", new ScenarioChecklist("流程审批场景", Arrays.asList(
                "WF-01: 必须有Layout组件实现区域划分",
                "WF-02: 必须有流程图展示区域（SVGPaper，展示流程节点和连线）",
                "WF-03: 必须有审批表单区域（FormLayout，包含审批意见等字段）",
                "WF-04: 必须有审批操作按钮（ButtonLayout，包含提交/驳回/转办等按钮）",
                "WF-05: 审批表单字段应与用户需求一致（如请假审批应有请假类型、日期、原因等）",
                "WF-06: 必须有SAVE事件，绑定FormCallBack",
                "WF-07: 流程图SVGPaper应有RENDER事件",
                "WF-08: 必须有PAGECTX隐藏上下文组件",
                "WF-09: 按钮区域应有ButtonLayout容器，不应按钮散落无组织",
                "WF-10: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        FALLBACK_SCENARIO_CHECKLISTS.put("NAVFRAME", new ScenarioChecklist("导航框架场景", Arrays.asList(
                "NF-01: 必须有Layout组件，type为horizontal（侧边栏+主内容区）",
                "NF-02: 必须有侧边栏导航区域（NavTree/NavView，包含菜单树）",
                "NF-03: 必须有主内容展示区域（Block/FormLayout/TreeGrid等）",
                "NF-04: 导航菜单应有层级结构（children嵌套），至少2级",
                "NF-05: 必须有SELECT事件，绑定NavCallBack，用于菜单选择",
                "NF-06: 导航节点caption应有明确的中文描述",
                "NF-07: 侧边栏与主内容区应通过事件联动",
                "NF-08: 必须有PAGECTX隐藏上下文组件",
                "NF-09: Layout应有TOGGLE事件，绑定LayoutCallBack",
                "NF-10: 不应有乱码（???等问号字符），caption不应为空或仅1个字符"
        )));

        // 注意：不含 "view class 是否创建成功" 项 —— 本步骤在 ProjectIntegrationStep 之前执行，
        // 此时 view class 必然尚未创建（见下方 viewClassCreationNeeded=true 标记），LLM 无从判定该结论，
        // 故其闭环验证由下游程序化完成：NlpPipeline.executeViewClassCheck + AggRootBuild 的 ClassUtility.loadClass。
        FALLBACK_UNIVERSAL_CHECKLIST = Arrays.asList(
            "U-01: className必须使用view.前缀的英文驼峰命名（如view.QingjiaDan）",
            "U-02: key必须为ood.Module",
            "U-03: moduleViewType必须与组件类型匹配（具体映射以组件知识库Schema中moduleViewType的取值为准）",
            "U-05: 不应有乱码（???等问号字符）",
            "U-07: moduleName不应为哈希值（如M2177625）",
            "U-08: 组件树结构应完整，不应有空的children数组或null引用",
            "U-09: URL路径（saveUrl/dataUrl/searchUrl）不应包含中文字符",
            "U-10: moduleName应为有意义的英文PascalCase命名，不应为纯拼音（如Yuangongguanlixitong应为EmployeeManagement）",
            "U-11: Grid/TreeGrid场景必须有dataUrl属性配置",
            "U-12: Form场景必须有saveUrl属性配置"
        );
    }

    /** 步骤内部工作流DAG - 延迟初始化(DCL) */
    private volatile NlpStepWorkflow workflow;
    private final Object workflowLock = new Object();

    @Override
    public String getStepName() {
        return "cls_validation";
    }

    @Override
    public int getOrder() {
        return 48;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // [FAST-MODE] 测试期间临时短路，恢复时删除此行
        if (Boolean.parseBoolean(System.getProperty("nlp.fast", "false"))) return false;
        // [FAST-MODE] end
        return true;
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String query = resolveOriginalQuery(context);
        String genJson = previousResult.getGenJson();
        String componentType = previousResult.getComponentType();

        if (context.getSkill().getIntentResult().getOriginalComponentType() == null && componentType != null) {
            context.getSkill().getIntentResult().setOriginalComponentType(componentType);
        }
        if (context.getSkill().getIntentResult().getOriginalComponentType() != null) {
            componentType = context.getSkill().getIntentResult().getOriginalComponentType();
        }

        if (genJson == null || genJson.trim().isEmpty()) {
            log.info("[ClsValidationStep] genJson为空，跳过完整性检测");
            return previousResult;
        }

        log.info("[ClsValidationStep] ===== 开始完整性检测 ===== componentType={}, query={}", componentType, query);

        // 将中间变量注入context.extensions供DAG节点使用
        Map<String, Object> ext = context.getExtensions();
        ext.put("_query", query);
        ext.put("_genJson", genJson);
        ext.put("_componentType", componentType);

        // 单次执行，后续回退由 SkillFlowEngine 的 LOOP 节点控制
        NlpStepWorkflow wf = getOrCreateWorkflow();
        PipelineResult result = wf.execute(context, previousResult);

        log.info("[ClsValidationStep] ===== 完整性检测结束 =====");
        return result;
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
        return NlpStepWorkflow.builder("cls_validation")

            // === T1: 解析场景类型 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "resolve_scenario"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String componentType = (String) ext.get("_componentType");

                    String scenario = resolveScenario(componentType, result);
                    ext.put("_scenario", scenario);

                    ScenarioChecklist scenarioChecklist = getScenarioChecklistFromConfig(scenario);
                    ext.put("_scenarioChecklist", scenarioChecklist);

                    List<String> fullChecklist = new ArrayList<>(getUniversalChecklistFromConfig());
                    if (scenarioChecklist != null) {
                        fullChecklist.addAll(scenarioChecklist.getItems());
                    }
                    ext.put("_fullChecklist", fullChecklist);

                    log.info("[ClsValidationStep] T1:ResolveScenario → scenario={}", scenario);
                    return NodeResult.success("resolve_scenario");
                }
            })

            // === T2: 规则检测 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "rule_based_validation"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String genJson = (String) ext.get("_genJson");
                    String scenario = (String) ext.get("_scenario");

                    Map<String, Object> ruleResult = ruleBasedValidation(genJson, result, scenario);
                    boolean rulePassed = Boolean.TRUE.equals(ruleResult.get("passed"));
                    ext.put("_ruleResult", ruleResult);
                    ext.put("_rulePassed", rulePassed);

                    log.info("[ClsValidationStep] T2:RuleBasedValidation → rulePassed={}", rulePassed);
                    return NodeResult.success("rule_based_validation");
                }
            })

            // === T3: LLM检测（可选） ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "llm_based_validation"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String query = (String) ext.get("_query");
                    String genJson = (String) ext.get("_genJson");
                    String scenario = (String) ext.get("_scenario");
                    @SuppressWarnings("unchecked")
                    List<String> fullChecklist = (List<String>) ext.get("_fullChecklist");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> ruleResult = (Map<String, Object>) ext.get("_ruleResult");

                    LlmProvider provider = getLlmProvider();
                    Map<String, Object> llmResult = null;
                    boolean llmPassed = true;

                    if (provider != null && clsValidationLlmEnabled) {
                        try {
                            llmResult = llmBasedValidation(provider, query, genJson, result, fullChecklist, scenario);
                            if (llmResult != null) {
                                llmPassed = Boolean.TRUE.equals(llmResult.get("passed"));
                                ruleResult.put("llmValidation", llmResult);
                                log.info("[ClsValidationStep] LLM完整性检测: passed={}", llmPassed);
                                if (!llmPassed) {
                                    @SuppressWarnings("unchecked")
                                    List<String> llmFailures = (List<String>) llmResult.getOrDefault("failures", Collections.emptyList());
                                    for (String f : llmFailures) {
                                        log.warn("[ClsValidationStep]   LLM-FAIL: {}", f);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            log.warn("[ClsValidationStep] LLM完整性检测失败: {}", e.getMessage());
                        }
                    } else {
                        log.info("[ClsValidationStep] LlmProvider不可用，仅执行规则检测");
                    }

                    ext.put("_llmResult", llmResult);
                    ext.put("_llmPassed", llmPassed);

                    log.info("[ClsValidationStep] T3:LlmBasedValidation → llmPassed={}", llmPassed);
                    return NodeResult.success("llm_based_validation");
                }
            })

            // === T4: 分级校验 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "hierarchical_validation"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String componentType2 = result.getComponentType();
                    String scenario = (String) ext.get("_scenario");

                    // 审计结果处理
                    boolean auditPassed = true;
                    Map<String, Object> auditResult = null;
                    QualityResult qualityResult = result.getQualityResult();
                    if (qualityResult.isClsAuditPassed() || qualityResult.getClsAuditScore() > 0) {
                        auditPassed = qualityResult.isClsAuditPassed();
                        if (qualityResult.getClsAuditScore() > 0) {
                            auditResult = new HashMap<>();
                            auditResult.put("passed", auditPassed);
                            auditResult.put("score", qualityResult.getClsAuditScore());
                            auditResult.put("propertiesScore", qualityResult.getClsAuditPropertiesScore());
                            auditResult.put("stylesScore", qualityResult.getClsAuditStylesScore());
                            auditResult.put("eventsScore", qualityResult.getClsAuditEventsScore());
                            auditResult.put("behaviorsScore", qualityResult.getClsAuditBehaviorsScore());
                            auditResult.put("summary", qualityResult.getClsAuditSummary());
                            if (qualityResult.getClsAuditFailures() != null) {
                                auditResult.put("failures", qualityResult.getClsAuditFailures());
                            }
                            if (qualityResult.getClsAuditIssues() != null) {
                                auditResult.put("issues", qualityResult.getClsAuditIssues());
                            }
                        }
                        if (!auditPassed) {
                            log.info("[ClsValidationStep] ClsAuditStep审计未通过，纳入综合判定");
                        }
                    }

                    ext.put("_auditPassed", auditPassed);
                    ext.put("_auditResult", auditResult);

                    // LLM意向触发
                    boolean requestLlm = false;
                    if (context.getQuery() != null) {
                        String q = context.getQuery().toLowerCase();
                        requestLlm = q.contains("深度分析") || q.contains("详细校验") || q.contains("深度检查");
                    }

                    // 分级校验
                    ValidationResult hierarchicalResult = hierarchicalValidator.validate(
                        result.getGenJson(), componentType2, scenario,
                        context.getQuery(), requestLlm);

                    qualityResult.setHierarchicalValidationPassed(hierarchicalResult.isPassed());
                    qualityResult.setHierarchicalValidationScore(hierarchicalResult.getOverallScore());
                    qualityResult.setHierarchicalPropertiesScore(hierarchicalResult.getPropertiesScore());
                    qualityResult.setHierarchicalEventsScore(hierarchicalResult.getEventsScore());
                    qualityResult.setHierarchicalBehaviorsScore(hierarchicalResult.getBehaviorsScore());
                    qualityResult.setHierarchicalValidationSummary(hierarchicalResult.getSummary());

                    ext.put("_hierarchicalPassed", hierarchicalResult.isPassed());
                    ext.put("_requestLlm", requestLlm);

                    // 计算overallPassed
                    boolean rulePassed = (Boolean) ext.get("_rulePassed");
                    boolean overallPassed = rulePassed && auditPassed;

                    if (!hierarchicalResult.isPassed()) {
                        overallPassed = false;
                        if (requestLlm) {
                            qualityResult.setNeedLlmFallback(true);
                            qualityResult.setLlmFallbackReason("hierarchical_validation_failed_user_requested");
                        }
                    }

                    ext.put("_overallPassed", overallPassed);

                    log.info("[ClsValidationStep] T4:HierarchicalValidation → hierarchicalPassed={}, overallPassed={}",
                        hierarchicalResult.isPassed(), overallPassed);
                    return NodeResult.success("hierarchical_validation");
                }
            })

            // === G1: 综合判定是否通过 ===
            .addGateway("overall_passed", new DecisionGateway() {
                @Override
                public String getNodeId() { return "overall_passed"; }

                @Override
                public String[] getBranchNames() { return new String[]{"yes", "no"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    Boolean overallPassed = (Boolean) ext.get("_overallPassed");

                    // 写入qualityResult基础字段
                    String scenario = (String) ext.get("_scenario");
                    ScenarioChecklist scenarioChecklist = (ScenarioChecklist) ext.get("_scenarioChecklist");
                    boolean rulePassed = (Boolean) ext.get("_rulePassed");
                    boolean llmPassed = (Boolean) ext.get("_llmPassed");
                    boolean auditPassed = (Boolean) ext.get("_auditPassed");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> ruleResult = (Map<String, Object>) ext.get("_ruleResult");
                    Map<String, Object> auditResult = (Map<String, Object>) ext.get("_auditResult");

                    QualityResult qualityResult = result.getQualityResult();
                    qualityResult.setClsValidation(ruleResult);
                    qualityResult.setValidationScenario(scenario);
                    qualityResult.setValidationScenarioName(scenarioChecklist != null ? scenarioChecklist.getName() : scenario);
                    qualityResult.setRulePassed(rulePassed);
                    qualityResult.setLlmPassed(llmPassed);
                    qualityResult.setAuditPassed(auditPassed);
                    if (auditResult != null) {
                        ruleResult.put("auditValidation", auditResult);
                    }

                    qualityResult.setViewClassCreationNeeded(true);
                    log.info("[ClsValidationStep] view class尚未创建（此阶段正常），标记viewClassCreationNeeded=true，由ProjectIntegrationStep负责创建");

                    if (Boolean.TRUE.equals(overallPassed)) {
                        log.info("[ClsValidationStep] 完整性检测通过");
                        return NodeResult.branch("overall_passed", "yes");
                    } else {
                        return NodeResult.branch("overall_passed", "no");
                    }
                }
            })

            // === G2: 是否请求LLM重新生成 ===
            .addNode("overall_passed:no", new DecisionGateway() {
                @Override
                public String getNodeId() { return "request_llm"; }

                @Override
                public String[] getBranchNames() { return new String[]{"yes", "no"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    Boolean requestLlm = (Boolean) ext.get("_requestLlm");

                    if (Boolean.TRUE.equals(requestLlm)) {
                        return NodeResult.branch("request_llm", "yes");
                    } else {
                        QualityResult qualityResult = result.getQualityResult();
                        qualityResult.setValidationFailed(true);
                        boolean rulePassed = (Boolean) ext.get("_rulePassed");
                        boolean llmPassed = (Boolean) ext.get("_llmPassed");
                        boolean auditPassed = (Boolean) ext.get("_auditPassed");
                        log.warn("[ClsValidationStep] 完整性检测未通过 (rulePassed={}, llmPassed={}, auditPassed={})，未请求LLM重新生成",
                            rulePassed, llmPassed, auditPassed);
                        qualityResult.setNeedLlmFallback(true);
                        return NodeResult.branch("request_llm", "no");
                    }
                }
            })

            // === T5: LLM重新生成 ===
            .addNode("request_llm:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "llm_regeneration"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    Map<String, Object> ext = context.getExtensions();
                    String scenario = (String) ext.get("_scenario");
                    @SuppressWarnings("unchecked")
                    List<String> fullChecklist = (List<String>) ext.get("_fullChecklist");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> ruleResult = (Map<String, Object>) ext.get("_ruleResult");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> llmResult = (Map<String, Object>) ext.get("_llmResult");
                    boolean rulePassed = (Boolean) ext.get("_rulePassed");
                    boolean llmPassed = (Boolean) ext.get("_llmPassed");
                    boolean auditPassed = (Boolean) ext.get("_auditPassed");

                    QualityResult qualityResult = result.getQualityResult();
                    qualityResult.setValidationFailed(true);
                    log.warn("[ClsValidationStep] 完整性检测未通过 (rulePassed={}, llmPassed={}, auditPassed={})，启动LLM重新生成",
                        rulePassed, llmPassed, auditPassed);

                    LlmProvider provider = getLlmProvider();
                    if (provider != null) {
                        boolean regenerated = attemptLlmRegeneration(provider, context, result, fullChecklist, scenario, ruleResult, llmResult);
                        if (regenerated) {
                            qualityResult.setValidationFailed(false);
                            qualityResult.setRegenerated(true);
                            qualityResult.setRevalidationPassed(true);
                            log.info("[ClsValidationStep] LLM重新生成并验证通过，模块可用");
                        } else {
                            qualityResult.setNeedLlmFallback(true);
                            qualityResult.setRevalidationPassed(false);
                            log.warn("[ClsValidationStep] LLM重新生成后验证仍未通过，标记needLlmFallback");
                        }
                    } else {
                        qualityResult.setNeedLlmFallback(true);
                    }

                    return NodeResult.success("llm_regeneration");
                }
            })

            .build();
    }

    // ========== QualityKnowledgeConfig数据获取（含降级） ==========

    /**
     * 从QualityKnowledgeConfig获取场景检查清单，不可用时降级到硬编码
     */
    public ScenarioChecklist getScenarioChecklistFromConfig(String scenario) {
        try {
            QualityKnowledgeConfig.ScenarioDef def = qualityConfig.getScenarioDef(scenario);
            if (def != null && def.getItems() != null && !def.getItems().isEmpty()) {
                return new ScenarioChecklist(def.getName(), def.getItems());
            }
        } catch (Exception e) {
            log.warn("[ClsValidationStep] QualityKnowledgeConfig获取场景清单失败，降级到硬编码: {}", e.getMessage());
        }
        return FALLBACK_SCENARIO_CHECKLISTS.get(scenario);
    }

    /**
     * 从QualityKnowledgeConfig获取通用检查清单，不可用时降级到硬编码
     */
    public List<String> getUniversalChecklistFromConfig() {
        try {
            List<String> universal = qualityConfig.getUniversalChecklist();
            if (universal != null && !universal.isEmpty()) {
                return applyModuleViewTypeHint(universal);
            }
        } catch (Exception e) {
            log.warn("[ClsValidationStep] QualityKnowledgeConfig获取通用清单失败，降级到硬编码: {}", e.getMessage());
        }
        return applyModuleViewTypeHint(FALLBACK_UNIVERSAL_CHECKLIST);
    }

    /**
     * 动态推导 componentType→moduleViewType 映射说明。
     *
     * <p>U-03 原本硬编码了 Form/TreeGrid/NavTree/Layout 的映射，遗漏 SVGPaper/Tabs 等组件，
     * 导致 LLM 对 SVGPAPERCONFIG 误判为不匹配。这里改为：
     * ① 组件知识注册表(SPI)Schema 中 moduleViewType 的默认值/枚举值（权威，覆盖配置）；
     * ② llm-prompt 配置的 moduleMeta.viewTypeMapping（补充无知识提供者的组件，如 Layout/Gallery）。</p>
     */
    private static String buildModuleViewTypeMappingHint() {
        Map<String, String> mapping = new LinkedHashMap<>();
        // ② 配置补充（先放入，注册表随后按同名字段覆盖）
        try {
            Object vtm = LlmPromptKnowledgeConfig.getInstance().getModuleMeta().get("viewTypeMapping");
            if (vtm instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) vtm).entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        mapping.put(e.getKey().toString(), e.getValue().toString());
                    }
                }
            }
        } catch (Exception ignored) {
            // 配置不可用时忽略
        }
        // ① 组件注册表（权威）
        try {
            ComponentKnowledgeRegistry registry = ComponentKnowledgeRegistry.getInstance();
            for (String type : registry.getRegisteredTypes()) {
                ComponentKnowledgeProvider provider = registry.getProvider(type);
                if (provider == null || provider.getSchema() == null || provider.getSchema().getProperties() == null) {
                    continue;
                }
                for (ComponentSchema.PropertyDef prop : provider.getSchema().getProperties()) {
                    if (!"moduleViewType".equals(prop.getName())) {
                        continue;
                    }
                    String value = prop.getDefaultValue();
                    if ((value == null || value.isEmpty()) && prop.getEnumValues() != null && !prop.getEnumValues().isEmpty()) {
                        value = prop.getEnumValues().get(0);
                    }
                    if (value != null && !value.isEmpty()) {
                        mapping.put(type, value);
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
            // 注册表不可用时忽略
        }
        if (mapping.isEmpty()) {
            return "";
        }
        List<String> types = new ArrayList<>(mapping.keySet());
        Collections.sort(types);
        StringBuilder sb = new StringBuilder();
        for (String type : types) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(type).append("→").append(mapping.get(type));
        }
        return sb.toString();
    }

    /** 将通用清单中的 U-03 替换为动态推导的映射说明，避免硬编码名单遗漏导致同类串场误判 */
    private static List<String> applyModuleViewTypeHint(List<String> checklist) {
        if (checklist == null) {
            return null;
        }
        String hint = buildModuleViewTypeMappingHint();
        if (hint.isEmpty()) {
            return checklist;
        }
        List<String> result = new ArrayList<>(checklist.size());
        for (String item : checklist) {
            if (item != null && item.startsWith("U-03:")) {
                result.add("U-03: moduleViewType必须与组件类型匹配（" + hint + "）");
            } else {
                result.add(item);
            }
        }
        return result;
    }

    // ========== Helper方法（保留完整实现） ==========

    public boolean attemptLlmRegeneration(LlmProvider provider, PipelineContext context,
                                           PipelineResult result, List<String> checklist,
                                           String scenario, Map<String, Object> ruleResult,
                                           Map<String, Object> llmResult) {
        // ★ QC-8(2026-09-11): 真正读取 MAX_LLM_RETRY —— 默认 1 轮（与旧单次行为一致），
        //   可配置为多轮"携失败重生成"；仍保留由 SkillFlowEngine 的 LOOP 节点做更大范围回退。
        int attempts = Math.max(1, MAX_LLM_RETRY);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            boolean success = doLlmRegeneration(provider, context, result, checklist, scenario, ruleResult, llmResult, attempt - 1);
            if (!success) {
                log.warn("[ClsValidationStep] LLM重新生成失败 (第 {}/{} 轮)", attempt, attempts);
                continue;
            }
            Map<String, Object> revalidateResult = ruleBasedValidation(result.getGenJson(), result, scenario);
            boolean revalidatePassed = Boolean.TRUE.equals(revalidateResult.get("passed"));
            if (revalidatePassed) {
                log.info("[ClsValidationStep] LLM重新生成后验证通过 (第 {}/{} 轮)", attempt, attempts);
                return true;
            }
            log.warn("[ClsValidationStep] LLM重新生成后验证仍未通过 (第 {}/{} 轮)", attempt, attempts);
        }
        return false;
    }

    public boolean doLlmRegeneration(LlmProvider provider, PipelineContext context,
                                      PipelineResult result, List<String> checklist,
                                      String scenario, Map<String, Object> ruleResult,
                                      Map<String, Object> llmResult, int retryCount) {
        try {
            if (checklist == null) {
                checklist = getUniversalChecklistFromConfig();
                log.warn("[ClsValidationStep] doLlmRegeneration: checklist was null, falling back to universal checklist (size={})", checklist.size());
            }
            String query = resolveOriginalQuery(context);
            String failedGenJson = result.getGenJson();
            String componentType = result.getComponentType();

            List<String> allFailures = new ArrayList<>();
            List<String> ruleFailures = (List<String>) ruleResult.getOrDefault("failures", Collections.emptyList());
            allFailures.addAll(ruleFailures);
            if (llmResult != null) {
                List<String> llmFailures = (List<String>) llmResult.getOrDefault("failures", Collections.emptyList());
                allFailures.addAll(llmFailures);
            }
            List<String> auditFailuresList = result.getQualityResult().getClsAuditFailures();
            if (auditFailuresList != null && !auditFailuresList.isEmpty()) {
                allFailures.addAll(auditFailuresList);
                log.info("[ClsValidationStep] 注入ClsAuditStep审计失败项: {} 项", auditFailuresList.size());
            }

            List<String> missingComponents = new ArrayList<>();
            if (llmResult != null) {
                missingComponents = (List<String>) llmResult.getOrDefault("missingComponents", Collections.emptyList());
            }
            List<String> missingEvents = new ArrayList<>();
            if (llmResult != null) {
                missingEvents = (List<String>) llmResult.getOrDefault("missingEvents", Collections.emptyList());
            }

            StringBuilder prompt = new StringBuilder();
            prompt.append("你是一个专业的UI组件生成专家。之前生成的模块未通过完整性检测，请根据检测结果重新生成。\n\n");

            prompt.append("===== 用户原始需求 =====\n");
            prompt.append(query).append("\n\n");

            prompt.append("===== 组件类型 =====\n");
            prompt.append(componentType).append("\n\n");

            prompt.append("===== 场景类型 =====\n");
            ScenarioChecklist scenarioChecklist = getScenarioChecklistFromConfig(scenario);
            prompt.append(scenarioChecklist != null ? scenarioChecklist.getName() : scenario).append("\n\n");

            prompt.append("===== 场景完整性要求 =====\n");
            for (String item : checklist) {
                prompt.append("  ").append(item).append("\n");
            }
            prompt.append("\n");

            prompt.append("===== 检测失败项 =====\n");
            for (String f : allFailures) {
                prompt.append("  ❌ ").append(f).append("\n");
            }
            prompt.append("\n");

            if (!missingComponents.isEmpty()) {
                prompt.append("===== 缺少的组件 =====\n");
                for (String c : missingComponents) {
                    prompt.append("  - ").append(c).append("\n");
                }
                prompt.append("\n");
            }

            if (!missingEvents.isEmpty()) {
                prompt.append("===== 缺少的事件 =====\n");
                for (String e : missingEvents) {
                    prompt.append("  - ").append(e).append("\n");
                }
                prompt.append("\n");
            }

            List<String> compileErrors = result.getIntegrationResult().getCompileErrors();
            if (compileErrors != null && !compileErrors.isEmpty()) {
                String compileErrorsStr = String.join("\n", compileErrors);
                if (!compileErrorsStr.isEmpty()) {
                    prompt.append("===== 编译错误（重要！必须修复） =====\n");
                    prompt.append(compileErrorsStr).append("\n");
                    prompt.append("请确保生成的代码能通过Java编译，特别注意：\n");
                    prompt.append("  - 字段名必须是合法Java标识符（英文字母开头，不含特殊字符）\n");
                    prompt.append("  - 不要在字段名中使用中文或拼音\n");
                    prompt.append("  - target属性必须指向Value列（B/D/F...），而非Label列（A/C/E...）\n\n");
                }
            }

            prompt.append("===== 之前生成的JSON（存在问题） =====\n");
            String truncatedJson = failedGenJson.length() > 4000 ? failedGenJson.substring(0, 4000) + "...(truncated)" : failedGenJson;
            prompt.append(truncatedJson).append("\n\n");

            prompt.append("===== 重新生成要求 =====\n");
            prompt.append("请根据以上失败项和场景要求，重新生成完整的模块JSON。要求：\n");
            prompt.append("1. 必须修复所有检测失败项\n");
            prompt.append("2. 必须满足场景完整性要求中的每一项\n");
            prompt.append("3. 字段/列必须与用户需求描述的业务字段一致\n");
            prompt.append("4. 必须包含所有必要的按钮（新增/保存/编辑/删除等）\n");
            prompt.append("5. 必须包含所有必要的事件（SAVE/RELOAD/SELECT等）\n");
            prompt.append("6. 必须包含PAGECTX隐藏上下文组件\n");
            prompt.append("7. 不应有乱码、空caption、哈希类名等问题\n");
            prompt.append("8. 必须符合四分离设计：属性(Properties)完整、样式(Styles)合理、事件(Events)完备、行为(Behaviors)一致\n\n");

            prompt.append("请返回JSON对象，格式如下：\n");
            prompt.append("{\n");
            prompt.append("  \"moduleName\": \"英文驼峰模块名\",\n");
            prompt.append("  \"caption\": \"中文标题\",\n");
            prompt.append("  \"componentType\": \"组件类型\",\n");
            prompt.append("  \"fields\": [\"字段1\", \"字段2\", ...],\n");
            prompt.append("  \"genJson\": \"完整的组件配置JSON字符串\"\n");
            prompt.append("}\n\n");
            prompt.append("只返回JSON，不要包含其他文字。");

            String llmResponse = provider.complete(null, prompt.toString(), null);
            if (llmResponse == null || llmResponse.trim().isEmpty()) {
                log.warn("[ClsValidationStep] LLM重新生成返回空响应");
                return false;
            }

            String jsonStr = extractJson(llmResponse);
            if (jsonStr == null) {
                log.warn("[ClsValidationStep] 无法从LLM重新生成响应中提取JSON");
                return false;
            }

            Map<String, Object> parsed = mapper.readValue(jsonStr, new TypeReference<Map<String, Object>>() {
            });

            boolean updated = false;

            if (parsed.containsKey("moduleName") && parsed.get("moduleName") != null) {
                String newModuleName = parsed.get("moduleName").toString();
                if (newModuleName != null && !newModuleName.trim().isEmpty()) {
                    result.setModuleName(newModuleName);
                    updated = true;
                }
            }

            if (parsed.containsKey("caption") && parsed.get("caption") != null) {
                String newCaption = parsed.get("caption").toString();
                if (newCaption != null && !newCaption.trim().isEmpty()) {
                    result.setCaption(newCaption);
                    updated = true;
                }
            }

            if (parsed.containsKey("componentType") && parsed.get("componentType") != null) {
                result.setComponentType(parsed.get("componentType").toString());
                updated = true;
            }

            if (parsed.containsKey("fields")) {
                Object fieldsObj = parsed.get("fields");
                if (fieldsObj instanceof List) {
                    List<String> fields = new ArrayList<>();
                    for (Object f : (List<?>) fieldsObj) {
                        if (f != null) fields.add(f.toString());
                    }
                    if (!fields.isEmpty()) {
                        result.setFields(fields);
                        updated = true;
                    }
                }
            }

            if (parsed.containsKey("genJson")) {
                Object genJsonObj = parsed.get("genJson");
                String newGenJson;
                if (genJsonObj instanceof String) {
                    newGenJson = (String) genJsonObj;
                } else {
                    newGenJson = mapper.writeValueAsString(genJsonObj);
                }
                if (newGenJson != null && !newGenJson.trim().isEmpty()) {
                    String existingGenJson = result.getGenJson();
                    log.info("[ClsValidationStep] attemptLlmRegeneration: existingGenJsonLength={}, newGenJsonLength={}, hasExisting={}",
                            existingGenJson != null ? existingGenJson.length() : 0,
                            newGenJson.length(),
                            existingGenJson != null && !existingGenJson.trim().isEmpty());
                    if (existingGenJson != null && !existingGenJson.trim().isEmpty()) {
                        try {
                            com.alibaba.fastjson2.JSONObject existingObj = com.alibaba.fastjson2.JSON.parseObject(existingGenJson);
                            com.alibaba.fastjson2.JSONObject newObj = com.alibaba.fastjson2.JSON.parseObject(newGenJson);
                            log.info("[ClsValidationStep] 合并前: existingChildren={}, existingChildrenTypes={}",
                                    existingObj.getJSONArray("children") != null ? existingObj.getJSONArray("children").size() : 0,
                                    existingObj.getJSONArray("children") != null ? existingObj.getJSONArray("children").stream().map(c -> ((com.alibaba.fastjson2.JSONObject) c).getString("type")).collect(java.util.stream.Collectors.toList()) : "null");
                            mergeValidationFixes(existingObj, newObj);
                            log.info("[ClsValidationStep] 合并后: existingChildren={}, existingChildrenTypes={}",
                                    existingObj.getJSONArray("children") != null ? existingObj.getJSONArray("children").size() : 0,
                                    existingObj.getJSONArray("children") != null ? existingObj.getJSONArray("children").stream().map(c -> ((com.alibaba.fastjson2.JSONObject) c).getString("type")).collect(java.util.stream.Collectors.toList()) : "null");
                            result.setGenJson(existingObj.toJSONString());
                            log.info("[ClsValidationStep] 合并LLM修复到现有genJson，保留结构性组件");
                        } catch (Exception mergeEx) {
                            log.warn("[ClsValidationStep] 合并失败，保留原genJson: {}", mergeEx.getMessage());
                        }
                    } else {
                        result.setGenJson(newGenJson);
                    }
                    updated = true;
                    log.info("[ClsValidationStep] LLM重新生成了genJson，长度={}", newGenJson.length());
                }
            }

            if (updated) {
                result.getQualityResult().setRegeneratedByValidation(true);
                result.getQualityResult().setRegenerationFailures(allFailures);
                result.setDesignerResult(null);
                result.setDesignerJson(null);
                log.info("[ClsValidationStep] LLM重新生成成功，已更新result，已清除旧designerResult强制使用新genJson");
            }

            return updated;

        } catch (Exception e) {
            log.error("[ClsValidationStep] LLM重新生成失败: {}", e.getMessage(), e);
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private void mergeValidationFixes(com.alibaba.fastjson2.JSONObject existing, com.alibaba.fastjson2.JSONObject fixes) {
        if (fixes.containsKey("events")) {
            Object eventsObj = fixes.get("events");
            if (eventsObj instanceof com.alibaba.fastjson2.JSONObject) {
                com.alibaba.fastjson2.JSONObject existingEvents = existing.getJSONObject("events");
                if (existingEvents == null) {
                    existingEvents = new com.alibaba.fastjson2.JSONObject();
                    existing.put("events", existingEvents);
                }
                com.alibaba.fastjson2.JSONObject fixEvents = (com.alibaba.fastjson2.JSONObject) eventsObj;
                for (String key : fixEvents.keySet()) {
                    if (!existingEvents.containsKey(key)) {
                        existingEvents.put(key, fixEvents.get(key));
                    }
                }
            }
        }

        if (fixes.containsKey("components")) {
            Object componentsObj = fixes.get("components");
            if (componentsObj instanceof com.alibaba.fastjson2.JSONObject) {
                com.alibaba.fastjson2.JSONObject existingComponents = existing.getJSONObject("components");
                if (existingComponents == null) {
                    existingComponents = new com.alibaba.fastjson2.JSONObject();
                    existing.put("components", existingComponents);
                }
                com.alibaba.fastjson2.JSONObject fixComponents = (com.alibaba.fastjson2.JSONObject) componentsObj;
                for (String key : fixComponents.keySet()) {
                    if (!existingComponents.containsKey(key)) {
                        existingComponents.put(key, fixComponents.get(key));
                    }
                }
            }
        }

        if (fixes.containsKey("customAppend")) {
            Object customObj = fixes.get("customAppend");
            if (customObj instanceof com.alibaba.fastjson2.JSONObject) {
                com.alibaba.fastjson2.JSONObject existingCustom = existing.getJSONObject("customAppend");
                if (existingCustom == null) {
                    existing.put("customAppend", customObj);
                }
            }
        }

        com.alibaba.fastjson2.JSONArray existingChildren = existing.getJSONArray("children");
        com.alibaba.fastjson2.JSONArray fixChildren = fixes.getJSONArray("children");
        if (existingChildren != null && fixChildren != null) {
            for (int i = 0; i < Math.min(existingChildren.size(), fixChildren.size()); i++) {
                com.alibaba.fastjson2.JSONObject existingChild = existingChildren.getJSONObject(i);
                com.alibaba.fastjson2.JSONObject fixChild = fixChildren.getJSONObject(i);
                if (existingChild != null && fixChild != null) {
                    com.alibaba.fastjson2.JSONArray existingSub = existingChild.getJSONArray("children");
                    com.alibaba.fastjson2.JSONArray fixSub = fixChild.getJSONArray("children");
                    if (existingSub != null && fixSub != null) {
                        for (int j = 0; j < existingSub.size(); j++) {
                            com.alibaba.fastjson2.JSONObject subChild = existingSub.getJSONObject(j);
                            if (subChild != null) {
                                String type = subChild.getString("type");
                                if ("FormLayout".equals(type)) {
                                    for (int k = 0; k < fixSub.size(); k++) {
                                        com.alibaba.fastjson2.JSONObject fixSubChild = fixSub.getJSONObject(k);
                                        if (fixSubChild != null && "FormLayout".equals(fixSubChild.getString("type"))) {
                                            com.alibaba.fastjson2.JSONObject fixProps = fixSubChild.getJSONObject("properties");
                                            if (fixProps != null && fixProps.containsKey("fields")) {
                                                com.alibaba.fastjson2.JSONObject subProps = subChild.getJSONObject("properties");
                                                if (subProps != null) {
                                                    subProps.put("fields", fixProps.get("fields"));
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    public String resolveScenario(String componentType, PipelineResult result) {
        // 优先从QualityKnowledgeConfig获取
        String metadataScenario = resolveScenarioFromMetadata(result);
        if (metadataScenario != null) return metadataScenario;

        IntentResult intentResult = result.getIntentResult();
        EntityResult entityResult = result.getEntityResult();
        DesignResult designResult = result.getDesignResult();

        if (designResult.getLayoutSceneId() != null && !designResult.getLayoutSceneId().isEmpty()) {
            String scene = designResult.getLayoutSceneId();
            // 优先从QualityKnowledgeConfig获取layoutSceneMapping
            try {
                String mapped = qualityConfig.resolveLayoutScene(scene);
                if (mapped != null) return mapped;
            } catch (Exception e) {
                log.debug("[ClsValidationStep] QualityKnowledgeConfig resolveLayoutScene失败: {}", e.getMessage());
            }
            // 降级逻辑
            switch (scene) {
                case "dashboard":
                    return "DASHBOARD";
                case "portal":
                    return "PORTAL";
                case "workflow":
                    return "WORKFLOW";
                case "navframe":
                    return componentType != null && componentType.equals("FormLayout") ? "CRUD_FORM" : "CRUD_GRID";
                default:
                    break;
            }
        }
        if (entityResult.getModuleViewType() != null && entityResult.getModuleViewType().startsWith("NAV")) {
            return "NAVIGATION";
        }

        if (componentType == null) return "CRUD_FORM";
        // 优先从QualityKnowledgeConfig获取scenarioMapping
        try {
            String mapped = qualityConfig.resolveScenario(componentType);
            if (mapped != null) return mapped;
        } catch (Exception e) {
            log.debug("[ClsValidationStep] QualityKnowledgeConfig resolveScenario失败: {}", e.getMessage());
        }
        // 降级逻辑
        switch (componentType) {
            case "FormLayout":
                return "CRUD_FORM";
            case "TreeGrid":
                return "CRUD_GRID";
            case "NavTree":
            case "TreeView":
                return "NAVIGATION";
            case "Layout":
                return "LAYOUT";
            case "ECharts":
            case "FChart":
                return "CHART_REPORT";
            case "SVGPaper":
                return "SVG_REPORT";
            case "Gallery":
                return "PORTAL";
            default:
                return "CRUD_FORM";
        }
    }

    private String resolveScenarioFromMetadata(PipelineResult result) {
        IntentResult intentResult = result.getIntentResult();
        String sceneType = intentResult.getSceneType();
        if (sceneType != null && !sceneType.isEmpty()) {
            // 优先从QualityKnowledgeConfig获取metadataSceneMapping
            try {
                String mapped = qualityConfig.resolveMetadataScene(sceneType);
                if (mapped != null) return mapped;
            } catch (Exception e) {
                log.debug("[ClsValidationStep] QualityKnowledgeConfig resolveMetadataScene失败: {}", e.getMessage());
            }
            // 降级逻辑
            switch (sceneType) {
                case "DEEP_LAYOUT":
                    return "PORTAL";
                case "CHART_REPORT":
                    return "CHART_REPORT";
                case "CRUD_FORM":
                    return "CRUD_FORM";
                case "CRUD_GRID":
                    return "CRUD_GRID";
                case "LAYOUT":
                    return "LAYOUT";
                case "SVGPAPER":
                    return "SVG_REPORT";
                default:
                    break;
            }
        }
        return null;
    }

    public Map<String, Object> ruleBasedValidation(String genJson, PipelineResult result, String scenario) {
        Map<String, Object> validation = new HashMap<>();
        List<String> failures = new ArrayList<>();
        List<String> passes = new ArrayList<>();

        // ★ 修复: genJson 可能为 null (非组件生成场景), 跳过 genJson 相关规则校验
        if (genJson == null) {
            passes.add("U-02~U-05: genJson为null, 跳过genJson相关规则校验(非组件生成场景)");
            validation.put("passed", true);
            validation.put("failures", failures);
            validation.put("passes", passes);
            validation.put("skipped", true);
            validation.put("skipReason", "genJson is null");
            return validation;
        }

        if (!genJson.contains("\"key\":\"ood.Module\"") && !genJson.contains("\"key\": \"ood.Module\"")) {
            passes.add("U-02: key不是ood.Module(非阻塞，保存时自动修正)");
        } else {
            passes.add("U-02: key=ood.Module ✓");
        }

        if (result.getModuleName() != null && result.getModuleName().matches("M[0-9a-fA-F]{4,}")) {
            failures.add("U-07: moduleName是哈希值: " + result.getModuleName());
        } else {
            passes.add("U-07: moduleName非哈希值 ✓");
        }

        if (result.getCaption() != null && result.getCaption().length() <= 1) {
            failures.add("U-06: caption过短: " + result.getCaption());
        } else {
            passes.add("U-06: caption合理 ✓");
        }

        if (genJson.contains("???") || genJson.contains("????")) {
            failures.add("U-05: 存在乱码字符");
        } else {
            passes.add("U-05: 无乱码 ✓");
        }

        if (genJson.contains("\"components\":{") || genJson.contains("\"components\": {")) {
            passes.add("U-04: components索引存在 ✓");
        } else {
            passes.add("U-04: 缺少components索引(非阻塞，保存时自动生成)");
        }

        if (genJson.contains("\"alias\":\"PAGECTX\"") || genJson.contains("\"alias\": \"PAGECTX\"")) {
            passes.add("PAGECTX: 存在 ✓");
        } else {
            passes.add("PAGECTX: 缺少PAGECTX(非阻塞，后续自动补充)");
        }

        String componentType = result.getComponentType();
        String moduleViewType = result.getEntityResult().getModuleViewType();
        if (moduleViewType != null && moduleViewType.startsWith("NAV") && !"NavTree".equals(componentType)) {
            componentType = "NavTree";
        }
        if ("FormLayout".equals(componentType)) {
            validateCrudForm(genJson, result, failures, passes);
        } else if ("TreeGrid".equals(componentType)) {
            validateCrudGrid(genJson, result, failures, passes);
        } else if ("NavTree".equals(componentType) || "TreeView".equals(componentType)) {
            validateNavigation(genJson, result, failures, passes);
        } else if ("Layout".equals(componentType)) {
            switch (scenario) {
                case "DASHBOARD":
                    validateDashboard(genJson, result, failures, passes);
                    break;
                case "PORTAL":
                    validatePortal(genJson, result, failures, passes);
                    break;
                case "WORKFLOW":
                    validateWorkflow(genJson, result, failures, passes);
                    break;
                case "NAVFRAME":
                    validateNavframe(genJson, result, failures, passes);
                    break;
                default:
                    validateLayout(genJson, result, failures, passes);
                    break;
            }
        } else if ("SVGPaper".equals(componentType)) {
            // SVGPaper 属于图形场景，走 SVG 专属规则；仅 workflow 场景（流程图+表单组合）保留审批校验
            if ("WORKFLOW".equals(scenario)) {
                validateWorkflow(genJson, result, failures, passes);
            } else {
                validateSvgReport(genJson, result, failures, passes);
            }
        } else if ("ECharts".equals(componentType)) {
            validateDashboard(genJson, result, failures, passes);
        }

        boolean passed = failures.isEmpty();
        validation.put("passed", passed);
        validation.put("failures", failures);
        validation.put("passes", passes);
        validation.put("failureCount", failures.size());
        validation.put("passCount", passes.size());

        log.info("[ClsValidationStep] 规则检测: passed={}, failures={}, passes={}",
                passed, failures.size(), passes.size());
        if (!failures.isEmpty()) {
            for (String f : failures) {
                log.warn("[ClsValidationStep]   RULE-FAIL: {}", f);
            }
        }

        return validation;
    }

    private void validateCrudForm(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("FormLayout") && !genJson.contains("\"type\":\"Form\"") && !genJson.contains("\"type\": \"Form\"")
                && !genJson.contains("\"key\":\"ood.UI.FormLayout\"") && !genJson.contains("\"key\": \"ood.UI.FormLayout\"")) {
            failures.add("CF-01: 缺少FormLayout/Form组件");
        } else {
            passes.add("CF-01: Form组件存在 ✓");
        }

        if (!genJson.contains("SAVE") && !genJson.contains("FormCallBack")) {
            failures.add("CF-03: 缺少SAVE事件/FormCallBack");
        } else {
            passes.add("CF-03: SAVE事件存在 ✓");
        }


        int fieldCount = countOccurrences(genJson, "\"formField\":true");
        if (fieldCount == 0) {
            fieldCount = countOccurrences(genJson, "\"formField\": true");
        }
        if (fieldCount == 0) {
            fieldCount = countOccurrences(genJson, "\"formField\":true")
                    + countOccurrences(genJson, "\"isField\":true")
                    + countOccurrences(genJson, "\"type\":\"TextInput\"")
                    + countOccurrences(genJson, "\"type\": \"ComboInput\"")
                    + countOccurrences(genJson, "\"type\": \"TextArea\"");
        }
        if (fieldCount < 3) {
            failures.add("CF-01: 字段数量=" + fieldCount + " < 3，字段提取不完整");
        } else {
            passes.add("CF-01: 字段数量=" + fieldCount + " >= 3 ✓");
        }

        if (genJson.contains("\"ID\"") && genJson.contains("\"名称\"") && genJson.contains("\"编码\"") && genJson.contains("\"状态\"")) {
            failures.add("CF-09: 使用了默认字段[ID,名称,编码,状态]，字段提取失败");
        } else {
            passes.add("CF-09: 非默认字段 ✓");
        }
    }

    private void validateCrudGrid(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        int colCount = countOccurrences(genJson, "\"id\":\"col_");
        if (colCount == 0) {
            colCount = countOccurrences(genJson, "\"id\": \"col_");
        }

        if (colCount < 3) {
            failures.add("CG-01: 列数=" + colCount + " < 3，列提取不完整");
        } else {
            passes.add("CG-01: 列数=" + colCount + " >= 3 ✓");
        }

        if (colCount == 1) {
            failures.add("CG-10: 只有1列，列提取严重失败");
        }

        if (!genJson.contains("RELOAD") && !genJson.contains("GridCallBack")) {
            failures.add("CG-03: 缺少RELOAD事件/GridCallBack");
        } else {
            passes.add("CG-03: RELOAD事件存在 ✓");
        }

        boolean hasAddButton = genJson.contains("新增") || genJson.contains("添加");
        if (!hasAddButton) {
            failures.add("CG-04: 缺少新增按钮");
        } else {
            passes.add("CG-04: 新增按钮存在 ✓");
        }

        boolean hasEditAction = genJson.contains("编辑") || genJson.contains("修改");
        if (!hasEditAction) {
            failures.add("CG-05: 缺少编辑操作");
        } else {
            passes.add("CG-05: 编辑操作存在 ✓");
        }

        boolean hasDeleteAction = genJson.contains("删除");
        if (!hasDeleteAction) {
            failures.add("CG-06: 缺少删除操作");
        } else {
            passes.add("CG-06: 删除操作存在 ✓");
        }

        if (!genJson.contains("dataUrl") && !genJson.contains("url")) {
            failures.add("CG-08: 缺少dataUrl数据加载路径");
        } else {
            passes.add("CG-08: 数据路径存在 ✓");
        }

        int sameWidthCount = countOccurrences(genJson, "\"width\":\"150.0\"") + countOccurrences(genJson, "\"width\": \"150.0\"");
        if (colCount >= 3 && sameWidthCount == colCount) {
            failures.add("CG-11: 列宽全部相同150，未做自适应");
        } else if (colCount >= 3) {
            passes.add("CG-11: 列宽有差异化 ✓");
        }
    }

    private void validateNavigation(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("NavTree") && !genJson.contains("NavView") && !genJson.contains("TreeView") && !genJson.contains("ood.UI.TreeView")) {
            failures.add("NV-01: 缺少NavTree/NavView/TreeView组件");
        } else {
            passes.add("NV-01: 导航组件存在 ✓");
        }

        if (!genJson.contains("SELECT") && !genJson.contains("NavCallBack")) {
            failures.add("NV-02: 缺少SELECT事件/NavCallBack");
        } else {
            passes.add("NV-02: SELECT事件存在 ✓");
        }

        if (!genJson.contains("children")) {
            failures.add("NV-03: 缺少层级结构（children嵌套）");
        } else {
            passes.add("NV-03: 层级结构存在 ✓");
        }
    }

    private void validateDashboard(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("Layout")) {
            failures.add("DB-01: 缺少Layout组件");
        } else {
            passes.add("DB-01: Layout组件存在 ✓");
        }

        if (!genJson.contains("Gallery") && !genJson.contains("Label") && !genJson.contains("KPI")) {
            failures.add("DB-02: 缺少KPI指标展示组件（Gallery/Label）");
        } else {
            passes.add("DB-02: KPI指标组件存在 ✓");
        }

        if (!genJson.contains("ECharts") && !genJson.contains("SVGPaper") && !genJson.contains("Chart")) {
            failures.add("DB-03: 缺少图表展示区域（ECharts/SVGPaper）");
        } else {
            passes.add("DB-03: 图表组件存在 ✓");
        }

        if (!genJson.contains("TreeGrid") && !genJson.contains("Grid")) {
            failures.add("DB-04: 缺少数据明细表格（TreeGrid）");
        } else {
            passes.add("DB-04: 数据表格存在 ✓");
        }

        if (!genJson.contains("TOGGLE") && !genJson.contains("LayoutCallBack")) {
            failures.add("DB-07: 缺少TOGGLE事件/LayoutCallBack");
        } else {
            passes.add("DB-07: TOGGLE事件存在 ✓");
        }
    }

    /**
     * SVG图形场景规则校验（与 SVG_REPORT 清单对齐）。
     *
     * <p>SVGPaper 是图形场景，只校验图形真正需要的项：组件存在、组件树结构、
     * moduleViewType=SVGPAPERCONFIG、caption 合理；不套用仪表盘/表单清单。</p>
     */
    private void validateSvgReport(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("SVGPaper")) {
            failures.add("SR-01: 缺少SVGPaper组件");
        } else {
            passes.add("SR-01: SVGPaper组件存在 ✓");
        }

        if (!genJson.contains("children") && !genJson.contains("components")) {
            failures.add("SR-02: 组件树结构缺失（无children/components）");
        } else {
            passes.add("SR-02: 组件树结构存在 ✓");
        }

        String moduleViewType = result.getEntityResult().getModuleViewType();
        if ("SVGPAPERCONFIG".equals(moduleViewType) || genJson.contains("SVGPAPERCONFIG")) {
            passes.add("SR-03: moduleViewType=SVGPAPERCONFIG ✓");
        } else {
            failures.add("SR-03: moduleViewType不是SVGPAPERCONFIG（实际: " + moduleViewType + "）");
        }

        if (result.getCaption() != null && result.getCaption().length() > 1) {
            passes.add("SR-04: caption合理 ✓");
        } else {
            failures.add("SR-04: caption为空或过短: " + result.getCaption());
        }
    }

    private void validateLayout(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("Layout")) {
            failures.add("LT-01: 缺少Layout组件");
        } else {
            passes.add("LT-01: Layout组件存在 ✓");
        }

        if (!genJson.contains("TOGGLE") && !genJson.contains("LayoutCallBack")) {
            failures.add("LT-05: 缺少TOGGLE事件/LayoutCallBack");
        } else {
            passes.add("LT-05: TOGGLE事件存在 ✓");
        }
    }

    private void validatePortal(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("Layout")) {
            failures.add("PT-01: 缺少Layout组件");
        } else {
            passes.add("PT-01: Layout组件存在 ✓");
        }

        boolean hasHero = genJson.contains("Gallery") || genJson.contains("SVGPaper") || genJson.contains("TitleBlock");
        if (!hasHero) {
            failures.add("PT-02: 缺少Hero/Banner展示区域");
        } else {
            passes.add("PT-02: Hero/Banner区域存在 ✓");
        }

        boolean hasFeatureArea = genJson.contains("Gallery");
        if (!hasFeatureArea) {
            failures.add("PT-03: 缺少特色展示区域（Gallery）");
        } else {
            passes.add("PT-03: 特色展示区域存在 ✓");
        }

        boolean hasFooter = genJson.contains("Footer") || genJson.contains("版权") || genJson.contains("底部")
                || (genJson.contains("afterArea") && genJson.contains("Label"));
        if (!hasFooter) {
            failures.add("PT-04: 缺少Footer区域");
        } else {
            passes.add("PT-04: Footer区域存在 ✓");
        }

        if (!genJson.contains("TOGGLE") && !genJson.contains("LayoutCallBack")) {
            failures.add("PT-08: 缺少TOGGLE事件/LayoutCallBack");
        } else {
            passes.add("PT-08: TOGGLE事件存在 ✓");
        }
    }

    private void validateWorkflow(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("Layout")) {
            failures.add("WF-01: 缺少Layout组件");
        } else {
            passes.add("WF-01: Layout组件存在 ✓");
        }

        boolean hasFlowChart = genJson.contains("SVGPaper") || genJson.contains("FlowChart");
        if (!hasFlowChart) {
            failures.add("WF-02: 缺少流程图展示区域（SVGPaper）");
        } else {
            passes.add("WF-02: 流程图区域存在 ✓");
        }

        boolean hasForm = genJson.contains("FormLayout");
        if (!hasForm) {
            failures.add("WF-03: 缺少审批表单区域（FormLayout）");
        } else {
            passes.add("WF-03: 审批表单区域存在 ✓");
        }

        boolean hasActionButtons = genJson.contains("ButtonLayout") || genJson.contains("提交") || genJson.contains("驳回");
        if (!hasActionButtons) {
            failures.add("WF-04: 缺少审批操作按钮（ButtonLayout+提交/驳回）");
        } else {
            passes.add("WF-04: 审批操作按钮存在 ✓");
        }

        if (!genJson.contains("SAVE") && !genJson.contains("FormCallBack")) {
            failures.add("WF-06: 缺少SAVE事件/FormCallBack");
        } else {
            passes.add("WF-06: SAVE事件存在 ✓");
        }

        boolean hasSubmitButton = genJson.contains("提交") || genJson.contains("同意") || genJson.contains("审批通过");
        if (!hasSubmitButton) {
            failures.add("WF-04: 缺少提交/同意按钮");
        } else {
            passes.add("WF-04: 提交按钮存在 ✓");
        }

        boolean hasRejectButton = genJson.contains("驳回") || genJson.contains("拒绝") || genJson.contains("退回");
        if (!hasRejectButton) {
            failures.add("WF-04: 缺少驳回/拒绝按钮");
        } else {
            passes.add("WF-04: 驳回按钮存在 ✓");
        }

        if (hasFlowChart && !genJson.contains("RENDER")) {
            failures.add("WF-07: 流程图SVGPaper缺少RENDER事件");
        } else if (hasFlowChart) {
            passes.add("WF-07: RENDER事件存在 ✓");
        }
    }

    private void validateNavframe(String genJson, PipelineResult result, List<String> failures, List<String> passes) {
        if (!genJson.contains("Layout")) {
            failures.add("NF-01: 缺少Layout组件");
        } else {
            passes.add("NF-01: Layout组件存在 ✓");
        }

        boolean hasNavTree = genJson.contains("NavTree") || genJson.contains("NavView") || genJson.contains("TreeView") || genJson.contains("ood.UI.TreeView");
        if (!hasNavTree) {
            failures.add("NF-02: 缺少侧边栏导航区域（NavTree/NavView/TreeView）");
        } else {
            passes.add("NF-02: 侧边栏导航存在 ✓");
        }

        boolean hasMainContent = genJson.contains("Block") || genJson.contains("FormLayout") || genJson.contains("TreeGrid");
        if (!hasMainContent) {
            failures.add("NF-03: 缺少主内容展示区域");
        } else {
            passes.add("NF-03: 主内容区域存在 ✓");
        }

        if (!genJson.contains("children")) {
            failures.add("NF-04: 缺少导航层级结构（children嵌套）");
        } else {
            passes.add("NF-04: 导航层级结构存在 ✓");
        }

        if (!genJson.contains("SELECT") && !genJson.contains("NavCallBack")) {
            failures.add("NF-05: 缺少SELECT事件/NavCallBack");
        } else {
            passes.add("NF-05: SELECT事件存在 ✓");
        }

        if (!genJson.contains("TOGGLE") && !genJson.contains("LayoutCallBack")) {
            failures.add("NF-09: 缺少TOGGLE事件/LayoutCallBack");
        } else {
            passes.add("NF-09: TOGGLE事件存在 ✓");
        }

        boolean hasHorizontalLayout = genJson.contains("horizontal") || genJson.contains("beforeArea") || genJson.contains("afterArea");
        if (!hasHorizontalLayout) {
            failures.add("NF-01: Layout应为horizontal类型（侧边栏+主内容区）");
        } else {
            passes.add("NF-01: Layout方向正确 ✓");
        }

        int navNodeCount = countOccurrences(genJson, "\"alias\":\"nav_") + countOccurrences(genJson, "\"alias\": \"nav_");
        if (navNodeCount < 2 && !genJson.contains("children")) {
            failures.add("NF-04: 导航节点数量不足（应至少2个菜单项）");
        } else {
            passes.add("NF-04: 导航节点数量合理 ✓");
        }
    }

    public Map<String, Object> llmBasedValidation(LlmProvider provider, String query, String genJson,
                                                   PipelineResult result, List<String> checklist,
                                                   String scenario) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("你是一个严格的UI组件质量检测专家。请对以下生成的模块进行完整性检测。\n");
        prompt.append("你必须严格对照检测清单逐项检查，不能遗漏任何一项。\n\n");

        prompt.append("===== 用户原始需求 =====\n");
        prompt.append(query).append("\n\n");

        prompt.append("===== 组件类型 =====\n");
        prompt.append(result.getComponentType()).append("\n\n");

        prompt.append("===== 场景类型 =====\n");
        ScenarioChecklist scenarioChecklist = getScenarioChecklistFromConfig(scenario);
        prompt.append(scenarioChecklist != null ? scenarioChecklist.getName() : scenario).append("\n\n");

        prompt.append("===== 场景完整性检测清单 =====\n");
        prompt.append("以下是必须逐项检测的清单，每一项都必须明确判定通过或不通过：\n");
        for (String item : checklist) {
            prompt.append("  [ ] ").append(item).append("\n");
        }
        prompt.append("\n");

        // Work mode validation criteria
        String workMode = result != null ? result.getIntentResult().getSceneType() : null;
        if (WorkMode.is(workMode, WorkMode.BUSINESS)) {
            prompt.append("## 技能编排配置校验标准\n");
            prompt.append("1. 技能ID是否存在且格式正确\n");
            prompt.append("2. 场景组ID是否存在\n");
            prompt.append("3. 能力绑定关系是否有效\n");
            prompt.append("4. 知识库绑定是否可访问\n");
            prompt.append("5. LLM配置参数是否合法\n");
            prompt.append("6. 操作类型是否受支持\n");
        }

        prompt.append("===== 生成的模块JSON =====\n");
        String truncatedJson = genJson.length() > LLM_VALIDATION_JSON_MAX_CHARS
            ? genJson.substring(0, LLM_VALIDATION_JSON_MAX_CHARS) + "...(truncated)" : genJson;
        prompt.append(truncatedJson).append("\n\n");

        prompt.append("===== 检测要求 =====\n");
        prompt.append("1. 逐项检查清单中的每一项，判断生成的JSON是否满足要求\n");
        prompt.append("2. 特别注意以下关键检测点：\n");

        if ("CRUD_FORM".equals(scenario)) {
            prompt.append("   - 有没有保存按钮？按钮的caption是否为'保存'/'提交'？\n");
            prompt.append("   - 有没有SAVE事件和FormCallBack？\n");
            prompt.append("   - 字段是否与用户需求描述的业务字段一致？\n");
            prompt.append("   - 字段类型是否合理（日期→DatePicker，状态→ComboInput等）？\n");
            prompt.append("   - 是否有PAGECTX隐藏上下文组件？\n");
        } else if ("CRUD_GRID".equals(scenario)) {
            prompt.append("   - 有没有新增按钮？\n");
            prompt.append("   - 有没有编辑操作？\n");
            prompt.append("   - 有没有删除操作？\n");
            prompt.append("   - 列是否与用户需求描述的业务列一致？\n");
            prompt.append("   - 有没有RELOAD事件和GridCallBack？\n");
            prompt.append("   - 列数是否>=3？\n");
            prompt.append("   - 是否有PAGECTX隐藏上下文组件？\n");
        } else if ("NAVIGATION".equals(scenario)) {
            prompt.append("   - 有没有NavTree/NavView组件？\n");
            prompt.append("   - 有没有SELECT事件和NavCallBack？\n");
            prompt.append("   - 导航节点是否有层级结构？\n");
        } else if ("DASHBOARD".equals(scenario)) {
            prompt.append("   - 有没有Layout区域划分？\n");
            prompt.append("   - 有没有KPI指标展示？KPI卡片是否有实际数值和标题？\n");
            prompt.append("   - 有没有图表展示区域？ECharts是否有chartOption配置？\n");
            prompt.append("   - 有没有数据明细表格？TreeGrid是否有header列定义？\n");
            prompt.append("   - 各区域是否有真实业务内容，而非空壳？\n");
        } else if ("PORTAL".equals(scenario)) {
            prompt.append("   - 有没有Hero/Banner大标题区域？标题文字是否具体？\n");
            prompt.append("   - 有没有特色展示区域？Gallery是否有多个子项？\n");
            prompt.append("   - 有没有Footer区域？是否有版权信息？\n");
            prompt.append("   - 各区域是否有真实业务内容，而非空壳？\n");
        } else if ("WORKFLOW".equals(scenario)) {
            prompt.append("   - 有没有流程图展示区域（SVGPaper）？\n");
            prompt.append("   - 有没有审批表单区域（FormLayout）？表单字段是否与业务一致？\n");
            prompt.append("   - 有没有审批操作按钮（提交/驳回/转办）？\n");
            prompt.append("   - 有没有SAVE事件和FormCallBack？\n");
            prompt.append("   - 各区域是否有真实业务内容，而非空壳？\n");
        } else if ("NAVFRAME".equals(scenario)) {
            prompt.append("   - 有没有侧边栏导航（NavTree/NavView）？\n");
            prompt.append("   - 有没有主内容展示区域？\n");
            prompt.append("   - 导航菜单是否有层级结构？\n");
            prompt.append("   - 有没有SELECT事件和NavCallBack？\n");
            prompt.append("   - 各区域是否有真实业务内容，而非空壳？\n");
        }

        prompt.append("\n3. 判断字段/列是否与用户需求一致时，要分析用户需求中提到的业务实体和属性\n");
        prompt.append("4. 不要因为JSON格式问题而判定失败，只关注业务完整性\n\n");

        prompt.append("请返回JSON格式:\n");
        prompt.append("{\n");
        prompt.append("  \"passed\": true/false,\n");
        prompt.append("  \"failures\": [\"检测项编号: 失败原因详细描述\"],\n");
        prompt.append("  \"passes\": [\"检测项编号: 通过描述\"],\n");
        prompt.append("  \"suggestions\": [\"具体改进建议\"],\n");
        prompt.append("  \"missingComponents\": [\"缺少的组件名称列表\"],\n");
        prompt.append("  \"missingEvents\": [\"缺少的事件名称列表\"],\n");
        prompt.append("  \"fieldAnalysis\": \"字段与需求匹配度分析\"\n");
        prompt.append("}\n\n");
        prompt.append("只返回JSON，不要包含其他文字。");

        String response = provider.complete(null, prompt.toString(), null);
        if (response == null || response.trim().isEmpty()) {
            return null;
        }

        try {
            String jsonStr = extractJson(response);
            if (jsonStr == null) {
                log.warn("[ClsValidationStep] 无法从LLM验证响应中提取JSON");
                return null;
            }
            return mapper.readValue(jsonStr, new TypeReference<Map<String, Object>>() {
            });
        } catch (Exception e) {
            log.warn("[ClsValidationStep] 解析LLM验证结果失败: {}", e.getMessage());
            Map<String, Object> fallback = new HashMap<>();
            fallback.put("passed", false);
            fallback.put("failures", Collections.singletonList("LLM验证结果解析失败: " + e.getMessage()));
            fallback.put("rawResponse", response.length() > 500 ? response.substring(0, 500) : response);
            return fallback;
        }
    }

    private String extractJson(String text) {
        if (text == null) return null;
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    private int countOccurrences(String text, String pattern) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(pattern, idx)) != -1) {
            count++;
            idx += pattern.length();
        }
        return count;
    }

    public LlmProvider getLlmProvider() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmProvider provider = holder.getSceneEngine().getService(LlmProvider.class);
                if (provider != null) return provider;
            }
        } catch (Exception e) {
            log.debug("[ClsValidationStep] 获取LlmProvider(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<LlmProvider> providers = ExtensionPointRegistry.getInstance().getExtensions(LlmProvider.class);
            if (providers != null && !providers.isEmpty()) {
                return providers.get(0);
            }
        } catch (Exception e) {
            log.debug("[ClsValidationStep] 获取LlmProvider(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    private String resolveOriginalQuery(PipelineContext context) {
        if (context.getConversation().getOriginalQuery() != null && !context.getConversation().getOriginalQuery().trim().isEmpty()) {
            return context.getConversation().getOriginalQuery();
        }
        return context.getQuery();
    }

    /**
     * 获取场景检查清单（公开静态方法，数据源从QualityKnowledgeConfig获取，不可用则降级到硬编码）
     */
    public static Map<String, ScenarioChecklist> getScenarioChecklists() {
        try {
            QualityKnowledgeConfig config = QualityKnowledgeConfig.getInstance();
            Map<String, ScenarioChecklist> result = new LinkedHashMap<>();
            for (Map.Entry<String, QualityKnowledgeConfig.ScenarioDef> entry : config.getAllScenarioDefs().entrySet()) {
                QualityKnowledgeConfig.ScenarioDef def = entry.getValue();
                result.put(entry.getKey(), new ScenarioChecklist(def.getName(), def.getItems()));
            }
            if (!result.isEmpty()) {
                return Collections.unmodifiableMap(result);
            }
        } catch (Exception e) {
            // 降级到硬编码
        }
        return Collections.unmodifiableMap(FALLBACK_SCENARIO_CHECKLISTS);
    }

    /**
     * 获取通用检查清单（公开静态方法，数据源从QualityKnowledgeConfig获取，不可用则降级到硬编码）
     */
    public static List<String> getUniversalChecklist() {
        try {
            QualityKnowledgeConfig config = QualityKnowledgeConfig.getInstance();
            List<String> universal = config.getUniversalChecklist();
            if (universal != null && !universal.isEmpty()) {
                return applyModuleViewTypeHint(universal);
            }
        } catch (Exception e) {
            // 降级到硬编码
        }
        return applyModuleViewTypeHint(FALLBACK_UNIVERSAL_CHECKLIST);
    }

    public static class ScenarioChecklist {
        private final String name;
        private final List<String> items;

        public ScenarioChecklist(String name, List<String> items) {
            this.name = name;
            this.items = Collections.unmodifiableList(items);
        }

        public String getName() {
            return name;
        }

        public List<String> getItems() {
            return items;
        }
    }

    // ==================== SkillFlow节点暴露方法 ====================

    /**
     * 分级校验
     */
    public ValidationResult hierarchicalValidation(PipelineContext context, PipelineResult result, String componentType, String scenario) {
        boolean requestLlm = false;
        if (context.getQuery() != null) {
            String q = context.getQuery().toLowerCase();
            requestLlm = q.contains("深度分析") || q.contains("详细校验") || q.contains("深度检查");
        }

        ValidationResult hierarchicalResult = hierarchicalValidator.validate(
            result.getGenJson(), componentType, scenario,
            context.getQuery(), requestLlm);

        result.getQualityResult().setHierarchicalValidationPassed(hierarchicalResult.isPassed());
        result.getQualityResult().setHierarchicalValidationScore(hierarchicalResult.getOverallScore());
        result.getQualityResult().setHierarchicalPropertiesScore(hierarchicalResult.getPropertiesScore());
        result.getQualityResult().setHierarchicalEventsScore(hierarchicalResult.getEventsScore());
        result.getQualityResult().setHierarchicalBehaviorsScore(hierarchicalResult.getBehaviorsScore());
        result.getQualityResult().setHierarchicalValidationSummary(hierarchicalResult.getSummary());

        context.getExtensions().put("_hierarchicalPassed", hierarchicalResult.isPassed());
        context.getExtensions().put("_requestLlm", requestLlm);

        return hierarchicalResult;
    }

    /**
     * 综合判定是否通过
     */
    public boolean computeOverallPassed(PipelineContext context, PipelineResult result, boolean rulePassed, boolean auditPassed, ValidationResult hierarchicalResult) {
        boolean overallPassed = rulePassed && auditPassed;

        if (!hierarchicalResult.isPassed()) {
            overallPassed = false;
            boolean requestLlm = Boolean.TRUE.equals(context.getExtensions().get("_requestLlm"));
            if (requestLlm) {
                result.getQualityResult().setNeedLlmFallback(true);
                result.getQualityResult().setLlmFallbackReason("hierarchical_validation_failed_user_requested");
            }
        }

        context.getExtensions().put("_overallPassed", overallPassed);
        return overallPassed;
    }
}
