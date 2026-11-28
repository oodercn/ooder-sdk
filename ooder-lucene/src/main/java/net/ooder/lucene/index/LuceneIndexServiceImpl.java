package net.ooder.lucene.index;

import net.ooder.lucene.analyzer.OoderAnalyzerWrapper;
import net.ooder.lucene.config.LuceneProperties;
import net.ooder.lucene.store.LuceneIndexDirectoryManager;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchAllDocsQuery;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.store.Directory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lucene索引服务实现。
 */
public class LuceneIndexServiceImpl implements LuceneIndexService {

    private static final Logger log = LoggerFactory.getLogger(LuceneIndexServiceImpl.class);

    // Lucene Field names
    public static final String F_DOC_ID = "docId";
    public static final String F_KB_ID = "kbId";
    public static final String F_TITLE = "title";
    public static final String F_CONTENT = "content";
    public static final String F_SUMMARY = "summary";
    public static final String F_FILE_PATH = "filePath";
    public static final String F_VFS_PATH = "vfsPath";
    public static final String F_FILE_TYPE = "fileType";
    public static final String F_CATEGORY = "category";
    public static final String F_TAGS = "tags";
    public static final String F_AUTHOR = "author";
    public static final String F_FILE_MODIFIED = "fileModified";
    public static final String F_FINGERPRINT = "fingerprint";

    /**
     * ★ 2026-10-01（D1 修复）：业务 metadata 落盘字段。
     *
     * <p>每个 metadata 条目写为 {@code meta.<key>}：StringField（精确项，可做等值过滤）+ 存储值
     * （SearchResultMapper 按前缀回收为返回对象的 metadata）；超长值（>512 字符）退化为仅存储，
     * 避免超出 Lucene 单词项上限。此前 {@code IndexDocument.metadata} 被接收但从未写入索引。</p>
     */
    public static final String F_META_PREFIX = "meta.";

    /**
     * ★ 2026-10-01（D7 修复）：领域词典命中词字段（StringField 精确项，索引/查询两侧同源词表）。
     * 见 {@code OoderAnalyzerWrapper#tokenizeWithDomainDict}。
     */
    public static final String F_CONTENT_DOM = "contentDom";

    /** 单个 metadata 值超过该长度时仅存储不索引（Lucene 单词项上限约 32KB，此处保守取值）。 */
    private static final int META_INDEX_MAX_LEN = 512;

    @Autowired
    private LuceneProperties properties;

    @Autowired
    private OoderAnalyzerWrapper analyzerWrapper;

    @Autowired
    private LuceneIndexDirectoryManager directoryManager;

