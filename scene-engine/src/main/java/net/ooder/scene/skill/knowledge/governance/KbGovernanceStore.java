package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbEvalRun;
import net.ooder.scene.skill.knowledge.KbGapReport;
import net.ooder.scene.skill.knowledge.KbHitLog;
import net.ooder.scene.skill.knowledge.KnowledgeCandidate;

import java.util.List;

/**
 * 知识治理存储 —— 候选池 / 缺口 / 评测 / 命中日志的统一持久化契约。
 *
 * <p>为什么独立于 {@link net.ooder.scene.skill.knowledge.persistence.KnowledgeRepository}：
 * 后者管理的是「已发布知识」（知识库 + 文档），而本接口管理的是「治理过程数据」
 * （待审核候选、未命中缺口、评测运行、检索命中日志）。两类数据生命周期与查询口径不同，
 * 独立契约可避免为候选池等实体去改动既有三套 Repository 实现（JSON/Memory/SQL）。</p>
 *
 * <p>设计依据：{@code docs/agent-workflow-kb-unified-design-20260914.md} §2.1.2。
 * 默认实现 {@link JsonKbGovernanceStore} 与 KB 存储共用同一 basePath 下的 {@code governance/} 子目录，
 * 因此无论 KB 主存储选 JSON/Memory/SQL，治理数据均可独立工作。</p>
 *
 * @author ooder
 * @since 2.4 (T1-1)
 */
public interface KbGovernanceStore {

    /** 初始化（加载存量数据、启动自动保存） */
    void initialize();

    /** 关闭（flush 未落盘数据、释放资源） */
    void close();

    /** 存储类型标识 */
    String getStorageType();

    // ==================== 候选池 ====================

    /**
     * 保存候选（新增或覆盖）。
     *
     * @param candidate 候选条目，{@code candidateId} 不可为空
     */
    void saveCandidate(KnowledgeCandidate candidate);

    /**
     * 按 ID 查候选。
     *
     * @param candidateId 候选 ID
     * @return 候选，不存在返回 null
     */
    KnowledgeCandidate findCandidateById(String candidateId);

    /**
     * 按状态查候选（审核队列口径）。
     *
     * @param state 状态，见 {@link KnowledgeCandidate#STATE_PENDING} 等；为空则返回全部
     * @return 候选列表（按创建时间倒序）
     */
    List<KnowledgeCandidate> findCandidatesByState(String state);

    /**
     * 按目标知识库查候选。
     *
     * @param kbId 知识库 ID
     * @return 候选列表（按创建时间倒序）
     */
    List<KnowledgeCandidate> findCandidatesByKb(String kbId);

    /**
     * 按来源查候选 —— 飞轮幂等用（同一流程实例重复归档不应重复产候选）。
     *
     * @param sourceType 来源类型，见 {@link KnowledgeCandidate#SOURCE_FLOW_ARCHIVE} 等
     * @param sourceRef  来源引用（processInstId / conversationId / filePath）
     * @return 候选列表
     */
    List<KnowledgeCandidate> findCandidatesBySource(String sourceType, String sourceRef);

    /**
     * 全部候选。
     *
     * @return 候选列表（按创建时间倒序）
     */
    List<KnowledgeCandidate> findAllCandidates();

    /**
     * 删除候选。
     *
     * @param candidateId 候选 ID
     */
    void deleteCandidate(String candidateId);

    /**
     * 统计某状态候选数量（飞轮漏斗报表用）。
     *
     * @param state 状态；为空则统计全部
     * @return 数量
     */
    int countCandidatesByState(String state);

    // ==================== 知识缺口 ====================

    /**
     * 保存缺口（新增或覆盖，含 occurrences 累加后的结果）。
     *
     * @param gap 缺口记录，{@code gapId} 不可为空
     */
    void saveGap(KbGapReport gap);

    /**
     * 按 ID 查缺口。
     *
     * @param gapId 缺口 ID
     * @return 缺口，不存在返回 null
     */
    KbGapReport findGapById(String gapId);

    /**
     * 按「查询 + 场景」查缺口 —— 同 query 聚合累加的判定依据。
     *
     * @param query   原始查询
     * @param sceneId 场景 ID（可为空）
     * @return 缺口，不存在返回 null
     */
    KbGapReport findGapByQueryAndScene(String query, String sceneId);

    /**
     * 按状态查缺口。
     *
     * @param state 状态，见 {@link KbGapReport#STATE_OPEN} 等；为空则返回全部
     * @return 缺口列表（按最近出现时间倒序）
     */
    List<KbGapReport> findGapsByState(String state);

    /**
     * 全部缺口。
     *
     * @return 缺口列表（按最近出现时间倒序）
     */
    List<KbGapReport> findAllGaps();

    /**
     * 删除缺口。
     *
     * @param gapId 缺口 ID
     */
    void deleteGap(String gapId);

    // ==================== 评测运行 ====================

    /**
     * 保存评测运行。
     *
     * @param run 评测运行，{@code runId} 不可为空
     */
    void saveEvalRun(KbEvalRun run);

    /**
     * 按 ID 查评测运行。
     *
     * @param runId 运行 ID
     * @return 评测运行，不存在返回 null
     */
    KbEvalRun findEvalRunById(String runId);

    /**
     * 按知识库查评测运行。
     *
     * @param kbId 知识库 ID
     * @return 评测运行列表（按创建时间倒序）
     */
    List<KbEvalRun> findEvalRunsByKb(String kbId);

    /**
     * 全部评测运行。
     *
     * @return 评测运行列表（按创建时间倒序）
     */
    List<KbEvalRun> findAllEvalRuns();

    // ==================== 命中日志 ====================

    /**
     * 保存命中日志（超出保留上限时淘汰最旧记录）。
     *
     * @param hitLog 命中日志，{@code hitId} 不可为空
     */
    void saveHitLog(KbHitLog hitLog);

    /**
     * 按助手消息 ID 查命中日志 —— 反馈桥接的主查询路径。
     *
     * @param messageId 助手消息 ID
     * @return 命中日志，不存在返回 null
     */
    KbHitLog findHitLogByMessageId(String messageId);

    /**
     * 按会话查命中日志。
     *
     * @param conversationId 会话 ID
     * @return 命中日志列表（按创建时间倒序）
     */
    List<KbHitLog> findHitLogsByConversation(String conversationId);

    /**
     * 全部命中日志。
     *
     * @return 命中日志列表（按创建时间倒序）
     */
    List<KbHitLog> findAllHitLogs();

    /**
     * 删除某会话的全部命中日志（会话删除闭环）。
     *
     * @param conversationId 会话 ID
     */
    void deleteHitLogsByConversation(String conversationId);
}
