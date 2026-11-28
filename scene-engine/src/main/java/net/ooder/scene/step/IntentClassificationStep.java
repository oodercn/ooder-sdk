package net.ooder.scene.step;

import net.ooder.sdk.nlp.IntentClassifier;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.context.skill.DesignResult;
import net.ooder.sdk.nlp.context.skill.EntityResult;
import net.ooder.sdk.nlp.context.skill.IntentResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.scene.SceneServiceLocator;
import net.ooder.scene.NlpTextPatterns;
import net.ooder.scene.WorkMode;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.knowledge.ProcessKnowledgeVfsService;
import net.ooder.scene.knowledge.ProcessContextPromptBuilder;
import net.ooder.scene.knowledge.VFSPathResolver;
import net.ooder.scene.spi.IntentIntegrationProvider;
import net.ooder.scene.tokenizer.NlpTokenizer;
import net.ooder.scene.workflow.NlpStepWorkflow;
import net.ooder.scene.workflow.ActionNode;
import net.ooder.scene.workflow.DecisionGateway;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * 意图分类步骤 - Workflow DAG 模式
 *
 * <p>DAG结构：</p>
 * <pre>
 * T1:ConsumeAgentRoute → T2:DetectLlmTrigger → G1:RagCheck
 *   ├─ hit  → T3a:ApplyWorkModeFilter
 *   └─ miss → T3b:IntentClassify
 * G2:DesignerDemotion → T4:DetermineBuildLevel → G5:UnknownFallback → T6:LlmIntentIntegration
 * </pre>
 */
public class IntentClassificationStep implements NlpPipelineStep {

    private static final org.slf4j.Logger log = LoggerFactory.getLogger(IntentClassificationStep.class);

    private final IntentKnowledgeConfig config = IntentKnowledgeConfig.getInstance();

    /** 动态知识VFS服务（延迟获取，避免循环依赖） */
    private volatile ProcessKnowledgeVfsService knowledgeVfsService;
    private volatile ProcessContextPromptBuilder contextPromptBuilder;
    private volatile VFSPathResolver vfsPathResolver;

    /** 步骤内部工作流DAG - 延迟初始化 */
    private volatile NlpStepWorkflow workflow;
    private final Object workflowLock = new Object();

    @Override
    public String getStepName() { return "intent_classification"; }

    @Override
    public int getOrder() { return 10; }

