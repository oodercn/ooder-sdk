package net.ooder.lucene.analyzer;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.Tokenizer;
import org.apache.lucene.analysis.icu.ICUNormalizer2Filter;
import org.apache.lucene.analysis.icu.segmentation.ICUTokenizer;
import org.apache.lucene.analysis.core.LowerCaseFilter;
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;

/**
 * OODER定制分词器包装。
 * ★ P0-A修复: 使用 ICUTokenizer 实现中文智能分词(替代无效的 StandardTokenizer)。
 *
 * 支持两种模式:
 * - smart_chinese: ICU Tokenizer(中文智能分词) + 小写 + Unicode正规化
 * - icu: 同smart_chinese(ICU默认即支持中文)
 */
public class OoderAnalyzerWrapper {

    private static final Logger log = LoggerFactory.getLogger(OoderAnalyzerWrapper.class);

    private final String analyzerType;
    private final DomainDictionaryProvider dictionaryProvider;
    private final Analyzer analyzer;

    public OoderAnalyzerWrapper(String analyzerType, String domainDictPath) {
        this.analyzerType = analyzerType;
        this.dictionaryProvider = new DomainDictionaryProvider(domainDictPath);
        this.analyzer = createAnalyzer();
        log.info("[OoderAnalyzerWrapper] 分词器创建: type={}, domainDictPath={}, domainDictSize={}",
            analyzerType, domainDictPath, dictionaryProvider.size());
    }

    private Analyzer createAnalyzer() {
        // ★ P0-A修复: 使用 ICUTokenizer 实现中文分词
        // ICUTokenizer 默认配置基于 Unicode BreakIterator(WORD)，combineCJ=true，
        // 对中文按词/字切分，替代无效的 StandardTokenizer
        return new Analyzer() {
            @Override
            protected TokenStreamComponents createComponents(String fieldName) {
                Tokenizer tokenizer = new ICUTokenizer();
                TokenStream stream = tokenizer;
                stream = new LowerCaseFilter(stream);
                stream = new ICUNormalizer2Filter(stream);
                return new TokenStreamComponents(tokenizer, stream);
            }
        };
    }

    public Analyzer getAnalyzer() {
        return analyzer;
    }

    public DomainDictionaryProvider getDictionaryProvider() {
        return dictionaryProvider;
    }

    /**
     * 领域词典命中词抽取（★ 2026-10-01 D7 修复：从"仅存在无调用方"改为索引/查询两侧共用）。
     *
     * <p>语义：返回文本中**命中领域词典**的词（按词典原拼写，长度 ≥2）。索引侧写入
     * {@code LuceneIndexServiceImpl.F_CONTENT_DOM}（StringField 精确项，不经分析器），
     * 查询侧用同一方法抽词构造 TermQuery —— 因两侧同源同拼写，可避免 ICU 分词粒度
     * 差异导致的「索引有、检索不中」问题。</p>
     *
     * <p>此前的通用字符级切分（≥2 字符字母数字片段）已移除：它对已由 ICU 分词的
     * {@code content} 字段完全冗余，且会让领域字段膨胀。</p>
     */
    public Set<String> tokenizeWithDomainDict(String text) {
        if (text == null || text.isEmpty()) return Set.of();
        Set<String> result = new java.util.LinkedHashSet<>();
        String lower = text.toLowerCase();
        for (String word : dictionaryProvider.getSortedWords()) {
            if (word.length() >= 2 && lower.contains(word.toLowerCase())) {
                result.add(word);
            }
        }
        return result;
    }
}
