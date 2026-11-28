package net.ooder.lucene.search;

import net.ooder.lucene.analyzer.OoderAnalyzerWrapper;
import net.ooder.lucene.index.LuceneIndexService;
import net.ooder.lucene.index.LuceneIndexServiceImpl;
import net.ooder.lucene.store.LuceneIndexDirectoryManager;
import org.apache.lucene.document.Document;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.search.*;
import org.apache.lucene.search.highlight.Highlighter;
import org.apache.lucene.search.highlight.QueryScorer;
import org.apache.lucene.search.highlight.SimpleHTMLFormatter;
import org.apache.lucene.search.highlight.TokenSources;
import org.apache.lucene.store.Directory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Lucene检索服务实现。
 */
public class LuceneSearchServiceImpl implements LuceneSearchService {

    private static final Logger log = LoggerFactory.getLogger(LuceneSearchServiceImpl.class);

    @Autowired
    private OoderAnalyzerWrapper analyzerWrapper;

    @Autowired
    private LuceneIndexDirectoryManager directoryManager;

    /** ★ P0-AC修复: 注入 LuceneIndexService 用于获取 reader（避免锁冲突） */
    @Autowired
    private LuceneIndexService luceneIndexService;

    private final SearchResultMapper resultMapper = new SearchResultMapper();

    /** ★ 2026-10-01（D3）：分页拉取窗口上限（深分页成本线性，超出即封顶并如实标注 capped）。 */
    private static final int MAX_PAGE_WINDOW = 10000;

    /** ★ 2026-10-01（D4）：时间桶聚合的扫描文档上限。 */
    private static final int MAX_AGG_DOCS = 10000;

