package net.ooder.sdk.scenario;

import net.ooder.sdk.nlp.context.PipelineContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 场景上下文 - 贯穿整个场景编排过程的统一上下文。
 * <p>
 * 承载 ScenarioStep 编排所需的全部状态，包括：
 * - PipelineContext 桥接字段（query/sceneId/userId 等）
 * - 场景组绑定、编排模式
 * - 步骤执行结果和累积数据
 *
 * @since 2.5.0
 */
public class ScenarioContext {

    // ===== PipelineContext 桥接字段 =====
    private String query;
    private String sceneId;
    private String userId;
    private String sessionId;
    private Map<String, Object> config = new HashMap<>();
    private Map<String, Object> metadata = new HashMap<>();
    private List<Map<String, String>> conversationHistory = new ArrayList<>();
    private Map<String, Object> previousResult;
    private boolean forceLlmAnalysis = false;
    private String llmIntensifyLevel = "normal";
    private String domainId;
    private String domainType;
    private String userSpace;
    private String rootPackage;

    // ===== Scenario 扩展字段 =====
    private String sceneGroupId;
    private OrchestrationPattern pattern;
    private Map<String, ScenarioStep.StepResult> stepResults = new HashMap<>();
    private Map<String, Object> accumulatedData = new HashMap<>();

    // ===== PipelineContext 桥接 =====
    private PipelineContext pipelineContext;

    public ScenarioContext() {}

    public ScenarioContext(String query, String sceneId, String userId) {
        this.query = query;
        this.sceneId = sceneId;
        this.userId = userId;
    }

    // ===== PipelineContext 桥接方法 =====

    public PipelineContext getPipelineContext() { return pipelineContext; }
    public void setPipelineContext(PipelineContext pipelineContext) { this.pipelineContext = pipelineContext; }

    /**
     * 便捷方法：从 ScenarioContext 构建 PipelineContext。
     * <p>
     * 如果已通过 setPipelineContext 设置了 pipelineContext，直接返回；
     * 否则从桥接字段构建一个新的 PipelineContext。
     */
    public PipelineContext toPipelineContext() {
        if (pipelineContext != null) {
            return pipelineContext;
        }

        PipelineContext ctx = new PipelineContext();
        ctx.setQuery(query);
        ctx.setSceneId(sceneId);
        ctx.setUserId(userId);
        ctx.getEnvironment().setSseId(sessionId);

        // config 映射到 PipelineContext 强类型字段
        if (config != null) {
            if (config.containsKey("projectName")) ctx.setProjectName(asString(config.get("projectName")));
            if (config.containsKey("autoSave")) ctx.setAutoSave(Boolean.TRUE.equals(config.get("autoSave")));
            if (config.containsKey("workMode")) ctx.setWorkMode(asString(config.get("workMode")));
            if (config.containsKey("buildLevel")) ctx.setBuildLevel(asString(config.get("buildLevel")));
            if (config.containsKey("designerOnly")) ctx.setDesignerOnly(Boolean.TRUE.equals(config.get("designerOnly")));
            if (config.containsKey("sceneGroupId")) ctx.setSceneGroupId(asString(config.get("sceneGroupId")));
            // 其余 config 字段存入 extensions
            for (Map.Entry<String, Object> entry : config.entrySet()) {
                String key = entry.getKey();
                if (!"projectName".equals(key) && !"autoSave".equals(key) && !"workMode".equals(key)
                    && !"buildLevel".equals(key) && !"designerOnly".equals(key) && !"sceneGroupId".equals(key)) {
                    ctx.putExtension(key, entry.getValue());
                }
            }
        }

        // ★ accumulatedData 降级: 当 config 中未设置时，从 accumulatedData 补充关键字段
        // 防止上游只写 accumulatedData 未写 config 时 PipelineContext 关键字段为 null
        if (ctx.getProjectName() == null && accumulatedData.containsKey("projectName")) {
            ctx.setProjectName(asString(accumulatedData.get("projectName")));
        }
        if (!ctx.isAutoSave() && Boolean.TRUE.equals(accumulatedData.get("autoSave"))) {
            ctx.setAutoSave(true);
        }
        if (ctx.getWorkMode() == null && accumulatedData.containsKey("workMode")) {
            ctx.setWorkMode(asString(accumulatedData.get("workMode")));
        }
        if (ctx.getBuildLevel() == null && accumulatedData.containsKey("buildLevel")) {
            ctx.setBuildLevel(asString(accumulatedData.get("buildLevel")));
        }
        if (!ctx.isDesignerOnly() && Boolean.TRUE.equals(accumulatedData.get("designerOnly"))) {
            ctx.setDesignerOnly(true);
        }
        if (ctx.getSceneGroupId() == null && accumulatedData.containsKey("sceneGroupId")) {
            ctx.setSceneGroupId(asString(accumulatedData.get("sceneGroupId")));
        }

        // ★ 意图与组件类型降级: 从 accumulatedData 补充 intent/componentType
        // 防止 SG-QUALITY 步骤（如 FourSeparationEnhanced/DesignerTestHarness）因 intent=null 被跳过
        try {
            if (ctx.getIntent() == null && accumulatedData.containsKey("intent")) {
                ctx.setIntent(asString(accumulatedData.get("intent")));
            }
            if (ctx.getComponentType() == null && accumulatedData.containsKey("componentType")) {
                ctx.setComponentType(asString(accumulatedData.get("componentType")));
            }
        } catch (Exception ignored) {
            // IntentResult 可能为 null，setIntent 会创建新的 IntentResult
        }

        // metadata → extensions
        if (metadata != null) {
            ctx.getExtensions().putAll(metadata);
        }

        // 对话历史
        if (conversationHistory != null) {
            ctx.setConversationHistory(new ArrayList<>(conversationHistory));
        }

        // 前一轮结果
        ctx.setPreviousResult(previousResult);

        // LLM 配置
        ctx.setForceLlmAnalysis(forceLlmAnalysis);
        ctx.setLlmIntensifyLevel(llmIntensifyLevel);
        ctx.setDomainId(domainId);
        ctx.setDomainType(domainType);
        ctx.getEnvironment().setUserSpace(userSpace);
        ctx.getEnvironment().setRootPackage(rootPackage);

        // 场景组
        if (sceneGroupId != null) {
            ctx.setSceneGroupId(sceneGroupId);
        }

        return ctx;
    }

