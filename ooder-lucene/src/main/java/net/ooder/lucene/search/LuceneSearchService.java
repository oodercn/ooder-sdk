package net.ooder.lucene.search;

import java.util.List;
import java.util.Map;

/**
 * Lucene检索服务接口。
 */
public interface LuceneSearchService {

    /** 关键词检索(支持kbId过滤) */
    List<LuceneSearchResult> search(String query, int topK, String kbId);

    /** 多知识库检索 */
    List<LuceneSearchResult> search(String query, int topK, List<String> kbIds);

    /** 带高亮的检索 */
    List<LuceneSearchResult> searchWithHighlight(String query, int topK, String kbId, int fragmentSize);

    /** 范围检索 */
    List<LuceneSearchResult> rangeSearch(String field, Object from, Object to, int topK, String kbId);

    /** 分类聚合检索(返回各分类的命中数) */
    Map<String, Integer> searchWithAggregation(String query, String kbId);

    /**
     * ★ 2026-10-01（D2/D3 修复）：分页检索（可带时间范围）。
     *
     * @param query  关键词；空则退化为「全库/全时段」匹配（仅时间范围或全量）
     * @param offset 起始偏移（≥0）
     * @param size   本页条数（≤0 时按 10）
     * @param kbId   知识库（空则跨库检索）
     * @param from   时间范围起点（epoch 毫秒，可空）—— 按 {@code fileModified} 字段过滤
     * @param to     时间范围终点（epoch 毫秒，可空）
     * @return 分页结果（total/offset/size/hits）
     */
    LuceneSearchPage searchPage(String query, int offset, int size, String kbId, Long from, Long to);

    /**
     * ★ 2026-10-01（D4 修复）：时间桶聚合（按时间间隔分桶计数）。
     *
     * @param query       关键词；空则全量
     * @param kbId        知识库（空则跨库）
     * @param intervalMs  桶宽（毫秒，≤0 时按 1 小时）
     * @param from/to     时间范围（epoch 毫秒，可空）
     * @return 桶起点(epoch 毫秒，升序) → 命中数
     */
    Map<Long, Integer> searchWithTimeBuckets(String query, String kbId, long intervalMs, Long from, Long to);

    /** 模糊检索(编辑距离) */
    List<LuceneSearchResult> fuzzySearch(String field, String query, int maxEdits, int topK, String kbId);
}
