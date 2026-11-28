package net.ooder.lucene.search;

import net.ooder.lucene.analyzer.OoderAnalyzerWrapper;
import net.ooder.lucene.index.LuceneIndexServiceImpl;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.apache.lucene.document.LongPoint;
import org.apache.lucene.index.Term;
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.*;
import org.apache.lucene.search.BooleanClause.Occur;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lucene查询构建器 — 封装BoolQuery/PhraseQuery/RangeQuery/FuzzyQuery构建逻辑。
 */
public class SearchQueryBuilder {

    private static final Logger log = LoggerFactory.getLogger(SearchQueryBuilder.class);

    private final Analyzer analyzer;

    /** ★ 2026-10-01（D7）：用于查询侧抽取领域词典命中词（与索引侧同源）。 */
    private final OoderAnalyzerWrapper analyzerWrapper;

    public SearchQueryBuilder(OoderAnalyzerWrapper analyzerWrapper) {
        this.analyzerWrapper = analyzerWrapper;
        this.analyzer = analyzerWrapper == null ? null : analyzerWrapper.getAnalyzer();
    }

    /**
     * 构建多字段布尔查询(title^2.0 + content^1.0)。
     */
    public BooleanQuery buildMultiFieldQuery(String queryText, String kbId) {
        BooleanQuery.Builder boolBuilder = new BooleanQuery.Builder();

        // ★ 2026-09-16 修复（远端检索恒空的根因）：原实现把分词结果拼成 TermQuery ——
        //   TermQuery **不经过分析器**，要求查询词与索引中的 token 逐字相等；而索引侧是
        //   TextField + smart_chinese 分析器，二者一旦有任何处理差异（大小写、单字丢弃、
        //   分词粒度）就永远命中不了，表现为「totalDocs 正常但检索恒返回空」。
        //   改为 MultiFieldQueryParser：查询期**走同一个分析器**，与索引期分词保持一致。
        try {
            java.util.Map<String, Float> boosts = new java.util.HashMap<>();
            boosts.put("title", 2.0f);
            boosts.put("content", 1.0f);
            MultiFieldQueryParser parser =
                new MultiFieldQueryParser(new String[]{"title", "content"}, analyzer, boosts);
            parser.setDefaultOperator(QueryParser.Operator.OR);
            Query parsed = parser.parse(QueryParser.escape(queryText));
            // ★ 2026-10-01 修复（真实缺陷：带 kbId 的检索退化为「只排序不过滤」）：
            //   原为 SHOULD —— 布尔查询中一旦存在 MUST 子句（kbId 过滤），SHOULD 即变为**可选**
            //   （Lucene 语义：有 MUST 时 SHOULD 仅参与打分），于是带 kbId 的检索恒返回该库全部文档、
            //   关键词不参与过滤（审计页实测 q=flow 与 q=DENIED 命中数相同即此因）。
            //   改为 MUST：关键词必须命中（title 或 content，内部仍是 OR 语义）。
            boolBuilder.add(parsed, BooleanClause.Occur.MUST);
            addDomainTermClause(boolBuilder, queryText);
            if (kbId != null && !kbId.isEmpty()) {
                boolBuilder.add(new TermQuery(new Term("kbId", kbId)), BooleanClause.Occur.MUST);
            }
            return boolBuilder.build();
        } catch (Exception e) {
            log.warn("[SearchQueryBuilder] 查询解析失败，退化为分词 TermQuery: query={}, error={}",
                queryText, e.getMessage());
        }

        Set<String> terms = tokenize(queryText);

        // ★ 2026-10-01：关键词子查询整体作为 MUST（title 或 content 命中即可），
        //   避免与 kbId 的 MUST 平级后退化为「可选」。
        BooleanQuery.Builder kwBuilder = new BooleanQuery.Builder();

        // ★ P0-C修复: title字段也走分词器(替代整段查询当作单token的bug)
        if (terms.size() > 1) {
            BooleanQuery.Builder titleBuilder = new BooleanQuery.Builder();
            for (String term : terms) {
                titleBuilder.add(new TermQuery(new Term("title", term.toLowerCase())), BooleanClause.Occur.SHOULD);
            }
            kwBuilder.add(new BoostQuery(titleBuilder.build(), 2.0f), BooleanClause.Occur.SHOULD);
        } else if (terms.size() == 1) {
            kwBuilder.add(new BoostQuery(new TermQuery(new Term("title", terms.iterator().next().toLowerCase())), 2.0f), BooleanClause.Occur.SHOULD);
        } else {
            // 分词为空时退化为整段查询
            kwBuilder.add(new BoostQuery(new TermQuery(new Term("title", queryText.toLowerCase())), 2.0f), BooleanClause.Occur.SHOULD);
        }

        // content字段
        if (terms.size() > 1) {
            BooleanQuery.Builder contentBuilder = new BooleanQuery.Builder();
            for (String term : terms) {
                contentBuilder.add(new TermQuery(new Term("content", term.toLowerCase())), BooleanClause.Occur.SHOULD);
            }
            kwBuilder.add(contentBuilder.build(), BooleanClause.Occur.SHOULD);
        } else if (terms.size() == 1) {
            kwBuilder.add(new TermQuery(new Term("content", terms.iterator().next().toLowerCase())), BooleanClause.Occur.SHOULD);
        }
        boolBuilder.add(kwBuilder.build(), BooleanClause.Occur.MUST);

        // kbId过滤
        if (kbId != null && !kbId.isEmpty()) {
            boolBuilder.add(new TermQuery(new Term("kbId", kbId)), BooleanClause.Occur.MUST);
        }

        addDomainTermClause(boolBuilder, queryText);
        return boolBuilder.build();
    }

