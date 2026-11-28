package net.ooder.scene.action.executor;

import java.util.Map;

/**
 * SVG深度设计动作执行器接口
 *
 * <p>定义SVG深度设计的核心业务逻辑接口，由 ooder-pro 模块提供具体实现。
 * scene-engine 中的 SvgDesignActions 通过此接口委托实际业务逻辑。</p>
 *
 * <p>注意：SVG设计流程与ChatScene的phase跟踪和对话状态深度耦合，
 * 当前实现为stub，实际执行仍由ChatScene的FC Loop完成。</p>
 */
public interface SvgDesignActionExecutor {

    /**
     * 阶段1: 自由构建SVG图形
     *
     * @param description     图形描述
     * @param preferredFormat 首选输出格式
     * @return 构建结果
     */
    Map<String, Object> freeGenerate(String description, String preferredFormat);

    /**
     * 阶段2: 语义提取
     *
     * @param modelOutput LLM生成的图形输出
     * @param diagramType 图形类型
     * @return 提取结果
     */
    Map<String, Object> semanticExtract(String modelOutput, String diagramType);

    /**
     * 阶段3: OODER体系转换
     *
     * @param semantics  图形语义JSON
     * @param diagramType 图形类型
     * @param theme      主题
     * @return 转换结果
     */
    Map<String, Object> ooderConvert(String semantics, String diagramType, String theme);

    /**
     * 阶段4: 四分离合规检测
     *
     * @param ooderConfig OODER配置JSON
     * @param diagramType 图形类型
     * @return 审计结果
     */
    Map<String, Object> fourSeparationAudit(String ooderConfig, String diagramType);

    /**
     * 合规修正
     *
     * @param ooderConfig 待修正的OODER配置
     * @param violations  违规项JSON
     * @param iteration   迭代轮次
     * @return 修正结果
     */
    Map<String, Object> complianceRefine(String ooderConfig, String violations, int iteration);

    /**
     * 获取SVG模板
     *
     * @param diagramType 图形类型
     * @param theme       主题
     * @return 模板配置
     */
    Map<String, Object> getTemplate(String diagramType, String theme);
}
