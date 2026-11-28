package net.ooder.scene.skill.knowledge.governance;

import net.ooder.scene.skill.knowledge.KbGapReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 知识缺口服务实现（JSON 治理存储承载）。
 *
 * @author ooder
 * @since 2.4 (T1-3)
 */
public class KnowledgeGapServiceImpl implements KnowledgeGapService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeGapServiceImpl.class);

    private final KbGovernanceStore store;

    public KnowledgeGapServiceImpl(KbGovernanceStore store) {
        if (store == null) {
            throw new IllegalArgumentException("KbGovernanceStore 不能为空");
        }
        this.store = store;
    }

    @Override
    public KbGapReport report(String query, String sceneId, double topSimilarity, Double threshold) {
        if (isBlank(query)) {
            throw new IllegalArgumentException("query 不能为空");
        }
        String normalizedScene = sceneId != null ? sceneId : "";
        double th = threshold != null ? threshold : DEFAULT_GAP_THRESHOLD;

        KbGapReport gap = store.findGapByQueryAndScene(query, normalizedScene);
        if (gap == null) {
            gap = new KbGapReport();
            gap.setGapId(UUID.randomUUID().toString());
            gap.setQuery(query);
            gap.setSceneId(normalizedScene);
            gap.setTopSimilarity(topSimilarity);
            gap.setState(KbGapReport.STATE_OPEN);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("threshold", th);
            gap.setMetadata(meta);
            log.info("[GapService] 新登记知识缺口: query='{}', scene={}, topSim={}, threshold={}",
                    query, normalizedScene, topSimilarity, th);
        } else {
            gap.touch();
            // 保留历史最高相似度：便于判断缺口是"完全没知识"还是"知识存在但不够强"
            if (topSimilarity > gap.getTopSimilarity()) {
                gap.setTopSimilarity(topSimilarity);
            }
            // 已人工关闭的缺口再次出现 → 重新打开（否则同类问题会被永久静默）
            if (KbGapReport.STATE_CLOSED.equals(gap.getState())) {
                gap.setState(KbGapReport.STATE_OPEN);
                log.info("[GapService] 已关闭缺口再次出现，重新打开: gapId={}, occurrences={}",
                        gap.getGapId(), gap.getOccurrences());
            }
        }
        store.saveGap(gap);
        return gap;
    }

    @Override
    public KbGapReport get(String gapId) {
        return store.findGapById(gapId);
    }

    @Override
    public List<KbGapReport> listByState(String state) {
        return store.findGapsByState(state);
    }

    @Override
    public List<KbGapReport> top(int limit) {
        List<KbGapReport> all = new ArrayList<>(store.findAllGaps());
        all.sort(Comparator
                .comparingInt(KbGapReport::getOccurrences).reversed()
                .thenComparing(Comparator.comparingLong(KbGapReport::getLastSeenAt).reversed()));
        if (limit > 0 && all.size() > limit) {
            return new ArrayList<>(all.subList(0, limit));
        }
        return all;
    }

    @Override
    public KbGapReport markDrafted(String gapId, String candidateId) {
        KbGapReport gap = requireGap(gapId);
        gap.setState(KbGapReport.STATE_DRAFTED);
        gap.setCandidateId(candidateId);
        store.saveGap(gap);
        log.info("[GapService] 缺口已起草候选: gapId={}, candidateId={}", gapId, candidateId);
        return gap;
    }

    @Override
    public KbGapReport markFilled(String gapId) {
        KbGapReport gap = requireGap(gapId);
        gap.setState(KbGapReport.STATE_FILLED);
        store.saveGap(gap);
        log.info("[GapService] 缺口已补录: gapId={}, candidateId={}", gapId, gap.getCandidateId());
        return gap;
    }

    @Override
    public KbGapReport close(String gapId) {
        KbGapReport gap = requireGap(gapId);
        gap.setState(KbGapReport.STATE_CLOSED);
        store.saveGap(gap);
        log.info("[GapService] 缺口已关闭: gapId={}", gapId);
        return gap;
    }

    @Override
    public void delete(String gapId) {
        store.deleteGap(gapId);
    }

    private KbGapReport requireGap(String gapId) {
        KbGapReport gap = store.findGapById(gapId);
        if (gap == null) {
            throw new IllegalArgumentException("知识缺口不存在: " + gapId);
        }
        return gap;
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
