package net.ooder.scene.step;

import net.ooder.sdk.nlp.pipeline.NlpPipelineStep;
import net.ooder.sdk.nlp.context.PipelineContext;
import net.ooder.sdk.nlp.context.PipelineResult;

/**
 * Entity设计步骤 - Designer模式专用
 *
 * 在ConfigGeneration(30)之前执行，专门获取Entity的PK/FK/索引/校验等设计信息。
 * 仅在designer模式下触发，用于增强LLM对Entity层面的设计理解。
 *
 * 触发条件（明确的边界定义）：
 * 1. workMode == "designer"
 * 2. llmMeta中缺少以下任一Entity设计信息：
 *    - primaryKey 定义
 *    - 字段 nullable/length 约束
 *    - 外键关联关系
 * 3. 组件类型为CRUD型（Grid/Form/Gallery/Tree）时触发
 *    展示型（Chart/SVG/DIC）不触发
 *
 * 不触发条件：
 * - workMode != "designer"
 * - 已有完整的Entity设计信息（从已有.cls逆向提取时）
 * - 展示型组件
 */
public class EntityDesignStep implements NlpPipelineStep {

    @Override
    public String getStepName() {
        return "rad-entity-design";
    }

    @Override
    public int getOrder() {
        return 16; // Between IntentResolution(15) and EntityExtraction(20), was conflicting at 15
    }

    @Override
    public PipelineResult execute(PipelineContext context, PipelineResult previousResult) {
        // TODO: 实现Entity设计增强逻辑
        // 1. 检查llmMeta中是否缺少Entity设计信息
        // 2. 如缺少，构建Entity设计提示词，调用LLM获取
        // 3. 将Entity设计信息注入llmMeta.entities
        return previousResult;
    }

    @Override
    public boolean isEnabled(PipelineContext context) {
        // TODO: Entity设计增强逻辑尚未实现
        return false; // Disabled until implementation is complete
    }
}