    private final Map<String, IndexWriter> writerCache = new ConcurrentHashMap<>();
    private final Map<String, IncrementalIndexTracker> trackerCache = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        log.info("[LuceneIndexService] 初始化完成");
    }

    @Override
    public String indexDocument(IndexDocument doc) {
        try {
            IndexWriter writer = getIndexWriter(doc.getKbId());
            Document luceneDoc = toLuceneDocument(doc);
            writer.updateDocument(new Term(F_DOC_ID, doc.getDocId()), luceneDoc);
            // ★ P0-AD修复: 移除每文档commit(性能极差)，依赖RAMBufferSizeMB自动flush，由flushAll统一commit
            getTracker(doc.getKbId()).record(doc.getDocId(),
                doc.getFileFingerprint() != null ? doc.getFileFingerprint() : "",
                doc.getFileModified());
            log.debug("[LuceneIndexService] 索引文档: docId={}, kbId={}", doc.getDocId(), doc.getKbId());
            return doc.getDocId();
        } catch (IOException e) {
            log.error("[LuceneIndexService] 索引文档失败: docId={}, error={}", doc.getDocId(), e.getMessage());
            throw new RuntimeException("索引文档失败: " + doc.getDocId(), e);
        }
    }

    @Override
    public List<String> batchIndex(List<IndexDocument> docs) {
        List<String> result = new ArrayList<>();
        if (docs == null || docs.isEmpty()) return result;

        Map<String, List<IndexDocument>> byKbId = new LinkedHashMap<>();
        for (IndexDocument doc : docs) {
            byKbId.computeIfAbsent(doc.getKbId(), k -> new ArrayList<>()).add(doc);
        }

        for (Map.Entry<String, List<IndexDocument>> entry : byKbId.entrySet()) {
            String kbId = entry.getKey();
            List<IndexDocument> kbDocs = entry.getValue();
            try {
                IndexWriter writer = getIndexWriter(kbId);
                for (IndexDocument doc : kbDocs) {
                    Document luceneDoc = toLuceneDocument(doc);
                    writer.updateDocument(new Term(F_DOC_ID, doc.getDocId()), luceneDoc);
                    getTracker(kbId).record(doc.getDocId(),
                        doc.getFileFingerprint() != null ? doc.getFileFingerprint() : "",
                        doc.getFileModified());
                    result.add(doc.getDocId());
                }
                writer.commit();
                log.info("[LuceneIndexService] 批量索引: kbId={}, count={}", kbId, kbDocs.size());
            } catch (IOException e) {
                log.error("[LuceneIndexService] 批量索引失败: kbId={}, error={}", kbId, e.getMessage());
            }
        }
        return result;
    }

    @Override
    public int incrementalIndex(String directoryPath, String kbId) {
        Path dir = Paths.get(directoryPath);
        if (!Files.exists(dir) || !Files.isDirectory(dir)) {
            log.warn("[LuceneIndexService] 目录不存在: {}", directoryPath);
            return 0;
        }

        IncrementalIndexTracker tracker = getTracker(kbId);
        int updated = 0;

        try {
            List<Path> files = new ArrayList<>();
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString().toLowerCase();
                    if (name.endsWith(".md") || name.endsWith(".txt") || name.endsWith(".json")
                        || name.endsWith(".pdf") || name.endsWith(".docx")) {
                        files.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });

            for (Path file : files) {
                String docId = "file_" + file.hashCode();
                long modified = Files.getLastModifiedTime(file).toMillis();
                String fingerprint = computeFingerprint(file);

                if (tracker.needsUpdate(docId, fingerprint, modified)) {
                    try {
                        String content = new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8);
                        String relativePath = dir.relativize(file).toString().replace('\\', '/');
                        IndexDocument doc = new IndexDocument(docId, kbId, file.getFileName().toString(), content)
                            .filePath(relativePath)
                            .fileType(getExtension(file.getFileName().toString()))
                            .fileModified(modified)
                            .fileFingerprint(fingerprint);
                        indexDocument(doc);
                        updated++;
                    } catch (Exception e) {
                        log.debug("[LuceneIndexService] 增量索引文件失败: {}", file);
                    }
                }
            }

            tracker.save();
            log.info("[LuceneIndexService] 增量索引完成: dir={}, kbId={}, updated={}", directoryPath, kbId, updated);
        } catch (IOException e) {
            log.error("[LuceneIndexService] 增量索引失败: {}", e.getMessage());
        }
        return updated;
    }

    @Override
    public void deleteDocument(String docId, String kbId) {
        try {
            IndexWriter writer = getIndexWriter(kbId);
            writer.deleteDocuments(new Term(F_DOC_ID, docId));
            writer.commit();
            getTracker(kbId).remove(docId);
            log.debug("[LuceneIndexService] 删除文档索引: docId={}, kbId={}", docId, kbId);
        } catch (IOException e) {
            log.error("[LuceneIndexService] 删除文档索引失败: {}", e.getMessage());
        }
    }

    @Override
    public void deleteByKbId(String kbId) {
        try {
            IndexWriter writer = getIndexWriter(kbId);
            writer.deleteAll();
            writer.commit();
            getTracker(kbId).save();
            log.info("[LuceneIndexService] 删除知识库全部索引: kbId={}", kbId);
        } catch (IOException e) {
            log.error("[LuceneIndexService] 删除知识库索引失败: {}", e.getMessage());
        }
    }

    @Override
    public void rebuildIndex(String kbId) {
        try {
            deleteByKbId(kbId);
            log.info("[LuceneIndexService] 重建知识库索引: kbId={}", kbId);
        } catch (Exception e) {
            log.error("[LuceneIndexService] 重建索引失败: {}", e.getMessage());
        }
    }

    @Override
    public void optimizeIndex(String kbId) {
        try {
            IndexWriter writer = getIndexWriter(kbId);
            writer.forceMerge(1);
            log.info("[LuceneIndexService] 优化索引完成: kbId={}", kbId);
        } catch (IOException e) {
            log.error("[LuceneIndexService] 优化索引失败: {}", e.getMessage());
        }
    }

    @Override
    public Map<String, Object> getIndexStats(String kbId) {
        Map<String, Object> stats = new LinkedHashMap<>();
        DirectoryReader reader = null;
        try {
            // ★ P0-AC修复: 优先使用 IndexWriter 获取 reader，避免锁冲突
            IndexWriter writer = writerCache.get(kbId);
            if (writer != null && writer.isOpen()) {
                reader = DirectoryReader.open(writer);
            } else {
                Directory directory = directoryManager.getDirectory(kbId);
                reader = DirectoryReader.open(directory);
            }
            stats.put("kbId", kbId);
            stats.put("totalDocs", reader.numDocs());
            stats.put("maxDoc", reader.maxDoc());
            stats.put("hasDeletions", reader.hasDeletions());
            stats.put("numSegments", reader.leaves().size());
            stats.put("trackedDocs", getTracker(kbId).size());
        } catch (Exception e) {
            stats.put("error", e.getMessage());
        } finally {
            if (reader != null) {
                try { reader.close(); } catch (IOException ignored) {}
            }
        }
        return stats;
    }

    @Override
    public void closeAll() {
        for (Map.Entry<String, IndexWriter> entry : writerCache.entrySet()) {
            try {
                entry.getValue().close();
            } catch (IOException e) {
                log.warn("[LuceneIndexService] 关闭IndexWriter失败: kbId={}", entry.getKey());
            }
        }
        writerCache.clear();
        for (IncrementalIndexTracker tracker : trackerCache.values()) {
            tracker.save();
        }
        log.info("[LuceneIndexService] 所有IndexWriter已关闭");
    }

    /**
     * ★ P0-AC修复: 获取 DirectoryReader（优先从 IndexWriter 获取，避免锁冲突）。
     * 调用方负责关闭返回的 reader。
     */
    @Override
    public DirectoryReader acquireReader(String kbId) throws IOException {
        IndexWriter writer = writerCache.get(kbId);
        if (writer != null && writer.isOpen()) {
            return DirectoryReader.open(writer);
        }
        Directory directory = directoryManager.getDirectory(kbId);
        return DirectoryReader.open(directory);
    }

    /**
     * ★ P0-AD修复: 提交所有未commit的索引变更。
     */
    @Override
    public void flushAll() {
        for (Map.Entry<String, IndexWriter> entry : writerCache.entrySet()) {
            try {
                if (entry.getValue().isOpen()) {
                    entry.getValue().commit();
                }
            } catch (IOException e) {
                log.warn("[LuceneIndexService] flushAll commit失败: kbId={}", entry.getKey());
            }
        }
        log.info("[LuceneIndexService] flushAll完成: {}个kbId已提交", writerCache.size());
    }

    private IndexWriter getIndexWriter(String kbId) throws IOException {
        return writerCache.computeIfAbsent(kbId, k -> {
            try {
                Directory directory = directoryManager.getDirectory(kbId);
                IndexWriterConfig config = new IndexWriterConfig(analyzerWrapper.getAnalyzer());
                config.setOpenMode(IndexWriterConfig.OpenMode.CREATE_OR_APPEND);
                config.setRAMBufferSizeMB(properties.getRamBufferSizeMb());
                if ("concurrent".equals(properties.getMergeSchedulerType())) {
                    config.setMergeScheduler(new ConcurrentMergeScheduler());
                }
                return new IndexWriter(directory, config);
            } catch (IOException e) {
                throw new RuntimeException("创建IndexWriter失败: kbId=" + kbId, e);
            }
        });
    }

    private IncrementalIndexTracker getTracker(String kbId) {
        // ★ P0-B修复: 使用 kbId 隔离的 tracker 文件
        return trackerCache.computeIfAbsent(kbId,
            k -> new IncrementalIndexTracker(directoryManager.getIndexDir(kbId), kbId));
    }

    private Document toLuceneDocument(IndexDocument doc) {
        Document luceneDoc = new Document();
        luceneDoc.add(new StringField(F_DOC_ID, doc.getDocId(), Field.Store.YES));
        luceneDoc.add(new StringField(F_KB_ID, doc.getKbId(), Field.Store.YES));
        luceneDoc.add(new TextField(F_TITLE, doc.getTitle() != null ? doc.getTitle() : "", Field.Store.YES));
        luceneDoc.add(new TextField(F_CONTENT, doc.getContent() != null ? doc.getContent() : "", Field.Store.YES));
        luceneDoc.add(new StoredField(F_SUMMARY, doc.getSummary() != null ? doc.getSummary() : ""));
        if (doc.getFilePath() != null) luceneDoc.add(new StringField(F_FILE_PATH, doc.getFilePath(), Field.Store.YES));
        if (doc.getVfsPath() != null) luceneDoc.add(new StringField(F_VFS_PATH, doc.getVfsPath(), Field.Store.YES));
        if (doc.getFileType() != null) luceneDoc.add(new StringField(F_FILE_TYPE, doc.getFileType(), Field.Store.YES));
        if (doc.getCategory() != null) luceneDoc.add(new StringField(F_CATEGORY, doc.getCategory(), Field.Store.YES));
        if (doc.getTags() != null) {
            for (String tag : doc.getTags()) {
                luceneDoc.add(new TextField(F_TAGS, tag, Field.Store.YES));
            }
        }
        if (doc.getAuthor() != null) luceneDoc.add(new StringField(F_AUTHOR, doc.getAuthor(), Field.Store.YES));
        luceneDoc.add(new LongPoint(F_FILE_MODIFIED, doc.getFileModified()));
        luceneDoc.add(new StoredField(F_FILE_MODIFIED, doc.getFileModified()));
        if (doc.getFileFingerprint() != null) {
            luceneDoc.add(new StringField(F_FINGERPRINT, doc.getFileFingerprint(), Field.Store.YES));
        }
        // ★ 2026-10-01（D1）：业务 metadata 落盘（meta.<key>：精确项 + 存储值）
        writeMetadata(luceneDoc, doc.getMetadata());
        // ★ 2026-10-01（D7）：领域词典命中词（索引侧，与查询侧同源词表）
        writeDomainTerms(luceneDoc, doc.getTitle(), doc.getContent());
        return luceneDoc;
    }

    /**
     * ★ 2026-10-01（D1）：把 {@link IndexDocument#getMetadata()} 写入 Lucene 字段。
     *
     * <p>每个条目写为 {@code meta.<key>}，多值（集合）条目逐元素写入；值超过
     * {@link #META_INDEX_MAX_LEN} 时只存储不索引（避免超长单词项）。嵌套 Map 以字符串形式落存储值。</p>
     */
    private void writeMetadata(Document luceneDoc, Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Object> entry : metadata.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || key.isEmpty() || value == null) {
                continue;
            }
            String fieldName = F_META_PREFIX + key;
            if (value instanceof Iterable) {
                for (Object item : (Iterable<?>) value) {
                    if (item != null) {
                        addMetaField(luceneDoc, fieldName, String.valueOf(item));
                    }
                }
            } else {
                addMetaField(luceneDoc, fieldName, String.valueOf(value));
            }
        }
    }

    private void addMetaField(Document luceneDoc, String fieldName, String value) {
        if (value.length() <= META_INDEX_MAX_LEN) {
            luceneDoc.add(new StringField(fieldName, value, Field.Store.YES));
        } else {
            luceneDoc.add(new StoredField(fieldName, value));
        }
    }

    /**
     * ★ 2026-10-01（D7）：写入领域词典命中词（StringField 精确项，不存储）。
     *
     * <p>与查询侧的 {@code SearchQueryBuilder} 使用同一方法抽词，保证「索引词 == 查询词」，
     * 不受 ICU 分词粒度影响。</p>
     */
    private void writeDomainTerms(Document luceneDoc, String title, String content) {
        if (analyzerWrapper == null) {
            return;
        }
        Set<String> terms = new LinkedHashSet<>();
        terms.addAll(analyzerWrapper.tokenizeWithDomainDict(title));
        terms.addAll(analyzerWrapper.tokenizeWithDomainDict(content));
        for (String term : terms) {
            luceneDoc.add(new StringField(F_CONTENT_DOM, term, Field.Store.NO));
        }
    }

    private String computeFingerprint(Path file) {
        try {
            byte[] bytes = Files.readAllBytes(file);
            return org.apache.commons.codec.digest.DigestUtils.md5Hex(bytes);
        } catch (IOException e) {
            return String.valueOf(Files.exists(file) ? file.hashCode() : 0);
        }
    }

    private String getExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(dot + 1).toLowerCase() : "unknown";
    }
}
