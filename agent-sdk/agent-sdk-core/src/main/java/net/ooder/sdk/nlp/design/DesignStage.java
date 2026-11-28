package net.ooder.sdk.nlp.design;

/**
 * 分级设计阶段接口
 *
 * <p>用于 NlpDesignOrchestrator 编排的5个Stage（意图理解→实体建模→模块架构→四分离→组装校验），
 * 与 NlpPipelineStep 解耦，避免被 NlpPipeline 误发现执行。</p>
 *
 * <p>Stage 的执行上下文为 DesignStageContext，包含 LlmProvider 和前序 Stage 结果。</p>
 */
public interface DesignStage {

    /**
     * 获取阶段名称
     */
    String getStageName();

    /**
     * 获取阶段编号(1-5)
     */
    int getStageOrder();

    /**
     * 执行阶段
     *
     * @param context 设计阶段上下文
     * @return 阶段结果
     */
    DesignStageResult<?> execute(DesignStageContext context);

    /**
     * 是否启用
     */
    boolean isEnabled(DesignStageContext context);
}