    private static String asString(Object obj) {
        return obj != null ? obj.toString() : null;
    }

    // ===== 桥接字段 getter/setter =====

    public String getQuery() { return query; }
    public void setQuery(String query) { this.query = query; }

    public String getSceneId() { return sceneId; }
    public void setSceneId(String sceneId) { this.sceneId = sceneId; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }

    public Map<String, Object> getConfig() { return config; }
    public void setConfig(Map<String, Object> config) { this.config = config; }

    public Map<String, Object> getMetadata() { return metadata; }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public List<Map<String, String>> getConversationHistory() { return conversationHistory; }
    public void setConversationHistory(List<Map<String, String>> conversationHistory) { this.conversationHistory = conversationHistory; }

    public Map<String, Object> getPreviousResult() { return previousResult; }
    public void setPreviousResult(Map<String, Object> previousResult) { this.previousResult = previousResult; }

    public boolean isForceLlmAnalysis() { return forceLlmAnalysis; }
    public void setForceLlmAnalysis(boolean forceLlmAnalysis) { this.forceLlmAnalysis = forceLlmAnalysis; }

    public String getLlmIntensifyLevel() { return llmIntensifyLevel; }
    public void setLlmIntensifyLevel(String llmIntensifyLevel) { this.llmIntensifyLevel = llmIntensifyLevel; }

    public String getDomainId() { return domainId; }
    public void setDomainId(String domainId) { this.domainId = domainId; }

    public String getDomainType() { return domainType; }
    public void setDomainType(String domainType) { this.domainType = domainType; }

    public String getUserSpace() { return userSpace; }
    public void setUserSpace(String userSpace) { this.userSpace = userSpace; }

    public String getRootPackage() { return rootPackage; }
    public void setRootPackage(String rootPackage) { this.rootPackage = rootPackage; }

    public boolean hasDomain() {
        return domainId != null && !domainId.isEmpty();
    }

    // ===== Scenario 扩展方法 =====

    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }

    public OrchestrationPattern getPattern() { return pattern; }
    public void setPattern(OrchestrationPattern pattern) { this.pattern = pattern; }

    public Map<String, ScenarioStep.StepResult> getStepResults() { return stepResults; }

    public Map<String, Object> getAccumulatedData() { return accumulatedData; }

    /**
     * 记录步骤执行结果
     */
    public void putStepResult(String stepId, ScenarioStep.StepResult result) {
        stepResults.put(stepId, result);
        if (result.isSuccess() && result.getData() != null) {
            accumulatedData.putAll(result.getData());
        }
    }

    /**
     * 清除指定步骤的执行结果（同时清理 stepResults 和 accumulatedData 中的对应条目）
     * <p>用于质量验证循环重试时清理旧数据
     *
     * @param stepIds 需要清除的步骤ID列表
     */
    public void clearStepResults(String... stepIds) {
        for (String stepId : stepIds) {
            ScenarioStep.StepResult removed = stepResults.remove(stepId);
            if (removed != null && removed.getData() != null) {
                // 从 accumulatedData 中移除该步骤写入的 key
                for (String key : removed.getData().keySet()) {
                    accumulatedData.remove(key);
                }
            }
        }
    }

    /**
     * 获取指定步骤的执行结果
     */
    public ScenarioStep.StepResult getStepResult(String stepId) {
        return stepResults.get(stepId);
    }

    /**
     * 获取累积数据中的指定字段
     */
    @SuppressWarnings("unchecked")
    public <T> T getAccumulated(String key) {
        return (T) accumulatedData.get(key);
    }

    /**
     * 向累积数据中写入字段
     */
    public void putAccumulated(String key, Object value) {
        accumulatedData.put(key, value);
    }

    /**
     * 合并场景组执行结果到上下文
     */
    public void mergeGroupResult(ScenarioGroup.ScenarioGroupResult result) {
        if (result == null || !result.isSuccess()) return;
        if (result.getStepResults() != null) {
            stepResults.putAll(result.getStepResults());
        }
        if (result.getOutputData() != null) {
            accumulatedData.putAll(result.getOutputData());
        }
    }
}
