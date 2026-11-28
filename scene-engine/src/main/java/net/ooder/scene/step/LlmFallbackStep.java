package net.ooder.scene.step;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.scene.core.secure.SceneEngineHolder;
import net.ooder.scene.WorkMode;
import net.ooder.scene.knowledge.IntentKnowledgeConfig;
import net.ooder.scene.knowledge.LlmPromptKnowledgeConfig;
import net.ooder.scene.NlpTextPatterns;
import net.ooder.scene.skill.llm.LlmProvider;
import net.ooder.scene.skill.llm.StreamHandler;
import net.ooder.scene.bridge.LlmConfigBridge;
import net.ooder.scene.workflow.NlpStepWorkflow;
import net.ooder.scene.workflow.ActionNode;
import net.ooder.scene.workflow.DecisionGateway;
import net.ooder.scene.workflow.NodeResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import net.ooder.sdk.llm.tool.impl.ExtensionPointRegistry;

/**
 * LLM兜底步骤 - NlpStepWorkflow DAG模式
 *
 * <p>DAG结构：</p>
 * <pre>
 * G1:isFallbackNeeded → (N→skip)
 *   → (Y) T1:ResolveLlmConfig
 *   → T2:BuildFallbackPrompt (使用LlmPromptKnowledgeConfig替代硬编码)
 *   → T3:LlmStreamCall
 *   → T4:ApplyLlmResponse
 *   → T5:PersistFlywheel (数据飞轮)
 * </pre>
 */
public class LlmFallbackStep implements NlpPipelineStep {

    private static final Logger log = LoggerFactory.getLogger(LlmFallbackStep.class);
    private static final ObjectMapper mapper = new ObjectMapper();

    /** 步骤内部工作流DAG - 延迟初始化(DCL) */
    private volatile NlpStepWorkflow workflow;
    private final Object workflowLock = new Object();

    @Override
    public String getStepName() {
        return "llm_fallback";
    }

