package net.ooder.scene.core.context.metrics;

import net.ooder.sdk.context.ContextAuditSink;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 上下文审计日志（scene-engine 侧的落盘实现）。
 *
 * <p>T1-3：本类实现 context-spi 的 {@link ContextAuditSink}，成为「上下文迭代审计出口」的
 * 唯一实现 —— 此前该接口（原内嵌于 {@code DefaultContextStore}）零实现、零消费者，
 * 本类有实现有消费者但与之互不相认，两侧各成半环；收敛后两侧闭环。</p>
 */
public class ContextAuditLog implements ContextAuditSink {

    /** 审计类别：上下文内核写入（T1-3 新增，与 LIFECYCLE/BUDGET/ATTACHMENT/COMPRESSION 并列）。 */
    public static final String CATEGORY_CONTEXT = "CONTEXT";

    private static final Logger log = LoggerFactory.getLogger(ContextAuditLog.class);

    // 先初始化静态常量，再初始化INSTANCE，避免构造函数中使用未初始化的静态变量
    private static final int MAX_ENTRIES = 1000;
    private static final int FLUSH_THRESHOLD = 50;
    private static final long FLUSH_INTERVAL_SEC = 60;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private static final ContextAuditLog INSTANCE = new ContextAuditLog();

    public static ContextAuditLog getInstance() {
        return INSTANCE;
    }

    private final ConcurrentLinkedQueue<AuditEntry> entries = new ConcurrentLinkedQueue<>();
    private final ConcurrentHashMap<String, List<AuditEntry>> entriesByContext = new ConcurrentHashMap<>();

    // ===== 文件持久化 =====
    private final String persistDir;
    private final AtomicInteger unflushedCount = new AtomicInteger(0);
    private final ScheduledExecutorService flushScheduler;
    private volatile LocalDate lastFlushDate;