    @Override
    public boolean isEnabled(PipelineContext context) {
        return context.getQuery() != null && !context.getQuery().trim().isEmpty();
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        String query = context.getQuery();
        String workMode = context.getWorkMode();
        if (workMode == null) workMode = WorkMode.ARCHITECT.code();
        log.info("[IntentClassificationStep] 分类意图: query={}, workMode={}", query, workMode);

        // 将workMode和query注入context.extensions供节点使用
        context.getExtensions().put("_workMode", workMode);
        context.getExtensions().put("_query", query);

        // ★ 动态知识装载：从当前页面ClsEntityResult和对话历史提取上下文知识
        Map<String, Object> currentPageKnowledge = loadDynamicKnowledge(context);
        if (currentPageKnowledge != null && !currentPageKnowledge.isEmpty()) {
            context.getExtensions().put("_currentPageKnowledge", currentPageKnowledge);
            log.info("[IntentClassificationStep] 动态知识装载完成: moduleViewType={}, hasToolBar={}, fieldCount={}",
                currentPageKnowledge.get("moduleViewType"),
                currentPageKnowledge.get("hasToolBar"),
                currentPageKnowledge.get("fieldCount"));
        }

        NlpStepWorkflow wf = getOrCreateWorkflow();
        PipelineResult result = wf.execute(context, previousResult);

        // ★ componentHint优先：如果PipelineContext.componentType=FormLayout（来自工具调用预注入），
        // 且intent是CREATE_GRID/CREATE_NAV/CREATE_CRUD（会生成TreeGrid/Nav而非表单），
        // 覆盖为CREATE_FORM，避免表单模板被误判为Grid导致四分离审计失败(score=0.44)。
        // PipelineStepAdapter.propagateAccumulatedToContext()已将ScenarioContext的componentType
        // 复制到PipelineContext，此处可直接读取。
        String contextComponentType = context.getComponentType();
        String classifiedIntent = result.getIntent();
        if ("FormLayout".equalsIgnoreCase(contextComponentType)
            && ("CREATE_GRID".equals(classifiedIntent) || "CREATE_NAV".equals(classifiedIntent)
                || "CREATE_CRUD".equals(classifiedIntent))) {
            log.info("[IntentClassificationStep] ★ componentHint=FormLayout覆盖intent: {} → CREATE_FORM (避免表单被误判为Grid/Nav)", classifiedIntent);
            result.setIntent("CREATE_FORM");
            result.setConfidence(0.9);
            dispatchIntentToScene("CREATE_FORM", result, query, workMode, context);
        }

        // 回写buildLevel到context
        Object buildLevelObj = context.getExtensions().get("_buildLevel");
        if (buildLevelObj instanceof String) {
            context.setBuildLevel((String) buildLevelObj);
        }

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
        return NlpStepWorkflow.builder("intent_classification")

            // === T0: 环境监测预检 — 检查基础设施可用性 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "environment_check"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    checkEnvironment(context, result);
                    return NodeResult.success("environment_check");
                }
            })

            // === T1: 消费Agent路由结果 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "consume_agent_route"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    consumeAgentRoute(context, result);
                    return NodeResult.success("consume_agent_route");
                }
            })

            // === T2: LLM触发词检测 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "detect_llm_trigger"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    detectLlmTrigger(context, result);
                    return NodeResult.success("detect_llm_trigger");
                }
            })

            // === G1: RAG知识库命中判断 ===
            .addGateway("rag_check", new DecisionGateway() {
                @Override
                public String getNodeId() { return "rag_check"; }

                @Override
                public String[] getBranchNames() { return new String[]{"hit", "miss"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = context.getQuery();
                    String workMode = (String) context.getExtensions().get("_workMode");
                    boolean ragHit = queryIntentKnowledgeBase(query, result, workMode);
                    if (ragHit) {
                        return NodeResult.branch("rag_check", "hit");
                    } else {
                        return NodeResult.branch("rag_check", "miss");
                    }
                }
            })

            // === G1:hit → RAG命中后workMode过滤 ===
            .addNode("rag_check:hit", new ActionNode() {
                @Override
                public String getNodeId() { return "apply_workmode_filter"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String workMode = (String) context.getExtensions().get("_workMode");
                    applyWorkModeIntentFilter(result, workMode);
                    log.info("[IntentClassificationStep] RAG知识库命中，继续执行workMode规则");
                    return NodeResult.success("apply_workmode_filter");
                }
            })

            // === G1:miss → 意图分类器调用 ===
            .addNode("rag_check:miss", new ActionNode() {
                @Override
                public String getNodeId() { return "intent_classify"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = context.getQuery();
                    String workMode = (String) context.getExtensions().get("_workMode");
                    classifyIntent(query, workMode, result, context);
                    return NodeResult.success("intent_classify");
                }
            })

            // === G2: architect模式降级判断 ===
            .addGateway("designer_demotion", new DecisionGateway() {
                @Override
                public String getNodeId() { return "designer_demotion"; }

                @Override
                public String[] getBranchNames() { return new String[]{"crud_demoted", "system_demoted", "skip"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String workMode = (String) context.getExtensions().get("_workMode");
                    String query = context.getQuery();
                    String currentIntent = result.getIntent();
                    IntentResult intentResult = result.getIntentResult();

                    if (WorkMode.is(workMode, WorkMode.ARCHITECT) && "CREATE_CRUD".equals(currentIntent)) {
                        boolean hasSystemSignal = hasSystemLevelSignal(query);
                        if (!hasSystemSignal) {
                            String originalIntent = currentIntent;
                            result.setIntent("CREATE_GRID");
                            intentResult.setOriginalIntent(originalIntent);
                            intentResult.setDowngradedByWorkMode(true);
                            dispatchIntentToScene("CREATE_GRID", result, query, workMode, context);
                            log.info("[IntentClassificationStep] architect模式CRUD降级: {} → CREATE_GRID (无系统级关键词)", originalIntent);
                            return NodeResult.branch("designer_demotion", "crud_demoted");
                        }
                    }

                    if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
                        if ("CREATE_NAV_SYSTEM".equals(currentIntent)) {
                            result.setIntent("CREATE_NAV");
                            intentResult.setOriginalIntent(currentIntent);
                            intentResult.setDowngradedByWorkMode(true);
                            dispatchIntentToScene("CREATE_NAV", result, query, workMode, context);
                            log.info("[IntentClassificationStep] architect模式NAV_SYSTEM降级: CREATE_NAV_SYSTEM → CREATE_NAV");
                            return NodeResult.branch("designer_demotion", "system_demoted");
                        } else if ("FULL_CRUD_SYSTEM".equals(currentIntent)) {
                            result.setIntent("CREATE_GRID");
                            intentResult.setOriginalIntent(currentIntent);
                            intentResult.setDowngradedByWorkMode(true);
                            dispatchIntentToScene("CREATE_GRID", result, query, workMode, context);
                            log.info("[IntentClassificationStep] architect模式FULL_CRUD降级: FULL_CRUD_SYSTEM → CREATE_GRID");
                            return NodeResult.branch("designer_demotion", "system_demoted");
                        }
                    }

                    return NodeResult.branch("designer_demotion", "skip");
                }
            })

            // === T4: BuildLevel判定 + 特殊意图检测 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "determine_build_level"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = context.getQuery();
                    String workMode = (String) context.getExtensions().get("_workMode");
                    IntentResult intentResult = result.getIntentResult();
                    EntityResult entityResult = result.getEntityResult();
                    DesignResult designResult = result.getDesignResult();

                    // BuildLevel判定
                    String buildLevel = determineBuildLevel(query);

                    // 当前页面检测 (仅architect模式)
                    boolean inCurrentPage = false;
                    if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
                        inCurrentPage = detectCurrentPageIntent(query, context, result);
                        log.info("[IntentClassificationStep] detectCurrentPageIntent('{}') = {}", query, inCurrentPage);
                        if (inCurrentPage) {
                            buildLevel = "SIMPLE";
                            intentResult.setInCurrentPage(true);
                            intentResult.setShouldDecompose(false);
                            intentResult.setSkipModuleRouting(true);
                            String injectedComponentType = inferComponentTypeForInjection(query);
                            if (injectedComponentType != null) {
                                result.setComponentType(injectedComponentType);
                                intentResult.setInjectedComponentType(injectedComponentType);
                                log.info("[IntentClassificationStep] Level 1组件类型推断: query='{}', componentType={}", query, injectedComponentType);
                            }
                            log.info("[IntentClassificationStep] 检测到'当前界面'意图: inCurrentPage=true, buildLevel→SIMPLE, skipModuleRouting=true");
                        }
                    }

                    // BPM意图检测 (仅architect模式)
                    if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
                        boolean isBpmIntent = detectBpmIntent(query);
                        if (isBpmIntent) {
                            intentResult.setBpmIntent(true);
                            intentResult.setTargetScene("bpm");
                            intentResult.setSkipModuleRouting(true);
                            intentResult.setShouldDecompose(false);
                            buildLevel = "SIMPLE";
                            log.info("[IntentClassificationStep] 检测到BPM意图: isBpmIntent=true, targetScene=bpm, skipModuleRouting=true");
                        }
                    }

                    buildLevel = capBuildLevelByViewType(buildLevel, entityResult.getEntities(), query);
                    context.getExtensions().put("_buildLevel", buildLevel);
                    log.info("[IntentClassificationStep] BuildLevel判定: level={}", buildLevel);

                    // 存疑检测
                    if (!"FULL".equals(buildLevel) && !"DDD".equals(buildLevel)) {
                        boolean hasAmbiguousSignal = detectAmbiguousLevelSignal(query);
                        if (hasAmbiguousSignal) {
                            intentResult.setNeedLlmCompensation(true);
                            designResult.setCompensationReason("ambiguous_level_signal");
                            log.info("[IntentClassificationStep] 存疑检测: buildLevel={} 但查询含高级别信号，标记needLlmCompensation=true", buildLevel);
                        }
                    }

                    return NodeResult.success("determine_build_level");
                }
            })

            // === G5: unknown降级判断 ===
            .addGateway("unknown_fallback", new DecisionGateway() {
                @Override
                public String getNodeId() { return "unknown_fallback"; }

                @Override
                public String[] getBranchNames() { return new String[]{"fallback", "skip"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = context.getQuery();
                    String workMode = (String) context.getExtensions().get("_workMode");

                    // ★ 疑问/投诉句式不应降级到创建意图，应交给LLM兜底处理
                    if (isQuestionOrComplaint(query)) {
                        log.info("[IntentClassificationStep] unknown_fallback: 检测到疑问/投诉句式，跳过本地降级，等待LLM兜底: query='{}'", query);
                        // 标记需要LLM兜底补偿
                        result.getIntentResult().setNeedLlmCompensation(true);
                        result.getDesignResult().setCompensationReason("question_or_complaint_skip_local_fallback");
                        return NodeResult.branch("unknown_fallback", "skip");
                    }

                    if ("unknown".equals(result.getIntent()) || result.getConfidence() <= 0.0) {
                        try {
                            String fallbackIntent = inferFallbackIntent(query);
                            if (fallbackIntent != null && !"unknown".equals(fallbackIntent)) {
                                log.info("[IntentClassificationStep] unknown降级: intent={} -> {}", result.getIntent(), fallbackIntent);
                                result.setIntent(fallbackIntent);
                                result.setConfidence(0.3);
                                dispatchIntentToScene(fallbackIntent, result, query, workMode, context);
                            }
                        } catch (Exception e) {
                            log.debug("[IntentClassificationStep] 降级推断失败(非致命): {}", e.getMessage());
                        }
                    }
                    return NodeResult.branch("unknown_fallback", "skip");
                }
            })

            // === T6: SPI意图集成 ===
            .addNode(new ActionNode() {
                @Override
                public String getNodeId() { return "llm_intent_integration"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String query = context.getQuery();
                    tryLlmIntentIntegration(query, result);
                    return NodeResult.success("llm_intent_integration");
                }
            })

            .build();
    }

    // ========== 节点委托方法（从原execute()提取） ==========

    /**
     * T0: 环境监测预检 — 检查AIServer等核心基础设施可用性
     * 将检测结果注入PipelineContext.extensions，供后续节点和LLM决策使用
     */
    public void checkEnvironment(PipelineContext context, PipelineResult result) {
        Map<String, Object> extensions = context.getExtensions();

        // 检测AIServer可用性（通过Spring SPI获取InfrastructureHealthService）
        boolean aiServerReady = false;
        String aiServerMessage = null;
        String deploymentProfile = "dev"; // 默认开发版

        try {
            // 尝试通过ExtensionPointRegistry获取InfrastructureHealthService
            java.util.List<?> healthServices = ExtensionPointRegistry.getInstance()
                .getExtensions(net.ooder.bpm.metadata.service.InfrastructureHealthService.class);
            if (healthServices != null && !healthServices.isEmpty()) {
                net.ooder.bpm.metadata.service.InfrastructureHealthService healthService =
                    (net.ooder.bpm.metadata.service.InfrastructureHealthService) healthServices.get(0);
                aiServerReady = healthService.isAIServerReady();
                deploymentProfile = net.ooder.bpm.metadata.enums.DeploymentProfile.current().getCode();

                if (!aiServerReady) {
                    // 获取完整诊断供LLM决策
                    Map<String, Object> diagnostics = healthService.getDiagnostics();
                    extensions.put("_infraDiagnostics", diagnostics);
                    aiServerMessage = "aiserver不可用";

                    // 建议操作列表
                    java.util.List<String> suggestions = new java.util.ArrayList<>();
                    suggestions.add("启动aiserver服务(端口9004)");
                    if ("enhanced".equals(deploymentProfile)) {
                        suggestions.add("启动ooder-test服务(端口9005)");
                    } else if ("enterprise".equals(deploymentProfile)) {
                        suggestions.add("启动ooder-test服务(端口9005)");
                        suggestions.add("启动Redis(端口6379)和MinIO(端口9000)");
                    }
                    extensions.put("_infraSuggestions", suggestions);
                }
            } else {
                // ★ InfrastructureHealthService不可用，通过归一SDK检测
                // 使用InfrastructureHealthService的静态方法（ESB SDK + 端口连通性fallback）
                try {
                    net.ooder.bpm.metadata.service.InfrastructureHealthService fallbackService =
                        new net.ooder.bpm.metadata.service.InfrastructureHealthService();
                    aiServerReady = fallbackService.isAIServerReady();
                    deploymentProfile = net.ooder.bpm.metadata.enums.DeploymentProfile.current().getCode();
                    if (!aiServerReady) {
                        aiServerMessage = "aiserver不可用";
                        Map<String, Object> diagnostics = fallbackService.getDiagnostics();
                        extensions.put("_infraDiagnostics", diagnostics);
                    }
                } catch (Exception ex) {
                    aiServerReady = false;
                    aiServerMessage = "aiserver检测失败: " + ex.getMessage();
                }
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] 环境监测异常(非致命): {}", e.getMessage());
            aiServerMessage = "环境检测异常: " + e.getMessage();
        }

        // 注入检测结果到context
        extensions.put("_aiServerReady", aiServerReady);
        extensions.put("_deploymentProfile", deploymentProfile);
        if (aiServerMessage != null) {
            extensions.put("_infraMessage", aiServerMessage);
        }

        if (aiServerReady) {
            log.info("[IntentClassificationStep] T0环境监测: AIServer可用 ✓, profile={}", deploymentProfile);
        } else {
            log.warn("[IntentClassificationStep] T0环境监测: AIServer不可用 ✗ — {}, profile={}", aiServerMessage, deploymentProfile);
            // 标记需要LLM补偿 — 基础设施异常时LLM可感知并引导修复
            result.getIntentResult().setNeedLlmCompensation(true);
            result.getDesignResult().setCompensationReason("infrastructure_unavailable:" + aiServerMessage);
        }
    }

    public void consumeAgentRoute(PipelineContext context, PipelineResult previousResult) {
        Object agentRouteResult = context.getExtension("_agentRouteResult");
        if (agentRouteResult == null) return;

        try {
            Class<?> cls = agentRouteResult.getClass();
            Object suggestedIntent = cls.getMethod("getSuggestedIntent").invoke(agentRouteResult);
            Object suggestedComponentType = cls.getMethod("getSuggestedComponentType").invoke(agentRouteResult);
            Object routeConfidence = cls.getMethod("getConfidence").invoke(agentRouteResult);
            if (suggestedIntent != null || suggestedComponentType != null) {
                IntentResult intentResult = previousResult.getIntentResult();
                IntentResult.AgentSuggested agentSuggested = intentResult.getAgentSuggested();
                if (agentSuggested == null) {
                    agentSuggested = new IntentResult.AgentSuggested();
                    intentResult.setAgentSuggested(agentSuggested);
                }
                if (suggestedIntent != null) {
                    agentSuggested.setIntent(suggestedIntent.toString());
                }
                if (suggestedComponentType != null) {
                    agentSuggested.setComponentType(suggestedComponentType.toString());
                }
                if (routeConfidence instanceof Number) {
                    agentSuggested.setConfidence(((Number) routeConfidence).doubleValue());
                }
                log.info("[IntentClassificationStep] Agent路由建议: intent={}, componentType={}, confidence={}",
                    suggestedIntent, suggestedComponentType, routeConfidence);
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] Agent路由结果解析失败(非致命): {}", e.getMessage());
        }
    }

    public void detectLlmTrigger(PipelineContext context, PipelineResult result) {
        String query = context.getQuery();
        if (NlpTextPatterns.containsLlmTrigger(query)) {
            context.setForceLlmAnalysis(true);
            if (NlpTextPatterns.containsIntensifySignal(query)) {
                context.setLlmIntensifyLevel("strict");
            } else {
                context.setLlmIntensifyLevel("enhanced");
            }
            result.getIntentResult().setLlmTriggerDetected(true);
            log.info("[IntentClassificationStep] 检测到LLM触发指令: intensifyLevel={}", context.getLlmIntensifyLevel());
        }
    }

    public void classifyIntent(String query, String workMode, PipelineResult previousResult, PipelineContext context) {
        SceneServiceLocator pipeline = new SceneServiceLocator();
        IntentClassifier classifier = pipeline.getBestClassifier();

        if (classifier == null) {
            // ★★★ 诊断增强(2026-07-25): 输出 query/workMode 便于排查 unknown 原因
            log.warn("[IntentClassificationStep] intent=unknown 原因: 无可用意图分类器(SceneServiceLocator.getBestClassifier()=null), "
                + "query='{}', workMode={}, 将降级为规则检测/unknown_fallback", query, workMode);
            previousResult.setIntent("unknown");
            previousResult.setConfidence(0.0);
            return;
        }

        String classifyDomain = "rad-design";
        if (workMode != null && !WorkMode.is(workMode, WorkMode.ARCHITECT)) {
            classifyDomain = "rad-design:" + workMode;
        } else if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
            // v3修复(P0): 原硬编码 "rad-design:designer" 改为 "rad-design:architect"
            // 原因：v2重构后 designer 已合并到 architect，但此处仍用旧值导致 RAG 命中失败
            classifyDomain = "rad-design:architect";
        }
        IntentClassifier.IntentResult intentRes = classifier.classify(query, classifyDomain);

        if (intentRes != null) {
            previousResult.setIntent(intentRes.getIntentId());
            previousResult.setConfidence(intentRes.getConfidence());

            if (intentRes.getSlots() != null) {
                EntityResult entityResult = previousResult.getEntityResult();
                if (entityResult.getEntities() == null) {
                    entityResult.setEntities(new java.util.HashMap<>());
                }
                entityResult.getEntities().putAll(intentRes.getSlots());
            }

            dispatchIntentToScene(intentRes.getIntentId(), previousResult, query, workMode, context);
            log.info("[IntentClassificationStep] 意图分类结果: intent={}, confidence={}",
                intentRes.getIntentId(), intentRes.getConfidence());
        } else {
            // ★★★ 诊断增强(2026-07-25): classifier.classify() 返回 null, 输出上下文便于排查
            log.warn("[IntentClassificationStep] intent=unknown 原因: classifier.classify()返回null, "
                + "query='{}', workMode={}, classifyDomain={}, classifier={}",
                query, workMode, classifyDomain, classifier.getClass().getSimpleName());
            previousResult.setIntent("unknown");
            previousResult.setConfidence(0.0);
        }
    }

    // ========== 原有helper方法完整保留 ==========

    public void dispatchIntentToScene(String intentId, PipelineResult result, String query, String workMode, PipelineContext context) {
        IntentResult intentResult = result.getIntentResult();
        log.info("[IntentClassificationStep.dispatchIntentToScene] 输入: intentId={}, workMode={}", intentId, workMode);

        // ★ 优先消费 SystemDesignStep 的 systemType 判定
        String upstreamSystemType = intentResult.getSystemType();
        log.info("[IntentClassificationStep.dispatchIntentToScene] upstreamSystemType={}", upstreamSystemType);

        if ("CRUD_BASED".equals(upstreamSystemType)) {
            if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
                String originalIntent = intentId;
                intentId = "CREATE_GRID";
                result.setIntent("CREATE_GRID");
                log.info("[IntentClassificationStep] architect模式CRUD_BASED降级: intent→CREATE_GRID (原intent={})", originalIntent);
            } else {
                intentId = "FULL_CRUD_SYSTEM";
                result.setIntent("FULL_CRUD_SYSTEM");
                log.info("[IntentClassificationStep] architect模式(标准/全量)CRUD_BASED: intent→FULL_CRUD_SYSTEM");
            }
        } else if ("NAV_BASED".equals(upstreamSystemType) && !"FULL_CRUD_SYSTEM".equals(intentId)) {
            if (WorkMode.is(workMode, WorkMode.ARCHITECT)) {
                String originalIntent = intentId;
                intentId = "CREATE_NAV";
                result.setIntent("CREATE_NAV");
                log.info("[IntentClassificationStep] architect模式NAV_BASED降级: intent→CREATE_NAV (原intent={})", originalIntent);
            } else {
                String originalIntent = intentId;
                intentId = "CREATE_NAV_SYSTEM";
                result.setIntent("CREATE_NAV_SYSTEM");
                log.info("[IntentClassificationStep] architect模式(标准/全量)NAV_BASED: intent→CREATE_NAV_SYSTEM (原intent={})", originalIntent);
            }
        }

        // ★ 系统级关键词覆盖（仅非architect模式，即business模式）
        if (!WorkMode.is(workMode, WorkMode.ARCHITECT) && !"CREATE_NAV_SYSTEM".equals(intentId) && !"FULL_CRUD_SYSTEM".equals(intentId) && query != null) {
            String lower = query.toLowerCase();
            for (String keyword : config.getBuildLevelKeywords("SYSTEM_NAV")) {
                if (lower.contains(keyword.toLowerCase())) {
                    intentId = "CREATE_NAV_SYSTEM";
                    result.setIntent("CREATE_NAV_SYSTEM");
                    log.info("[IntentClassificationStep] 系统级关键词覆盖(architect标准/全量模式): keyword={}, intent→CREATE_NAV_SYSTEM", keyword);
                    break;
                }
            }
        }

        // ★ 数据驱动分发
        java.util.Map<String, Object> dispatchEntry = config.getSceneDispatch().get(intentId);
        if (dispatchEntry != null) {
            intentResult.setSceneDispatch(dispatchEntry);

            if ("CREATE_CRUD".equals(intentId)) {
                boolean isFullBuild = context != null && ("FULL".equals(context.getBuildLevel()) || "DDD".equals(context.getBuildLevel()));
                intentResult.setShouldDecompose(isFullBuild);
                log.info("[IntentClassificationStep] 场景分发: CRUD_FORM_GRID (表单+列表组合场景), shouldDecompose={}, buildLevel={}", isFullBuild, context != null ? context.getBuildLevel() : null);
            }

            if ("FULL_CRUD_SYSTEM".equals(intentId)) {
                String currentBuildLevel = context != null ? context.getBuildLevel() : null;
                if (currentBuildLevel == null || "STANDARD".equals(currentBuildLevel) || "SIMPLE".equals(currentBuildLevel)) {
                    if (context != null) context.setBuildLevel("FULL");
                }
                log.info("[IntentClassificationStep] 场景分发: FULL_CRUD_SYSTEM, buildLevel={}", context != null ? context.getBuildLevel() : null);
            }

            String sceneType = dispatchEntry.get("sceneType") != null ? dispatchEntry.get("sceneType").toString() : "UNKNOWN";
            // ★ 修复(2026-09-10): 原实现只在日志中消费 sceneType，未写回 IntentResult，
            //   导致下游 ConfigGenerationStep.resolveSceneType() 恒为 null，
            //   CHART_REPORT / DEEP_LAYOUT 分支永不可达（ECharts 请求落入 default 布局装配，
            //   生成 Layout+TreeView+Form 组件树，与 moduleViewType=ECHARTCONFIG 不一致）
            intentResult.setSceneType(sceneType);
            if (!"CREATE_CRUD".equals(intentId) && !"FULL_CRUD_SYSTEM".equals(intentId)) {
                log.info("[IntentClassificationStep] 场景分发: {} (intentId={})", sceneType, intentId);
            }
        } else {
            intentResult.setSceneType("UNKNOWN");
        }
    }

    public boolean hasSystemLevelSignal(String query) {
        if (query == null) return false;
        String lower = query.toLowerCase();
        // ★ 从知识库加载系统级信号词（替代硬编码数组）
        for (String signal : config.getSystemLevelSignals()) {
            if (lower.contains(signal.toLowerCase())) return true;
        }
        return false;
    }

    public void applyWorkModeIntentFilter(PipelineResult result, String workMode) {
        if (result == null || result.getIntent() == null) return;
        if (!WorkMode.is(workMode, WorkMode.ARCHITECT)) return;

        IntentResult intentResult = result.getIntentResult();
        String currentIntent = result.getIntent();
        switch (currentIntent) {
            case "CREATE_NAV_SYSTEM":
                result.setIntent("CREATE_NAV");
                intentResult.setOriginalIntent(currentIntent);
                intentResult.setDowngradedByWorkMode(true);
                log.info("[IntentClassificationStep] RAG意图workMode过滤: CREATE_NAV_SYSTEM → CREATE_NAV (architect模式不允许系统级意图)");
                break;
            case "FULL_CRUD_SYSTEM":
                result.setIntent("CREATE_GRID");
                intentResult.setOriginalIntent(currentIntent);
                intentResult.setDowngradedByWorkMode(true);
                log.info("[IntentClassificationStep] RAG意图workMode过滤: FULL_CRUD_SYSTEM → CREATE_GRID (architect模式不允许系统级意图)");
                break;
            case "CREATE_CRUD":
                log.debug("[IntentClassificationStep] RAG意图CREATE_CRUD保留，待后续CRUD降级规则判定");
                break;
            default:
                break;
        }
    }

    public String determineBuildLevel(String naturalLanguage) {
        if (naturalLanguage == null || naturalLanguage.isEmpty()) {
            return "STANDARD";
        }
        String lower = naturalLanguage.toLowerCase();
        String[] levelOrder = {"SYSTEM_NAV", "DDD", "FULL", "SIMPLE"};
        String[] levelResult = {"FULL", "DDD", "FULL", "SIMPLE"};
        for (int i = 0; i < levelOrder.length; i++) {
            for (String keyword : config.getBuildLevelKeywords(levelOrder[i])) {
                if (lower.contains(keyword.toLowerCase())) {
                    return levelResult[i];
                }
            }
        }
        return "STANDARD";
    }

    public String capBuildLevelByViewType(String keywordLevel, java.util.Map<String, Object> entities, String query) {
        if (keywordLevel == null) return keywordLevel;
        String viewTypeStr = null;
        if (entities != null) {
            Object vtObj = entities.get("moduleViewType");
            if (vtObj == null) vtObj = entities.get("viewType");
            if (vtObj == null) vtObj = entities.get("componentType");
            if (vtObj != null) viewTypeStr = vtObj.toString().toUpperCase();
        }
        if (viewTypeStr == null && query != null) {
            String lower = query.toLowerCase();
            boolean isSystemNav = false;
            for (String keyword : config.getBuildLevelKeywords("SYSTEM_NAV")) {
                if (lower.contains(keyword.toLowerCase())) {
                    isSystemNav = true;
                    break;
                }
            }
            if (isSystemNav) {
                viewTypeStr = "NAVTREE";
            } else {
                for (java.util.Map.Entry<String, String> entry : config.getViewTypeInference().entrySet()) {
                    if (lower.contains(entry.getKey().toLowerCase())) {
                        viewTypeStr = entry.getValue();
                        break;
                    }
                }
            }
        }
        if (viewTypeStr == null) return keywordLevel;

        java.util.Set<String> fullOnlyViewTypes = config.getFullOnlyViewTypes();
        java.util.Set<String> simpleViewTypes = config.getSimpleViewTypes();

        if (simpleViewTypes.contains(viewTypeStr)) {
            return "SIMPLE";
        }
        if (fullOnlyViewTypes.contains(viewTypeStr) && "DDD".equals(keywordLevel)) {
            return "FULL";
        }
        return keywordLevel;
    }

    public boolean detectCurrentPageIntent(String query, PipelineContext context, PipelineResult previousResult) {
        if (query == null || query.isEmpty()) return false;
        String lower = query.toLowerCase();

        // ★ Rule 0: 疑问/投诉/否定句式前置排除
        // 当查询包含疑问词或否定+动作的组合时，用户是在提问或投诉，而非请求修改当前页面
        // 例如："检查和为什么没有在当前页面上，增加工具栏而是，创建了空页面"
        if (isQuestionOrComplaint(query)) {
            log.info("[IntentClassificationStep] Rule 0: 检测到疑问/投诉句式，排除当前页面意图: query='{}'", query);
            return false;
        }

        // Rule 1: 显式标记
        for (String keyword : config.getCurrentPageKeywords()) {
            if (lower.contains(keyword.toLowerCase())) {
                return true;
            }
        }

        // Rule 3: BPM关键词排除
        for (String keyword : config.getBpmKeywords()) {
            if (lower.contains(keyword.toLowerCase())) {
                return false;
            }
        }

        // ★ Rule 2g(2026-09-17 NLP 基线 L1-006 修复): 显式组件名词"组件" → 当前页面注入。
        //   背景：`newModuleSignals` 含"生成一个/生成个/创建一个"，会把"生成一个员工信息表格组件"
        //   误判为新建模块（实测 inCurrentPage=false、buildLevel=STANDARD，基线期望 true/SIMPLE）。
        //   语义上"生成一个X**组件**"是向当前页面追加组件；此处以显式组件名词为准，
        //   仅当同时含**强模块名词**（程序/系统/平台/应用等）时仍判为新建模块。
        if (lower.contains("组件")) {
            for (String signal : config.getNewModuleSignals()) {
                String s = signal.toLowerCase();
                // 弱信号（可与"组件"共存）：生成/创建一个、页面、管理
                if ("生成一个".equals(s) || "生成个".equals(s)
                        || "创建一个".equals(s) || "创建个".equals(s)
                        || "页面".equals(s) || "管理".equals(s)) {
                    continue;
                }
                if (lower.contains(s)) {
                    return false;
                }
            }
            log.info("[IntentClassificationStep] Rule 2g: 显式组件名词'组件'命中 → inCurrentPage=true, query='{}'", query);
            return true;
        }

        // Rule 2: 隐含推断
        boolean hasInjectPrefix = false;
        for (String prefix : config.getInjectActionPrefixes()) {
            if (lower.startsWith(prefix.toLowerCase())) {
                hasInjectPrefix = true;
                break;
            }
        }

        if (hasInjectPrefix) {
            for (String signal : config.getNewModuleSignals()) {
                if (lower.contains(signal.toLowerCase())) {
                    return false;
                }
            }
            return true;
        }

        // Rule 2b: "为...添加/修改"模式 — 使用config的mutationActions和scopedPrepositions替代硬编码
        if (containsAny(lower, config.getMutationActions())) {
            // ★ [为给在对帮]模式 — 使用config的scopedPrepositions动态构建正则
            if (matchesScopedMutation(lower, config.getScopedPrepositions(), config.getMutationActions())) {
                for (String signal : config.getNewModuleSignals()) {
                    if ("页面".equals(signal) || "管理".equals(signal)) continue;
                    if (lower.contains(signal.toLowerCase())) {
                        return false;
                    }
                }
                return true;
            }
        }

        // Rule 2f: "添加/增加/加个 + 组件关键词" — 当action词直接搭配组件关键词且无新建模块信号时
        // 例如："增加一个CRUD工具栏"/"添加分页栏"/"加个搜索框"/"增加一列备注信息"
        // 这些操作语义上是向当前页面添加组件，而非创建新页面
        String componentLikeKeyword = config.detectComponentLikeKeyword(query);
        if (componentLikeKeyword != null) {
            boolean hasActionWord = containsAny(lower, config.getAdditionActions());
            if (hasActionWord) {
                for (String signal : config.getNewModuleSignals()) {
                    if ("页面".equals(signal) || "管理".equals(signal)) continue;
                    if (lower.contains(signal.toLowerCase())) {
                        return false;
                    }
                }
                log.info("[IntentClassificationStep] Rule 2f: action+组件关键词'{}' → inCurrentPage=true, query='{}'", componentLikeKeyword, query);
                return true;
            }
        }

        // Rule 2e: "优化/增强/改善/重排+布局/表单" — 布局优化意图本身就是修改当前页面
        // 使用config的layoutOptimizationActions和layoutOptimizationTargets替代硬编码
        if (containsAny(lower, config.getLayoutOptimizationActions())
            && containsAny(lower, config.getLayoutOptimizationTargets())) {
            log.info("[IntentClassificationStep] Rule 2e: 布局优化意图 → inCurrentPage=true, query='{}'", query);
            return true;
        }

        // Rule 2c: 多轮对话感知
        int turnCount = context.getConversation().getTurnCount();
        if (turnCount > 0) {
            String currentModuleName = previousResult.getEntityResult().getCurrentModuleName();
            if (currentModuleName != null && !currentModuleName.isEmpty()) {
                if (containsAny(lower, config.getMutationActions())) {
                    for (String signal : config.getNewModuleSignals()) {
                        if ("页面".equals(signal) || "管理".equals(signal)) continue;
                        if (lower.contains(signal.toLowerCase())) {
                            return false;
                        }
                    }
                    return true;
                }
            }
        }

        // Rule 2d: 四分离修改意图 — 使用config的fourSeparationActions替代硬编码
        if (containsAny(lower, config.getFourSeparationActions())
            || lower.matches(".*添加.*事件.*")) {
            boolean hasComponentHint = false;
            for (String hint : config.getComponentHints()) {
                if (lower.contains(hint)) {
                    hasComponentHint = true;
                    break;
                }
            }
            if (hasComponentHint) {
                for (String signal : config.getNewModuleSignals()) {
                    if ("页面".equals(signal) || "管理".equals(signal)) continue;
                    if (lower.contains(signal.toLowerCase())) {
                        return false;
                    }
                }
                return true;
            }
        }

        // Rule 5: 组件级关键词优先规则
        String rule5Keyword = config.detectComponentLikeKeyword(query);
        if (rule5Keyword != null) {
            // ★ 使用config.getNewModuleSignals()替代硬编码strongSignals数组
            boolean hasStrongNewModuleSignal = false;
            for (String signal : config.getNewModuleSignals()) {
                if (lower.contains(signal.toLowerCase())) {
                    hasStrongNewModuleSignal = true;
                    break;
                }
            }
            if (!hasStrongNewModuleSignal) {
                log.info("[IntentClassificationStep] Rule 5: 组件级关键词'{}'命中，判定为当前页面操作(inCurrentPage=true)", rule5Keyword);
                return true;
            }
        }

        return false;
    }

    public String inferComponentTypeForInjection(String query) {
        if (query == null || query.isEmpty()) return null;
        String lower = query.toLowerCase();

        // ★ 布局优化意图 → FormLayout（优先级最高，"优化表单布局"不需要推断为ToolBar等）
        // 使用config的layoutOptimizationActions和layoutOptimizationTargets（与Rule 2e共用）
        if (containsAny(lower, config.getLayoutOptimizationActions())
            && containsAny(lower, config.getLayoutOptimizationTargets())) {
            log.info("[IntentClassificationStep] inferComponentTypeForInjection: 布局优化意图 → FormLayout, query='{}'", query);
            return "FormLayout";
        }

        // ★ Level 1校验: 当query包含表单信号时，排除ToolBar注入
        // 使用config的formSignals替代硬编码
        for (String signal : config.getFormSignals()) {
            if (lower.contains(signal)) {
                // 检查是否有明确的ToolBar意图
                boolean hasExplicitToolBarIntent = false;
                for (java.util.Map.Entry<String, String> entry : config.getComponentInjectionMapping().entrySet()) {
                    if ("ToolBar".equals(entry.getValue()) && lower.contains(entry.getKey().toLowerCase())) {
                        // 只有当query明确只说"工具栏"时才允许，否则排除
                        if (lower.contains("工具栏") || lower.contains("toolbar")) {
                            // 如果query同时有"申请单"和"工具栏"，需要进一步判断
                            // "新建申请单加个工具栏" → 优先表单，工具栏次要
                            // "加个工具栏" → 工具栏
                            if (lower.contains("新建") || lower.contains("创建")) {
                                log.info("[IntentClassificationStep] Level1校验: query含表单信号'{}' + 新建意图，排除ToolBar注入", signal);
                                return null; // 让意图分类器自行决定
                            }
                        }
                    }
                }
            }
        }

        for (java.util.Map.Entry<String, String> entry : config.getComponentInjectionMapping().entrySet()) {
            if (lower.contains(entry.getKey().toLowerCase())) {
                return entry.getValue();
            }
        }

        // ★ 核心视图组件关键词匹配 — 通过keywordTypeMap推断Block/Gallery/ECharts/NavTree/Panel/Div/Tree/Layout
        // 用于在当前页面注入核心视图组件（如"增加一个区块"→Block, "增加一个画廊"→Gallery）
        String bestKeyword = null;
        String bestType = null;
        for (java.util.Map.Entry<String, String> entry : config.getKeywordTypeMap().entrySet()) {
            String keyword = entry.getKey().toLowerCase();
            if (lower.contains(keyword)) {
                // 优先匹配更长的关键词（如"数据块"优先于"块"）
                if (bestKeyword == null || keyword.length() > bestKeyword.length()) {
                    bestKeyword = keyword;
                    bestType = entry.getValue();
                }
            }
        }
        if (bestType != null) {
            log.info("[IntentClassificationStep] inferComponentTypeForInjection: keywordTypeMap匹配 keyword='{}' → type={}, query='{}'",
                    bestKeyword, bestType, query);
            return bestType;
        }
        return null;
    }

    public boolean detectAmbiguousLevelSignal(String query) {
        if (query == null || query.isEmpty()) return false;
        String lower = query.toLowerCase();

        @SuppressWarnings("unchecked")
        java.util.List<String> strongActionsList = (java.util.List<String>) config.getAmbiguousLevelDetection().get("strongActions");
        @SuppressWarnings("unchecked")
        java.util.List<String> strongTargetsList = (java.util.List<String>) config.getAmbiguousLevelDetection().get("strongTargets");
        @SuppressWarnings("unchecked")
        java.util.List<String> crudSignalsList = (java.util.List<String>) config.getAmbiguousLevelDetection().get("crudSignals");
        @SuppressWarnings("unchecked")
        java.util.List<String> inclusionKeywordsList = (java.util.List<String>) config.getAmbiguousLevelDetection().get("inclusionKeywords");

        boolean hasStrongAction = false;
        if (strongActionsList != null) {
            for (String action : strongActionsList) {
                if (lower.contains(action)) { hasStrongAction = true; break; }
            }
        }
        boolean hasStrongTarget = false;
        if (strongTargetsList != null) {
            for (String target : strongTargetsList) {
                if (lower.contains(target)) { hasStrongTarget = true; break; }
            }
        }

        if (hasStrongAction && hasStrongTarget) return true;

        if (hasStrongAction && inclusionKeywordsList != null) {
            for (String incKeyword : inclusionKeywordsList) {
                if (lower.contains(incKeyword)) {
                    int commaCount = 0;
                    for (char c : lower.toCharArray()) {
                        if (c == ',' || c == '，' || c == '、' || c == '；') commaCount++;
                    }
                    if (commaCount >= 2) return true;
                    break;
                }
            }
        }

        if (crudSignalsList != null) {
            for (String signal : crudSignalsList) {
                if (lower.contains(signal)) return true;
            }
        }

        return false;
    }

    public boolean detectBpmIntent(String query) {
        if (query == null || query.isEmpty()) return false;
        String lower = query.toLowerCase();
        for (String keyword : config.getBpmKeywords()) {
            if (lower.contains(keyword.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    // ========== 数据飞轮：RAG增强意图识别 ==========

    public boolean queryIntentKnowledgeBase(String query, PipelineResult result, String workMode) {
        if (query == null || query.trim().isEmpty()) return false;

        try {
            net.ooder.scene.skill.knowledge.KnowledgeBaseService kbService = getKnowledgeBaseService();
            if (kbService == null) {
                log.debug("[IntentClassificationStep] KnowledgeBaseService不可用，跳过RAG查询");
                return false;
            }

            int queryTimeoutSeconds = config.getRagConfigInt("queryTimeoutSeconds", 3);
            String intentKbId = config.getRagConfigString("intentKbId", "nlp-intent-kb");
            double confidenceThreshold = config.getRagConfigDouble("confidenceThreshold", 0.75);
            int topK = config.getRagConfigInt("topK", 3);

            java.util.concurrent.Future<Boolean> future = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    if (!kbService.exists(intentKbId)) {
                        return false;
                    }

                    net.ooder.scene.skill.knowledge.KnowledgeSearchRequest searchReq =
                        new net.ooder.scene.skill.knowledge.KnowledgeSearchRequest();
                    searchReq.setQuery(query);
                    searchReq.setTopK(topK);
                    searchReq.setThreshold((float) confidenceThreshold);

                    java.util.List<net.ooder.scene.skill.knowledge.KnowledgeSearchResult> searchResults =
                        kbService.search(intentKbId, searchReq);

                    if (searchResults == null || searchResults.isEmpty()) {
                        log.debug("[IntentClassificationStep] RAG未命中: query='{}'", query);
                        return false;
                    }

                    net.ooder.scene.skill.knowledge.KnowledgeSearchResult bestMatch = searchResults.get(0);
                    double score = bestMatch.getScore();

                    if (score < confidenceThreshold) {
                        log.debug("[IntentClassificationStep] RAG置信度不足: score={}, threshold={}", score, confidenceThreshold);
                        return false;
                    }

                    String content = bestMatch.getContent();
                    if (content == null || content.isEmpty()) {
                        return false;
                    }

                    java.util.Map<String, String> extractedFields = parseIntentCaseDocument(content);
                    if (extractedFields.isEmpty()) {
                        return false;
                    }

                    String intent = extractedFields.get("意图");
                    String componentType = extractedFields.get("组件类型");
                    String buildLevel = extractedFields.get("构建级别");
                    String inCurrentPageStr = extractedFields.get("inCurrentPage");
                    String isBpmIntentStr = extractedFields.get("isBpmIntent");

                    IntentResult intentResult = result.getIntentResult();

                    if (intent != null) {
                        result.setIntent(intent);
                        result.setConfidence(score);
                        dispatchIntentToScene(intent, result, query, workMode, null);
                    }
                    if (componentType != null) {
                        result.setComponentType(componentType);
                    }

                    if (buildLevel != null) {
                        // buildLevel存储在context中
                    }

                    if ("true".equalsIgnoreCase(inCurrentPageStr)) {
                        intentResult.setInCurrentPage(true);
                        intentResult.setSkipModuleRouting(true);
                        intentResult.setShouldDecompose(false);
                    }

                    if ("true".equalsIgnoreCase(isBpmIntentStr)) {
                        intentResult.setBpmIntent(true);
                        intentResult.setTargetScene("bpm");
                        intentResult.setSkipModuleRouting(true);
                        intentResult.setShouldDecompose(false);
                    }

                    intentResult.setRagHit(true);
                    intentResult.setRagScore(score);
                    intentResult.setRagSourceDocId(bestMatch.getDocId());

                    log.info("[IntentClassificationStep] RAG命中: query='{}', score={}, intent={}, componentType={}, buildLevel={}, inCurrentPage={}, isBpmIntent={}",
                        query, score, intent, componentType, buildLevel, inCurrentPageStr, isBpmIntentStr);

                    return true;
                } catch (Exception e) {
                    log.warn("[IntentClassificationStep] RAG查询内部异常(非致命): {}", e.getMessage());
                    return false;
                }
            });

            try {
                return future.get(queryTimeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                log.warn("[IntentClassificationStep] RAG查询超时({}s)，跳过", queryTimeoutSeconds);
                future.cancel(true);
                return false;
            } catch (java.util.concurrent.ExecutionException e) {
                log.warn("[IntentClassificationStep] RAG查询执行异常(非致命): {}", e.getCause() != null ? e.getCause().getMessage() : e.getMessage());
                return false;
            }

        } catch (Exception e) {
            log.warn("[IntentClassificationStep] RAG查询失败(非致命): {}", e.getMessage());
            return false;
        }
    }

    private java.util.Map<String, String> parseIntentCaseDocument(String content) {
        java.util.Map<String, String> fields = new java.util.HashMap<>();
        if (content == null) return fields;

        String[] lines = content.split("\n");
        for (String line : lines) {
            line = line.trim();
            if (line.startsWith("|") && line.endsWith("|")) {
                String[] parts = line.split("\\|");
                if (parts.length >= 4) {
                    String key = parts[1].trim();
                    String value = parts[2].trim();
                    if (!"字段".equals(key) && !key.startsWith("---") && !"N/A".equals(value)) {
                        fields.put(key, value);
                    }
                }
            }
        }
        return fields;
    }

    private net.ooder.scene.skill.knowledge.KnowledgeBaseService getKnowledgeBaseService() {
        try {
            net.ooder.scene.core.secure.SceneEngineHolder holder =
                net.ooder.scene.core.secure.SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                return holder.getSceneEngine().getService(
                    net.ooder.scene.skill.knowledge.KnowledgeBaseService.class);
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] 获取KnowledgeBaseService(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            java.util.List<net.ooder.scene.skill.knowledge.KnowledgeBaseService> services =
                ExtensionPointRegistry.getInstance()
                    .getExtensions(net.ooder.scene.skill.knowledge.KnowledgeBaseService.class);
            if (services != null && !services.isEmpty()) {
                return services.get(0);
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] 获取KnowledgeBaseService(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    public String inferFallbackIntent(String query) {
        if (query == null || query.isEmpty()) return null;

        // ★ 疑问/投诉句式不应降级到创建意图（从知识库加载模式）
        if (isQuestionOrComplaint(query)) {
            log.info("[IntentClassificationStep] inferFallbackIntent: 检测到疑问/投诉句式，跳过降级匹配: query='{}'", query);
            return null;
        }

        // ★ 基于知识库规则的降级匹配 + HanLP分词级匹配（替代子串匹配）
        NlpTokenizer tokenizer = NlpTokenizer.getInstance();
        for (IntentKnowledgeConfig.FallbackIntentRule rule : config.getFallbackIntentRules()) {
            for (String keyword : rule.getKeywords()) {
                if (tokenizer.containsToken(query, keyword)) {
                    log.info("[IntentClassificationStep] inferFallbackIntent: 规则命中 keyword='{}' → intent={}, priority={}",
                            keyword, rule.getIntent(), rule.getPriority());
                    return rule.getIntent();
                }
            }
        }
        return null;
    }

    /**
     * ★ 疑问/投诉/否定句式检测
     * 当用户输入包含疑问词或否定+动作的组合时，判定为非指令性输入，
     * 应走LLM分析而非本地关键词降级路由。
     *
     * <p>匹配模式：</p>
     * <ul>
     *   <li>疑问词: 为什么/怎么/为啥/难道/是不是</li>
     *   <li>否定+动作: 没有在/没有加/没加上/没有添加/不见了</li>
     *   <li>转折/对比: 而不是/却/反而</li>
     *   <li>检查/排查: 检查/排查</li>
     * </ul>
     */

    /** 检查query中是否包含集合中任一关键词 */
    private static boolean containsAny(String lower, Collection<String> keywords) {
        if (lower == null || keywords == null) return false;
        for (String keyword : keywords) {
            if (lower.contains(keyword.toLowerCase())) return true;
        }
        return false;
    }

    /** 动态构建"介词+动作词"正则匹配 — 替代硬编码的9个正则表达式 */
    private static boolean matchesScopedMutation(String lower, Set<String> prepositions, Set<String> actions) {
        if (lower == null || prepositions == null || actions == null
            || prepositions.isEmpty() || actions.isEmpty()) return false;
        // 构建 ".*[为给在对帮].*添加.*" 模式的正则
        StringBuilder charClass = new StringBuilder("[");
        for (String prep : prepositions) {
            charClass.append(java.util.regex.Matcher.quoteReplacement(prep));
        }
        charClass.append("]");
        for (String action : actions) {
            String pattern = ".*" + charClass + ".*" + java.util.regex.Pattern.quote(action) + ".*";
            if (lower.matches(pattern)) return true;
        }
        return false;
    }

    public boolean isQuestionOrComplaint(String query) {
        if (query == null || query.isEmpty()) return false;
        String lower = query.toLowerCase();
        NlpTokenizer tokenizer = NlpTokenizer.getInstance();

        // ★ 模式1: 疑问词 → 直接判定（从知识库加载 + 分词级匹配）
        for (String word : config.getQuestionWords()) {
            if (tokenizer.containsToken(query, word)) return true;
        }

        // ★ 模式2: 否定+动作组合（从知识库加载 + 分词级匹配）
        for (String pattern : config.getNegationActionPatterns()) {
            if (tokenizer.containsToken(query, pattern)) return true;
        }

        // ★ 模式3: 转折/对比（从知识库加载 + 分词级匹配）
        for (String pattern : config.getContrastPatterns()) {
            if (tokenizer.containsToken(query, pattern)) return true;
        }

        // ★ 模式4: 检查/排查类（从知识库加载关键词）
        for (String checkKw : config.getCheckKeywords()) {
            if (lower.startsWith(checkKw)) return true;
            if (tokenizer.containsToken(query, checkKw)
                && (tokenizer.containsToken(query, "为什么") || tokenizer.containsToken(query, "没有") || tokenizer.containsToken(query, "怎么"))) {
                return true;
            }
        }

        return false;
    }

    /**
     * T6: SPI意图集成 - 通过IntentIntegrationProvider扩展点集成外部意图
     */
    public void tryLlmIntentIntegration(String query, PipelineResult result) {
        try {
            java.util.List<IntentIntegrationProvider> providers =
                ExtensionPointRegistry.getInstance().getExtensions(IntentIntegrationProvider.class);
            if (providers == null || providers.isEmpty()) {
                log.debug("[IntentClassificationStep] 无IntentIntegrationProvider实现，跳过SPI意图集成");
                return;
            }

            // 选择优先级最高的provider
            IntentIntegrationProvider bestProvider = providers.get(0);
            for (IntentIntegrationProvider p : providers) {
                if (p.priority() > bestProvider.priority()) {
                    bestProvider = p;
                }
            }

            String legacyIntent = result.getIntent();
            java.util.Map<String, Object> contextMetadata = new java.util.HashMap<>();
            if (result.getEntities() != null) {
                contextMetadata.put("entities", result.getEntities());
            }

            Map<String, Object> integrationResult = bestProvider.integrate(query, legacyIntent, contextMetadata);
            if (integrationResult != null) {
                Object primaryIntent = integrationResult.get("primaryIntent");
                if (primaryIntent != null && !primaryIntent.toString().isEmpty()) {
                    result.setIntent(primaryIntent.toString());
                    Object confidence = integrationResult.get("confidence");
                    if (confidence instanceof Number) {
                        result.setConfidence(((Number) confidence).doubleValue());
                    }
                    log.info("[IntentClassificationStep] SPI意图集成: primaryIntent={}, confidence={}",
                        primaryIntent, confidence);
                }
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] SPI意图集成失败(非致命): {}", e.getMessage());
        }
    }

    // ========== 动态知识装载 + 综合评分 + LLM兜底 ==========

    /**
     * 动态知识装载 - 从当前页面ClsEntityResult和对话历史提取上下文知识
     *
     * <p>复用已有组件：</p>
     * <ul>
     *   <li>PageEnvironmentManager → 当前活跃页面信息</li>
     *   <li>ProjectCacheManager → .cls模块缓存</li>
     *   <li>ClsEntityExtractor → 从cls JSON提取完整元数据</li>
     *   <li>ProcessKnowledgeVfsService → 流程内知识VFS读写</li>
     * </ul>
     *
     * <p>知识持久化到 processInst/{instanceId}/.nlp-cache/page-{className}.json</p>
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> loadDynamicKnowledge(PipelineContext context) {
        Map<String, Object> knowledge = new java.util.LinkedHashMap<>();

        try {
            // 1. 从PipelineContext获取当前页面信息
            String pageId = context.getEnvironment() != null ? context.getEnvironment().getPageId() : null;
            if (pageId == null || pageId.isEmpty()) {
                log.debug("[IntentClassificationStep] 无pageId，跳过动态知识装载");
                return null;
            }

            // 2. 尝试从ProcessKnowledgeVfsService读取已缓存的知识
            ProcessKnowledgeVfsService kvs = getKnowledgeVfsService();
            if (kvs != null) {
                String processInstanceId = (String) context.getExtensions().get("processInstanceId");
                if (processInstanceId != null) {
                    // 尝试读取页面级知识
                    String className = (String) context.getExtensions().get("currentClassName");
                    if (className != null) {
                        Map<String, Object> cachedPageKnowledge = kvs.readKnowledgeFile(
                            getProcessInstance(processInstanceId), "page", className);
                        if (cachedPageKnowledge != null && !cachedPageKnowledge.isEmpty()) {
                            log.debug("[IntentClassificationStep] 从VFS缓存读取页面知识: className={}", className);
                            return cachedPageKnowledge;
                        }
                    }
                }
            }

            // 3. 从ClsEntityExtractor提取当前页面元数据（延迟降级）
            Map<String, Object> pageContext = (Map<String, Object>) context.getExtensions().get("pageContext");
            if (pageContext != null) {
                // 从pageContext中提取关键信息
                extractPageKnowledge(pageContext, knowledge);
            }

            // 4. 从previousResult提取当前模块信息
            Map<String, Object> prevResult = context.getPreviousResult();
            if (prevResult != null) {
                Object moduleName = prevResult.get("moduleName");
                if (moduleName != null) {
                    knowledge.put("currentModuleName", moduleName.toString());
                }
                Object componentType = prevResult.get("componentType");
                if (componentType != null) {
                    knowledge.put("componentType", componentType.toString());
                }
            }

            // 5. 对话历史上下文
            int turnCount = context.getConversation() != null ? context.getConversation().getTurnCount() : 0;
            knowledge.put("turnCount", turnCount);

            // 6. 持久化到VFS
            if (!knowledge.isEmpty() && kvs != null) {
                String processInstanceId = (String) context.getExtensions().get("processInstanceId");
                String className = (String) context.getExtensions().get("currentClassName");
                if (processInstanceId != null && className != null) {
                    kvs.savePageKnowledge(getProcessInstance(processInstanceId), className, knowledge);
                }
            }

        } catch (Exception e) {
            log.debug("[IntentClassificationStep] 动态知识装载失败(非致命): {}", e.getMessage());
        }

        return knowledge.isEmpty() ? null : knowledge;
    }

    /**
     * 从pageContext中提取关键页面知识
     */
    private void extractPageKnowledge(Map<String, Object> pageContext, Map<String, Object> knowledge) {
        if (pageContext.containsKey("moduleViewType")) {
            knowledge.put("moduleViewType", pageContext.get("moduleViewType"));
        }
        if (pageContext.containsKey("caption")) {
            knowledge.put("caption", pageContext.get("caption"));
        }
        if (pageContext.containsKey("hasToolBar")) {
            knowledge.put("hasToolBar", pageContext.get("hasToolBar"));
        }
        if (pageContext.containsKey("fields")) {
            Object fields = pageContext.get("fields");
            if (fields instanceof java.util.List) {
                knowledge.put("fieldCount", ((java.util.List<?>) fields).size());
                knowledge.put("fieldNames", fields);
            }
        }
        if (pageContext.containsKey("componentTypes")) {
            knowledge.put("existingComponents", pageContext.get("componentTypes"));
        }
        if (pageContext.containsKey("crudOperations")) {
            knowledge.put("crudOperations", pageContext.get("crudOperations"));
        }
    }

    /**
     * 综合评分：5层知识库融合评分 + 置信度判定
     *
     * <p>评分公式：FinalScore = w0×Level0 + w1×Level1 + w2×Level2</p>
     * <ul>
     *   <li>Level 0 (INTENT静态): 权重0.35 — 来自SimpleIntentClassifier</li>
     *   <li>Level 1 (ENTITY动态): 权重0.30 — 来自ClsEntityResult当前页面</li>
     *   <li>Level 2 (对话历史): 权重0.10 — 来自多轮对话上下文</li>
     * </ul>
     *
     * <p>置信度判定：</p>
     * <ul>
     *   <li>HIGH(≥0.75): 直接采用</li>
     *   <li>MEDIUM(0.50-0.75) + 差距<0.15: 触发LLM裁决</li>
     *   <li>LOW(<0.50): 必须LLM兜底</li>
     * </ul>
     */
    public double scoreWithDynamicKnowledge(String intent, double staticScore,
                                             PipelineContext context, PipelineResult result) {
        double level1Adjust = 0.0;
        double level2Adjust = 0.0;
        String query = context.getQuery();

        // Level 1: 当前页面上下文评分
        @SuppressWarnings("unchecked")
        Map<String, Object> cpk = (Map<String, Object>) context.getExtensions().get("_currentPageKnowledge");
        if (cpk != null && !cpk.isEmpty()) {
            String moduleViewType = (String) cpk.get("moduleViewType");
            Boolean hasToolBar = (Boolean) cpk.get("hasToolBar");
            String lower = query != null ? query.toLowerCase() : "";

            // R1: 当前页面已是表单，"新建XX单"不可能是ToolBar注入
            if (("FORMCONFIG".equals(moduleViewType) || "BLOCK".equals(moduleViewType))
                && "CREATE_TOOLBAR".equals(intent)) {
                level1Adjust -= 0.5;
            }

            // R2: 当前页面已有ToolBar，不再建议创建
            if (Boolean.TRUE.equals(hasToolBar) && "CREATE_TOOLBAR".equals(intent)) {
                level1Adjust -= 0.8;
            }

            // R3: 当前页面是Grid且无ToolBar，CREATE_TOOLBAR合理
            if (("GRIDCONFIG".equals(moduleViewType) || "TREEGRIDCONFIG".equals(moduleViewType))
                && !Boolean.TRUE.equals(hasToolBar) && "CREATE_TOOLBAR".equals(intent)) {
                level1Adjust += 0.3;
            }

            // R4: query含"单/表/申请"且意图是CREATE_FORM → 强化
            if ((lower.contains("单") || lower.contains("表") || lower.contains("申请")
                 || lower.contains("录入") || lower.contains("填报"))
                && "CREATE_FORM".equals(intent)) {
                level1Adjust += 0.4;
            }

            // R5: query含"单/表/申请"且意图是CREATE_TOOLBAR → 强抑制
            if ((lower.contains("单") || lower.contains("表") || lower.contains("申请")
                 || lower.contains("录入") || lower.contains("填报"))
                && "CREATE_TOOLBAR".equals(intent)) {
                level1Adjust -= 0.6;
            }

            // R6: caption含"申请/审批/工单" → 强化CREATE_FORM，抑制CREATE_TOOLBAR
            String caption = (String) cpk.get("caption");
            if (caption != null) {
                if ((caption.contains("申请") || caption.contains("审批") || caption.contains("工单"))) {
                    if ("CREATE_FORM".equals(intent)) level1Adjust += 0.3;
                    if ("CREATE_TOOLBAR".equals(intent)) level1Adjust -= 0.4;
                }
            }
        }

        // Level 2: 对话历史上下文评分
        int turnCount = context.getConversation() != null ? context.getConversation().getTurnCount() : 0;
        if (turnCount == 0 && intent.startsWith("CREATE_")) {
            level2Adjust += 0.2; // 首轮对话倾向创建新页面
        }
        if (turnCount > 0 && "INJECT_COMPONENT".equals(intent)) {
            level2Adjust += 0.15; // 多轮对话倾向注入组件
        }

        // 融合
        double w0 = 0.35, w1 = 0.30, w2 = 0.10;
        double fusedScore = w0 * staticScore + w1 * level1Adjust + w2 * level2Adjust;
        fusedScore = Math.max(0.0, Math.min(1.0, fusedScore)); // clamp to [0,1]

        if (level1Adjust != 0 || level2Adjust != 0) {
            log.info("[IntentClassificationStep] 动态评分调整: intent={}, staticScore={}, level1={}, level2={}, fusedScore={}",
                intent, String.format("%.2f", staticScore),
                String.format("%.2f", level1Adjust), String.format("%.2f", level2Adjust),
                String.format("%.2f", fusedScore));
        }

        return fusedScore;
    }

    /**
     * LLM兜底决策 - 当综合评分不满足阈值时触发
     */
    public boolean shouldTriggerLlmFallback(double confidence, String intent,
                                             java.util.List<Map.Entry<String, Double>> topIntents) {
        if (confidence >= 0.75) return false; // HIGH: 直接采用
        if (confidence < 0.50) return true;   // LOW: 必须LLM

        // MEDIUM: 检查Top-1与Top-2差距
        if (topIntents != null && topIntents.size() >= 2) {
            double top2Score = topIntents.get(1).getValue();
            double gap = confidence - top2Score;
            if (gap < 0.15) return true; // 差距不足，需LLM裁决
        }

        return false;
    }

    /**
     * 延迟获取ProcessKnowledgeVfsService
     */
    private ProcessKnowledgeVfsService getKnowledgeVfsService() {
        if (knowledgeVfsService == null) {
            try {
                java.util.List<ProcessKnowledgeVfsService> list = ExtensionPointRegistry.getInstance()
                    .getExtensions(ProcessKnowledgeVfsService.class);
                if (list != null && !list.isEmpty()) {
                    knowledgeVfsService = list.get(0);
                }
            } catch (Exception e) {
                log.debug("[IntentClassificationStep] ProcessKnowledgeVfsService不可用: {}", e.getMessage());
            }
        }
        return knowledgeVfsService;
    }

    /**
     * 延迟获取ProcessContextPromptBuilder
     */
    private ProcessContextPromptBuilder getContextPromptBuilder() {
        if (contextPromptBuilder == null) {
            try {
                java.util.List<ProcessContextPromptBuilder> list = ExtensionPointRegistry.getInstance()
                    .getExtensions(ProcessContextPromptBuilder.class);
                if (list != null && !list.isEmpty()) {
                    contextPromptBuilder = list.get(0);
                }
            } catch (Exception e) {
                log.debug("[IntentClassificationStep] ProcessContextPromptBuilder不可用: {}", e.getMessage());
            }
        }
        return contextPromptBuilder;
    }

    /**
     * 延迟获取VFSPathResolver
     */
    private VFSPathResolver getVfsPathResolver() {
        if (vfsPathResolver == null) {
            try {
                java.util.List<VFSPathResolver> list = ExtensionPointRegistry.getInstance()
                    .getExtensions(VFSPathResolver.class);
                if (list != null && !list.isEmpty()) {
                    vfsPathResolver = list.get(0);
                }
            } catch (Exception e) {
                log.debug("[IntentClassificationStep] VFSPathResolver不可用: {}", e.getMessage());
            }
        }
        return vfsPathResolver;
    }

    /**
     * 获取ProcessInstance（从SkillFlowEngine）
     */
    private net.ooder.scene.flow.instance.ProcessInstance getProcessInstance(String instanceId) {
        try {
            java.util.List<net.ooder.scene.flow.SkillFlowEngine> list = ExtensionPointRegistry.getInstance()
                .getExtensions(net.ooder.scene.flow.SkillFlowEngine.class);
            if (list != null && !list.isEmpty()) {
                return list.get(0).getProcessInstance(instanceId);
            }
        } catch (Exception e) {
            log.debug("[IntentClassificationStep] SkillFlowEngine不可用: {}", e.getMessage());
        }
        return null;
    }
}