    @Override
    public int getOrder() {
        return 35;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // LLM兜底步骤：默认启用，可通过系统属性 nlp.fast=true 关闭
        return !Boolean.getBoolean("nlp.fast");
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
        return NlpStepWorkflow.builder("llm_fallback")

            // === G1: 是否需要LLM兜底判断 ===
            .addGateway("is_fallback_needed", new DecisionGateway() {
                @Override
                public String getNodeId() { return "is_fallback_needed"; }

                @Override
                public String[] getBranchNames() { return new String[]{"yes", "skip"}; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    boolean needsFallback = isFallbackNeeded(result);
                    boolean forceLlm = context.isForceLlmAnalysis();

                    String triggerReason = forceLlm ? "user_triggered" : "missing_info";
                    String intensifyLevel = context.getLlmIntensifyLevel();

                    // 将中间变量通过context.getExtensions()传递
                    context.getExtensions().put("_llmFallbackNeeded", needsFallback);
                    context.getExtensions().put("_llmForceOverwrite", forceLlm);
                    context.getExtensions().put("_llmTriggerReason", triggerReason);
                    context.getExtensions().put("_llmIntensifyLevel", intensifyLevel);

                    if (!needsFallback && !forceLlm) {
                        return NodeResult.branch("is_fallback_needed", "skip");
                    }

                    log.info("[LlmFallbackStep] 启动LLM分析: reason={}, intensifyLevel={}, moduleName={}, caption={}, componentType={}",
                        triggerReason, intensifyLevel,
                        result.getModuleName(), result.getCaption(), result.getComponentType());

                    return NodeResult.branch("is_fallback_needed", "yes");
                }
            })

            // === G1:yes → T1: 解析LLM配置 ===
            .addNode("is_fallback_needed:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "resolve_llm_config"; }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    LlmProvider provider = getLlmProvider();
                    if (provider == null) {
                        log.warn("[LlmFallbackStep] LlmProvider 不可用，跳过");
                        result.getQualityResult().setLlmFallbackSkipped(true);
                        result.getQualityResult().setLlmFallbackReason("provider_unavailable");
                        context.getExtensions().put("_llmProviderUnavailable", true);
                        return NodeResult.success("resolve_llm_config");
                    }
                    context.getExtensions().put("_llmProvider", provider);
                    return NodeResult.success("resolve_llm_config");
                }
            })

            // === T2: 构建Fallback提示词 (使用LlmPromptKnowledgeConfig替代硬编码) ===
            .addNode("is_fallback_needed:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "build_fallback_prompt"; }

                @Override
                public boolean isEnabled(PipelineContext context, PipelineResult result) {
                    // 如果provider不可用则跳过
                    return !Boolean.TRUE.equals(context.getExtensions().get("_llmProviderUnavailable"));
                }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String intensifyLevel = (String) context.getExtensions().get("_llmIntensifyLevel");
                    String triggerReason = (String) context.getExtensions().get("_llmTriggerReason");
                    String prompt = buildFallbackPrompt(context.getQuery(), result, context, intensifyLevel, triggerReason);
                    context.getExtensions().put("_llmFallbackPrompt", prompt);
                    return NodeResult.success("build_fallback_prompt");
                }
            })

            // === T3: LLM流式调用 ===
            .addNode("is_fallback_needed:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "llm_stream_call"; }

                @Override
                public boolean isEnabled(PipelineContext context, PipelineResult result) {
                    return !Boolean.TRUE.equals(context.getExtensions().get("_llmProviderUnavailable"));
                }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    LlmProvider provider = (LlmProvider) context.getExtensions().get("_llmProvider");
                    String prompt = (String) context.getExtensions().get("_llmFallbackPrompt");

                    String llmResponse;
                    try {
                        // 构建消息列表（LlmProvider.chatStream 需要 messages 格式）
                        List<Map<String, Object>> messages = new ArrayList<>();
                        Map<String, Object> userMsg = new HashMap<>();
                        userMsg.put("role", "user");
                        userMsg.put("content", prompt);
                        messages.add(userMsg);

                        Map<String, Object> options = new HashMap<>();
                        // ★ 通过 LlmConfigBridge 获取 QUALITY 阶段配置，替换硬编码 temperature
                        Map<String, Object> pipelineConfig = resolveLlmConfig(context, "QUALITY");
                        if (pipelineConfig != null && !pipelineConfig.isEmpty()) {
                            options.putAll(pipelineConfig);
                        } else {
                            options.put("temperature", 0.7);
                        }

                        StringBuilder fullContent = new StringBuilder();
                        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
                        final Throwable[] errorHolder = new Throwable[1];

                        provider.chatStream(null, messages, options, new StreamHandler() {
                            @Override
                            public void onContent(String content) {
                                if (fullContent.length() == 0 && content != null && !content.isEmpty()) {
                                    // ★ 首个 token 到达 → 标记"正在思考"
                                    log.info("[LlmFallbackStep] LLM 开始响应（流式首 token 到达）");
                                    context.putExtension("llmThinking", true);
                                    context.putExtension("llmThinkingTime", System.currentTimeMillis());
                                }
                                if (content != null) {
                                    fullContent.append(content);
                                }
                            }

                            @Override
                            public void onChunk(String chunk) {
                                if (chunk != null) {
                                    fullContent.append(chunk);
                                }
                            }

                            @Override
                            public void onComplete(Map<String, Object> metadata) {
                                latch.countDown();
                            }

                            @Override
                            public void onError(Throwable error) {
                                errorHolder[0] = error;
                                latch.countDown();
                            }
                        });

                        // ★ 等待流式完成，60 秒超时保护
                        boolean completed = latch.await(60, java.util.concurrent.TimeUnit.SECONDS);
                        if (!completed) {
                            log.warn("[LlmFallbackStep] LLM 流式调用超时(60s)，跳过兜底");
                            result.getQualityResult().setLlmFallbackSkipped(true);
                            result.getQualityResult().setLlmFallbackReason("stream_timeout_60s");
                            context.getExtensions().put("_llmStreamFailed", true);
                            return NodeResult.success("llm_stream_call");
                        }
                        if (errorHolder[0] != null) {
                            log.warn("[LlmFallbackStep] LLM 流式调用异常: {}", errorHolder[0].getMessage());
                            result.getQualityResult().setLlmFallbackSkipped(true);
                            result.getQualityResult().setLlmFallbackReason("stream_error");
                            context.getExtensions().put("_llmStreamFailed", true);
                            return NodeResult.success("llm_stream_call");
                        }

                        llmResponse = fullContent.toString().trim();
                    } catch (Exception e) {
                        log.warn("[LlmFallbackStep] LLM 流式调用失败: {}", e.getMessage());
                        result.getQualityResult().setLlmFallbackSkipped(true);
                        result.getQualityResult().setLlmFallbackReason("stream_exception");
                        context.getExtensions().put("_llmStreamFailed", true);
                        return NodeResult.success("llm_stream_call");
                    }

                    if (llmResponse == null || llmResponse.trim().isEmpty()) {
                        log.warn("[LlmFallbackStep] LLM 返回空响应");
                        result.getQualityResult().setLlmFallbackSkipped(true);
                        result.getQualityResult().setLlmFallbackReason("empty_response");
                        context.getExtensions().put("_llmStreamFailed", true);
                        return NodeResult.success("llm_stream_call");
                    }

                    context.getExtensions().put("_llmResponse", llmResponse);
                    return NodeResult.success("llm_stream_call");
                }
            })

            // === T4: 应用LLM响应结果 ===
            .addNode("is_fallback_needed:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "apply_llm_response"; }

                @Override
                public boolean isEnabled(PipelineContext context, PipelineResult result) {
                    return !Boolean.TRUE.equals(context.getExtensions().get("_llmProviderUnavailable"))
                        && !Boolean.TRUE.equals(context.getExtensions().get("_llmStreamFailed"));
                }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    String llmResponse = (String) context.getExtensions().get("_llmResponse");
                    boolean forceLlm = Boolean.TRUE.equals(context.getExtensions().get("_llmForceOverwrite"));
                    String triggerReason = (String) context.getExtensions().get("_llmTriggerReason");
                    String intensifyLevel = (String) context.getExtensions().get("_llmIntensifyLevel");

                    applyLlmResponse(result, llmResponse, forceLlm);
                    result.getQualityResult().setLlmFallbackApplied(true);
                    result.getQualityResult().setLlmFallbackReason(triggerReason);
                    result.getQualityResult().setLlmIntensifyLevel(intensifyLevel);
                    log.info("[LlmFallbackStep] LLM分析完成: moduleName={}, caption={}, componentType={}",
                        result.getModuleName(), result.getCaption(), result.getComponentType());

                    return NodeResult.success("apply_llm_response");
                }
            })

            // === T5: 数据飞轮 - 持久化到知识库 ===
            .addNode("is_fallback_needed:yes", new ActionNode() {
                @Override
                public String getNodeId() { return "persist_flywheel"; }

                @Override
                public boolean isEnabled(PipelineContext context, PipelineResult result) {
                    return !Boolean.TRUE.equals(context.getExtensions().get("_llmProviderUnavailable"))
                        && !Boolean.TRUE.equals(context.getExtensions().get("_llmStreamFailed"));
                }

                @Override
                public NodeResult execute(PipelineContext context, PipelineResult result) {
                    try {
                        java.util.concurrent.CompletableFuture.runAsync(() -> {
                            try {
                                persistFallbackToKnowledgeBase(context.getQuery(), result, context);
                            } catch (Exception e) {
                                log.debug("[LlmFallbackStep] 异步知识库写入失败(非致命): {}", e.getMessage());
                            }
                        }).get(5, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (java.util.concurrent.TimeoutException e) {
                        log.debug("[LlmFallbackStep] 知识库写入超时(5s)，跳过");
                    } catch (Exception e) {
                        log.debug("[LlmFallbackStep] 知识库写入异常(非致命): {}", e.getMessage());
                    }
                    return NodeResult.success("persist_flywheel");
                }
            })

            .build();
    }

    // ========== 辅助方法（保持原有实现） ==========

    public boolean isFallbackNeeded(PipelineResult result) {
        if (!result.isSuccess()) return true;
        if (result.getModuleName() == null || result.getModuleName().trim().isEmpty()) return true;
        if (result.getCaption() == null || result.getCaption().trim().isEmpty()) return true;
        if (result.getComponentType() == null || result.getComponentType().trim().isEmpty()) return true;
        if (result.getGenJson() == null || result.getGenJson().trim().isEmpty()) return true;
        if (result.getQualityResult().isNeedLlmFallback()) return true;
        // ★ 存疑补偿：IntentClassificationStep检测到模糊信号时触发LLM辅助判定
        if (result.getIntentResult().isNeedLlmCompensation()) return true;
        if (isUsingDefaultFields(result)) return true;
        if (isLowQualityResult(result)) return true;
        // ★ 新增：字段类型质量检查 — 如果所有字段都是Input（无DatePicker/ComboBox等），需要LLM增强
        if (isMissingFieldTypeInference(result)) return true;
        // ★ 新增：字段命名质量检查 — 如果字段名是field0/field1等自动生成标识符，需要LLM增强
        if (isUsingAutoGeneratedFieldNames(result)) return true;
        // ★ 新增：fieldEnglishNames缺失检查 — 如果没有英文字段名，需要LLM增强
        if (result.getEntityResult() != null
            && (result.getEntityResult().getFieldEnglishNames() == null || result.getEntityResult().getFieldEnglishNames().isEmpty())
            && result.getFields() != null && !result.getFields().isEmpty()) {
            log.info("[LlmFallbackStep] fieldEnglishNames缺失，需要LLM增强");
            return true;
        }
        return false;
    }

    /**
     * ★ 新增：检查是否缺少字段类型推断（所有字段都是Input）
     * 当表单字段包含日期/选择/状态/意见等语义，但类型全是Input时，需要LLM增强推断
     */
    private boolean isMissingFieldTypeInference(PipelineResult result) {
        if (result.getEntityResult() == null) return false;
        Map<String, String> fieldTypes = result.getEntityResult().getFieldTypes();
        List<String> fields = result.getFields();
        if (fields == null || fields.size() <= 2) return false; // 少量字段不需要LLM

        // 检查字段中是否包含明显的类型暗示关键词
        String[] datePickerHints = {"日期", "时间", "date", "time", "入职", "出生", "截止", "生效", "过期", "起止"};
        String[] comboBoxHints = {"状态", "类型", "级别", "类别", "部门", "职位", "角色", "分类", "优先级", "性别", "是否"};
        // ★ 新增 TextArea 关键词：意见/说明/内容/描述/备注等长文本字段应为TextArea而非Input
        String[] textAreaHints = {"意见", "说明", "内容", "描述", "备注", "详情", "简介", "概述", "总结", "comment", "description", "remark"};
        boolean hasDateField = false;
        boolean hasComboField = false;
        boolean hasTextAreaField = false;
        for (String field : fields) {
            String lower = field.toLowerCase();
            for (String hint : datePickerHints) { if (lower.contains(hint)) { hasDateField = true; break; } }
            for (String hint : comboBoxHints) { if (lower.contains(hint)) { hasComboField = true; break; } }
            for (String hint : textAreaHints) { if (lower.contains(hint)) { hasTextAreaField = true; break; } }
        }

        // 如果有类型暗示但fieldTypes全为空或全为INPUT，需要LLM增强
        if ((hasDateField || hasComboField || hasTextAreaField) &&
            (fieldTypes == null || fieldTypes.isEmpty() ||
             fieldTypes.values().stream().allMatch(t -> "INPUT".equalsIgnoreCase(t) || "Input".equals(t)))) {
            log.info("[LlmFallbackStep] 字段类型推断不足: hasDateField={}, hasComboField={}, hasTextAreaField={}, fieldTypes={}",
                hasDateField, hasComboField, hasTextAreaField, fieldTypes);
            return true;
        }
        return false;
    }

    /**
     * ★ 新增：检查是否使用了自动生成的字段名（field0/field1...）
     */
    private boolean isUsingAutoGeneratedFieldNames(PipelineResult result) {
        if (result.getEntityResult() == null) return false;
        List<String> fieldEnglishNames = result.getEntityResult().getFieldEnglishNames();
        if (fieldEnglishNames == null || fieldEnglishNames.isEmpty()) return true;
        // 检查是否有field0/field1等自动生成的标识符
        for (String name : fieldEnglishNames) {
            if (name != null && name.matches("field\\d+")) {
                log.info("[LlmFallbackStep] 检测到自动生成字段名: {}", name);
                return true;
            }
        }
        return false;
    }

    private static final java.util.List<String> DEFAULT_FIELD_SIGNATURE = java.util.Arrays.asList("ID", "名称", "编码", "状态");

    private boolean isUsingDefaultFields(PipelineResult result) {
        if (result.getDesignResult().isUsedDefaultFields()) return true;
        java.util.List<String> fields = result.getFields();
        if (fields != null && fields.size() == DEFAULT_FIELD_SIGNATURE.size()) {
            boolean allMatch = true;
            for (int i = 0; i < DEFAULT_FIELD_SIGNATURE.size(); i++) {
                if (!DEFAULT_FIELD_SIGNATURE.get(i).equals(fields.get(i))) {
                    allMatch = false;
                    break;
                }
            }
            if (allMatch) return true;
        }
        return false;
    }

    private boolean isLowQualityResult(PipelineResult result) {
        if (result.getModuleName() != null && result.getModuleName().matches("M[0-9a-fA-F]+")) return true;
        if (result.getCaption() != null && result.getCaption().length() <= 1) return true;
        java.util.List<String> fields = result.getFields();
        if (fields != null && fields.size() == 1 && fields.get(0).length() <= 1) return true;
        return false;
    }

    public String buildFallbackPrompt(String query, PipelineResult currentResult,
                                       PipelineContext context, String intensifyLevel, String triggerReason) {
        StringBuilder sb = new StringBuilder();

        // ★ 优先从 LlmPromptKnowledgeConfig 获取提示词，其次从 promptResolver 获取，降级使用硬编码
        String systemPrompt = null;
        String promptKey = "llmFallback_" + (intensifyLevel != null ? intensifyLevel : "default");

        // 第一优先：LlmPromptKnowledgeConfig
        String knowledgePrompt = LlmPromptKnowledgeConfig.getInstance().getPromptSystem(promptKey);
        if (knowledgePrompt != null && !knowledgePrompt.isEmpty()) {
            systemPrompt = knowledgePrompt;
        }

        // 第二优先：promptResolver（兼容旧接口）
        if ((systemPrompt == null || systemPrompt.isEmpty()) && promptResolver != null) {
            String resolved = promptResolver.resolve(promptKey);
            if (resolved != null && !resolved.isEmpty()) {
                systemPrompt = resolved;
            }
        }

        // 降级：硬编码
        if (systemPrompt == null || systemPrompt.isEmpty()) {
            if ("strict".equals(intensifyLevel)) {
                systemPrompt = "你是一个专业的UI系统架构师，需要进行严格的语义分析和精确的组件设计。\n请仔细分析用户的描述，确保每个细节都被准确理解和实现。";
            } else if ("enhanced".equals(intensifyLevel)) {
                systemPrompt = "你是一个UI组件生成助手，需要进行深入的语义分析。";
            } else {
                systemPrompt = "你是一个UI组件生成助手。根据用户的自然语言描述，提取以下信息并以JSON格式返回：";
            }
        }
        sb.append("重要：只返回纯JSON对象，不要使用markdown代码块包裹，不要添加任何额外说明文字。\n\n");
        sb.append(systemPrompt).append("\n\n");

        // Check if work mode
        String workMode = context.getWorkMode();
        if (WorkMode.is(workMode, WorkMode.BUSINESS)) {
            sb.setLength(0); // Clear Designer prompt
            // ★ 优先从 LlmPromptKnowledgeConfig 获取 work 模式提示词
            String knowledgeWorkPrompt = LlmPromptKnowledgeConfig.getInstance().getPromptSystem("llmFallback_work");
            if (knowledgeWorkPrompt != null && !knowledgeWorkPrompt.isEmpty()) {
                sb.append(knowledgeWorkPrompt);
            } else if (promptResolver != null) {
                // 兼容旧接口
                String workPrompt = promptResolver.resolve("llmFallback_work");
                if (workPrompt != null && !workPrompt.isEmpty()) {
                    sb.append(workPrompt);
                } else {
                    sb.append("你是OODER平台的技能编排助手，帮助用户完成技能安装、配置管理和场景编排。\n");
                    sb.append("请根据用户意图，生成对应的技能操作或配置变更方案。\n");
                    sb.append("输出格式：JSON\n");
                    sb.append("{\n");
                    sb.append("  \"action\": \"install_skill|uninstall_skill|start_skill|stop_skill|update_config|bind_knowledge\",\n");
                    sb.append("  \"targetId\": \"技能ID或配置键\",\n");
                    sb.append("  \"parameters\": { ... },\n");
                    sb.append("  \"reason\": \"操作原因\"\n");
                    sb.append("}\n");
                }
            } else {
                sb.append("你是OODER平台的技能编排助手，帮助用户完成技能安装、配置管理和场景编排。\n");
                sb.append("请根据用户意图，生成对应的技能操作或配置变更方案。\n");
                sb.append("输出格式：JSON\n");
                sb.append("{\n");
                sb.append("  \"action\": \"install_skill|uninstall_skill|start_skill|stop_skill|update_config|bind_knowledge\",\n");
                sb.append("  \"targetId\": \"技能ID或配置键\",\n");
                sb.append("  \"parameters\": { ... },\n");
                sb.append("  \"reason\": \"操作原因\"\n");
                sb.append("}\n");
            }
        }

        sb.append("用户描述: ").append(query).append("\n");

        String semanticCore = NlpTextPatterns.extractSemanticCore(query);
        if (semanticCore != null && !semanticCore.equals(query)) {
            sb.append("语义核心: ").append(semanticCore).append("\n");
        }

        if (currentResult.getIntent() != null) {
            sb.append("已识别的意图: ").append(currentResult.getIntent()).append("\n");
        }
        if (currentResult.getComponentType() != null) {
            sb.append("已识别的组件类型: ").append(currentResult.getComponentType()).append("\n");
        }
        if (currentResult.getModuleName() != null) {
            sb.append("已识别的模块名称: ").append(currentResult.getModuleName()).append("\n");
        }
        if (currentResult.getCaption() != null) {
            sb.append("已识别的标题: ").append(currentResult.getCaption()).append("\n");
        }
        if (currentResult.getFields() != null && !currentResult.getFields().isEmpty()) {
            sb.append("已识别的字段: ").append(String.join(", ", currentResult.getFields())).append("\n");
        }

        String buildLevel = context.getBuildLevel();
        if (buildLevel != null) {
            sb.append("构建级别(BuildLevel): ").append(buildLevel).append("\n");

            // ★ 存疑补偿：当 needLlmCompensation=true 时，让LLM重点判定buildLevel
            if (currentResult.getIntentResult().isNeedLlmCompensation()) {
                sb.append("\n【存疑补偿判定】关键词匹配给出的buildLevel可能不准确，请根据用户语义重新判定：\n");
                sb.append("- 如果用户意图是'在当前页面添加组件'→ buildLevel=SIMPLE, inCurrentPage=true\n");
                sb.append("- 如果用户意图是'创建一个单页面'→ buildLevel=STANDARD\n");
                sb.append("- 如果用户意图是'构建完整程序/系统(含列表+表单+导航+CRUD)'→ buildLevel=FULL\n");
                sb.append("- 如果涉及角色/权限/多对多等DDD领域→ buildLevel=DDD\n");
                sb.append("请在JSON中明确输出buildLevel字段。\n\n");
            }

            if ("DDD".equalsIgnoreCase(buildLevel)) {
                sb.append("【DDD领域驱动模式】请特别注意：\n");
                sb.append("- 识别实体间的领域关联关系（一对多/多对一/多对多/自循环）\n");
                sb.append("- 在relationships字段中输出关联关系定义\n");
                sb.append("- 多对多关系需要中间关联表（如部门-角色、员工-角色）\n");
                sb.append("- 自循环关系需要parentId字段（如部门的父子关系）\n");
            }
        }

        List<String> prevFailures = currentResult.getQualityResult().getPreviousValidationFailures();
        if (prevFailures != null && !prevFailures.isEmpty()) {
            sb.append("\n===== 前次验证失败项（必须修复）=====\n");
            for (String f : prevFailures) {
                sb.append("  ❌ ").append(f).append("\n");
            }
            sb.append("\n请确保重新生成时修复以上所有失败项！\n");
        }
        List<String> prevSuggestions = currentResult.getQualityResult().getPreviousValidationSuggestions();
        if (prevSuggestions != null && !prevSuggestions.isEmpty()) {
            sb.append("\n===== 改进建议 =====\n");
            for (String s : prevSuggestions) {
                sb.append("  💡 ").append(s).append("\n");
            }
        }
        if (currentResult.getQualityResult().isValidationLoopActive()) {
            sb.append("\n===== 重要：验证循环模式 =====\n");
            sb.append("当前处于验证循环中，之前生成的模块未通过完整性检测。\n");
            sb.append("你必须生成一个完整、可用的模块，包含所有必要的组件、按钮和事件。\n");
            sb.append("特别注意：\n");
            String componentType = currentResult.getComponentType();
            if ("Form".equals(componentType)) {
                sb.append("  - 必须包含新增按钮和保存按钮\n");
                sb.append("  - 必须包含SAVE事件和FormCallBack\n");
                sb.append("  - 字段必须与用户需求一致，不能使用默认字段\n");
                sb.append("  - 必须包含ButtonLayout按钮容器\n");
            } else if ("TreeGrid".equals(componentType)) {
                sb.append("  - 必须包含新增、编辑、删除操作按钮\n");
                sb.append("  - 必须包含RELOAD事件和GridCallBack\n");
                sb.append("  - 列定义必须与用户需求一致\n");
            }
            sb.append("  - 必须包含PAGECTX隐藏上下文组件\n");
            sb.append("  - 不应有乱码、空caption、哈希类名\n\n");
        }

        // ★ Level 1 当前页面注入：四分离引导
        if (currentResult.getIntentResult().isInCurrentPage()) {
            sb.append("\n===== Level 1 当前页面注入：四分离合规要求 =====\n");
            sb.append("用户意图是在【当前已打开的页面】上添加或修改组件，而非创建新模块。\n");
            sb.append("必须按四分离（Properties/Styles/Events/Behaviors）维度精确响应：\n\n");
            sb.append("【Properties维度 - 组件类型推断】\n");
            sb.append("- 分页栏/翻页 → PageBar (dock=bottom)\n");
            sb.append("- 搜索框/搜索栏 → Form (dock=top, caption=搜索)\n");
            sb.append("- 工具栏/操作栏 → ToolBar (dock=top)\n");
            sb.append("- 状态栏 → StatusBar (dock=bottom)\n");
            sb.append("- 日期选择器 → COMBOINPUT (dock=fill, comboInputType=date)\n");
            sb.append("- 下拉选择框 → ComboInput (dock=fill)\n");
            sb.append("- 文件上传 → FileUpload (dock=fill)\n\n");
            sb.append("【Styles维度 - 样式修改】\n");
            sb.append("- 识别'设置高度为Xem' → styleJson.height = 'Xem'\n");
            sb.append("- 识别'圆角边框' → styleJson.borderRadius = '4px'\n");
            sb.append("- 识别'背景色为浅灰' → styleJson.backgroundColor = '#f5f5f5'\n");
            sb.append("- styleJson必须作为字符串字段输出\n\n");
            sb.append("【Events维度 - 事件修改】\n");
            sb.append("- 识别'翻页事件' → events: [{name:onPageChange, type:pageChange}]\n");
            sb.append("- 识别'回车搜索事件' → events: [{name:onEnterSearch, type:keyPress}]\n");
            sb.append("- 识别'添加X事件' → events: [{name:onX, type:custom}]\n\n");
            sb.append("【Behaviors维度 - 行为修改】\n");
            sb.append("- 识别'关联数据加载' → behaviors: [{name:loadData, type:dataLoad, action:reload}]\n");
            sb.append("- 识别'触发查询' → behaviors: [{name:triggerQuery, type:query, action:search}]\n");
            sb.append("- 识别'关联X/触发X/绑定X' → behaviors: [{name:customBehavior, type:custom}]\n\n");
            sb.append("请在JSON中明确输出 inCurrentPage=true, skipModuleRouting=true, refreshStrategy=reloadPage\n\n");
        }

        List<Object> history = context.getConversationHistory();
        if (history != null && !history.isEmpty()) {
            sb.append("\n对话历史:\n");
            int start = Math.max(0, history.size() - 6);
            for (int i = start; i < history.size(); i++) {
                Object msgObj = history.get(i);
                if (msgObj instanceof Map) {
                    Map<?, ?> msg = (Map<?, ?>) msgObj;
                    Object roleObj = msg.get("role");
                    String role = roleObj != null ? roleObj.toString() : "user";
                    Object contentObj = msg.get("content");
                    String content = contentObj != null ? contentObj.toString() : "";
                    sb.append("  [").append(role).append("] ").append(content).append("\n");
                }
            }
        }

        Map<String, Object> prevResult = context.getPreviousResult();
        if (prevResult != null && !prevResult.isEmpty()) {
            sb.append("\n前一轮分析结果:\n");
            if (prevResult.containsKey("componentType")) {
                sb.append("  组件类型: ").append(prevResult.get("componentType")).append("\n");
            }
            if (prevResult.containsKey("moduleName")) {
                sb.append("  模块名: ").append(prevResult.get("moduleName")).append("\n");
            }
            if (prevResult.containsKey("caption")) {
                sb.append("  标题: ").append(prevResult.get("caption")).append("\n");
            }
        }

        sb.append("请返回一个JSON对象，包含以下字段：\n");
        sb.append("{\n");
        sb.append("  \"moduleName\": \"模块名称（英文驼峰命名，如LeaveRequest）\",\n");
        sb.append("  \"moduleEnglishName\": \"模块英文名（PascalCase，如EmployeeManagement）\",\n");
        sb.append("  \"caption\": \"显示标题（中文，如请假单）\",\n");
        // ★★★ P0/audit(2026-08-14): 强制要求 className — 产出物唯一路径的根因保障
        //   背景: className 决定 .cls 产出物唯一落盘路径(view.{ModuleName} → view/Module.cls),
        //   缺失会导致产出物路径无法规划, 降级为固定文件名 genJson.cls 造成虚假交付物。
        sb.append("  \"className\": \"必须! 类路径(view.前缀+英文驼峰, 如view.LeaveRequest), 与moduleName对应. 产出物落盘唯一路径的依据, 禁止缺失或使用占位名\",\n");
        sb.append("  \"componentType\": \"组件类型（Form/TreeGrid/Tree/ECharts/Gallery/NavTree/Layout/SVGPaper）\",\n");
        sb.append("  \"fields\": [\"字段1\", \"字段2\", ...],\n");
        sb.append("  \"fieldEnglishNames\": [\"与fields按索引对应的英文名，如EmployeeName, HireDate, Department\"],\n");
        sb.append("  \"fieldTypes\": {\"字段1\":\"INPUT\", \"字段2\":\"DATEPICKER\", ...}  // 按字段名→组件类型的Map\n");
        sb.append("  \"apiBaseUrl\": \"/api/data/{ModuleEnglishName}\",\n");
        sb.append("  \"genJson\": \"生成的组件配置JSON字符串\",\n");
        sb.append("\n");
        sb.append("  // ===== CustomModuleMeta 模块元数据（主模块属性） =====\n");
        sb.append("  \"moduleViewType\": \"视图类型。根据componentType映射：Form→FORMCONFIG, TreeGrid/Grid/Tree→GRIDCONFIG, ECharts/FChart→ECHARTCONFIG, NavTree/Nav*→NAVTREECONFIG, Layout→LAYOUTCONFIG, SVGPaper→BLOCKCONFIG, Gallery→GALLERYCONFIG\",\n");
        sb.append("  \"panelType\": \"容器类型：block（默认通用）| dialog（弹窗/对话框）| panel（面板）| div（轻量容器）。检测要点：含'弹窗''对话框'→dialog；含'面板''侧边栏'→panel；含'占位''嵌入'→div；默认→block\",\n");
        sb.append("  \"borderType\": \"边框风格：none（无边框）| all（全边框）| bottom（仅下边框）| top（仅上边框）| left|right。检测要点：含'无边框'→none；含'分割线''下划线'→bottom；默认→none\",\n");
        sb.append("  \"imageClass\": \"模块图标的CSS类名（可选），如 ri-file-list-line、ri-table-line、ri-bar-chart-line。从用户描述中提取图标语义\",\n");
        sb.append("  \"dynLoad\": \"是否延迟加载：模块内容不立即显示时设为true（如弹窗、隐藏面板），默认false\",\n");
        sb.append("  \"cache\": \"是否缓存模块状态：表单/搜索页面设为true，默认false\",\n");
        sb.append("\n");
        sb.append("  // ===== ViewConfig 视图样式配置 =====\n");
        sb.append("  \"viewConfig\": {\n");
        sb.append("    \"designWidth\": 设计稿宽度（默认1200，移动端适配时设为375）,\n");
        sb.append("    \"designHeight\": 设计稿高度（默认800）,\n");
        sb.append("    \"mobileFrame\": 是否为移动端视图（布尔值，含'移动端''手机''H5'→true，默认false）,\n");
        sb.append("    \"theme\": \"主题风格：dark（暗色）| light（亮色）| high-contrast（高对比），根据用户描述推断\",\n");
        sb.append("    \"background\": \"背景样式：{color:'#xxxxxx', image:'url', repeat:'no-repeat'}\"\n");
        sb.append("  },\n");
        sb.append("\n");
        sb.append("  // ===== LifecycleHooks 生命周期事件钩子（可选，仅当有行为语义时返回）=====\n");
        sb.append("  \"lifecycleHooks\": [\n");
        sb.append("    \"<事件名>=<行为>\",  // 支持的事件名：onReady | afterShow | beforeCreated | beforeDestroy | onDestroy | onFragmentChanged | onMessage | onModulePropChange\n");
        sb.append("    // onReady:   模块就绪后立即执行。检测要点：\"页面加载后自动搜索/加载数据/刷新\"→onReady=RELOAD\n");
        sb.append("    // afterShow: 每次显示完成后执行。检测要点：\"每次打开/显示自动刷新\"→afterShow=REFRESH\n");
        sb.append("    // beforeCreated: 模块创建前执行。检测要点：\"创建/生成前确认/校验\"→beforeCreated=VALIDATE\n");
        sb.append("    // beforeDestroy: 销毁前执行。检测要点：\"离开时提示保存/确认\"→beforeDestroy=CONFIRM_SAVE\n");
        sb.append("    // onFragmentChanged: Tab/片段切换时执行。检测要点：'切换Tab/页签加载数据'→onFragmentChanged=RELOAD\n");
        sb.append("    // onMessage: 消息接收时执行。检测要点：'接收消息''跨模块通信'→onMessage=HANDLE\n");
        sb.append("    // onModulePropChange: 模块参数/属性变更时执行。检测要点：'参数变化后刷新'→onModulePropChange=RELOAD\n");
        sb.append("  ],\n");

        // ★ 领域知识注入：优先从 LlmPromptKnowledgeConfig 获取，降级使用硬编码
        if ("SVGPaper".equals(currentResult.getComponentType())) {
            Object svgKnowledge = LlmPromptKnowledgeConfig.getInstance().getDomainKnowledge("SVGPaper");
            if (svgKnowledge instanceof String && !((String) svgKnowledge).isEmpty()) {
                sb.append("\n").append(svgKnowledge).append("\n");
            } else {
                sb.append("\n## SVG领域知识\n");
                sb.append("- 支持的图形类型(diagramType): flowchart, architecture, orgchart, mindmap, topology, network, uml, erd, timeline, freeform\n");
                sb.append("- 节点类型(svgTag): FlowChart:Process/Decision/Data/Document/Termination/Database/PredefinedProcess/Preparation, Shapes:Rect/Circle/Ellipse/Triangle/Text\n");
                sb.append("- 连接线风格(connectorStyle): Flowchart(折线/流程图), Bezier(贝塞尔/思维导图), Straight(直线/架构图), Orthogonal(正交/组织架构图)\n");
                sb.append("- 主题(theme): dark, light, high-contrast\n");
                sb.append("- 事件(events): EXPORT(导出), NODE_CLICK(节点点击), NODE_DRAG(节点拖拽), CONNECTION_CREATE(连接创建), NODE_DELETE(节点删除), NODE_DOUBLE_CLICK(双击编辑), NODE_HOVER(悬停提示), onReady(生命周期)\n");
                sb.append("- 事件声明: eventClass='SVGPaperCallBack', eventValue=事件枚举值\n");
                sb.append("- 行为(actions): ZOOMIN, ZOOMOUT, EXPORT, UNDO, REDO, CLEAR, RESET_VIEW, EXPORT_SVG\n");
                sb.append("- 行为声明: actionClass='CustomSVGPaperAction', actionValue=行为枚举值\n");
                sb.append("- 行为意图(behaviorIntent): editable(可编辑), viewonly(只读), exportable(可导出), collaborative(协作)\n");
                sb.append("- 事件意图(eventIntent): interactive(可交互), readonly(只读), default(默认)\n");
                sb.append("- 样式意图(styleIntent): dark(暗色), light(亮色), high-contrast(高对比)\n");
                sb.append("- genJson中SVGPaper的properties必须包含: caption, width, height, theme, html, diagramType, connectorStyle\n");
                sb.append("- genJson中SVGPaper的events根据eventIntent决定: interactive模式包含NODE_CLICK/NODE_DRAG/CONNECTION_CREATE, readonly模式仅包含EXPORT\n");
                sb.append("\n### SVG四分离合规要求\n");
                sb.append("- 属性: 使用ood.svg.*声明式构建(rectComb/circleComb/pathComb等)，KEY/TEXT双层attr结构，禁止原生SVG标签\n");
                sb.append("- 样式: 使用SVGStyleModel CSS变量(var(--ood-*))，禁止内联style属性\n");
                sb.append("- 事件: 使用SVGPaperCallBack声明，禁止addEventListener\n");
                sb.append("- 行为: 使用CustomSVGPaperAction枚举，禁止setTimeout/setInterval/document.getElementById\n");
                sb.append("\n### SVG LLM惯性思维适配\n");
                sb.append("- LLM倾向输出原生SVG标签(<svg>/<rect>/<circle>) → 应转换为ood.svg.*体系\n");
                sb.append("- LLM倾向使用style内联样式 → 应转换为SVGStyleModel CSS变量\n");
                sb.append("- LLM倾向使用addEventListener → 应转换为SVGPaperCallBack事件声明\n");
                sb.append("- LLM倾向使用document.getElementById → 应转换为alias引用\n");
                sb.append("\n");
            }
        }

        String ct = currentResult.getComponentType();
        if ("ECharts".equals(ct) || "Chart".equals(ct) || "FusionChartsXT".equals(ct) || "FChart".equals(ct)) {
            Object chartKnowledge = LlmPromptKnowledgeConfig.getInstance().getDomainKnowledge("Chart");
            if (chartKnowledge instanceof String && !((String) chartKnowledge).isEmpty()) {
                sb.append("\n").append(chartKnowledge).append("\n");
            } else {
                boolean isFChart = "FusionChartsXT".equals(ct) || "FChart".equals(ct);
                sb.append("\n## Chart领域知识\n");
                sb.append("- 组件类型: ").append(isFChart ? "FusionChartsXT (FChart)" : "ECharts").append("\n");
                sb.append("- 视图类型: ").append(isFChart ? "CHARTCONFIG" : "ECHARTCONFIG").append("\n");
                sb.append("- 核心属性: chartType(图表类型), ").append(isFChart ? "JSONData(FChart dataSource JSON)" : "chartOption(ECharts option JSON)").append(", chartRenderer(canvas/svg)\n");
                sb.append("- 数据绑定: JSONUrl(图表数据API), dataUrl(列表数据URL), datasetUrl(多系列数据集URL), categoriesUrl(分类轴数据URL)\n");
                sb.append("- 样式双层架构: CS层(容器外观: backgroundColor/borderColor/borderRadius/padding/margin/boxShadow) + ").append(isFChart ? "JSONData.chart层(图表内容样式)" : "chartOption层(图表内容样式: color/textStyle/axisLine/splitLine)").append("\n");
                sb.append("- 禁止在chartOption/JSONData中写容器样式(width/height/background/border)，必须归CS层\n");
                sb.append("- 禁止硬编码series.data，必须使用JSONUrl数据绑定\n");
                if (isFChart) {
                    sb.append("- FChart事件: RELOAD(eventClass:FChartEventEnum), DATACLICK(eventClass:FChartEventEnum), LABELCLICK(eventClass:FChartEventEnum)\n");
                    sb.append("- FChart行为: CustomChartAction.RELOAD, REFRESH, EXPORTIMAGE\n");
                    sb.append("- FChart图表类型: Column2D, Column3D, MSColumn2D, Line, MSLine, Pie2D, Pie3D, Area2D, MSArea, StackedColumn2D, Doughnut2D, Scatter, Radar, Funnel, AngularGauge, RealTimeLine, MSCombiDY2D\n");
                } else {
                    sb.append("- ECharts事件: RELOAD(eventClass:ChartCallBack), CLICK(eventClass:ChartCallBack), LEGENDCLICK(eventClass:ChartCallBack), SWITCHTYPE(eventClass:ChartCallBack)\n");
                    sb.append("- ECharts行为: CustomChartAction.RELOAD, REFRESH, SETOPTION, GETOPTION, RESIZE, EXPORTIMAGE, TOGGLELEGEND, SWITCHTYPE\n");
                    sb.append("- ECharts图表类型: bar, line, area, pie, scatter, radar, funnel, gauge, bar3D, surface, dualYAxis, stackedBar\n");
                }
                sb.append("- genJson结构: Module > Block > ECharts/FusionChartsXT, properties必须包含: caption, chartType, ").append(isFChart ? "JSONData, JSONUrl" : "chartOption, JSONUrl").append("\n");
                sb.append("\n");
            }
        }

        // ★ NavTree/NavContainer 组件的 contentModules 提示词
        String navCt = currentResult.getComponentType();
        boolean isNavContainer = navCt != null && (navCt.startsWith("Nav") || "NavTree".equals(navCt)
            || "NavGroup".equals(navCt) || "NavGallery".equals(navCt) || "NavMenuBar".equals(navCt)
            || "NavTabs".equals(navCt) || "NavFoldingTree".equals(navCt) || "NavButtonViews".equals(navCt)
            || "NavButtonLayout".equals(navCt) || "NavStacks".equals(navCt) || "NavFoldingTabs".equals(navCt));

        if (isNavContainer) {
            Object navKnowledge = LlmPromptKnowledgeConfig.getInstance().getDomainKnowledge("NavContainer");
            if (navKnowledge instanceof String && !((String) navKnowledge).isEmpty()) {
                sb.append("\n").append(navKnowledge).append("\n");
            } else {
                sb.append("\n## NavContainer 导航容器设计规则\n");
                sb.append("当前组件类型为NavContainer（导航容器），这是1:N结构：左侧导航(1) → 右侧内容区(N条记录)。\n");
                sb.append("必须返回contentModules字段，定义右侧内容区的子模块：\n");
                sb.append("- NavTree/NavFoldingTree: 左侧树形导航，右侧默认为Grid（列表/记录集），不是Form（单条记录）\n");
                sb.append("- NavGroup/NavTabs: 左侧/顶部标签导航，右侧默认为Grid\n");
                sb.append("- NavGallery: 卡片导航，右侧可为Chart+Grid\n");
                sb.append("- NavMenuBar: 菜单栏导航，右侧默认为Grid\n");
                sb.append("- NavButtonViews/NavButtonLayout: 按钮导航，右侧为Grid\n");
                sb.append("- NavStacks: 堆栈导航，右侧为Grid\n");
                sb.append("  \"contentModules\": [{\n");
                sb.append("    \"componentType\": \"Grid（默认，1:N记录集）或Form（仅用于详情编辑）\",\n");
                sb.append("    \"moduleName\": \"模块英文名(如EmployeeGrid)\",\n");
                sb.append("    \"caption\": \"模块中文名(如员工列表)\",\n");
                sb.append("    \"fields\": [\"独立完整的字段列表\"],\n");
                sb.append("    \"fieldEnglishNames\": [\"与fields对应的英文名\"],\n");
                sb.append("    \"fieldTypes\": {\"字段1\":\"INPUT\", \"字段2\":\"DATEPICKER\", ...}  // 按字段名→组件类型的Map\n");
                sb.append("    \"filterByNav\": true,\n");
                sb.append("    \"navParam\": \"导航参数名(如departmentId)\",\n");
                sb.append("    \"dataUrl\": \"/api/{entity}/list\"\n");
                sb.append("  }],\n");
                sb.append("  \"navInteractions\": [{\n");
                sb.append("    \"source\": \"NavTree\",\n");
                sb.append("    \"event\": \"SELECT\",\n");
                sb.append("    \"target\": \"目标模块名\",\n");
                sb.append("    \"action\": \"目标模块.load({navParam: node.id})\",\n");
                sb.append("    \"navParam\": \"导航参数名\"\n");
                sb.append("  }],\n\n");
            }
        }

        // ★ Form 组件的 genJson 结构指引（避免LLM生成 {formItems:[...]} 扁平结构）
        String formCt = currentResult.getComponentType();
        if ("Form".equals(formCt) || "FormLayout".equals(formCt)) {
            sb.append("\n## Form 表单组件 genJson 结构要求（必须遵守）\n");
            sb.append("genJson 必须是组件树结构（不是 formItems 扁平数组），根节点 key=\"FormLayout\"：\n");
            sb.append("```json\n");
            sb.append("{\n");
            sb.append("  \"key\": \"FormLayout\",\n");
            sb.append("  \"caption\": \"表单标题\",\n");
            sb.append("  \"dock\": \"fill\",\n");
            sb.append("  \"col\": 2,\n");
            sb.append("  \"children\": [\n");
            sb.append("    {\"key\": \"PAGECTX\", \"caption\": \"\", \"visibility\": \"collapse\", \"dock\": \"top\"},\n");
            sb.append("    {\"key\": \"ButtonLayout\", \"caption\": \"\", \"dock\": \"top\", \"children\": [\n");
            sb.append("      {\"key\": \"BUTTON\", \"caption\": \"新增\", \"alias\": \"btnAdd\", \"onClick\": \"ADD\"},\n");
            sb.append("      {\"key\": \"BUTTON\", \"caption\": \"保存\", \"alias\": \"btnSave\", \"onClick\": \"SAVE\"}\n");
            sb.append("    ]},\n");
            sb.append("    {\"key\": \"INPUT\", \"caption\": \"字段1\", \"alias\": \"field1\", \"target\": \"B1\", \"colSpan\": 1},\n");
            sb.append("    {\"key\": \"INPUT\", \"caption\": \"字段2\", \"alias\": \"field2\", \"target\": \"C1\", \"colSpan\": 1},\n");
            sb.append("    {\"key\": \"COMBOINPUT\", \"caption\": \"日期字段\", \"alias\": \"dateField\", \"target\": \"B2\", \"colSpan\": 1, \"comboInputType\": \"date\"},\n");
            sb.append("    {\"key\": \"TEXTAREA\", \"caption\": \"备注\", \"alias\": \"remarks\", \"target\": \"B3\", \"colSpan\": 2}\n");
            sb.append("  ],\n");
            sb.append("  \"events\": {\"SAVE\": {\"eventClass\": \"FormCallBack\", \"eventValue\": \"SAVE\"}},\n");
            sb.append("  \"saveUrl\": \"/api/data/{ModuleEnglishName}/save\"\n");
            sb.append("}\n");
            sb.append("```\n");
            sb.append("关键要求：\n");
            sb.append("- 根节点必须是 {\"key\":\"FormLayout\", \"children\":[...]}，禁止使用 {\"formItems\":[...]} 扁平结构\n");
            sb.append("- children 必须包含 PAGECTX（隐藏上下文）、ButtonLayout（按钮容器，含新增/保存按钮）\n");
            sb.append("- 字段组件 key 为 INPUT/COMBOINPUT/TEXTAREA/CHECKBOX/SELECT/RADIO/DATEPICKER 等\n");
            sb.append("- 字段必须有 caption、alias、target（如 B1/C1/B2）、colSpan 属性\n");
            sb.append("- target 规则：col=2 时，第1字段target=B1，第2字段target=C1，第3字段target=B2，第4字段target=C2...\n");
            sb.append("- 必须包含 events.SAVE (eventClass=FormCallBack) 和 saveUrl\n");
            sb.append("- 不要输出 formItems 字段，所有字段放入 children 数组作为组件树节点\n\n");
        }

        if ("strict".equals(intensifyLevel)) {
            sb.append("  \"styleJson\": \"样式配置JSON字符串（如有）\",\n");
            sb.append("  \"events\": [{\"name\": \"事件名\", \"type\": \"事件类型\"}],\n");
            sb.append("  \"actions\": [{\"name\": \"行为名\", \"type\": \"行为类型\"}],\n");
        }

        sb.append("}\n\n");

        if ("strict".equals(intensifyLevel)) {
            sb.append("严格要求：\n");
            sb.append("- 必须精确理解用户意图，不要遗漏任何细节\n");
            sb.append("- moduleName 必须使用有意义的英文驼峰命名\n");
            sb.append("- componentType 必须根据描述选择最精确的类型\n");
            sb.append("- fields 必须包含用户描述的所有字段\n");
            sb.append("- genJson 必须是完整的、可直接使用的组件配置\n");
            sb.append("- 如果用户对前一次结果不满意，必须修正问题\n");
        } else {
            sb.append("注意：\n");
            sb.append("- moduleName 使用英文驼峰命名\n");
            sb.append("- caption 使用中文描述\n");
            sb.append("- componentType 根据描述选择最合适的类型\n");
            sb.append("- 只返回JSON，不要包含其他文字\n");
        }

        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    public void applyLlmResponse(PipelineResult result, String llmResponse, boolean forceOverwrite) {
        try {
            String jsonStr = extractJson(llmResponse);
            if (jsonStr == null) {
                log.warn("[LlmFallbackStep] 无法从LLM响应中提取JSON");
                return;
            }

            Map<String, Object> parsed = mapper.readValue(jsonStr, new TypeReference<Map<String, Object>>() {});

            boolean hasExistingGenJson = result.getGenJson() != null && !result.getGenJson().trim().isEmpty();
            log.info("[LlmFallbackStep] applyLlmResponse: hasExistingGenJson={}, forceOverwrite={}, existingGenJsonLength={}, hasGenJsonInLlm={}",
                hasExistingGenJson, forceOverwrite,
                hasExistingGenJson ? result.getGenJson().length() : 0,
                parsed.containsKey("genJson"));

            if (forceOverwrite || result.getModuleName() == null) {
                if (parsed.containsKey("moduleName")) {
                    result.setModuleName(parsed.get("moduleName").toString());
                }
            }
            if (forceOverwrite || result.getCaption() == null) {
                if (parsed.containsKey("caption")) {
                    result.setCaption(parsed.get("caption").toString());
                }
            }
            if (forceOverwrite || result.getComponentType() == null) {
                if (parsed.containsKey("componentType")) {
                    result.setComponentType(parsed.get("componentType").toString());
                }
            }

            // ★★★ P0/audit(2026-08-14): 提取 className — 产出物唯一路径的根因保障
            //   根因: applyLlmResponse 此前从不提取 className, 导致 lf_apply_llm_response 活动
            //   collectSkillExecutionArtifacts 时 res.getClassName()=null, NlpSkillAdapter 生成
            //   空路径/降级 genJson.cls 假产物, 前端交付物展示虚假文件。
            //   提取优先级:
            //   1. LLM 响应顶层 className 字段
            //   2. genJson 字符串内的 className 字段(view.Em)
            //   3. moduleName 推导 (view. + moduleName)
            //   4. 以上全缺失 → 抛错(产出物路径不可规划, 禁止降级固定文件名)
            if (result.getClassName() == null || result.getClassName().isEmpty()) {
                String resolvedClassName = null;
                if (parsed.containsKey("className")) {
                    Object cnObj = parsed.get("className");
                    if (cnObj != null && !cnObj.toString().trim().isEmpty()) {
                        resolvedClassName = cnObj.toString().trim();
                    }
                }
                if ((resolvedClassName == null || resolvedClassName.isEmpty())
                    && result.getGenJson() != null && !result.getGenJson().isEmpty()) {
                    try {
                        com.alibaba.fastjson2.JSONObject genObj = com.alibaba.fastjson2.JSON.parseObject(result.getGenJson());
                        if (genObj != null) {
                            String genClassName = genObj.getString("className");
                            if (genClassName != null && !genClassName.trim().isEmpty()) {
                                resolvedClassName = genClassName.trim();
                            }
                        }
                    } catch (Exception gnEx) {
                        log.debug("[LlmFallbackStep] 从genJson提取className失败: {}", gnEx.getMessage());
                    }
                }
                if ((resolvedClassName == null || resolvedClassName.isEmpty())
                    && result.getModuleName() != null && !result.getModuleName().isEmpty()) {
                    // moduleName → view.{ModuleName} 推导
                    resolvedClassName = "view." + result.getModuleName().trim();
                }
                if (resolvedClassName == null || resolvedClassName.isEmpty()) {
                    log.error("[LlmFallbackStep] ★★★ 产出物路径规划失败: LLM响应无className/genJson无className/moduleName为空, " +
                        "禁止降级固定文件名(genJson.cls) — 抛错中止");
                    throw new IllegalStateException(
                        "产出物路径规划失败: className 缺失(LLM响应/genJson/moduleName均无法推导), " +
                        "禁止降级为固定文件名 genJson.cls");
                }
                result.setClassName(resolvedClassName);
                log.info("[LlmFallbackStep] ★ 提取className成功: {} (来源={})", resolvedClassName,
                    parsed.containsKey("className") ? "LLM响应" :
                    (result.getGenJson() != null && result.getGenJson().contains(resolvedClassName) ? "genJson" : "moduleName推导"));
            }

            if (hasExistingGenJson && !forceOverwrite) {
                log.info("[LlmFallbackStep] ConfigGenerator已生成genJson，LLM仅补充字段信息，不覆盖结构");
                try {
                    com.alibaba.fastjson2.JSONObject existingGenJson = com.alibaba.fastjson2.JSON.parseObject(result.getGenJson());
                    mergeFieldsIntoGenJson(existingGenJson, parsed);
                    result.setGenJson(existingGenJson.toJSONString());
                    log.info("[LlmFallbackStep] 字段合并完成: fieldsMerged={}", parsed.containsKey("fields"));
                } catch (Exception e) {
                    log.warn("[LlmFallbackStep] 字段合并失败，保留原genJson: {}", e.getMessage());
                }
            } else {
                if (parsed.containsKey("genJson")) {
                    Object genJsonObj = parsed.get("genJson");
                    if (genJsonObj instanceof String) {
                        result.setGenJson((String) genJsonObj);
                    } else {
                        result.setGenJson(mapper.writeValueAsString(genJsonObj));
                    }
                }
            }

            if ((result.getFields() == null || result.getFields().isEmpty()) || forceOverwrite) {
                if (parsed.containsKey("fields")) {
                    Object fieldsObj = parsed.get("fields");
                    if (fieldsObj instanceof List) {
                        List<String> fields = new ArrayList<>();
                        for (Object f : (List<?>) fieldsObj) {
                            fields.add(f.toString());
                        }
                        result.setFields(fields);
                    }
                }
            }

            if (parsed.containsKey("moduleEnglishName")) {
                result.getEntityResult().setModuleEnglishName(parsed.get("moduleEnglishName").toString());
            }
            if (parsed.containsKey("fieldEnglishNames")) {
                Object fenObj = parsed.get("fieldEnglishNames");
                if (fenObj instanceof List) {
                    List<String> fieldEnglishNames = new ArrayList<>();
                    for (Object f : (List<?>) fenObj) {
                        fieldEnglishNames.add(f.toString());
                    }
                    result.getEntityResult().setFieldEnglishNames(fieldEnglishNames);
                }
            }
            if (parsed.containsKey("fieldTypes")) {
                Object ftObj = parsed.get("fieldTypes");
                // ★ fieldTypes 统一为 Map 格式 {字段名: ComponentType}，便于按字段名查找
                if (ftObj instanceof Map) {
                    Map<String, String> fieldTypes = new java.util.LinkedHashMap<>();
                    for (Map.Entry<?, ?> entry : ((Map<?, ?>) ftObj).entrySet()) {
                        fieldTypes.put(entry.getKey().toString(), entry.getValue().toString());
                    }
                    result.getEntityResult().setFieldTypes(fieldTypes);
                }
            }
            if (parsed.containsKey("apiBaseUrl")) {
                Object apiBaseUrl = parsed.get("apiBaseUrl");
                if (apiBaseUrl instanceof String && !((String) apiBaseUrl).isEmpty()) {
                    result.getEntityResult().setApiBaseUrl((String) apiBaseUrl);
                }
            }

            if (parsed.containsKey("styleJson") && result.getStyleJson() == null) {
                Object styleObj = parsed.get("styleJson");
                result.setStyleJson(styleObj instanceof String ? (String) styleObj : mapper.writeValueAsString(styleObj));
            }
            if (parsed.containsKey("events") && (result.getEvents() == null || result.getEvents().isEmpty())) {
                Object eventsObj = parsed.get("events");
                if (eventsObj instanceof List) {
                    List<Map<String, Object>> events = new ArrayList<>();
                    for (Object e : (List<?>) eventsObj) {
                        if (e instanceof Map) {
                            events.add((Map<String, Object>) e);
                        }
                    }
                    result.setEvents(events);
                }
            }
            if (parsed.containsKey("actions") && (result.getActions() == null || result.getActions().isEmpty())) {
                Object actionsObj = parsed.get("actions");
                if (actionsObj instanceof List) {
                    List<Map<String, Object>> actions = new ArrayList<>();
                    for (Object a : (List<?>) actionsObj) {
                        if (a instanceof Map) {
                            actions.add((Map<String, Object>) a);
                        }
                    }
                    result.setActions(actions);
                }
            }

            // ★ 提取 contentModules：NavContainer 的右侧内容区子模块定义
            if (parsed.containsKey("contentModules")) {
                Object cmObj = parsed.get("contentModules");
                if (cmObj instanceof List && !((List<?>) cmObj).isEmpty()) {
                    result.getEntityResult().setContentModules((List<Map<String, Object>>) cmObj);
                    log.info("[LlmFallbackStep] contentModules已提取: count={}", ((List<?>) cmObj).size());
                }
            }

            // ★ 提取 navInteractions：导航与内容区的数据流定义
            if (parsed.containsKey("navInteractions")) {
                Object niObj = parsed.get("navInteractions");
                if (niObj instanceof List && !((List<?>) niObj).isEmpty()) {
                    result.getEntityResult().setNavInteractions((List<Map<String, Object>>) niObj);
                    log.info("[LlmFallbackStep] navInteractions已提取: count={}", ((List<?>) niObj).size());
                }
            }

            // ★ 提取 navContainer：导航容器配置
            if (parsed.containsKey("navContainer")) {
                Object ncObj = parsed.get("navContainer");
                if (ncObj instanceof Map) {
                    result.getEntityResult().setNavContainer((Map<String, Object>) ncObj);
                    log.info("[LlmFallbackStep] navContainer已提取");
                }
            }

            // ===== CustomModuleMeta 模块元数据 =====
            if (parsed.containsKey("moduleViewType")) {
                result.getEntityResult().setModuleViewType(parsed.get("moduleViewType").toString());
            }
            if (parsed.containsKey("panelType")) {
                result.getEntityResult().setPanelType(parsed.get("panelType").toString());
            }
            if (parsed.containsKey("borderType")) {
                result.getEntityResult().setBorderType(parsed.get("borderType").toString());
            }
            if (parsed.containsKey("imageClass")) {
                String ic = parsed.get("imageClass").toString();
                if (!ic.isEmpty()) {
                    result.getEntityResult().setImageClass(ic);
                }
            }
            if (parsed.containsKey("dynLoad")) {
                result.getEntityResult().setDynLoad(Boolean.TRUE.equals(parsed.get("dynLoad")));
            }
            if (parsed.containsKey("cache")) {
                result.getEntityResult().setCache(Boolean.TRUE.equals(parsed.get("cache")));
            }
            if (parsed.containsKey("viewConfig")) {
                Object vc = parsed.get("viewConfig");
                if (vc instanceof Map) {
                    result.getEntityResult().setViewConfig((Map<String, Object>) vc);
                    log.info("[LlmFallbackStep] viewConfig已提取: {}", vc);
                }
            }
            if (parsed.containsKey("lifecycleHooks")) {
                Object lh = parsed.get("lifecycleHooks");
                if (lh instanceof List && !((List<?>) lh).isEmpty()) {
                    // 将 "event=action" 格式的列表转换为 Map
                    Map<String, Object> hooksMap = new java.util.LinkedHashMap<>();
                    for (Object item : (List<?>) lh) {
                        String[] parts = item.toString().split("=", 2);
                        if (parts.length == 2) {
                            hooksMap.put(parts[0].trim(), parts[1].trim());
                        } else {
                            hooksMap.put(parts[0].trim(), true);
                        }
                    }
                    result.getEntityResult().setLifecycleHooks(hooksMap);
                    log.info("[LlmFallbackStep] lifecycleHooks已提取: count={}", hooksMap.size());
                }
            }

        } catch (Exception e) {
            log.warn("[LlmFallbackStep] 解析LLM响应失败: {}", e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    public void mergeFieldsIntoGenJson(com.alibaba.fastjson2.JSONObject existingGenJson, Map<String, Object> llmParsed) {
        if (!llmParsed.containsKey("fields")) return;

        Object fieldsObj = llmParsed.get("fields");
        if (!(fieldsObj instanceof List)) return;

        List<String> llmFields = new ArrayList<>();
        for (Object f : (List<?>) fieldsObj) {
            llmFields.add(f.toString());
        }

        // ★ 提取 LLM 返回的 fieldTypes Map（字段名→组件类型）
        Map<String, String> llmFieldTypes = new java.util.HashMap<>();
        if (llmParsed.containsKey("fieldTypes") && llmParsed.get("fieldTypes") instanceof Map) {
            Map<?, ?> ftMap = (Map<?, ?>) llmParsed.get("fieldTypes");
            for (Map.Entry<?, ?> entry : ftMap.entrySet()) {
                llmFieldTypes.put(entry.getKey().toString(), entry.getValue().toString().toUpperCase());
            }
        }

        com.alibaba.fastjson2.JSONArray children = existingGenJson.getJSONArray("children");
        if (children == null) return;

        for (int i = 0; i < children.size(); i++) {
            com.alibaba.fastjson2.JSONObject child = children.getJSONObject(i);
            com.alibaba.fastjson2.JSONArray subChildren = child.getJSONArray("children");
            if (subChildren == null) continue;

            for (int j = 0; j < subChildren.size(); j++) {
                com.alibaba.fastjson2.JSONObject subChild = subChildren.getJSONObject(j);
                String type = subChild.getString("type");
                if ("Form".equals(type) || "FormLayout".equals(type)) {
                    com.alibaba.fastjson2.JSONObject props = subChild.getJSONObject("properties");
                    if (props != null && props.containsKey("fields")) {
                        com.alibaba.fastjson2.JSONArray formFields = new com.alibaba.fastjson2.JSONArray();
                        int idx = 1;
                        for (String field : llmFields) {
                            com.alibaba.fastjson2.JSONObject formField = new com.alibaba.fastjson2.JSONObject();
                            String fieldEnglishName = field.replaceAll("[^a-zA-Z0-9]", "");
                            if (fieldEnglishName.isEmpty()) {
                                fieldEnglishName = "field" + idx;
                            }
                            formField.put("name", fieldEnglishName);
                            formField.put("caption", field);
                            formField.put("type", inferFieldType(field));
                            formFields.add(formField);
                            idx++;
                        }
                        props.put("fields", formFields);
                        log.info("[LlmFallbackStep] 替换Form字段: {}个字段", llmFields.size());
                    }
                }
            }
        }

        // ★ 新增: 递归替换 genJson 中字段组件的 key（ood.UI.Input → ood.UI.DatePicker/TextArea/Select 等）
        // 修复: 原逻辑只修改 properties.fields 数组，不修改实际组件的 key，导致 .cls 中字段类型仍是 Input
        int[] replacedCount = {0};
        applyFieldTypesToComponents(existingGenJson, llmFieldTypes, replacedCount);
        if (replacedCount[0] > 0) {
            log.info("[LlmFallbackStep] 字段组件key已替换: {}个 (基于fieldTypes和caption语义推断)", replacedCount[0]);
        }
    }

    /**
     * ★ 递归遍历 genJson，查找所有 key 为 ood.UI.Input 的字段组件，
     * 根据 LLM fieldTypes 或 caption 语义推断替换为正确的组件 key（如 ood.UI.DatePicker）
     */
    private void applyFieldTypesToComponents(com.alibaba.fastjson2.JSONObject json, Map<String, String> llmFieldTypes, int[] replacedCount) {
        if (json == null) return;
        String key = json.getString("key");
        // ★ 匹配 ood.UI.Input（字段组件的 key）
        if ("ood.UI.Input".equals(key) || "INPUT".equalsIgnoreCase(key)) {
            com.alibaba.fastjson2.JSONObject props = json.getJSONObject("properties");
            if (props != null) {
                String caption = props.getString("caption");
                if (caption != null && !caption.isEmpty()) {
                    // 优先使用 LLM 返回的 fieldTypes
                    String newType = llmFieldTypes.get(caption);
                    // 如果 LLM 没有返回，用 inferFieldType 推断
                    if (newType == null || newType.isEmpty() || "INPUT".equalsIgnoreCase(newType)) {
                        newType = inferFieldType(caption);
                    }
                    // 转换为 ood.UI.* 格式并替换（仅当类型非 INPUT 时才替换）
                    if (newType != null && !"INPUT".equalsIgnoreCase(newType)) {
                        String newKey = normalizeComponentKey(newType);
                        if (newKey != null && !newKey.equals(key)) {
                            json.put("key", newKey);
                            replacedCount[0]++;
                            log.debug("[LlmFallbackStep] 字段类型替换: caption='{}', {} → {}", caption, key, newKey);
                        }
                    }
                }
            }
        }
        // 递归 children
        com.alibaba.fastjson2.JSONArray children = json.getJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                Object child = children.get(i);
                if (child instanceof com.alibaba.fastjson2.JSONObject) {
                    applyFieldTypesToComponents((com.alibaba.fastjson2.JSONObject) child, llmFieldTypes, replacedCount);
                }
            }
        }
        // 递归 components（ood.Module 包装层结构）
        Object components = json.get("components");
        if (components instanceof com.alibaba.fastjson2.JSONArray) {
            com.alibaba.fastjson2.JSONArray compArr = (com.alibaba.fastjson2.JSONArray) components;
            for (int i = 0; i < compArr.size(); i++) {
                Object comp = compArr.get(i);
                if (comp instanceof com.alibaba.fastjson2.JSONObject) {
                    applyFieldTypesToComponents((com.alibaba.fastjson2.JSONObject) comp, llmFieldTypes, replacedCount);
                }
            }
        } else if (components instanceof com.alibaba.fastjson2.JSONObject) {
            for (Object comp : ((com.alibaba.fastjson2.JSONObject) components).values()) {
                if (comp instanceof com.alibaba.fastjson2.JSONObject) {
                    applyFieldTypesToComponents((com.alibaba.fastjson2.JSONObject) comp, llmFieldTypes, replacedCount);
                }
            }
        }
    }

    /**
     * ★ 将字段类型标识符转换为 ood.UI.* 组件 key 格式
     * 如: DATEPICKER → ood.UI.DatePicker, TEXTAREA → ood.UI.TextArea, SELECT → ood.UI.Select
     */
    private String normalizeComponentKey(String fieldType) {
        if (fieldType == null) return null;
        String upper = fieldType.toUpperCase();
        // 去掉 ood.UI. 前缀
        int lastDot = upper.lastIndexOf('.');
        if (lastDot >= 0) {
            upper = upper.substring(lastDot + 1);
        }
        switch (upper) {
            case "DATEPICKER": return "ood.UI.DatePicker";
            case "TEXTAREA": return "ood.UI.TextArea";
            case "SELECT": case "COMBOINPUT": case "COMBOBOX": return "ood.UI.Select";
            case "CHECKBOX": return "ood.UI.Checkbox";
            case "RADIO": return "ood.UI.Radio";
            case "RICHEDITOR": return "ood.UI.RichEditor";
            case "LABEL": return "ood.UI.Label";
            default: return null; // INPUT 或未知类型不替换
        }
    }

    private String inferFieldType(String caption) {
        return IntentKnowledgeConfig.getInstance().inferFieldType(caption);
    }

    public String extractJson(String text) {
        if (text == null) return null;
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    public LlmProvider getLlmProvider() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmProvider provider = holder.getSceneEngine().getService(LlmProvider.class);
                if (provider != null) return provider;
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取LlmProvider(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<LlmProvider> providers = ExtensionPointRegistry.getInstance().getExtensions(LlmProvider.class);
            if (providers != null && !providers.isEmpty()) {
                return providers.get(0);
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取LlmProvider(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    // ========== 数据飞轮：LLM兜底结果持久化到知识库 ==========

    private static final String INTENT_KB_ID = "nlp-intent-kb";

    /**
     * 将LLM兜底结果写入意图知识库，构建数据飞轮
     * <p>飞轮闭环：LLM兜底 → 知识库写入 → RAG增强意图识别 → 减少LLM兜底需求</p>
     *
     * <p>写入内容格式（Markdown文档）：</p>
     * <pre>
     * # 意图分类案例: {query}
     *
     * - 用户输入: {query}
     * - 意图: {intent}
     * - 组件类型: {componentType}
     * - 构建级别: {buildLevel}
     * - inCurrentPage: {inCurrentPage}
     * - isBpmIntent: {isBpmIntent}
     * - 模块名: {moduleName}
     * - 标题: {caption}
     * - 字段: {fields}
     * - 兜底原因: {fallbackReason}
     * </pre>
     */
    public void persistFallbackToKnowledgeBase(String query, PipelineResult result, PipelineContext context) {
        if (query == null || query.trim().isEmpty()) return;
        if (result.getModuleName() == null && result.getComponentType() == null) return;

        try {
            net.ooder.scene.skill.knowledge.KnowledgeBaseService kbService = getKnowledgeBaseService();
            if (kbService == null) {
                log.debug("[LlmFallbackStep] KnowledgeBaseService不可用，跳过知识库写入");
                return;
            }

            // 确保意图知识库存在
            if (!kbService.exists(INTENT_KB_ID)) {
                try {
                    net.ooder.scene.skill.knowledge.KnowledgeBaseCreateRequest createReq =
                        new net.ooder.scene.skill.knowledge.KnowledgeBaseCreateRequest();
                    createReq.setName("NLP意图分类知识库");
                    createReq.setDescription("LLM兜底结果自动归档，用于RAG增强意图识别的数据飞轮");
                    createReq.setOwnerId("system");
                    createReq.setVisibility("public");
                    kbService.create(createReq);
                    log.info("[LlmFallbackStep] 创建意图知识库: {}", INTENT_KB_ID);
                } catch (Exception e) {
                    log.debug("[LlmFallbackStep] 知识库可能已存在: {}", e.getMessage());
                }
            }

            // 构建意图案例文档
            String docContent = buildIntentCaseDocument(query, result, context);
            String docTitle = "意图案例: " + (query.length() > 30 ? query.substring(0, 30) + "..." : query);

            net.ooder.scene.skill.knowledge.DocumentCreateRequest docReq =
                new net.ooder.scene.skill.knowledge.DocumentCreateRequest();
            docReq.setTitle(docTitle);
            docReq.setContent(docContent);
            docReq.setType("markdown");
            docReq.setSource("llm_fallback");

            // 写入知识库
            kbService.addDocument(INTENT_KB_ID, docReq);
            log.info("[LlmFallbackStep] 意图案例已写入知识库: query='{}', intent={}, componentType={}, buildLevel={}",
                query, result.getIntent(), result.getComponentType(),
                context.getBuildLevel() != null ? context.getBuildLevel() : "N/A");

        } catch (Exception e) {
            log.warn("[LlmFallbackStep] 知识库写入失败(非致命): {}", e.getMessage());
        }
    }

    /**
     * 构建意图案例文档内容
     */
    private String buildIntentCaseDocument(String query, PipelineResult result, PipelineContext context) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 意图分类案例: ").append(query).append("\n\n");

        sb.append("## 用户输入\n").append(query).append("\n\n");

        sb.append("## 分类结果\n\n");
        sb.append("| 字段 | 值 |\n");
        sb.append("|------|----|\n");
        sb.append("| 意图 | ").append(result.getIntent() != null ? result.getIntent() : "N/A").append(" |\n");
        sb.append("| 组件类型 | ").append(result.getComponentType() != null ? result.getComponentType() : "N/A").append(" |\n");

        String buildLevel = context.getBuildLevel();
        sb.append("| 构建级别 | ").append(buildLevel != null ? buildLevel : "N/A").append(" |\n");

        sb.append("| inCurrentPage | ").append(result.getIntentResult().isInCurrentPage()).append(" |\n");
        sb.append("| isBpmIntent | ").append(result.getIntentResult().isBpmIntent()).append(" |\n");

        sb.append("| 模块名 | ").append(result.getModuleName() != null ? result.getModuleName() : "N/A").append(" |\n");
        sb.append("| 标题 | ").append(result.getCaption() != null ? result.getCaption() : "N/A").append(" |\n");

        if (result.getFields() != null && !result.getFields().isEmpty()) {
            sb.append("| 字段 | ").append(String.join(", ", result.getFields())).append(" |\n");
        }

        String fallbackReason = result.getQualityResult().getLlmFallbackReason();
        sb.append("| 兜底原因 | ").append(fallbackReason != null ? fallbackReason : "N/A").append(" |\n");

        sb.append("\n## 语义特征\n\n");
        // 提取查询中的关键语义特征，帮助RAG检索时匹配相似查询
        sb.append("- 查询长度: ").append(query.length()).append("\n");
        sb.append("- 含动词: ").append(containsVerb(query)).append("\n");
        sb.append("- 含组件词: ").append(containsComponentWord(query)).append("\n");
        sb.append("- 含系统词: ").append(containsSystemWord(query)).append("\n");

        // 添加同义查询变体，增强RAG召回
        sb.append("\n## 同义查询变体\n\n");
        List<String> variants = generateQueryVariants(query);
        for (String variant : variants) {
            sb.append("- ").append(variant).append("\n");
        }

        return sb.toString();
    }

    private boolean containsVerb(String query) {
        String[] verbs = {"创建", "添加", "生成", "构建", "开发", "新建", "增加", "插入", "放", "加", "做", "搞", "来", "整", "弄"};
        for (String verb : verbs) {
            if (query.contains(verb)) return true;
        }
        return false;
    }

    private boolean containsComponentWord(String query) {
        String[] words = {"列表", "表格", "表单", "图表", "视图", "按钮", "搜索", "选择", "树", "导航"};
        for (String word : words) {
            if (query.contains(word)) return true;
        }
        return false;
    }

    private boolean containsSystemWord(String query) {
        String[] words = {"系统", "平台", "管理", "程序", "CRUD", "增删改查"};
        for (String word : words) {
            if (query.contains(word)) return true;
        }
        return false;
    }

    /**
     * 生成查询变体，增强RAG召回率
     */
    private List<String> generateQueryVariants(String query) {
        List<String> variants = new ArrayList<>();
        // 同义词替换
        Map<String, String[]> synonymMap = new HashMap<>();
        synonymMap.put("创建", new String[]{"新建", "建立", "生成"});
        synonymMap.put("添加", new String[]{"增加", "加入", "插入"});
        synonymMap.put("构建", new String[]{"开发", "搭建", "建设"});
        synonymMap.put("列表", new String[]{"表格", "清单", "目录"});
        synonymMap.put("表单", new String[]{"表", "登记表", "录入"});
        synonymMap.put("管理", new String[]{"管控", "维护", "运营"});

        for (Map.Entry<String, String[]> entry : synonymMap.entrySet()) {
            if (query.contains(entry.getKey())) {
                for (String synonym : entry.getValue()) {
                    variants.add(query.replace(entry.getKey(), synonym));
                }
            }
        }
        return variants;
    }

    /**
     * 获取KnowledgeBaseService实例
     */
    public net.ooder.scene.skill.knowledge.KnowledgeBaseService getKnowledgeBaseService() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                return holder.getSceneEngine().getService(net.ooder.scene.skill.knowledge.KnowledgeBaseService.class);
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取KnowledgeBaseService(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<net.ooder.scene.skill.knowledge.KnowledgeBaseService> services =
                ExtensionPointRegistry.getInstance().getExtensions(net.ooder.scene.skill.knowledge.KnowledgeBaseService.class);
            if (services != null && !services.isEmpty()) {
                return services.get(0);
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取KnowledgeBaseService(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    /**
     * 通过 LlmConfigBridge 解析管线阶段 LLM 配置
     *
     * @param context Pipeline管线上下文
     * @param pipelinePhase 管线阶段 (QUALITY/GENERATE等)
     * @return LLM 配置参数 Map，失败返回 null
     */
    public Map<String, Object> resolveLlmConfig(PipelineContext context, String pipelinePhase) {
        try {
            LlmConfigBridge bridge = getLlmConfigBridge();
            if (bridge == null) return null;
            String sceneGroupId = context != null ? context.getSceneGroupId() : null;
            if (sceneGroupId == null) return null;
            return bridge.resolveForPipeline(sceneGroupId, pipelinePhase);
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] LlmConfigBridge配置解析失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 获取 LlmConfigBridge 实例
     */
    public LlmConfigBridge getLlmConfigBridge() {
        try {
            SceneEngineHolder holder = SceneEngineHolder.getInstance();
            if (holder != null && holder.isInitialized()) {
                LlmConfigBridge bridge = holder.getSceneEngine().getService(LlmConfigBridge.class);
                if (bridge != null) return bridge;
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取LlmConfigBridge(SceneEngine)失败: {}", e.getMessage());
        }

        try {
            List<LlmConfigBridge> bridges = ExtensionPointRegistry.getInstance().getExtensions(LlmConfigBridge.class);
            if (bridges != null && !bridges.isEmpty()) {
                return bridges.get(0);
            }
        } catch (Exception e) {
            log.debug("[LlmFallbackStep] 获取LlmConfigBridge(ExtensionPointRegistry)失败: {}", e.getMessage());
        }

        return null;
    }

    // ========== 提示词解析器 ==========

    /**
     * 提示词解析器接口 - 用于从知识库获取提示词替代硬编码
     * <p>由 ooder-pro 模块通过 Spring 注入 PromptKnowledgeService 的适配器实现</p>
     */
    @FunctionalInterface
    public interface PromptResolver {
        String resolve(String promptKey);
    }

    private PromptResolver promptResolver;

    public void setPromptResolver(PromptResolver promptResolver) {
        this.promptResolver = promptResolver;
    }
}