    private ContextAuditLog() {
        persistDir = System.getProperty("scene.audit.dir", "logs/audit");
        flushScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "audit-flush");
            t.setDaemon(true);
            return t;
        });
        // 定时flush
        flushScheduler.scheduleAtFixedRate(this::timedFlush, FLUSH_INTERVAL_SEC, FLUSH_INTERVAL_SEC, TimeUnit.SECONDS);
        // 启动时从文件恢复历史
        loadFromFiles();
    }

    public void log(String contextId, String category, String action, String detail) {
        log(contextId, category, action, detail, null);
    }

    public void log(String contextId, String category, String action, String detail, AuditMetadata metadata) {
        AuditEntry entry = new AuditEntry(contextId, category, action, detail, metadata);
        entries.add(entry);

        entriesByContext.computeIfAbsent(contextId, k -> Collections.synchronizedList(new ArrayList<>()))
                .add(entry);

        while (entries.size() > MAX_ENTRIES) {
            entries.poll();
        }

        if (log.isDebugEnabled()) {
            log.debug("[Audit] ctx={} cat={} action={} detail={}", contextId, category, action, detail);
        }

        // 阈值触发异步flush
        if (unflushedCount.incrementAndGet() >= FLUSH_THRESHOLD) {
            flushScheduler.execute(this::doFlush);
        }
    }

    public List<AuditEntry> getEntries(String contextId) {
        List<AuditEntry> list = entriesByContext.get(contextId);
        return list != null ? new ArrayList<>(list) : Collections.emptyList();
    }

    public List<AuditEntry> getRecentEntries(int limit) {
        List<AuditEntry> all = new ArrayList<>(entries);
        int start = Math.max(0, all.size() - limit);
        return all.subList(start, all.size());
    }

    public List<AuditEntry> getEntriesByCategory(String category) {
        List<AuditEntry> result = new ArrayList<>();
        for (AuditEntry entry : entries) {
            if (category.equals(entry.category)) {
                result.add(entry);
            }
        }
        return result;
    }

    public List<AuditEntry> getEntriesByTimeRange(long startMs, long endMs) {
        List<AuditEntry> result = new ArrayList<>();
        for (AuditEntry entry : entries) {
            if (entry.timestamp >= startMs && entry.timestamp <= endMs) {
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * 强制将未持久化的entries写入文件
     */
    public void flush() {
        doFlush();
    }

    private void timedFlush() {
        try {
            doFlush();
        } catch (Exception e) {
            log.warn("[Audit] 定时flush失败: {}", e.getMessage());
        }
    }

    private synchronized void doFlush() {
        if (unflushedCount.get() <= 0) return;

        List<AuditEntry> toFlush = new ArrayList<>();
        for (AuditEntry e : entries) {
            toFlush.add(e);
        }
        if (toFlush.isEmpty()) {
            unflushedCount.set(0);
            return;
        }

        try {
            Path dir = Path.of(persistDir);
            Files.createDirectories(dir);

            LocalDate today = LocalDate.now(ZoneId.systemDefault());
            String fileName = "audit-" + DATE_FMT.format(today) + ".jsonl";
            Path file = dir.resolve(fileName);

            try (BufferedWriter writer = Files.newBufferedWriter(file,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                for (AuditEntry entry : toFlush) {
                    writer.write(toJsonLine(entry));
                    writer.newLine();
                }
            }

            lastFlushDate = today;
            unflushedCount.set(0);
        } catch (Exception e) {
            log.warn("[Audit] flush到文件失败: {}", e.getMessage());
        }
    }

    private void loadFromFiles() {
        try {
            Path dir = Path.of(persistDir);
            if (!Files.isDirectory(dir)) return;

            List<AuditEntry> loaded = new ArrayList<>();
            // 读取今天和昨天的文件
            LocalDate today = LocalDate.now(ZoneId.systemDefault());
            for (int d = 0; d >= -1; d--) {
                LocalDate date = today.plusDays(d);
                Path file = dir.resolve("audit-" + DATE_FMT.format(date) + ".jsonl");
                if (!Files.isRegularFile(file)) continue;
                try (BufferedReader reader = Files.newBufferedReader(file)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.trim().isEmpty()) continue;
                        try {
                            AuditEntry entry = fromJsonLine(line);
                            if (entry != null) loaded.add(entry);
                        } catch (Exception ignored) {}
                    }
                }
            }

            // 取最近MAX_ENTRIES条
            int start = Math.max(0, loaded.size() - MAX_ENTRIES);
            for (int i = start; i < loaded.size(); i++) {
                AuditEntry entry = loaded.get(i);
                entries.add(entry);
                entriesByContext.computeIfAbsent(entry.contextId, k -> Collections.synchronizedList(new ArrayList<>()))
                        .add(entry);
            }
            unflushedCount.set(0);
            log.info("[Audit] 从文件恢复历史: loaded={}, restored={}", loaded.size(), entries.size());
        } catch (Exception e) {
            log.warn("[Audit] 加载历史文件失败: {}", e.getMessage());
        }
    }

    private static String toJsonLine(AuditEntry entry) {
        com.alibaba.fastjson2.JSONObject obj = new com.alibaba.fastjson2.JSONObject();
        obj.put("timestamp", entry.timestamp);
        obj.put("contextId", entry.contextId);
        obj.put("category", entry.category);
        obj.put("action", entry.action);
        obj.put("detail", entry.detail);
        if (entry.metadata != null) {
            com.alibaba.fastjson2.JSONObject meta = new com.alibaba.fastjson2.JSONObject();
            meta.put("originalTokens", entry.metadata.originalTokens);
            meta.put("resultTokens", entry.metadata.resultTokens);
            meta.put("compressionRatio", entry.metadata.compressionRatio);
            meta.put("compressionLevel", entry.metadata.compressionLevel);
            meta.put("fromState", entry.metadata.fromState);
            meta.put("toState", entry.metadata.toState);
            meta.put("attachmentId", entry.metadata.attachmentId);
            meta.put("importance", entry.metadata.importance);
            meta.put("ttlMs", entry.metadata.ttlMs);
            meta.put("budgetUsage", entry.metadata.budgetUsage);
            obj.put("metadata", meta);
        }
        return obj.toJSONString();
    }

    private static AuditEntry fromJsonLine(String line) {
        com.alibaba.fastjson2.JSONObject obj = com.alibaba.fastjson2.JSON.parseObject(line);
        if (obj == null) return null;
        AuditMetadata meta = null;
        com.alibaba.fastjson2.JSONObject metaObj = obj.getJSONObject("metadata");
        if (metaObj != null) {
            meta = new AuditMetadata();
            meta.originalTokens = metaObj.getIntValue("originalTokens");
            meta.resultTokens = metaObj.getIntValue("resultTokens");
            meta.compressionRatio = metaObj.getDoubleValue("compressionRatio");
            meta.compressionLevel = metaObj.getString("compressionLevel");
            meta.fromState = metaObj.getString("fromState");
            meta.toState = metaObj.getString("toState");
            meta.attachmentId = metaObj.getString("attachmentId");
            meta.importance = metaObj.getIntValue("importance");
            meta.ttlMs = metaObj.getLongValue("ttlMs");
            meta.budgetUsage = metaObj.getDoubleValue("budgetUsage");
        }
        AuditEntry entry = new AuditEntry(
            obj.getString("contextId"),
            obj.getString("category"),
            obj.getString("action"),
            obj.getString("detail"),
            meta
        );
        entry.timestamp = obj.getLongValue("timestamp");
        return entry;
    }

    public String getTraceReport(String contextId) {
        List<AuditEntry> list = getEntries(contextId);
        if (list.isEmpty()) return "No audit entries for context: " + contextId;

        StringBuilder sb = new StringBuilder();
        sb.append("=== Audit Trace for Context: ").append(contextId).append(" ===\n\n");

        String currentCategory = null;
        for (AuditEntry entry : list) {
            if (!entry.category.equals(currentCategory)) {
                currentCategory = entry.category;
                sb.append("\n[").append(currentCategory).append("]\n");
            }
            sb.append("  ").append(entry.timestamp).append(" | ");
            sb.append(entry.action);
            if (entry.detail != null && !entry.detail.isEmpty()) {
                sb.append(" | ").append(entry.detail);
            }
            if (entry.metadata != null) {
                sb.append(" | ").append(entry.metadata.toShortString());
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    /**
     * T1-3：作为 {@link ContextAuditSink} 的实现，接收上下文内核的写入回执。
     *
     * <p>结构化审计条目**即 {@link ContextDelta} 本身**（已含 at / owner / reason / scope / address /
     * layer / op / deltaId），故此处不另造条目类型，只把它映射为一条 {@link #CATEGORY_CONTEXT} 记录。</p>
     */
    @Override
    public void onApplied(ContextDelta delta, ContextView next) {
        if (delta == null) {
            return;
        }
        String contextId = delta.scope() != null ? delta.scope().correlationId() : null;
        String detail = delta.describe() + (next != null ? " → v=" + next.version() : "");
        // 动作名用枚举名（MERGE_FILL_NULL 等），与本类既有大写动作词表一致且可读
        log(contextId, CATEGORY_CONTEXT, delta.op().name(), detail);
    }

    public int getEntryCount() {
        return entries.size();
    }

    public void clearContext(String contextId) {
        entriesByContext.remove(contextId);
    }

    public static class AuditEntry {
        public long timestamp;
        public final String contextId;
        public final String category;
        public final String action;
        public final String detail;
        public final AuditMetadata metadata;

        public AuditEntry(String contextId, String category, String action, String detail, AuditMetadata metadata) {
            this.timestamp = System.currentTimeMillis();
            this.contextId = contextId;
            this.category = category;
            this.action = action;
            this.detail = detail;
            this.metadata = metadata;
        }
    }

    public static class AuditMetadata {
        public int originalTokens;
        public int resultTokens;
        public double compressionRatio;
        public String compressionLevel;
        public String fromState;
        public String toState;
        public String attachmentId;
        public int importance;
        public long ttlMs;
        public double budgetUsage;

        public String toShortString() {
            StringBuilder sb = new StringBuilder("{");
            if (originalTokens > 0) sb.append("origTokens=").append(originalTokens);
            if (resultTokens > 0) sb.append(", resultTokens=").append(resultTokens);
            if (compressionRatio > 0) sb.append(", ratio=").append(String.format("%.1f%%", compressionRatio * 100));
            if (compressionLevel != null) sb.append(", level=").append(compressionLevel);
            if (fromState != null) sb.append(", ").append(fromState).append("->").append(toState);
            if (attachmentId != null) sb.append(", attId=").append(attachmentId);
            if (importance > 0) sb.append(", importance=").append(importance);
            if (ttlMs > 0) sb.append(", ttl=").append(ttlMs / 60000).append("min");
            if (budgetUsage > 0) sb.append(", budgetUsage=").append(String.format("%.1f%%", budgetUsage * 100));
            sb.append("}");
            return sb.toString();
        }
    }
}
