package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbGapReport;

import java.util.List;

/**
 * 知识缺口服务 —— 驱动「知识补录」闭环的入口。
 *
 * <p>当检索的最高相似度低于阈值（即知识库答不上来）时登记缺口；同一
 * {@code query + sceneId} 反复出现只累加 {@code occurrences}，从而暴露
 * 「用户反复问但知识库答不上来」的高价值补录点。</p>
 *
 * <p>状态机（与 {@link KbGapReport} 常量一致）：
 * {@code OPEN → DRAFTED（LLM 已起草候选）→ FILLED（候选已发布）}；{@code → CLOSED}（人工判定无需补录）。</p>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2 / §2.4。</p>
 *
 * @author ooder
 * @since 2.4 (T1-3)
 */
public interface KnowledgeGapService {

    /** 默认缺口阈值（相似度低于该值视为未命中） */
    double DEFAULT_GAP_THRESHOLD = 0.6;

    /**
     * 登记知识缺口（幂等聚合）。
     *
     * @param query         未命中的原始查询
     * @param sceneId       发生场景（可空）
     * @param topSimilarity 本次检索的最高相似度
     * @param threshold     判定阈值；null 用 {@link #DEFAULT_GAP_THRESHOLD}
     * @return 登记/累加后的缺口记录
     */
    KbGapReport report(String query, String sceneId, double topSimilarity, Double threshold);

    /**
     * 按 ID 查缺口。
     *
     * @param gapId 缺口 ID
     * @return 缺口，不存在返回 null
     */
    KbGapReport get(String gapId);

    /**
     * 按状态列缺口。
     *
     * @param state 状态；为空则返回全部
     * @return 缺口列表（按最近出现时间倒序）
     */
    List<KbGapReport> listByState(String state);

    /**
     * 高频缺口 TopN（按出现次数降序，次数相同按最近出现时间降序）。
     *
     * @param limit 条数上限
     * @return 缺口列表
     */
    List<KbGapReport> top(int limit);

    /**
     * 标记已起草候选（LLM 产出候选后回链）。
     *
     * @param gapId       缺口 ID
     * @param candidateId 候选 ID
     * @return 更新后的缺口
     */
    KbGapReport markDrafted(String gapId, String candidateId);

    /**
     * 标记已补录（候选发布完成后回链）。
     *
     * @param gapId 缺口 ID
     * @return 更新后的缺口
     */
    KbGapReport markFilled(String gapId);

    /**
     * 人工关闭缺口（判定无需补录）。
     *
     * @param gapId 缺口 ID
     * @return 更新后的缺口
     */
    KbGapReport close(String gapId);

    /**
     * 删除缺口。
     *
     * @param gapId 缺口 ID
     */
    void delete(String gapId);
}
