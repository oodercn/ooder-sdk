package net.ooder.scene.skill.knowledge.impl;

import net.ooder.scene.skill.knowledge.Document;
import net.ooder.scene.skill.knowledge.DocumentChunk;
import net.ooder.scene.skill.knowledge.DocumentChunker;
import net.ooder.scene.skill.knowledge.KnowledgeBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 知识库关键词检索通道（BM25）。
 *
 * <p>P0：为 {@link KnowledgeBaseServiceImpl#search} 提供关键词候选，与向量通道做 RRF 融合。
 * 仅依赖文档正文与既有 {@link DocumentChunker}，不引入新的外部索引依赖。</p>
 *
 * <p>中文按字符二元组（bigram）切分，英文/数字按单词切分；对查询与分块使用同一分词口径。</p>
 */
public class KnowledgeKeywordSearcher {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeKeywordSearcher.class);

    private static final Pattern ASCII_WORD = Pattern.compile("[a-z0-9_]+");
    private static final Pattern CJK_SEQ = Pattern.compile("[\\u4e00-\\u9fa5]+");

    private static final Set<String> STOPWORDS = new HashSet<>(Arrays.asList(
            "的", "了", "是", "吗", "呢", "吧", "啊", "请", "帮", "我", "查", "一下",
            "哪些", "什么", "怎么", "如何", "有", "和", "与", "在", "对", "这", "那",
            "个", "些", "可以", "需要", "是否", "一个", "进行", "以及", "或者"));

    private static final int MAX_CACHED_DOCS = 4096;

    private final DocumentChunker chunker;
    private final Map<String, CachedDoc> cache = new ConcurrentHashMap<>();

    public KnowledgeKeywordSearcher(DocumentChunker chunker) {
        this.chunker = chunker;
    }

    /**
     * 关键词检索。
     *
     * @param docs  当前知识库文档（已按 kbId 过滤）
     * @param kb    知识库配置（用于与向量索引一致的分块参数）
     * @param query 查询
     * @param topK  返回上限
     * @return 按 BM25 分数降序的分块命中
     */
    public List<Hit> search(List<Document> docs, KnowledgeBase kb, String query, int topK) {
        List<Hit> out = new ArrayList<>();
        if (docs == null || docs.isEmpty() || query == null || query.trim().isEmpty() || chunker == null) {
            return out;
        }
        Set<String> qTokens = tokenize(query);
        if (qTokens.isEmpty()) {
            return out;
        }

        List<CachedChunk> chunks = new ArrayList<>();
        for (Document doc : docs) {
            if (doc == null || doc.getContent() == null || doc.getContent().isEmpty()) {
                continue;
            }
            chunks.addAll(chunksOf(doc, kb));
        }
        if (chunks.isEmpty()) {
            return out;
        }

        int n = chunks.size();
        double avgdl = 0.0;
        for (CachedChunk c : chunks) {
            avgdl += c.length;
        }
        avgdl = avgdl / n;

        Map<String, Integer> df = new HashMap<>();
        for (String t : qTokens) {
            int d = 0;
            for (CachedChunk c : chunks) {
                if (c.tf.containsKey(t)) {
                    d++;
                }
            }
            df.put(t, d);
        }

        double k1 = 1.2;
        double b = 0.75;
        List<Hit> scored = new ArrayList<>();
        for (CachedChunk c : chunks) {
            double score = 0.0;
            for (String t : qTokens) {
                Integer f = c.tf.get(t);
                if (f == null || f <= 0) {
                    continue;
                }
                int d = df.getOrDefault(t, 0);
                double idf = Math.log(1.0 + (n - d + 0.5) / (d + 0.5));
                double denom = f + k1 * (1.0 - b + b * c.length / Math.max(1e-6, avgdl));
                score += idf * f * (k1 + 1.0) / denom;
            }
            if (score > 0) {
                scored.add(new Hit(c.docId, c.chunkId, c.chunkIndex, c.content, score));
            }
        }
        scored.sort((a, b2) -> Double.compare(b2.score, a.score));
        if (scored.size() > topK) {
            scored = new ArrayList<>(scored.subList(0, topK));
        }
        out.addAll(scored);
        return out;
    }

    /**
     * P0：按分块标识回查正文（供向量通道补充 content）。
     *
     * <p>用于旧向量索引未存正文的场景：向量库只给出 chunkId/chunkIndex，
     * 这里复用与关键词通道相同的分块缓存取回同一分块正文。</p>
     *
     * @param doc        文档
     * @param kb         知识库配置（分块参数须与建索引时一致）
     * @param chunkId    分块ID（优先匹配）
     * @param chunkIndex 分块序号（chunkId 缺失时兜底）
     * @return 分块正文；未命中返回 null
     */
    public String contentOf(Document doc, KnowledgeBase kb, String chunkId, Object chunkIndex) {
        if (doc == null || doc.getContent() == null || doc.getContent().isEmpty() || chunker == null) {
            return null;
        }
        List<CachedChunk> chunks = chunksOf(doc, kb);
        if (chunkId != null && !chunkId.isEmpty()) {
            for (CachedChunk c : chunks) {
                if (chunkId.equals(c.chunkId)) {
                    return c.content;
                }
            }
        }
        int index = parseChunkIndex(chunkIndex);
        if (index >= 0) {
            for (CachedChunk c : chunks) {
                if (c.chunkIndex == index) {
                    return c.content;
                }
            }
        }
        return null;
    }

    private static int parseChunkIndex(Object chunkIndex) {
        if (chunkIndex instanceof Number) {
            return ((Number) chunkIndex).intValue();
        }
        if (chunkIndex != null) {
            try {
                return Integer.parseInt(chunkIndex.toString().trim());
            } catch (NumberFormatException ignored) {
                return -1;
            }
        }
        return -1;
    }

    private List<CachedChunk> chunksOf(Document doc, KnowledgeBase kb) {
        CachedDoc cached = cache.get(doc.getDocId());
        long updatedAt = doc.getUpdatedAt();
        if (cached != null && cached.updatedAt == updatedAt
                && cached.contentLength == (doc.getContent() == null ? 0 : doc.getContent().length())) {
            return cached.chunks;
        }

        List<DocumentChunk> raw = chunker.chunk(doc, kb);
        List<CachedChunk> chunks = new ArrayList<>(raw.size());
        for (DocumentChunk dc : raw) {
            String text = dc.getContent();
            if (text == null || text.isEmpty()) {
                continue;
            }
            Map<String, Integer> tf = new HashMap<>();
            for (String t : tokenize(text)) {
                tf.merge(t, 1, Integer::sum);
            }
            chunks.add(new CachedChunk(dc.getDocId(), dc.getChunkId(), dc.getChunkIndex(), text,
                    tf, Math.max(1, text.length())));
        }
        if (cache.size() > MAX_CACHED_DOCS) {
            cache.clear();
        }
        cache.put(doc.getDocId(), new CachedDoc(updatedAt,
                doc.getContent() == null ? 0 : doc.getContent().length(), chunks));
        return chunks;
    }

    /**
     * 统一分词：中文 bigram + 单字（长度 1），英文/数字整词；过滤停用词。
     */
    static Set<String> tokenize(String text) {
        Set<String> tokens = new HashSet<>();
        if (text == null || text.isEmpty()) {
            return tokens;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher am = ASCII_WORD.matcher(lower);
        while (am.find()) {
            String w = am.group();
            if (w.length() >= 2 && !STOPWORDS.contains(w)) {
                tokens.add(w);
            }
        }
        Matcher cm = CJK_SEQ.matcher(lower);
        while (cm.find()) {
            String seq = cm.group();
            if (seq.length() == 1) {
                addToken(tokens, seq);
                continue;
            }
            for (int i = 0; i + 1 < seq.length(); i++) {
                addToken(tokens, seq.substring(i, i + 2));
            }
            // 三字以上连续词同时保留整词，提升“辅助核算/飞机舱位”等专有词的区分度
            if (seq.length() >= 3 && seq.length() <= 8) {
                addToken(tokens, seq);
            }
        }
        return tokens;
    }

    private static void addToken(Set<String> tokens, String t) {
        if (t != null && !t.isEmpty() && !STOPWORDS.contains(t)) {
            tokens.add(t);
        }
    }

    /** 关键词命中。 */
    public static class Hit {
        private final String docId;
        private final String chunkId;
        private final int chunkIndex;
        private final String content;
        private final double score;

        public Hit(String docId, String chunkId, int chunkIndex, String content, double score) {
            this.docId = docId;
            this.chunkId = chunkId;
            this.chunkIndex = chunkIndex;
            this.content = content;
            this.score = score;
        }

        public String getDocId() { return docId; }
        public String getChunkId() { return chunkId; }
        public int getChunkIndex() { return chunkIndex; }
        public String getContent() { return content; }
        public double getScore() { return score; }
    }

    private static final class CachedDoc {
        private final long updatedAt;
        private final int contentLength;
        private final List<CachedChunk> chunks;

        private CachedDoc(long updatedAt, int contentLength, List<CachedChunk> chunks) {
            this.updatedAt = updatedAt;
            this.contentLength = contentLength;
            this.chunks = chunks;
        }
    }

    private static final class CachedChunk {
        private final String docId;
        private final String chunkId;
        private final int chunkIndex;
        private final String content;
        private final Map<String, Integer> tf;
        private final int length;

        private CachedChunk(String docId, String chunkId, int chunkIndex, String content,
                            Map<String, Integer> tf, int length) {
            this.docId = docId;
            this.chunkId = chunkId;
            this.chunkIndex = chunkIndex;
            this.content = content;
            this.tf = tf;
            this.length = length;
        }
    }
}