    @Override
    public List<LuceneSearchResult> search(String query, int topK, String kbId) {
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return Collections.emptyList();

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            BooleanQuery boolQuery = queryBuilder.buildMultiFieldQuery(query, kbId);

            TopDocs topDocs = searcher.search(boolQuery, topK);
            return mapResults(searcher, topDocs);
        } catch (IOException e) {
            log.error("[LuceneSearchService] 检索失败: query={}, kbId={}, error={}", query, kbId, e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public List<LuceneSearchResult> search(String query, int topK, List<String> kbIds) {
        List<LuceneSearchResult> merged = new ArrayList<>();
        for (String kbId : kbIds) {
            merged.addAll(search(query, topK, kbId));
        }
        merged.sort((a, b) -> Float.compare(b.getScore(), a.getScore()));
        return merged.stream().limit(topK).collect(Collectors.toList());
    }

    @Override
    public List<LuceneSearchResult> searchWithHighlight(String query, int topK, String kbId, int fragmentSize) {
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return Collections.emptyList();

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            BooleanQuery boolQuery = queryBuilder.buildMultiFieldQuery(query, kbId);

            TopDocs topDocs = searcher.search(boolQuery, topK);
            List<LuceneSearchResult> results = mapResults(searcher, topDocs);

            // 高亮处理
            SimpleHTMLFormatter formatter = new SimpleHTMLFormatter("<em class='hl'>", "</em>");
            QueryScorer scorer = new QueryScorer(boolQuery);
            Highlighter highlighter = new Highlighter(formatter, scorer);
            highlighter.setMaxDocCharsToAnalyze(10000);

            for (int i = 0; i < results.size(); i++) {
                try {
                    ScoreDoc scoreDoc = topDocs.scoreDocs[i];
                    Document doc = searcher.doc(scoreDoc.doc);
                    String content = doc.get(LuceneIndexServiceImpl.F_CONTENT);
                    if (content != null) {
                        String highlighted = highlighter.getBestFragment(
                            analyzerWrapper.getAnalyzer(), LuceneIndexServiceImpl.F_CONTENT, content);
                        if (highlighted != null) {
                            results.get(i).setHighlightedContent(highlighted);
                        }
                    }
                } catch (Exception e) {
                    // 高亮失败不影响返回
                }
            }
            return results;
        } catch (IOException e) {
            log.error("[LuceneSearchService] 高亮检索失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public List<LuceneSearchResult> rangeSearch(String field, Object from, Object to, int topK, String kbId) {
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return Collections.emptyList();

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            Query rangeQuery;
            if ("fileModified".equals(field) && from instanceof Long) {
                rangeQuery = queryBuilder.buildLongRangeQuery(field, (Long) from, (Long) to);
            } else {
                rangeQuery = TermRangeQuery.newStringRange(field,
                    from != null ? from.toString() : null,
                    to != null ? to.toString() : null,
                    true, true);
            }

            // 附加kbId过滤
            BooleanQuery.Builder boolBuilder = new BooleanQuery.Builder();
            boolBuilder.add(rangeQuery, BooleanClause.Occur.MUST);
            if (kbId != null && !kbId.isEmpty()) {
                boolBuilder.add(new TermQuery(new org.apache.lucene.index.Term("kbId", kbId)), BooleanClause.Occur.MUST);
            }

            TopDocs topDocs = searcher.search(boolBuilder.build(), topK);
            return mapResults(searcher, topDocs);
        } catch (IOException e) {
            log.error("[LuceneSearchService] 范围检索失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public Map<String, Integer> searchWithAggregation(String query, String kbId) {
        Map<String, Integer> aggregation = new LinkedHashMap<>();
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return aggregation;

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            BooleanQuery boolQuery = queryBuilder.buildMultiFieldQuery(query, kbId);

            // 获取所有匹配文档的category分组
            TopDocs topDocs = searcher.search(boolQuery, 1000);
            for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
                Document doc = searcher.doc(scoreDoc.doc);
                String category = doc.get(LuceneIndexServiceImpl.F_CATEGORY);
                String key = category != null ? category : "uncategorized";
                aggregation.merge(key, 1, Integer::sum);
            }
        } catch (IOException e) {
            log.error("[LuceneSearchService] 聚合检索失败: {}", e.getMessage());
        }
        return aggregation;
    }

    @Override
    public LuceneSearchPage searchPage(String query, int offset, int size, String kbId, Long from, Long to) {
        LuceneSearchPage page = new LuceneSearchPage();
        page.setOffset(Math.max(0, offset));
        page.setSize(size <= 0 ? 10 : size);
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) {
                return page;
            }
            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            BooleanQuery boolQuery = buildBoolQuery(queryBuilder, query, kbId, from, to);

            int window = page.getOffset() + page.getSize();
            boolean capped = window > MAX_PAGE_WINDOW;
            TopDocs topDocs = searcher.search(boolQuery, capped ? MAX_PAGE_WINDOW : window);
            page.setTotal((int) topDocs.totalHits.value);
            page.setCapped(capped);
            if (capped) {
                log.warn("[LuceneSearchService] 分页窗口超出上限已封顶: kbId={}, offset={}, size={}, cap={}",
                    kbId, page.getOffset(), page.getSize(), MAX_PAGE_WINDOW);
            }
            List<LuceneSearchResult> all = mapResults(searcher, topDocs);
            if (page.getOffset() < all.size()) {
                int end = Math.min(all.size(), page.getOffset() + page.getSize());
                page.setHits(new ArrayList<>(all.subList(page.getOffset(), end)));
            }
            return page;
        } catch (IOException e) {
            log.error("[LuceneSearchService] 分页检索失败: query={}, kbId={}, error={}", query, kbId, e.getMessage());
            return page;
        }
    }

