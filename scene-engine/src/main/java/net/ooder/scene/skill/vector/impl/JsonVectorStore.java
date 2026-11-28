package net.ooder.scene.skill.vector.impl;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONReader;
import net.ooder.scene.skill.vector.VectorStore;
import net.ooder.scene.skill.vector.VectorData;
import net.ooder.scene.skill.vector.SearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * JSON文件向量存储实现
 *
 * <p>基于JSON文件的持久化向量存储，支持数据恢复。</p>
 *
 * @author ooder
 * @since 2.3
 */
public class JsonVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(JsonVectorStore.class);

    private static final String VECTORS_FILE = "vectors.json";

    private final String basePath;
    private final int dimension;
    private final boolean autoSave;
    private final long saveIntervalMs;

    private final Map<String, VectorEntry> vectors = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private volatile boolean dirty = false;
    private boolean initialized = false;

    public JsonVectorStore(String basePath, int dimension) {
        this(basePath, dimension, true, 5000);
    }

    public JsonVectorStore(String basePath, int dimension, boolean autoSave, long saveIntervalMs) {
        this.basePath = basePath;
        this.dimension = dimension;
        this.autoSave = autoSave;
        this.saveIntervalMs = saveIntervalMs;
    }

    public void initialize() {
        log.info("Initializing JsonVectorStore at: {}", basePath);

        try {
            Path baseDir = Paths.get(basePath);
            if (!Files.exists(baseDir)) {
                Files.createDirectories(baseDir);
                log.info("Created base directory: {}", basePath);
            }

            loadVectors();

            if (autoSave) {
                startAutoSave();
            }

            initialized = true;
            log.info("JsonVectorStore initialized. Loaded {} vectors, dimension: {}", vectors.size(), dimension);

        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize JsonVectorStore: " + e.getMessage(), e);
        }
    }

    public void close() {
        if (scheduler != null && !scheduler.isShutdown()) {
            scheduler.shutdown();
            try {
                if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            } catch (InterruptedException e) {
                scheduler.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }

        if (dirty) {
            saveVectors();
        }

        initialized = false;
        log.info("JsonVectorStore closed");
    }

    private void loadVectors() {
        File file = Paths.get(basePath, VECTORS_FILE).toFile();
        if (!file.exists()) {
            return;
        }

        // ★ 2026-09-16 OOM 修复：原用 Files.readString 一次性读入 ~50MB 字符串（UTF-16 驻留翻倍）
        //   再 parseArray(json) —— 单次装载瞬态峰值约 150-250MB。改为流式解析，避免大字符串驻留。
        try {
            // 读 byte[]（≈50MB）而非 String（UTF-16 驻留 ≈100MB）+ 免去 String→byte[] 再编码；
            // 配合 JSONReader 流式读取，装载期瞬态峰值约为原实现的一半。
            byte[] bytes = Files.readAllBytes(file.toPath());
            List<VectorEntry> list;
            try (JSONReader reader = JSONReader.of(bytes)) {
                list = reader.readArray(VectorEntry.class);
            }
            if (list != null) {
                for (VectorEntry entry : list) {
                    vectors.put(entry.id, entry);
                }
            }
            log.debug("Loaded {} vectors", vectors.size());
        } catch (IOException e) {
            log.error("Failed to load vectors: {}", e.getMessage(), e);
        }
    }

    /**
     * 全量落盘（原子替换）。
     *
     * <p>★ 2026-09-16 启动期 OOM 根因修复（实测栈：{@code GuideTrainingKnowledgeInitializer.addDocIfNotExists:192
     * → kbService.addDocument → 向量写入}）：原实现为</p>
     * <pre>
     * String json = JSON.toJSONString(new ArrayList&lt;&gt;(vectors.values()), PrettyFormat);
     * Files.writeString(file, json);
     * </pre>
     * <p>在 ~2900 条 1536 维向量（≈50MB 文本）规模下，**每次保存**都要：构建整份美化 JSON 字符串
     * （UTF-16 驻留 ≈100MB）→ 再编码成 byte[]（≈50MB）；而批量索引期间 {@code dirty} 持续为真、
     * 自动保存每 5s 触发一次，形成高频大对象分配 → GC 饥饿（实测 HikariPool "Thread starvation
     * or clock leap detected"）→ 6G 堆被压至 {@code OutOfMemoryError}。</p>
     *
     * <p>现改为：**去掉 PrettyFormat**（体积/CPU 显著下降）+ **流式写入临时文件**（峰值仅 1MB 缓冲区）
     * + **原子替换**（避免写一半被读到残缺 JSON）。</p>
     */
    private synchronized void saveVectors() {
        File file = Paths.get(basePath, VECTORS_FILE).toFile();
        File tmp = new File(file.getParentFile(), VECTORS_FILE + ".tmp");
        try (OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 1 << 20)) {
            JSON.writeTo(os, new ArrayList<>(vectors.values()));
        } catch (IOException e) {
            log.error("Failed to save vectors: {}", e.getMessage(), e);
            return;
        }
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
            log.debug("Saved {} vectors", vectors.size());
        } catch (IOException e) {
            log.error("Failed to replace vectors file: {}", e.getMessage(), e);
        }
    }

    private void startAutoSave() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "json-vector-autosave");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleAtFixedRate(() -> {
            if (dirty) {
                saveVectors();
            }
        }, saveIntervalMs, saveIntervalMs, TimeUnit.MILLISECONDS);
        log.debug("Auto-save started with interval: {}ms", saveIntervalMs);
    }

    private void markDirty() {
        dirty = true;
    }

    @Override
    public void insert(String id, float[] vector, Map<String, Object> metadata) {
        validateVector(vector);

        VectorEntry entry = new VectorEntry(id, vector.clone(), metadata != null ? new HashMap<>(metadata) : new HashMap<>());
        vectors.put(id, entry);
        markDirty();

        log.debug("Inserted vector: {}, total: {}", id, vectors.size());
    }

    @Override
    public void batchInsert(List<VectorData> dataList) {
        for (VectorData data : dataList) {
            insert(data.getId(), data.getVector(), data.getMetadata());
        }
        log.info("Batch inserted {} vectors, total: {}", dataList.size(), vectors.size());
    }

    @Override
    public List<SearchResult> search(float[] queryVector, int topK, Map<String, Object> filters) {
        validateVector(queryVector);

        List<SearchResult> results = new ArrayList<>();

        for (VectorEntry entry : vectors.values()) {
            if (!matchesFilters(entry.metadata, filters)) {
                continue;
            }

            float score = cosineSimilarity(queryVector, entry.vector);
            SearchResult result = new SearchResult(entry.id, score, entry.metadata);
            result.setVector(entry.vector);
            // ★ P0(2026-11-02)：回填分块正文 —— 此前 search 只返回 id/score/metadata，
            //   KnowledgeBaseServiceImpl 拿到的 content 恒为 null，RAG 注入与结果展示都缺正文。
            //   正文字段由索引侧写入 metadata["content"]；旧数据缺失时由检索侧按 chunkId 回查。
            if (entry.metadata != null) {
                Object content = entry.metadata.get("content");
                if (content != null) {
                    result.setContent(String.valueOf(content));
                }
            }
            results.add(result);
        }

        results.sort((a, b) -> Float.compare(b.getScore(), a.getScore()));

        if (results.size() > topK) {
            results = results.subList(0, topK);
        }

        log.debug("Search returned {} results", results.size());
        return results;
    }

    @Override
    public void delete(String id) {
        VectorEntry removed = vectors.remove(id);
        if (removed != null) {
            markDirty();
            log.debug("Deleted vector: {}", id);
        }
    }

    @Override
    public void deleteByMetadata(Map<String, Object> filters) {
        List<String> toDelete = new ArrayList<>();

        for (Map.Entry<String, VectorEntry> entry : vectors.entrySet()) {
            if (matchesFilters(entry.getValue().metadata, filters)) {
                toDelete.add(entry.getKey());
            }
        }

        for (String id : toDelete) {
            vectors.remove(id);
        }

        if (!toDelete.isEmpty()) {
            markDirty();
        }

        log.info("Deleted {} vectors by metadata filters", toDelete.size());
    }

    @Override
    public int getDimension() {
        return dimension;
    }

    @Override
    public long count() {
        return vectors.size();
    }

    @Override
    public Set<String> ids() {
        return new HashSet<>(vectors.keySet());
    }

    @Override
    public void clear() {
        vectors.clear();
        markDirty();
        log.info("Cleared all vectors");
    }

    private void validateVector(float[] vector) {
        if (vector == null || vector.length != dimension) {
            throw new IllegalArgumentException(
                "Vector dimension mismatch. Expected: " + dimension + ", Actual: " + 
                (vector != null ? vector.length : "null")
            );
        }
    }

    private boolean matchesFilters(Map<String, Object> metadata, Map<String, Object> filters) {
        if (filters == null || filters.isEmpty()) {
            return true;
        }

        for (Map.Entry<String, Object> filter : filters.entrySet()) {
            Object value = metadata.get(filter.getKey());
            Object expect = filter.getValue();
            // ★ 2026-11-14（AP-09 知识点绑定）：支持**集合型过滤值**（如 layer=[SCENE_GROUP]、
            //   kbId=[kb1,kb2]）。此前一律 Objects.equals，List 与 String 永不相等 ⇒
            //   KnowledgeLayerManager.crossLayerSearch / searchKnowledge 恒返回空，
            //   表现为“绑定成功但检索没有任何命中”。
            if (expect instanceof java.util.Collection) {
                if (!((java.util.Collection<?>) expect).contains(value)) {
                    return false;
                }
                continue;
            }
            if (!Objects.equals(value, expect)) {
                return false;
            }
        }

        return true;
    }

    private float cosineSimilarity(float[] v1, float[] v2) {
        float dotProduct = 0;
        float norm1 = 0;
        float norm2 = 0;

        for (int i = 0; i < v1.length; i++) {
            dotProduct += v1[i] * v2[i];
            norm1 += v1[i] * v1[i];
            norm2 += v2[i] * v2[i];
        }

        if (norm1 == 0 || norm2 == 0) {
            return 0;
        }

        return dotProduct / (float) (Math.sqrt(norm1) * Math.sqrt(norm2));
    }

    public void forceSave() {
        saveVectors();
    }

    public String getStorageType() {
        return "json";
    }

    public static class VectorEntry {
        public String id;
        public float[] vector;
        public Map<String, Object> metadata;

        public VectorEntry() {}

        public VectorEntry(String id, float[] vector, Map<String, Object> metadata) {
            this.id = id;
            this.vector = vector;
            this.metadata = metadata;
        }
    }
}
