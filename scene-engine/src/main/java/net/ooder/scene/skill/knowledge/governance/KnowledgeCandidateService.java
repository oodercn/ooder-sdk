package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;

import java.util.List;
import java.util.Map;

/**
 * 知识候选池状态机服务 —— 数据飞轮「审核闸门」的执行者。
 *
 * <p>为什么需要它：任何 LLM 产出（流程归档提炼 / 对话沉淀 / 上传 / 手工）都必须先入候选池，
 * 经人工审核后才成为正式知识。若允许直接写库，知识库会被低质/臆造内容污染且无法追溯。
 * 本服务把「提交 → 去重 → 审核 → 发布 → 过期」这条状态机固化为单一入口。</p>
 *
 * <p>状态机（与 {@link KnowledgeCandidate} 常量一致）：</p>
 * <pre>
 *            ┌──────── 修改后再提 ────────┐
 *            ▼                            │
 * [提交] → PENDING ─审核通过→ APPROVED ─发布→ PUBLISHED
 *             │  │                            │
 *             │  └─审核拒绝→ REJECTED ─(可修订)─┘
 *             └─超时→ EXPIRED
 * </pre>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.2 / §2.3。
 * 持久化由 {@link KbGovernanceStore} 承担；发布动作委托 {@code KnowledgeBaseService}。</p>
 *
 * @author ooder
 * @since 2.4 (T1-2)
 */
public interface KnowledgeCandidateService {

    /** 默认语义去重阈值（相似度 ≥ 该值判为重复候选） */
    double DEFAULT_DEDUP_THRESHOLD = 0.92;

    /** 审核动作：采纳 */
    String ACTION_APPROVE = "approve";

    /** 审核动作：拒绝 */
    String ACTION_REJECT = "reject";

    /**
     * 提交候选（统一入口）。
     *
     * <p>副作用：① 补齐 candidateId/时间戳；② 强制 state=PENDING（拒绝外部直接塞终态）；
     * ③ 执行语义去重并把结果写入 {@code dedupInfo}。去重不可用（知识服务未装配/未指定 kbId）时
     * 会在 {@code dedupInfo} 中标记 {@code checked=false} 与原因，**不阻断提交**。</p>
     *
     * @param candidate      候选（title/content 必填）
     * @param dedupThreshold 去重阈值；null 用 {@link #DEFAULT_DEDUP_THRESHOLD}
     * @return 落库后的候选
     */
    KnowledgeCandidate submit(KnowledgeCandidate candidate, Double dedupThreshold);

    /**
     * 按 ID 查候选。
     *
     * @param candidateId 候选 ID
     * @return 候选，不存在返回 null
     */
    KnowledgeCandidate get(String candidateId);

    /**
     * 按状态列候选（审核队列）。
     *
     * @param state 状态；为空则返回全部
     * @return 候选列表（按创建时间倒序）
     */
    List<KnowledgeCandidate> listByState(String state);

    /**
     * 按目标知识库列候选。
     *
     * @param kbId 知识库 ID
     * @return 候选列表
     */
    List<KnowledgeCandidate> listByKb(String kbId);

    /**
     * 审核候选。
     *
     * @param candidateId    候选 ID
     * @param action         {@link #ACTION_APPROVE} / {@link #ACTION_REJECT}
     * @param reviewer       审核人
     * @param comment        审核意见（可空）
     * @param targetKbId     目标知识库（approve 时可空 = 沿用候选自带 kbId）
     * @param modifiedFields 审核时的修订内容（可空），支持 title/content/summary/tags
     * @return 审核后的候选
     */
    KnowledgeCandidate review(String candidateId, String action, String reviewer, String comment,
                              String targetKbId, Map<String, Object> modifiedFields);

    /**
     * 发布候选为正式知识。
     *
     * <p>前置条件：候选处于 APPROVED 且已确定 kbId，且知识库服务可用；任一不满足**抛出异常**
     * （不静默跳过 —— 发布失败必须让调用方看见）。</p>
     *
     * @param candidateId 候选 ID
     * @param reviewer    操作人（写入血缘）
     * @return 发布生成的文档
     */
    Document publish(String candidateId, String reviewer);

    /**
     * 过期清理：把停留超过给定时长的 PENDING 候选置为 EXPIRED。
     *
     * @param maxAgeMillis 最大停留时长（毫秒）
     * @return 被过期的候选数量
     */
    int expireStale(long maxAgeMillis);

    /**
     * 删除候选（仅用于纠错；已发布候选建议保留以维持血缘）。
     *
     * @param candidateId 候选 ID
     */
    void delete(String candidateId);

    /**
     * 飞轮漏斗统计。
     *
     * @return {@code {total, pending, approved, rejected, published, expired, publishRate}}
     */
    Map<String, Object> funnel();
}
