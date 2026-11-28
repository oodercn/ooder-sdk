package net.ooder.sdk.context;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * 上下文指标（D2 契约下沉：自 scene-engine
 * {@code net.ooder.scene.core.context.metrics.ContextMetrics} 迁入，内容零改动，仅包名变更）。
 *
 * <p>纯计数器（{@code java.util.concurrent} 无宿主依赖），故可下沉到契约层，
 * 使 engine / pro 共用同一份指标口径。**注意**：它是进程内静态单例，
 * 跨进程聚合需另行导出（本类不负责）。</p>
 */
public class ContextMetrics {

    private static final ContextMetrics INSTANCE = new ContextMetrics();

    public static ContextMetrics getInstance() {
        return INSTANCE;
    }

    private final LongAdder totalCompressions = new LongAdder();
    private final LongAdder totalCompressionTokensSaved = new LongAdder();
    private final LongAdder totalCompressionTimeMs = new LongAdder();
    private final LongAdder truncationCount = new LongAdder();
    private final LongAdder structuredCount = new LongAdder();
    private final LongAdder semanticCount = new LongAdder();
    private final LongAdder semanticFallbackCount = new LongAdder();

    private final LongAdder attachmentFullCount = new LongAdder();
    private final LongAdder attachmentSummaryOnlyCount = new LongAdder();
    private final LongAdder attachmentUnloadedCount = new LongAdder();
    private final LongAdder attachmentReloadCount = new LongAdder();
    private final LongAdder attachmentCacheHit = new LongAdder();
    private final LongAdder attachmentCacheMiss = new LongAdder();
    private final LongAdder attachmentEvictedCount = new LongAdder();

    private final LongAdder budgetCheckCount = new LongAdder();
    private final LongAdder budgetOverCount = new LongAdder();
    private final LongAdder budgetNearLimitCount = new LongAdder();

    private final LongAdder contextCreatedCount = new LongAdder();
    private final LongAdder contextExpiredCount = new LongAdder();
    private final LongAdder contextDestroyedCount = new LongAdder();
    private final LongAdder contextRetainedCount = new LongAdder();

    private final ConcurrentHashMap<String, AtomicLong> eventCounts = new ConcurrentHashMap<>();

    private ContextMetrics() {
    }

    public void recordCompression(String level, int originalTokens, int compressedTokens, long durationMs) {
        totalCompressions.increment();
        totalCompressionTokensSaved.add(originalTokens - compressedTokens);
        totalCompressionTimeMs.add(durationMs);

        if ("TRUNCATION".equals(level)) truncationCount.increment();
        else if ("STRUCTURED".equals(level)) structuredCount.increment();
        else if ("SEMANTIC".equals(level)) semanticCount.increment();
    }

    public void recordSemanticFallback() {
        semanticFallbackCount.increment();
    }

    public void recordAttachmentStateChange(String fromState, String toState) {
        if ("FULL".equals(toState)) attachmentFullCount.increment();
        else if ("SUMMARY_ONLY".equals(toState)) attachmentSummaryOnlyCount.increment();
        else if ("UNLOADED".equals(toState)) attachmentUnloadedCount.increment();
    }

    public void recordAttachmentReload(boolean cacheHit) {
        attachmentReloadCount.increment();
        if (cacheHit) attachmentCacheHit.increment();
        else attachmentCacheMiss.increment();
    }

    public void recordAttachmentEviction() {
        attachmentEvictedCount.increment();
    }

    public void recordBudgetCheck(boolean overBudget, boolean nearLimit) {
        budgetCheckCount.increment();
        if (overBudget) budgetOverCount.increment();
        else if (nearLimit) budgetNearLimitCount.increment();
    }

    public void recordContextLifecycle(String event) {
        if ("CREATED".equals(event)) contextCreatedCount.increment();
        else if ("EXPIRED".equals(event)) contextExpiredCount.increment();
        else if ("DESTROYED".equals(event)) contextDestroyedCount.increment();
        else if ("RETAINED".equals(event)) contextRetainedCount.increment();
    }

    public void recordEvent(String eventType) {
        eventCounts.computeIfAbsent(eventType, k -> new AtomicLong(0)).incrementAndGet();
    }

