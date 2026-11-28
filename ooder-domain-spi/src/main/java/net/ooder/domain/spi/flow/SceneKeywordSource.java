package net.ooder.domain.spi.flow;

import java.util.Collections;
import java.util.Set;

/**
 * ★ 2026-10-07（契约迁址 + 去业务命名）：**场景/流程关键词来源端口（SPI）** —— 原
 * {@code net.ooder.scene.spi.flow.SceneKeywordSource}。
 *
 * <h3>为什么需要它</h3>
 * <p>宿主路由器（{@code StudioChatRouter}）与附件自动启动器（{@code AttachmentFlowAutoLauncher}）
 * 需要业务域的"启动分支分类词表 / 场景白名单 / 场景级意图词"，原由宿主静态持有
 * （内含业务域兜底词）——构成"宿主 → 业务数据"的硬编码耦合。</p>
 *
 * <h3>★ 去业务命名（2026-10-07）</h3>
 * <p>原契约方法直接以业务供应商命名（{@code youchengImportHints()} / {@code dingtalkImportHints()}），
 * 使 A 平台基线的**接口签名**即持有业务身份。现改为**中性键值对形态**：</p>
 * <pre>
 *   importSourceKeys()          // 本实现支持哪些"导入源键"（键值由业务方自持，如 youcheng / dingtalk）
 *   importHints(sourceKey)      // 取该源的导入词表
 * </pre>
 * <p>业务键（{@code "youcheng"} 等）作为**数据**留在业务实现里，宿主只做透明的枚举与透传，
 * 不再在任何 A 层类中出现业务身份。</p>
 *
 * <h3>契约口径</h3>
 * <ul>
 *   <li>宿主只依赖本接口；<b>能力缺席时降级</b>（返回空集合，调用方按缺席跳过该分支）；</li>
 *   <li>多个业务模块可各自提供实现，宿主侧解析时**取并集**；</li>
 *   <li>实现方：{@code ooder-biz-finance} 的 {@code FinanceKeywordSource}；</li>
 *   <li>「机制留、数据走」：JSON 装载机制可留在宿主，业务词表数据由业务实现提供。</li>
 * </ul>
 *
 * <p>本接口零依赖（仅 JDK），由 {@code ooder-domain-spi} 模块承载。</p>
 */
public interface SceneKeywordSource {

    /** 知识问答/纯咨询词（命中即"不启动引擎主链"，走通用问答）。 */
    Set<String> knowledgeHints();

    /**
     * 本实现支持的**导入源键**集合（键名由业务方自持，宿主只作透明枚举/透传）。
     *
     * @return 源键集合；无 → 空集合
     */
    default Set<String> importSourceKeys() {
        return Collections.emptySet();
    }

    /**
     * 某导入源对应的**导入词表**。
     *
     * @param sourceKey 导入源键（须为 {@link #importSourceKeys()} 的成员）
     * @return 该源的导入词；未知源 / 能力缺席 → 空集合
     */
    default Set<String> importHints(String sourceKey) {
        return Collections.emptySet();
    }

    /** 已建模 query 分支的场景集。 */
    Set<String> queryBranchScenes();

    /** 已建模 sync 分支的场景集。 */
    Set<String> syncBranchScenes();

    /** 场景路由词（fallbackRouting）。 */
    Set<String> sceneRoutingKeys(String sceneId);

    /** 场景上传/生成驱动词（upload）。 */
    Set<String> sceneUploadKeys(String sceneId);

    /** 场景内容特征词（contentIndicators）。 */
    Set<String> sceneContentIndicators(String sceneId);

    /** 场景知识问答指示词（knowledgeIndicators）。 */
    Set<String> sceneKnowledgeIndicators(String sceneId);

    /**
     * 【可选】业务域声明的**过泛裸词**：命中时按"基础组件需求"处理（交架构管线），
     * 避免业务域内的泛词被误当作业务意图。默认无贡献（返回空集合）。
     */
    default Set<String> genericKeywords() {
        return Collections.emptySet();
    }
}
