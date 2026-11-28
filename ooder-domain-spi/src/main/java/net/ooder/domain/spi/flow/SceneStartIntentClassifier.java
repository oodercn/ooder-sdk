package net.ooder.domain.spi.flow;

/**
 * ★ 2026-10-07（契约迁址 + 去业务命名）：**业务场景"启动意图"分类端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.flow.SceneStartIntentClassifier}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主 {@code StudioChatRouter} 在"快速路由命中业务场景"后，需按输入把启动意图细分
 * （主链 / 查询历史结果 / 各「导入源同步」分支），并为"场景卡片前缀『&lt;场景名&gt;：』"等口径兜底。
 * 该分类逻辑与三组业务提示词常量原硬编码在宿主 —— 构成"宿主 → 业务语义"的耦合。</p>
 *
 * <h3>★ 去业务命名（2026-10-07）</h3>
 * <p>返回值改为**不透明分支键**（opaque branch key）：契约不再枚举任何业务分支名，
 * 由业务实现自行定义并保证与流程定义（{@code definition.json} 的转移条件）一致。
 * 宿主只把它当作写入 {@code ctx.selectedBranch} 的字符串透传。</p>
 *
 * <p>与 {@code FastRouteContributor} 同范式：宿主只按接口调用，多实现时**取首个非 null 结果**；
 * 缺席即返回 {@code null}（宿主据此降级为"不启动引擎、ChatScene 直执行"）。</p>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface SceneStartIntentClassifier {

    /**
     * 分类启动意图。
     *
     * @param input            用户输入
     * @param sceneId          目标场景/流程 id（已经过"业务流程"判定）
     * @param sceneDisplayName 该场景的显示名（可为 null；业务实现用于识别"『&lt;场景名&gt;：』显式任务声明"）
     * @return **不透明分支键**（由业务实现定义，须与流程定义转移条件一致）；
     *         {@code null} = 不启动引擎（纯知识问答 / 无关输入 / 分支未建模）
     */
    String classify(String input, String sceneId, String sceneDisplayName);
}