    public MetricsSnapshot getSnapshot() {
        MetricsSnapshot snapshot = new MetricsSnapshot();
        snapshot.totalCompressions = totalCompressions.sum();
        snapshot.totalCompressionTokensSaved = totalCompressionTokensSaved.sum();
        snapshot.totalCompressionTimeMs = totalCompressionTimeMs.sum();
        snapshot.truncationCount = truncationCount.sum();
        snapshot.structuredCount = structuredCount.sum();
        snapshot.semanticCount = semanticCount.sum();
        snapshot.semanticFallbackCount = semanticFallbackCount.sum();
        snapshot.avgCompressionTimeMs = snapshot.totalCompressions > 0
                ? snapshot.totalCompressionTimeMs / snapshot.totalCompressions : 0;

        snapshot.attachmentFullCount = attachmentFullCount.sum();
        snapshot.attachmentSummaryOnlyCount = attachmentSummaryOnlyCount.sum();
        snapshot.attachmentUnloadedCount = attachmentUnloadedCount.sum();
        snapshot.attachmentReloadCount = attachmentReloadCount.sum();
        snapshot.attachmentCacheHitRate = (attachmentCacheHit.sum() + attachmentCacheMiss.sum()) > 0
                ? (double) attachmentCacheHit.sum() / (attachmentCacheHit.sum() + attachmentCacheMiss.sum()) : 0;
        snapshot.attachmentEvictedCount = attachmentEvictedCount.sum();

        snapshot.budgetCheckCount = budgetCheckCount.sum();
        snapshot.budgetOverCount = budgetOverCount.sum();
        snapshot.budgetNearLimitCount = budgetNearLimitCount.sum();
        snapshot.budgetOverRate = snapshot.budgetCheckCount > 0
                ? (double) snapshot.budgetOverCount / snapshot.budgetCheckCount : 0;

        snapshot.contextCreatedCount = contextCreatedCount.sum();
        snapshot.contextExpiredCount = contextExpiredCount.sum();
        snapshot.contextDestroyedCount = contextDestroyedCount.sum();
        snapshot.contextRetainedCount = contextRetainedCount.sum();

        snapshot.eventCounts = new ConcurrentHashMap<>(eventCounts);
        return snapshot;
    }

    public String getReport() {
        MetricsSnapshot s = getSnapshot();
        StringBuilder sb = new StringBuilder();
        sb.append("=== Context Metrics Report ===\n\n");

        sb.append("-- Compression --\n");
        sb.append("  Total: ").append(s.totalCompressions).append("\n");
        sb.append("  Truncation: ").append(s.truncationCount);
        sb.append("  Structured: ").append(s.structuredCount);
        sb.append("  Semantic: ").append(s.semanticCount);
        sb.append("  Fallbacks: ").append(s.semanticFallbackCount).append("\n");
        sb.append("  Tokens Saved: ").append(s.totalCompressionTokensSaved);
        sb.append("  Avg Time: ").append(s.avgCompressionTimeMs).append("ms\n\n");

        sb.append("-- Attachments --\n");
        sb.append("  Full: ").append(s.attachmentFullCount);
        sb.append("  SummaryOnly: ").append(s.attachmentSummaryOnlyCount);
        sb.append("  Unloaded: ").append(s.attachmentUnloadedCount).append("\n");
        sb.append("  Reloads: ").append(s.attachmentReloadCount);
        sb.append("  CacheHitRate: ").append(String.format("%.1f%%", s.attachmentCacheHitRate * 100));
        sb.append("  Evicted: ").append(s.attachmentEvictedCount).append("\n\n");

        sb.append("-- Budget --\n");
        sb.append("  Checks: ").append(s.budgetCheckCount);
        sb.append("  OverBudget: ").append(s.budgetOverCount);
        sb.append("  NearLimit: ").append(s.budgetNearLimitCount);
        sb.append("  OverRate: ").append(String.format("%.1f%%", s.budgetOverRate * 100)).append("\n\n");

        sb.append("-- Lifecycle --\n");
        sb.append("  Created: ").append(s.contextCreatedCount);
        sb.append("  Expired: ").append(s.contextExpiredCount);
        sb.append("  Destroyed: ").append(s.contextDestroyedCount);
        sb.append("  Retained: ").append(s.contextRetainedCount).append("\n");

        return sb.toString();
    }

    public static class MetricsSnapshot {
        public long totalCompressions;
        public long totalCompressionTokensSaved;
        public long totalCompressionTimeMs;
        public long avgCompressionTimeMs;
        public long truncationCount;
        public long structuredCount;
        public long semanticCount;
        public long semanticFallbackCount;

        public long attachmentFullCount;
        public long attachmentSummaryOnlyCount;
        public long attachmentUnloadedCount;
        public long attachmentReloadCount;
        public double attachmentCacheHitRate;
        public long attachmentEvictedCount;

        public long budgetCheckCount;
        public long budgetOverCount;
        public long budgetNearLimitCount;
        public double budgetOverRate;

        public long contextCreatedCount;
        public long contextExpiredCount;
        public long contextDestroyedCount;
        public long contextRetainedCount;

        public ConcurrentHashMap<String, AtomicLong> eventCounts;
    }
}
