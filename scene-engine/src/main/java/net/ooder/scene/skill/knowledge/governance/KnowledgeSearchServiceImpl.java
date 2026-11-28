package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbHitLog;
import net.ooder.scene.skill.knowledge.KnowledgeBase;
import net.ooder.scene.skill.knowledge.KnowledgeBaseService;
import net.ooder.scene.skill.knowledge.KnowledgeSearchRequest;
import net.ooder.scene.skill.knowledge.KnowledgeSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 知识检索服务实现。
 *
 * @author ooder
 * @since 2.4 (T1-3)
 */
public class KnowledgeSearchServiceImpl implements KnowledgeSearchService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSearchServiceImpl.class);

    private final KbGovernanceStore store;
    private final KnowledgeBaseService knowledgeBaseService;

    public KnowledgeSearchServiceImpl(KbGovernanceStore store) {
        this(store, null);
    }

    public KnowledgeSearchServiceImpl(KbGovernanceStore store, KnowledgeBaseService knowledgeBaseService) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    @Override
    public SearchOutcome search(SearchCommand command) {
        if (command == null || isBlank(command.getQuery())) {
            throw new IllegalArgumentException("检索命令与 query 均不能为空");
        }
        SearchOutcome outcome = new SearchOutcome();

        if (knowledgeBaseService == null) {
            outcome.setKnowledgeServiceAvailable(false);
            outcome.setNote("知识库服务不可用（未装配 KnowledgeBaseService），未执行检索");
            log.warn("[SearchService] 知识库服务不可用，检索降级为空结果: query='{}'", command.getQuery());
            return outcome;
        }
        outcome.setKnowledgeServiceAvailable(true);

        List<String> targets = resolveTargets(command.getKbIds());
        if (targets.isEmpty()) {
            outcome.setNote("未检索到任何知识库（知识库列表为空）");
            return outcome;
        }

        List<KnowledgeSearchResult> merged = new ArrayList<>();
        for (String kbId : targets) {
            try {
                KnowledgeSearchRequest request = new KnowledgeSearchRequest();
                request.setKbId(kbId);   // ★ 必填：KnowledgeBaseServiceImpl.buildFilters 依此构造 kbId 过滤
                request.setQuery(command.getQuery());
                request.setTopK(command.getTopK());
                request.setSearchType(command.getSearchType() != null ? command.getSearchType() : "HYBRID");
                // 阈值取命令值，缺省沿用 KnowledgeSearchRequest 自身默认（0.7）
                if (command.getThreshold() != null) {
                    request.setThreshold(command.getThreshold());
                }
                List<KnowledgeSearchResult> rs = knowledgeBaseService.search(kbId, request);
                if (rs != null) {
                    merged.addAll(rs);
                }
            } catch (Exception e) {
                // 单库失败不影响其它库；但必须留痕（否则表现为"知识库没内容"）
                log.warn("[SearchService] 知识库检索失败: kbId={}, err={}", kbId, e.getMessage());
            }
        }

        merged.sort((a, b) -> Float.compare(b.getScore(), a.getScore()));
        int topK = command.getTopK() > 0 ? command.getTopK() : 5;
        if (merged.size() > topK) {
            merged = new ArrayList<>(merged.subList(0, topK));
        }
        outcome.setResults(merged);
        outcome.setTopSimilarity(merged.isEmpty() ? 0.0 : merged.get(0).getScore());

        recordHitLog(command, targets, merged, outcome);
        return outcome;
    }

    /** 目标知识库：显式指定优先，否则取全部知识库。 */
    private List<String> resolveTargets(List<String> kbIds) {
        List<String> targets = new ArrayList<>();
        if (kbIds != null && !kbIds.isEmpty()) {
            for (String id : kbIds) {
                if (!isBlank(id)) {
                    targets.add(id);
                }
            }
            return targets;
        }
        try {
            List<KnowledgeBase> all = knowledgeBaseService.listAll();
            if (all != null) {
                for (KnowledgeBase kb : all) {
                    if (kb != null && !isBlank(kb.getKbId())) {
                        targets.add(kb.getKbId());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("[SearchService] 列举知识库失败: {}", e.getMessage());
        }
        return targets;
    }

    /**
     * 落命中日志，并在「真实注入」（携带会话或消息标识）时累加文档 usageCount。
     *
     * <p>命中日志即使无结果也记录：无结果正是缺口检测（T2-2）判定"未命中"的事实依据。</p>
     *
     * <p>★ T2-1：用量统计口径由「仅 messageId」放宽为「conversationId 或 messageId 任一存在」——
     * LLM 工具调用（kb_search）只拿得到会话 ID，若不计数则工具路径的命中永远不进 usageCount；
     * 而去重探测 / 缺口判定等内部调用两者皆无，仍不计入，写放大风险不变。</p>
     */
    private void recordHitLog(SearchCommand command, List<String> targets,
                              List<KnowledgeSearchResult> results, SearchOutcome outcome) {
        try {
            KbHitLog hitLog = new KbHitLog();
            hitLog.setHitId(UUID.randomUUID().toString());
            hitLog.setMessageId(command.getMessageId());
            hitLog.setConversationId(command.getConversationId());
            hitLog.setQuery(command.getQuery());
            hitLog.setKbId(targets.size() == 1 ? targets.get(0) : null);
            hitLog.setConsumed(false);

            List<String> docIds = new ArrayList<>();
            List<String> kbIds = new ArrayList<>();
            List<Double> scores = new ArrayList<>();
            for (KnowledgeSearchResult r : results) {
                if (r == null) {
                    continue;
                }
                docIds.add(r.getDocId());
                // ★ T4-2：按序记录每篇命中文档的知识库，供反馈桥接逐篇定位（多库检索时 hitLog.kbId 为空）
                kbIds.add(r.getKbId());
                scores.add((double) r.getScore());
            }
            hitLog.setDocIds(docIds);
            hitLog.setKbIds(kbIds);
            hitLog.setScores(scores);
            store.saveHitLog(hitLog);
            outcome.setHitLogId(hitLog.getHitId());

            // usageCount 只在真实注入时累加（内部去重/缺口判定不带会话标识，不产生写放大）
            boolean realInjection = !isBlank(command.getMessageId()) || !isBlank(command.getConversationId());
            if (realInjection) {
                for (KnowledgeSearchResult r : results) {
                    if (r == null) {
                        continue;
                    }
                    knowledgeBaseService.incrementDocumentUsage(r.getKbId(), r.getDocId());
                }
            }
        } catch (Exception e) {
            // 命中日志失败不应让检索整体失败，但必须可见
            log.error("[SearchService] 命中日志落库失败: query='{}', err={}", command.getQuery(), e.getMessage(), e);
        }
    }

    @Override
    public KbHitLog findHitLogByMessageId(String messageId) {
        return store.findHitLogByMessageId(messageId);
    }

    @Override
    public List<KbHitLog> listHitLogsByConversation(String conversationId) {
        return store.findHitLogsByConversation(conversationId);
    }

    @Override
    public void deleteHitLogsByConversation(String conversationId) {
        store.deleteHitLogsByConversation(conversationId);
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