    /**
     * ★ 2026-10-01（D7）：追加领域词典命中词等值子句（{@code contentDom} 字段）。
     *
     * <p>索引侧由 {@code LuceneIndexServiceImpl.writeDomainTerms} 写入同一份词表命中的词，
     * 两侧同源 ⇒ TermQuery 可精确命中，不受 ICU 分词粒度差异影响；权重 1.5（领域词高信号）。</p>
     */
    private void addDomainTermClause(BooleanQuery.Builder boolBuilder, String queryText) {
        if (analyzerWrapper == null || queryText == null || queryText.isEmpty()) {
            return;
        }
        Set<String> terms = analyzerWrapper.tokenizeWithDomainDict(queryText);
        if (terms.isEmpty()) {
            return;
        }
        BooleanQuery.Builder domBuilder = new BooleanQuery.Builder();
        for (String term : terms) {
            domBuilder.add(new TermQuery(new Term(LuceneIndexServiceImpl.F_CONTENT_DOM, term)),
                BooleanClause.Occur.SHOULD);
        }
        boolBuilder.add(new BoostQuery(domBuilder.build(), 1.5f), BooleanClause.Occur.SHOULD);
    }

    /**
     * 构建短语查询。
     */
    public PhraseQuery buildPhraseQuery(String field, String phrase, int slop) {
        PhraseQuery.Builder builder = new PhraseQuery.Builder();
        builder.setSlop(slop);
        Set<String> terms = tokenize(phrase);
        int pos = 0;
        for (String term : terms) {
            builder.add(new Term(field, term.toLowerCase()));
            pos++;
            if (pos >= 4) break; // 最多4个词
        }
        return builder.build();
    }

    /**
     * 构建模糊查询。
     */
    public FuzzyQuery buildFuzzyQuery(String field, String term, int maxEdits) {
        return new FuzzyQuery(new Term(field, term.toLowerCase()), maxEdits);
    }

    /**
     * 构建范围查询(数值)。
     */
    public Query buildLongRangeQuery(String field, Long from, Long to) {
        return LongPoint.newRangeQuery(field, from != null ? from : Long.MIN_VALUE, to != null ? to : Long.MAX_VALUE);
    }

    private Set<String> tokenize(String text) {
        Set<String> terms = new java.util.LinkedHashSet<>();
        try (TokenStream ts = analyzer.tokenStream("", text)) {
            CharTermAttribute attr = ts.addAttribute(CharTermAttribute.class);
            ts.reset();
            while (ts.incrementToken()) {
                String term = attr.toString();
                if (term.length() >= 2) {
                    terms.add(term);
                }
            }
            ts.end();
        } catch (IOException e) {
            // fallback: 简单空格分词
            for (String word : text.toLowerCase().split("\\s+")) {
                if (word.length() >= 2) terms.add(word);
            }
        }
        return terms;
    }
}
