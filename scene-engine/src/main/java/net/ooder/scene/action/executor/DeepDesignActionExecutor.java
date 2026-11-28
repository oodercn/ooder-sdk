package net.ooder.scene.action.executor;

import java.util.Map;

/**
 * 深度设计动作执行器接口
 *
 * <p>定义深度设计的核心业务逻辑接口，由 ooder-pro 模块提供具体实现。
 * scene-engine 中的 DeepDesignActions 通过此接口委托实际业务逻辑。</p>
 *
 * <p>注意：深度设计流程与ChatScene的phase跟踪和对话状态深度耦合，
 * 当前实现为stub，实际执行仍由ChatScene的FC Loop完成。</p>
 */
public interface DeepDesignActionExecutor {

    /**
     * 自由构建深度设计模块
     *
     * @param description 页面描述
     * @param layoutType  布局类型
     * @return 构建结果
     */
    Map<String, Object> generate(String description, String layoutType);

    /**
     * 四分离合规检测
     *
     * @param code      待检测的代码
     * @param className 类名
     * @param intent    用户意图类型
     * @return 审计结果
     */
    Map<String, Object> fourSeparationAudit(String code, String className, String intent);

    /**
     * NlpModule结构化审计
     *
     * @param code      待检测的代码
     * @param className 类名
     * @param intent    用户意图类型
     * @return 审计结果
     */
    Map<String, Object> nlpModuleAudit(String code, String className, String intent);

    /**
     * 合规修正
     *
     * @param code                待修正的代码
     * @param violations          违规项JSON
     * @param iteration           迭代轮次
     * @param forgottenComponents 遗忘组件JSON
     * @param downgradeItems      降级组件JSON
     * @return 修正结果
     */
    Map<String, Object> complianceRefine(String code, String violations, int iteration,
                                          String forgottenComponents, String downgradeItems);

    /**
     * 获取布局模板
     *
     * @param layoutType 布局类型
     * @param theme      主题
     * @return 模板配置
     */
    Map<String, Object> getLayoutTemplate(String layoutType, String theme);
}
