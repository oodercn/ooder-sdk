package net.ooder.scene.tokenizer;

import com.hankcs.hanlp.HanLP;
import com.hankcs.hanlp.seg.common.Term;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NLP分词服务 — 基于HanLP的中文分词与关键词提取
 *
 * <p>提供比String.contains()更精准的词级别匹配：
 * <ul>
 *   <li>"学生信息列表" → ["学生", "信息", "列表"] → 精确匹配"列表"而非"列"或"表"</li>
 *   <li>"增加一列备注" → ["增加", "一", "列", "备注"] → 区分"列"(量词)和"列表"(名词)</li>
 * </ul>
 *
 * <p>匹配策略：先做分词级精确匹配（token equals keyword），再降级为子串匹配（contains），
 * 兼顾精度与召回率。</p>
 */
public class NlpTokenizer {

    private static final Logger log = LoggerFactory.getLogger(NlpTokenizer.class);
    private static volatile NlpTokenizer INSTANCE;

    /** 分词结果缓存（query → tokens），避免重复分词 */
    private final ConcurrentHashMap<String, List<String>> tokenCache = new ConcurrentHashMap<>();

    /** 关键词提取缓存 */
    private final ConcurrentHashMap<String, List<String>> keywordCache = new ConcurrentHashMap<>();

    private NlpTokenizer() {
        // 预热HanLP（加载词典）
        try {
            HanLP.segment("初始化");
            log.info("[NlpTokenizer] HanLP分词引擎初始化完成");
        } catch (Exception e) {
            log.warn("[NlpTokenizer] HanLP初始化失败，将降级为子串匹配: {}", e.getMessage());
        }
    }

    public static NlpTokenizer getInstance() {
        if (INSTANCE == null) {
            synchronized (NlpTokenizer.class) {
                if (INSTANCE == null) {
                    INSTANCE = new NlpTokenizer();
                }
            }
        }
        return INSTANCE;
    }

    /**
     * 分词 — 将文本切分为词语列表
     *
     * @param text 输入文本
     * @return 分词结果（小写），失败时返回空列表
     */
    public List<String> tokenize(String text) {
        if (text == null || text.trim().isEmpty()) return Collections.emptyList();
        String cacheKey = text.toLowerCase().trim();
        return tokenCache.computeIfAbsent(cacheKey, key -> {
            try {
                List<Term> terms = HanLP.segment(key);
                List<String> tokens = new ArrayList<>(terms.size());
                for (Term term : terms) {
                    String word = term.word != null ? term.word.trim().toLowerCase() : "";
                    if (!word.isEmpty()) tokens.add(word);
                }
                return Collections.unmodifiableList(tokens);
            } catch (Exception e) {
                log.debug("[NlpTokenizer] 分词失败，返回空列表: '{}'", key);
                return Collections.emptyList();
            }
        });
    }

    /**
     * 检查文本是否包含任一关键词（分词级匹配 + 子串降级）
     *
     * <p>匹配优先级：
     * <ol>
     *   <li>分词级精确匹配：tokenized text中是否有token等于keyword</li>
     *   <li>子串降级匹配：原始text.contains(keyword)</li>
     * </ol>
     *
     * @param text 输入文本
     * @param keywords 关键词数组
     * @return 命中任一关键词返回true
     */
    public boolean containsAny(String text, String[] keywords) {
        if (text == null || keywords == null || keywords.length == 0) return false;
        String lower = text.toLowerCase();
        List<String> tokens = tokenize(text);

        for (String kw : keywords) {
            if (kw == null || kw.isEmpty()) continue;
            String kwLower = kw.toLowerCase();
            // 优先：分词级精确匹配
            if (tokens.contains(kwLower)) return true;
            // 降级：子串匹配
            if (lower.contains(kwLower)) return true;
        }
        return false;
    }

    /**
     * 检查文本是否包含所有关键词
     *
     * @param text 输入文本
     * @param keywords 关键词数组
     * @return 全部命中返回true
     */
    public boolean containsAll(String text, String[] keywords) {
        if (text == null || keywords == null || keywords.length == 0) return false;
        String lower = text.toLowerCase();
        List<String> tokens = tokenize(text);

        for (String kw : keywords) {
            if (kw == null || kw.isEmpty()) continue;
            String kwLower = kw.toLowerCase();
            boolean matched = tokens.contains(kwLower) || lower.contains(kwLower);
            if (!matched) return false;
        }
        return true;
    }

    /**
     * 检查文本是否包含指定关键词
     *
     * @param text 输入文本
     * @param keyword 关键词
     * @return 命中返回true
     */
    public boolean containsToken(String text, String keyword) {
        if (text == null || keyword == null || keyword.isEmpty()) return false;
        String lower = text.toLowerCase();
        String kwLower = keyword.toLowerCase();
        // 优先：分词级精确匹配
        List<String> tokens = tokenize(text);
        if (tokens.contains(kwLower)) return true;
        // 降级：子串匹配
        return lower.contains(kwLower);
    }

    /**
     * 关键词提取 — 使用HanLP的TextRank算法提取文本中的关键词
     *
     * @param text 输入文本
     * @param count 提取数量
     * @return 关键词列表（小写）
     */
    public List<String> extractKeywords(String text, int count) {
        if (text == null || text.trim().isEmpty()) return Collections.emptyList();
        String cacheKey = text.toLowerCase().trim() + "#" + count;
        return keywordCache.computeIfAbsent(cacheKey, key -> {
            try {
                List<String> keywords = HanLP.extractKeyword(text, count);
                List<String> result = new ArrayList<>(keywords.size());
                for (String kw : keywords) {
                    if (kw != null && !kw.isEmpty()) result.add(kw.toLowerCase());
                }
                return Collections.unmodifiableList(result);
            } catch (Exception e) {
                log.debug("[NlpTokenizer] 关键词提取失败: '{}'", text);
                return Collections.emptyList();
            }
        });
    }

    /**
     * 关键词评分匹配 — 根据关键词权重表计算文本的匹配得分
     *
     * <p>用于意图分类：不同关键词有不同权重，得分最高的意图胜出。
     * 分词级匹配得分 × 1.5（更精准），子串匹配得分 × 1.0。</p>
     *
     * @param text 输入文本
     * @param keywordScores 关键词→权重映射
     * @return 总得分
     */
    public int matchScore(String text, Map<String, Integer> keywordScores) {
        if (text == null || keywordScores == null || keywordScores.isEmpty()) return 0;
        String lower = text.toLowerCase();
        List<String> tokens = tokenize(text);
        int score = 0;

        for (Map.Entry<String, Integer> entry : keywordScores.entrySet()) {
            String kw = entry.getKey().toLowerCase();
            int weight = entry.getValue();
            if (tokens.contains(kw)) {
                // 分词级精确匹配：权重 × 1.5
                score += (int) (weight * 1.5);
            } else if (lower.contains(kw)) {
                // 子串匹配：权重 × 1.0
                score += weight;
            }
        }
        return score;
    }

    /**
     * 清除缓存（用于配置热更新后重新分词）
     */
    public void clearCache() {
        tokenCache.clear();
        keywordCache.clear();
        log.info("[NlpTokenizer] 缓存已清除");
    }
}