    @Override
    public Map<Long, Integer> searchWithTimeBuckets(String query, String kbId, long intervalMs, Long from, Long to) {
        Map<Long, Integer> buckets = new TreeMap<>();
        long interval = intervalMs > 0 ? intervalMs : 3600_000L;
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return buckets;

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            BooleanQuery boolQuery = buildBoolQuery(queryBuilder, query, kbId, from, to);
            TopDocs topDocs = searcher.search(boolQuery, MAX_AGG_DOCS);
            if (topDocs.totalHits.value > MAX_AGG_DOCS) {
                log.warn("[LuceneSearchService] 时间桶聚合扫描已封顶: kbId={}, totalHits={}, cap={}",
                    kbId, topDocs.totalHits.value, MAX_AGG_DOCS);
            }
            for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
                Document doc = searcher.doc(scoreDoc.doc);
                IndexableField f = doc.getField(LuceneIndexServiceImpl.F_FILE_MODIFIED);
                if (f == null || f.numericValue() == null) {
                    continue;
                }
                long ts = f.numericValue().longValue();
                if (ts <= 0) {
                    continue;
                }
                buckets.merge((ts / interval) * interval, 1, Integer::sum);
            }
        } catch (IOException e) {
            log.error("[LuceneSearchService] 时间桶聚合失败: kbId={}, error={}", kbId, e.getMessage());
        }
        return buckets;
    }

    /**
     * ★ 2026-10-01（D2/D3）：关键词（可空）+ kbId + 时间范围（可空，按 fileModified）组合查询。
     */
    private BooleanQuery buildBoolQuery(SearchQueryBuilder queryBuilder, String query, String kbId, Long from, Long to) {
        BooleanQuery.Builder boolBuilder = new BooleanQuery.Builder();
        boolean hasQuery = query != null && !query.trim().isEmpty();
        boolBuilder.add(hasQuery ? queryBuilder.buildMultiFieldQuery(query, null) : new MatchAllDocsQuery(),
            BooleanClause.Occur.MUST);
        if (kbId != null && !kbId.isEmpty()) {
            boolBuilder.add(new TermQuery(new org.apache.lucene.index.Term(LuceneIndexServiceImpl.F_KB_ID, kbId)),
                BooleanClause.Occur.MUST);
        }
        if (from != null || to != null) {
            boolBuilder.add(queryBuilder.buildLongRangeQuery(LuceneIndexServiceImpl.F_FILE_MODIFIED, from, to),
                BooleanClause.Occur.MUST);
        }
        return boolBuilder.build();
    }

    @Override
    public List<LuceneSearchResult> fuzzySearch(String field, String query, int maxEdits, int topK, String kbId) {
        try {
            IndexSearcher searcher = getIndexSearcher(kbId);
            if (searcher == null) return Collections.emptyList();

            SearchQueryBuilder queryBuilder = new SearchQueryBuilder(analyzerWrapper);
            FuzzyQuery fuzzyQuery = queryBuilder.buildFuzzyQuery(field, query, maxEdits);

            BooleanQuery.Builder boolBuilder = new BooleanQuery.Builder();
            boolBuilder.add(fuzzyQuery, BooleanClause.Occur.MUST);
            if (kbId != null && !kbId.isEmpty()) {
                boolBuilder.add(new TermQuery(new org.apache.lucene.index.Term("kbId", kbId)), BooleanClause.Occur.MUST);
            }

            TopDocs topDocs = searcher.search(boolBuilder.build(), topK);
            return mapResults(searcher, topDocs);
        } catch (IOException e) {
            log.error("[LuceneSearchService] 模糊检索失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * ★ P0-AC修复: 通过 LuceneIndexService.acquireReader 获取 reader，避免锁冲突。
     * 注意: 调用方负责关闭 reader。
     */
    private IndexSearcher getIndexSearcher(String kbId) throws IOException {
        Directory directory = directoryManager.getDirectory(kbId);
        if (!DirectoryReader.indexExists(directory)) {
            log.debug("[LuceneSearchService] 索引不存在: kbId={}", kbId);
            return null;
        }
        // ★ P0-AC修复: 优先使用 IndexWriter 获取 reader，避免锁冲突
        DirectoryReader reader = luceneIndexService.acquireReader(kbId);
        return new IndexSearcher(reader);
    }

    private List<LuceneSearchResult> mapResults(IndexSearcher searcher, TopDocs topDocs) throws IOException {
        List<LuceneSearchResult> results = new ArrayList<>();
        for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
            Document doc = searcher.doc(scoreDoc.doc);
            LuceneSearchResult result = resultMapper.map(doc, scoreDoc.score);
            results.add(result);
        }
        return results;
    }
}
