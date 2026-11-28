package net.ooder.scene.adapter;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.scene.flow.constant.SceneGroupId;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;
import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.scenario.ScenarioContext;
import net.ooder.sdk.scenario.ScenarioStep;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * NlpPipelineStep → ScenarioStep 适配器。
 * <p>
 * 将现有的 NlpPipelineStep 实现适配为 ScenarioStep 接口，
 * 使其可在场景组内统一编排。
 * <p>
 * 适配策略：
 * - getStepId() → delegate.getStepName()
 * - getOrder() → delegate.getOrder()
 * - isEnabled(ScenarioContext) → delegate.isEnabled(toPipelineContext(context))
 * - execute(ScenarioContext, StepResult) → delegate.execute(toPipelineContext(context), toPipelineResult(previousResult))
 * <p>
 * 上下文转换通过 {@link #toPipelineContext(ScenarioContext)} 和
 * {@link #fromPipelineResult(PipelineResult, ScenarioContext)} 完成。
 *
 * @since 2.5.0
 * @deprecated 仅作为 NlpPipelineStep → ScenarioStep 的过渡适配器，最终将随 NlpPipeline 一起移除。
 */
public class PipelineStepAdapter implements ScenarioStep {

    private static final Logger log = LoggerFactory.getLogger(PipelineStepAdapter.class);

    private final NlpPipelineStep delegate;
    private final String groupId;
    private final FailureStrategy failureStrategy;
    private final List<String> requiredCapabilities;
    private final List<String> producedOutputs;
    private final List<String> requiredInputs;

    public PipelineStepAdapter(NlpPipelineStep delegate, String groupId) {
        this.delegate = delegate;
        this.groupId = groupId;
        this.failureStrategy = mapFailureStrategy(delegate.getStepName());
        this.requiredCapabilities = Collections.singletonList("nlp." + delegate.getStepName());
        this.producedOutputs = inferProducedOutputs(delegate.getStepName());
        this.requiredInputs = inferRequiredInputs(delegate.getStepName());
    }

    @Override
    public String getStepId() {
        return delegate.getStepName();
    }

    @Override
    public String getGroupId() {
        return groupId;
    }

    @Override
    public int getOrder() {
        return delegate.getOrder();
    }

    @Override
    public String getDisplayName() {
        return delegate.getStepName();
    }

    @Override
    public boolean isEnabled(ScenarioContext context) {
        PipelineContext pipelineContext = toPipelineContext(context);
        // ★ 修复: 缓存的 pipelineContext 可能未设置 intent/componentType（如 IntentClassificationStep
        // 只在 PipelineResult 中返回 intent，未回写到 context.skill）。此处从 accumulatedData
        // 主动补充，防止 SG-QUALITY 步骤（FourSeparationEnhanced/DesignerTestHarness）因 intent=null 被跳过。
        propagateAccumulatedToContext(context, pipelineContext);
        boolean enabled = delegate.isEnabled(pipelineContext);
        if (!enabled) {
            log.warn("[PipelineStepAdapter] step={} isEnabled=false, scene={}, accumulated.projectName={}, accumulated.autoSave={}, accumulated.intent={}",
                delegate.getStepName(),
                pipelineContext.getScene(),
                context.getAccumulated("projectName"),
                context.getAccumulated("autoSave"),
                context.getAccumulated("intent"));
        } else {
            log.info("[PipelineStepAdapter] step={} isEnabled=true, intent={}", delegate.getStepName(), pipelineContext.getIntent());
        }
        return enabled;
    }

    @Override
    public StepResult execute(ScenarioContext context, StepResult previousResult) {
        PipelineContext pipelineContext = toPipelineContext(context);
        // ★ 同上: 执行前也需补充 intent/componentType，确保 delegate 可读到完整状态
        propagateAccumulatedToContext(context, pipelineContext);
        PipelineResult pipelinePrevious = toPipelineResult(previousResult);

        // ★ 跨Group恢复: previousResult 为 null 时（即新Group首步），从 ScenarioContext.accumulatedData
        // 恢复完整 PipelineResult，防止 genJson/moduleName/caption/componentType/fields/entities/systemName
        // 在 ScenarioGroup 切换（如 SG-GENERATE → SG-QUALITY）时丢失。
        // 这是 LlmFallbackStep 误触发（moduleName=null）、FourSeparationEnhancedStep 收到空 genJson 的根因。
        if (previousResult == null) {
            pipelinePrevious = restorePipelineResultFromAccumulated(context, pipelinePrevious);
        }

        long startTime = System.currentTimeMillis();
        PipelineResult pipelineResult = delegate.execute(pipelineContext, pipelinePrevious);
        long executionTime = System.currentTimeMillis() - startTime;

        // ★ 修复: 将 PipelineResult 的 intent/componentType 主动同步到 pipelineContext
        // 防止后续步骤的 isEnabled() 检查时 intent 仍为 null
        propagateResultToContext(pipelineResult, pipelineContext);

        // 将 Pipeline 结果回写到 ScenarioContext
        fromPipelineResult(pipelineResult, context);

        // 同步 PipelineContext 状态回 ScenarioContext
        context.setPipelineContext(pipelineContext);

        StepResult result = new StepResult(
            getStepId(),
            pipelineResult.isSuccess(),
            pipelineResult.getError(),
            extractData(pipelineResult),
            executionTime
        );

        context.putStepResult(getStepId(), result);
        return result;
    }

    /**
     * ★ 从 ScenarioContext.accumulatedData 补充 intent/componentType 到 PipelineContext
     * （当 cached pipelineContext 未携带这些字段时）
     */
    private static void propagateAccumulatedToContext(ScenarioContext context, PipelineContext pipelineContext) {
        if (context == null || pipelineContext == null) return;
        try {
            if (pipelineContext.getIntent() == null) {
                String intent = context.getAccumulated("intent");
                if (intent != null) {
                    pipelineContext.setIntent(intent);
                }
            }
            if (pipelineContext.getComponentType() == null) {
                String componentType = context.getAccumulated("componentType");
                if (componentType != null) {
                    pipelineContext.setComponentType(componentType);
                }
            }
        } catch (Exception ignored) {
            // getIntentResult() 不应为 null（SkillContext 构造器已初始化），但兜底防御
        }
    }

    /**
     * ★ 将 PipelineResult 的 intent/componentType 同步到 PipelineContext
     * （确保 cached pipelineContext 在后续步骤 isEnabled() 检查时能读到这些字段）
     */
    private static void propagateResultToContext(PipelineResult pipelineResult, PipelineContext pipelineContext) {
        if (pipelineResult == null || pipelineContext == null) return;
        try {
            if (pipelineResult.getIntent() != null && pipelineContext.getIntent() == null) {
                pipelineContext.setIntent(pipelineResult.getIntent());
            }
            if (pipelineResult.getComponentType() != null && pipelineContext.getComponentType() == null) {
                pipelineContext.setComponentType(pipelineResult.getComponentType());
            }
        } catch (Exception ignored) {
            // 兜底防御
        }
    }

    /**
     * ★ 从 ScenarioContext.accumulatedData 恢复 PipelineResult 的关键字段。
     *
     * <p>使用场景：跨 ScenarioGroup 切换时，新Group首步的 previousResult 为 null，
     * {@link #toPipelineResult(StepResult)} 返回空 PipelineResult（仅 success=true），
     * 导致 genJson/moduleName/caption/componentType/fields/entities 等字段全部丢失。</p>
     *
     * <p>此方法从 ScenarioContext.accumulatedData（由前一个Group的
     * {@link #fromPipelineResult} 写入）恢复这些字段，确保下游步骤
     * （如 LlmFallbackStep/FourSeparationEnhancedStep）能读到完整数据。</p>
     *
     * <p>典型链路：SG-GENERATE 的 DesignBridgeStep 生成 genJson(11362字符) →
     * fromPipelineResult 写入 accumulatedData.genJson → SG-QUALITY 首步 LlmFallbackStep
     * 的 previousResult=null → 本方法恢复 genJson → isFallbackNeeded()=false → 跳过LLM降级。</p>
     */
    private static PipelineResult restorePipelineResultFromAccumulated(ScenarioContext context, PipelineResult result) {
        if (context == null || result == null) return result;
        try {
            // 关键字段恢复（顺序与 fromPipelineResult 对称）
            if (result.getIntent() == null) {
                Object v = context.getAccumulated("intent");
                if (v != null) result.setIntent(v.toString());
            }
            if (result.getComponentType() == null) {
                Object v = context.getAccumulated("componentType");
                if (v != null) result.setComponentType(v.toString());
            }
            if (result.getModuleName() == null) {
                Object v = context.getAccumulated("moduleName");
                if (v != null) result.setModuleName(v.toString());
            }
            if (result.getCaption() == null) {
                Object v = context.getAccumulated("caption");
                if (v != null) result.setCaption(v.toString());
            }
            if (result.getFields() == null) {
                Object v = context.getAccumulated("fields");
                if (v instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<String> fields = (List<String>) v;
                    result.setFields(fields);
                }
            }
            if (result.getEntities() == null) {
                Object v = context.getAccumulated("entities");
                if (v instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> entities = (Map<String, Object>) v;
                    result.setEntities(entities);
                }
            }
            if (result.getSystemName() == null) {
                Object v = context.getAccumulated("systemName");
                if (v != null) result.setSystemName(v.toString());
            }
            if (result.getGenJson() == null) {
                Object v = context.getAccumulated("genJson");
                if (v != null) result.setGenJson(v.toString());
            }
            if (result.getStyleJson() == null) {
                Object v = context.getAccumulated("styleJson");
                if (v != null) result.setStyleJson(v.toString());
            }
            // ★★★ Loop修复#14 (2026-07-28): 恢复EntityResult专有字段
            // 根因: 跨ScenarioGroup时EntityResult的fieldEnglishNames/fieldTypes/moduleEnglishName/apiBaseUrl
            // 在fromPipelineResult→accumulatedData→restorePipelineResultFromAccumulated链路中丢失，
            // 导致ConfigGenerationStep收到fieldEnglishNames=null，TreeGrid header为空
            if (result.getEntityResult().getFieldEnglishNames() == null) {
                Object v = context.getAccumulated("fieldEnglishNames");
                if (v instanceof List) {
                    @SuppressWarnings("unchecked")
                    List<String> fieldEnglishNames = (List<String>) v;
                    result.getEntityResult().setFieldEnglishNames(fieldEnglishNames);
                }
            }
            if (result.getEntityResult().getFieldTypes() == null || result.getEntityResult().getFieldTypes().isEmpty()) {
                Object v = context.getAccumulated("fieldTypes");
                if (v instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, String> fieldTypes = (Map<String, String>) v;
                    result.getEntityResult().setFieldTypes(fieldTypes);
                }
            }
            if (result.getEntityResult().getModuleEnglishName() == null) {
                Object v = context.getAccumulated("moduleEnglishName");
                if (v != null) result.getEntityResult().setModuleEnglishName(v.toString());
            }
            if (result.getEntityResult().getApiBaseUrl() == null) {
                Object v = context.getAccumulated("apiBaseUrl");
                if (v != null) result.getEntityResult().setApiBaseUrl(v.toString());
            }
        } catch (Exception e) {
            log.warn("[PipelineStepAdapter] restorePipelineResultFromAccumulated failed: {}", e.getMessage());
        }
        return result;
    }

    @Override
    public FailureStrategy getFailureStrategy() {
        return failureStrategy;
    }

    @Override
    public List<String> getRequiredCapabilities() {
        return requiredCapabilities;
    }

    @Override
    public List<String> getProducedOutputs() {
        return producedOutputs;
    }

    @Override
    public List<String> getRequiredInputs() {
        return requiredInputs;
    }

    /**
     * 获取被适配的原始 NlpPipelineStep
     */
    public NlpPipelineStep getDelegate() {
        return delegate;
    }

    // ===== 上下文转换方法 =====

    /**
     * ScenarioContext → PipelineContext
     * <p>
     * 优先使用 ScenarioContext.toPipelineContext()（如果已设置 pipelineContext 则直接返回），
     * 否则从桥接字段构建。
     */
    public static PipelineContext toPipelineContext(ScenarioContext context) {
        if (context == null) return new PipelineContext();
        return context.toPipelineContext();
    }

    /**
     * PipelineResult → ScenarioContext 回写
     * <p>
     * 将 PipelineResult 的强类型字段写入 ScenarioContext.accumulatedData。
     */
    public static void fromPipelineResult(PipelineResult pipelineResult, ScenarioContext context) {
        if (pipelineResult == null || context == null) return;

        // IntentResult 字段
        if (pipelineResult.getIntent() != null) {
            context.putAccumulated("intent", pipelineResult.getIntent());
        }
        context.putAccumulated("confidence", pipelineResult.getConfidence());
        // ★ NPE防护: getIntentResult() 可能为null（如步骤未执行意图识别）
        if (pipelineResult.getIntentResult() != null) {
            context.putAccumulated("inCurrentPage", pipelineResult.getIntentResult().isInCurrentPage());
            context.putAccumulated("isBpmIntent", pipelineResult.getIntentResult().isBpmIntent());
            if (pipelineResult.getIntentResult().getTargetScene() != null) {
                context.putAccumulated("targetScene", pipelineResult.getIntentResult().getTargetScene());
            }
        }

        // EntityResult 字段
        if (pipelineResult.getComponentType() != null) {
            context.putAccumulated("componentType", pipelineResult.getComponentType());
        }
        if (pipelineResult.getModuleName() != null) {
            context.putAccumulated("moduleName", pipelineResult.getModuleName());
        }
        if (pipelineResult.getCaption() != null) {
            context.putAccumulated("caption", pipelineResult.getCaption());
        }
        if (pipelineResult.getFields() != null && !pipelineResult.getFields().isEmpty()) {
            context.putAccumulated("fields", pipelineResult.getFields());
        }
        if (pipelineResult.getEntities() != null && !pipelineResult.getEntities().isEmpty()) {
            context.putAccumulated("entities", pipelineResult.getEntities());
        }
        if (pipelineResult.getSystemName() != null) {
            context.putAccumulated("systemName", pipelineResult.getSystemName());
        }
        // ★★★ Loop修复#14 (2026-07-28): 写入EntityResult专有字段到accumulatedData
        // 根因: fieldEnglishNames/fieldTypes/moduleEnglishName/apiBaseUrl 是EntityResult的强类型字段,
        // 不在entities Map中, 跨ScenarioGroup时丢失, 导致ConfigGenerationStep收到null
        if (pipelineResult.getEntityResult().getFieldEnglishNames() != null
                && !pipelineResult.getEntityResult().getFieldEnglishNames().isEmpty()) {
            context.putAccumulated("fieldEnglishNames", pipelineResult.getEntityResult().getFieldEnglishNames());
        }
        if (pipelineResult.getEntityResult().getFieldTypes() != null
                && !pipelineResult.getEntityResult().getFieldTypes().isEmpty()) {
            context.putAccumulated("fieldTypes", pipelineResult.getEntityResult().getFieldTypes());
        }
        if (pipelineResult.getEntityResult().getModuleEnglishName() != null) {
            context.putAccumulated("moduleEnglishName", pipelineResult.getEntityResult().getModuleEnglishName());
        }
        if (pipelineResult.getEntityResult().getApiBaseUrl() != null) {
            context.putAccumulated("apiBaseUrl", pipelineResult.getEntityResult().getApiBaseUrl());
        }

        // ★★★ D2修复 (2026-07-28): 将NlpResolutionContext Bean写入accumulatedData
        // 替代散列的Map<String,Object>传播，提供实体Bean同源处理
        try {
            net.ooder.sdk.nlp.context.NlpResolutionContext resolutionCtx =
                net.ooder.sdk.nlp.context.NlpResolutionContext.fromPipelineResult(
                    pipelineResult, context.getAccumulated("query") instanceof String ? (String) context.getAccumulated("query") : null);
            if (resolutionCtx.isComplete() || resolutionCtx.hasGridFields()) {
                context.putAccumulated("_resolutionContext", resolutionCtx);
            }
        } catch (Exception e) {
            log.debug("[PipelineStepAdapter] NlpResolutionContext构建失败: {}", e.getMessage());
        }

        // DesignResult 字段
        if (pipelineResult.getGenJson() != null) {
            context.putAccumulated("genJson", pipelineResult.getGenJson());
        }
        if (pipelineResult.getStyleJson() != null) {
            context.putAccumulated("styleJson", pipelineResult.getStyleJson());
        }
        if (pipelineResult.getDesignerResult() != null) {
            context.putAccumulated("designerResult", pipelineResult.getDesignerResult());
        }
        if (pipelineResult.getEvents() != null && !pipelineResult.getEvents().isEmpty()) {
            context.putAccumulated("events", pipelineResult.getEvents());
        }
        if (pipelineResult.getActions() != null && !pipelineResult.getActions().isEmpty()) {
            context.putAccumulated("actions", pipelineResult.getActions());
        }

        // IntegrationResult 字段
        if (pipelineResult.getIntegrationResultData() != null) {
            context.putAccumulated("integrationResult", pipelineResult.getIntegrationResultData());
        }
        if (pipelineResult.isSaved()) context.putAccumulated("saved", pipelineResult.isSaved());
        context.putAccumulated("viewClassExists", pipelineResult.isViewClassExists());
        context.putAccumulated("designerAvailable", pipelineResult.isDesignerAvailable());
        if (pipelineResult.getOpenMode() != null) context.putAccumulated("openMode", pipelineResult.getOpenMode());
        if (pipelineResult.getRefreshStrategy() != null) context.putAccumulated("refreshStrategy", pipelineResult.getRefreshStrategy());
        if (pipelineResult.getClassName() != null) context.putAccumulated("className", pipelineResult.getClassName());
        if (pipelineResult.getModulePath() != null) context.putAccumulated("modulePath", pipelineResult.getModulePath());
        if (pipelineResult.isMultiModule()) {
            context.putAccumulated("isMultiModule", pipelineResult.isMultiModule());
        }
        // ★ NPE防护: getIntegrationResult() 可能为null（如步骤未执行集成）
        if (pipelineResult.getIntegrationResult() != null
                && pipelineResult.getIntegrationResult().getSubModules() != null
                && !pipelineResult.getIntegrationResult().getSubModules().isEmpty()) {
            context.putAccumulated("subModules", pipelineResult.getIntegrationResult().getSubModules());
        }

        // 通用状态
        context.putAccumulated("success", pipelineResult.isSuccess());

        // ★ QualityResult 标志传播: needLlmFallback / validationFailed
        // 用于 QualityGroup.execute() 判断是否触发 loop 回滚
        // ★ 注意：当后续步骤（如 FourSeparationEnhancedStep 审计通过）清除 needLlmFallback 时，
        //   必须同步清除 accumulatedData 中的旧值，否则 QualityGroup 会误判为质量不达标
        try {
            if (pipelineResult.getQualityResult() != null) {
                if (pipelineResult.getQualityResult().isNeedLlmFallback()) {
                    context.putAccumulated("needLlmFallback", true);
                } else {
                    // ★ 显式清除：审计通过时清除前置步骤设置的 needLlmFallback 残留
                    context.getAccumulatedData().remove("needLlmFallback");
                }
                if (pipelineResult.getQualityResult().isValidationFailed()) {
                    context.putAccumulated("validationFailed", true);
                } else {
                    // ★ 显式清除：审计通过时清除前置步骤设置的 validationFailed 残留
                    context.getAccumulatedData().remove("validationFailed");
                }
                if (pipelineResult.getQualityResult().getLlmFallbackReason() != null) {
                    context.putAccumulated("llmFallbackReason",
                        pipelineResult.getQualityResult().getLlmFallbackReason());
                } else {
                    context.getAccumulatedData().remove("llmFallbackReason");
                }
            }
        } catch (Exception ignored) {
            // 兜底防御
        }

        // extensions → metadata
        if (pipelineResult.getExtensions() != null && !pipelineResult.getExtensions().isEmpty()) {
            context.getMetadata().putAll(pipelineResult.getExtensions());
        }

        // ★ 桥接 FourSeparationEnhancedStep 的 score 到 accumulatedData
        // FourSeparationEnhancedStep 通过 previousResult.putExtension("fourSepEnhancedScore", score)
        // 存储（因 PipelineContext 无 putAccumulated 方法），此处同步到 accumulatedData
        // 供 QualityGroup 读取后传播到 harness_close_loop 事件 (修复 finalScore=0.0 问题)
        try {
            Object fourSepScore = pipelineResult.getExtension("fourSepEnhancedScore");
            if (fourSepScore instanceof Number) {
                context.putAccumulated("score", ((Number) fourSepScore).doubleValue());
            }
        } catch (Exception ignored) {
            // 兜底防御
        }
    }

    /**
     * StepResult → PipelineResult
     */
    public static PipelineResult toPipelineResult(StepResult previousResult) {
        if (previousResult == null || previousResult.getData() == null) {
            return PipelineResult.success();
        }
        PipelineResult result = PipelineResult.success();
        Map<String, Object> data = previousResult.getData();
        if (data.containsKey("intent")) result.setIntent((String) data.get("intent"));
        if (data.containsKey("componentType")) result.setComponentType((String) data.get("componentType"));
        if (data.containsKey("moduleName")) result.setModuleName((String) data.get("moduleName"));
        if (data.containsKey("caption")) result.setCaption((String) data.get("caption"));
        if (data.containsKey("fields")) {
            @SuppressWarnings("unchecked")
            List<String> fields = (List<String>) data.get("fields");
            result.setFields(fields);
        }
        if (data.containsKey("genJson")) result.setGenJson((String) data.get("genJson"));
        if (data.containsKey("confidence")) result.setConfidence((Double) data.get("confidence"));
        // ★★★ Loop修复#14 (2026-07-28): 从StepResult.data恢复EntityResult专有字段
        if (data.containsKey("fieldEnglishNames") && data.get("fieldEnglishNames") instanceof List) {
            @SuppressWarnings("unchecked")
            List<String> fieldEnglishNames = (List<String>) data.get("fieldEnglishNames");
            result.getEntityResult().setFieldEnglishNames(fieldEnglishNames);
        }
        if (data.containsKey("fieldTypes") && data.get("fieldTypes") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, String> fieldTypes = (Map<String, String>) data.get("fieldTypes");
            result.getEntityResult().setFieldTypes(fieldTypes);
        }
        if (data.containsKey("moduleEnglishName")) {
            result.getEntityResult().setModuleEnglishName((String) data.get("moduleEnglishName"));
        }
        if (data.containsKey("apiBaseUrl")) {
            result.getEntityResult().setApiBaseUrl((String) data.get("apiBaseUrl"));
        }
        return result;
    }

    // ===== 辅助方法 =====

    /**
     * 从 PipelineResult 强类型字段提取数据到 Map（供 StepResult.data 使用）
     */
    private Map<String, Object> extractData(PipelineResult result) {
        Map<String, Object> data = new HashMap<>();
        // IntentResult
        if (result.getIntent() != null) data.put("intent", result.getIntent());
        data.put("confidence", result.getConfidence());
        // EntityResult
        if (result.getComponentType() != null) data.put("componentType", result.getComponentType());
        if (result.getModuleName() != null) data.put("moduleName", result.getModuleName());
        if (result.getCaption() != null) data.put("caption", result.getCaption());
        if (result.getFields() != null) data.put("fields", result.getFields());
        if (result.getEntities() != null && !result.getEntities().isEmpty()) {
            data.put("entities", result.getEntities());
        }
        if (result.getSystemName() != null) data.put("systemName", result.getSystemName());
        // ★★★ Loop修复#14 (2026-07-28): 提取EntityResult专有字段到StepResult.data
        // 确保组内步骤间传递不丢失
        if (result.getEntityResult().getFieldEnglishNames() != null
                && !result.getEntityResult().getFieldEnglishNames().isEmpty()) {
            data.put("fieldEnglishNames", result.getEntityResult().getFieldEnglishNames());
        }
        if (result.getEntityResult().getFieldTypes() != null
                && !result.getEntityResult().getFieldTypes().isEmpty()) {
            data.put("fieldTypes", result.getEntityResult().getFieldTypes());
        }
        if (result.getEntityResult().getModuleEnglishName() != null) {
            data.put("moduleEnglishName", result.getEntityResult().getModuleEnglishName());
        }
        if (result.getEntityResult().getApiBaseUrl() != null) {
            data.put("apiBaseUrl", result.getEntityResult().getApiBaseUrl());
        }
        // DesignResult
        if (result.getGenJson() != null) data.put("genJson", result.getGenJson());
        if (result.getStyleJson() != null) data.put("styleJson", result.getStyleJson());
        if (result.getDesignerResult() != null) data.put("designerResult", result.getDesignerResult());
        if (result.getEvents() != null && !result.getEvents().isEmpty()) {
            data.put("events", result.getEvents());
        }
        if (result.getActions() != null && !result.getActions().isEmpty()) {
            data.put("actions", result.getActions());
        }
        // IntegrationResult
        if (result.getIntegrationResultData() != null) data.put("integrationResult", result.getIntegrationResultData());
        // ★ NPE防护: getIntegrationResult() 可能为null
        if (result.getIntegrationResult() != null
                && result.getIntegrationResult().getSubModules() != null
                && !result.getIntegrationResult().getSubModules().isEmpty()) {
            data.put("subModules", result.getIntegrationResult().getSubModules());
        }
        data.put("isMultiModule", result.isMultiModule());
        // Extensions
        if (result.getExtensions() != null && !result.getExtensions().isEmpty()) {
            data.put("extensions", result.getExtensions());
        }
        data.put("success", result.isSuccess());
        return data;
    }

    /**
     * 安全地将 Object 转为 String，null 返回 null
     */
    public static String asString(Object obj) {
        return obj != null ? obj.toString() : null;
    }

    /**
     * ★★★ Loop#18 (2026-07-28): 配置驱动步骤元数据 — 从pipeline-step-metadata.json加载
     * 替代4组switch-case硬编码(inferGroupId/mapFailureStrategy/inferProducedOutputs/inferRequiredInputs)
     */
    private static volatile Map<String, StepMetadata> stepMetadataMap = null;
    private static volatile boolean stepMetadataLoadAttempted = false;

    /** 步骤元数据 — 对应pipeline-step-metadata.json中的steps.{stepName} */
    private static class StepMetadata {
        String groupId;
        String failureStrategy;
        List<String> producedOutputs;
        List<String> requiredInputs;
    }

    /** 加载步骤元数据配置 */
    private static synchronized void ensureStepMetadataLoaded() {
        if (stepMetadataLoadAttempted) return;
        stepMetadataLoadAttempted = true;
        try {
            var is = PipelineStepAdapter.class.getClassLoader()
                .getResourceAsStream("pipeline-step-metadata.json");
            if (is == null) {
                log.warn("[PipelineStepAdapter] pipeline-step-metadata.json not found, using hardcoded logic");
                return;
            }
            String json = new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            is.close();
            JSONObject config = JSON.parseObject(json);
            JSONObject steps = config.getJSONObject("steps");
            if (steps == null || steps.isEmpty()) {
                log.warn("[PipelineStepAdapter] steps empty in config, using hardcoded logic");
                return;
            }
            Map<String, StepMetadata> map = new HashMap<>();
            for (String stepName : steps.keySet()) {
                JSONObject s = steps.getJSONObject(stepName);
                StepMetadata meta = new StepMetadata();
                meta.groupId = s.getString("groupId");
                meta.failureStrategy = s.getString("failureStrategy");
                meta.producedOutputs = s.getJSONArray("producedOutputs") != null
                    ? s.getJSONArray("producedOutputs").toJavaList(String.class) : Collections.emptyList();
                meta.requiredInputs = s.getJSONArray("requiredInputs") != null
                    ? s.getJSONArray("requiredInputs").toJavaList(String.class) : Collections.emptyList();
                map.put(stepName, meta);
            }
            stepMetadataMap = map;
            log.info("[PipelineStepAdapter] Loaded {} step metadata entries from config", map.size());
        } catch (Exception e) {
            log.warn("[PipelineStepAdapter] Failed to load pipeline-step-metadata.json: {}", e.getMessage());
        }
    }

    /** 从配置获取步骤元数据，fallback到null */
    private static StepMetadata getStepMetadata(String stepName) {
        ensureStepMetadataLoaded();
        return stepMetadataMap != null ? stepMetadataMap.get(stepName) : null;
    }

    /**
     * 将 stepName 映射到场景组归属
     */
    public static String inferGroupId(String stepName) {
        if (stepName == null) {
            log.warn("[PipelineStepAdapter] inferGroupId called with null stepName, returning null");
            return null;
        }
        // ★ Loop#18: 优先从配置获取
        StepMetadata meta = getStepMetadata(stepName);
        if (meta != null && meta.groupId != null) {
            return meta.groupId;
        }
        // fallback到硬编码
        switch (stepName) {
            case "intent_classification":
            case "entity_extraction":
            case "entity_resolution":
            case "system_design":
            case "entity_design":
                return SceneGroupId.UNDERSTAND;
            case "module_decomposition":
            case "form_template_enhance":
                return SceneGroupId.DESIGN;
            case "design_stage_bridge":
                return SceneGroupId.GENERATE;
            case "config_generation":
            case "design_bridge":
            case "skill_execution":
                return SceneGroupId.GENERATE;
            case "llm_fallback":
            case "cls_audit":
            case "cls_validation":
            case "four_separation_enhanced":
            case "designer_test_harness":
                return SceneGroupId.QUALITY;
            case "project_integration":
            case "module_integration":
            case "application_aggregation":
                return SceneGroupId.INTEGRATE;
            default:
                log.warn("[PipelineStepAdapter] inferGroupId: unmapped stepName='{}', returning null", stepName);
                return null;
        }
    }

    /**
     * 将 stepName 映射到 FailureStrategy
     */
    private static FailureStrategy mapFailureStrategy(String stepName) {
        // ★ Loop#18: 优先从配置获取
        StepMetadata meta = getStepMetadata(stepName);
        if (meta != null && meta.failureStrategy != null) {
            try { return FailureStrategy.valueOf(meta.failureStrategy); } catch (IllegalArgumentException ignored) {}
        }
        // fallback到硬编码
        switch (stepName) {
            case "system_design":
            case "llm_fallback":
            case "project_integration":
                return FailureStrategy.FATAL;
            case "intent_classification":
            case "entity_extraction":
            case "module_decomposition":
            case "config_generation":
            case "cls_validation":
            case "module_integration":
                return FailureStrategy.RECOVERABLE;
            case "entity_resolution":
            case "design_bridge":
            case "cls_audit":
            case "design_stage_bridge":
            default:
                return FailureStrategy.SKIPABLE;
        }
    }

    /**
     * 推断步骤产出物
     */
    private static List<String> inferProducedOutputs(String stepName) {
        // ★ Loop#18: 优先从配置获取
        StepMetadata meta = getStepMetadata(stepName);
        if (meta != null && meta.producedOutputs != null && !meta.producedOutputs.isEmpty()) {
            return new ArrayList<>(meta.producedOutputs);
        }
        // fallback到硬编码
        List<String> outputs = new ArrayList<>();
        switch (stepName) {
            case "intent_classification":
                Collections.addAll(outputs, "intent", "buildLevel", "sceneType");
                break;
            case "entity_extraction":
                Collections.addAll(outputs, "entities", "componentType", "fields");
                break;
            case "entity_resolution":
                Collections.addAll(outputs, "moduleEnglishName", "fieldEnglishNames");
                break;
            case "system_design":
                Collections.addAll(outputs, "systemDesignDoc", "systemType", "shouldDecompose");
                break;
            case "module_decomposition":
                outputs.add("moduleSpecs");
                break;
            case "config_generation":
                outputs.add("genJson");
                break;
            case "design_bridge":
                outputs.add("designerResult");
                break;
            case "llm_fallback":
                outputs.add("llmFallbackApplied");
                break;
            case "cls_audit":
                outputs.add("clsAuditResult");
                break;
            case "cls_validation":
                outputs.add("clsValidationResult");
                break;
            case "project_integration":
                outputs.add("integrationResult");
                break;
            case "module_integration":
                Collections.addAll(outputs, "menus", "fkReferences", "m2mAssociations");
                break;
        }
        return outputs;
    }

    /**
     * 推断步骤所需输入
     */
    private static List<String> inferRequiredInputs(String stepName) {
        // ★ Loop#18: 优先从配置获取
        StepMetadata meta = getStepMetadata(stepName);
        if (meta != null && meta.requiredInputs != null && !meta.requiredInputs.isEmpty()) {
            return new ArrayList<>(meta.requiredInputs);
        }
        // fallback到硬编码
        List<String> inputs = new ArrayList<>();
        switch (stepName) {
            case "entity_extraction":
                inputs.add("intent");
                break;
            case "entity_resolution":
                inputs.add("entities");
                break;
            case "module_decomposition":
                Collections.addAll(inputs, "intent", "entities", "systemDesignDoc");
                break;
            case "config_generation":
                Collections.addAll(inputs, "intent", "entities", "moduleSpecs");
                break;
            case "design_bridge":
                inputs.add("genJson");
                break;
            case "cls_audit":
                inputs.add("genJson");
                break;
            case "cls_validation":
                Collections.addAll(inputs, "genJson", "clsAuditResult");
                break;
            case "project_integration":
                inputs.add("genJson");
                break;
            case "module_integration":
                inputs.add("integrationResult");
                break;
        }
        return inputs;
    }
}
