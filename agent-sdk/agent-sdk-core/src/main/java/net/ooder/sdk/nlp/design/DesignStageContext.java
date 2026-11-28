package net.ooder.sdk.nlp.design;

import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 分级设计阶段上下文
 *
 * <p>封装 Stage 执行所需的所有上下文信息，包括：
 * <ul>
 *   <li>PipelineContext - 原始 Pipeline 上下文</li>
 *   <li>LlmProvider - LLM 调用能力</li>
 *   <li>前序 Stage 结果</li>
 *   <li>累积的 PipelineResult</li>
 * </ul>
 * </p>
 */
public class DesignStageContext {

    private final PipelineContext pipelineContext;
    private final LlmProvider llmProvider;
    private final Map<Integer, DesignStageResult<?>> stageResults = new HashMap<>();
    private PipelineResult pipelineResult;
    private String query;

    public DesignStageContext(PipelineContext pipelineContext, LlmProvider llmProvider) {
        this.pipelineContext = pipelineContext;
        this.llmProvider = llmProvider;
        this.pipelineResult = PipelineResult.success();
        this.query = pipelineContext != null ? pipelineContext.getQuery() : null;
    }

    public DesignStageContext(String query, LlmProvider llmProvider) {
        this.pipelineContext = new PipelineContext();
        this.pipelineContext.setQuery(query);
        this.llmProvider = llmProvider;
        this.pipelineResult = PipelineResult.success();
        this.query = query;
    }

    // ===== Getters =====

    public PipelineContext getPipelineContext() {
        return pipelineContext;
    }

    public LlmProvider getLlmProvider() {
        return llmProvider;
    }

    public PipelineResult getPipelineResult() {
        return pipelineResult;
    }

    public void setPipelineResult(PipelineResult pipelineResult) {
        this.pipelineResult = pipelineResult;
    }

    public String getQuery() {
        return query;
    }

    public void setQuery(String query) {
        this.query = query;
    }

    public String getSceneId() {
        return pipelineContext != null ? pipelineContext.getSceneId() : null;
    }

    public String getUserId() {
        return pipelineContext != null ? pipelineContext.getUserId() : null;
    }

    public String getSessionId() {
        return pipelineContext != null ? pipelineContext.getEnvironment().getSseId() : null;
    }

    public Map<String, Object> getMetadata() {
        return pipelineContext != null ? pipelineContext.getExtensions() : new HashMap<>();
    }

    public List<Object> getConversationHistory() {
        return pipelineContext != null ? pipelineContext.getConversationHistory() : new ArrayList<>();
    }

    /**
     * 兼容旧代码的对话历史访问（返回 Map 格式）
     * 新代码应直接使用 getConversationHistory()
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, String>> getConversationHistoryAsMaps() {
        List<Object> raw = getConversationHistory();
        List<Map<String, String>> result = new ArrayList<>();
        for (Object item : raw) {
            if (item instanceof Map) {
                Map<String, String> converted = new HashMap<>();
                for (Map.Entry<?, ?> entry : ((Map<?, ?>) item).entrySet()) {
                    converted.put(String.valueOf(entry.getKey()), entry.getValue() != null ? String.valueOf(entry.getValue()) : "");
                }
                result.add(converted);
            }
        }
        return result;
    }

    // ===== Stage Results =====

    /**
     * 保存 Stage 结果
     */
    public void putStageResult(int stageOrder, DesignStageResult<?> result) {
        stageResults.put(stageOrder, result);
    }

    /**
     * 获取指定 Stage 的结果
     */
    @SuppressWarnings("unchecked")
    public <T> DesignStageResult<T> getStageResult(int stageOrder) {
        return (DesignStageResult<T>) stageResults.get(stageOrder);
    }

    /**
     * 获取所有 Stage 结果
     */
    public Map<Integer, DesignStageResult<?>> getAllStageResults() {
        return new HashMap<>(stageResults);
    }

    /**
     * 获取前一个 Stage 的结果
     */
    public DesignStageResult<?> getPreviousStageResult(int currentStageOrder) {
        return stageResults.get(currentStageOrder - 1);
    }

    /**
     * 类型安全地获取指定 Stage 的数据
     * 替代 pipelineResult.getMetadata().get("entityDesign") 等弱类型访问
     *
     * @param stageOrder Stage 序号 (1-5)
     * @param type 期望的数据类型
     * @return 类型安全的 Stage 数据，不存在或类型不匹配返回 null
     */
    @SuppressWarnings("unchecked")
    public <T> T getStageData(int stageOrder, Class<T> type) {
        DesignStageResult<?> result = stageResults.get(stageOrder);
        if (result == null || result.getData() == null) return null;
        if (type.isInstance(result.getData())) return (T) result.getData();
        return null;
    }
}
