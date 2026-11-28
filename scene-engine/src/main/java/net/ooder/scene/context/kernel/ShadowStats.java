package net.ooder.scene.context.kernel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.LongAdder;

/**
 * 影子比对统计（供运行期观测与验收脚本取证）。
 *
 * <p>线程安全；最近差异与语义缺口保留有界样本，避免无界增长。</p>
 */
public class ShadowStats {

    private static final int MAX_SAMPLES = 20;

    private final LongAdder shadowed = new LongAdder();
    private final LongAdder matched = new LongAdder();
    private final LongAdder mismatched = new LongAdder();
    private final LongAdder unsupported = new LongAdder();
    private final LongAdder failed = new LongAdder();
    private final LongAdder skippedByMode = new LongAdder();

    private final ConcurrentLinkedDeque<String> recentMismatches = new ConcurrentLinkedDeque<>();
    private final Map<String, String> unsupportedReasons = new ConcurrentHashMap<>();

    void recordShadowed() {
        shadowed.increment();
    }

    void recordMatched() {
        matched.increment();
    }

    void recordMismatch(String detail) {
        mismatched.increment();
        addBounded(recentMismatches, detail);
    }

    void recordUnsupported(String legacyLayer, String reason) {
        unsupported.increment();
        if (legacyLayer != null) {
            unsupportedReasons.putIfAbsent(legacyLayer, reason == null ? "" : reason);
        }
    }

    void recordFailed() {
        failed.increment();
    }

    void recordSkipped() {
        skippedByMode.increment();
    }

    private static void addBounded(ConcurrentLinkedDeque<String> deque, String value) {
        deque.addLast(value == null ? "" : value);
        while (deque.size() > MAX_SAMPLES) {
            deque.pollFirst();
        }
    }

    public long shadowed() {
        return shadowed.sum();
    }

    public long matched() {
        return matched.sum();
    }

    public long mismatched() {
        return mismatched.sum();
    }

    public long unsupported() {
        return unsupported.sum();
    }

    public long failed() {
        return failed.sum();
    }

    public long skippedByMode() {
        return skippedByMode.sum();
    }

    public List<String> recentMismatches() {
        return new ArrayList<>(recentMismatches);
    }

    /** legacy 层键 → 无法等价表达的原因。 */
    public Map<String, String> unsupportedLayers() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(unsupportedReasons));
    }

    /** 便于日志/探针输出的一行摘要。 */
    public Map<String, Object> snapshot() {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("shadowed", shadowed());
        snapshot.put("matched", matched());
        snapshot.put("mismatched", mismatched());
        snapshot.put("unsupported", unsupported());
        snapshot.put("failed", failed());
        snapshot.put("skippedByMode", skippedByMode());
        snapshot.put("unsupportedLayers", unsupportedLayers());
        snapshot.put("recentMismatches", recentMismatches());
        return snapshot;
    }

    public void reset() {
        shadowed.reset();
        matched.reset();
        mismatched.reset();
        unsupported.reset();
        failed.reset();
        skippedByMode.reset();
        recentMismatches.clear();
        unsupportedReasons.clear();
    }

    @Override
    public String toString() {
        return "ShadowStats{shadowed=" + shadowed() + ", matched=" + matched()
                + ", mismatched=" + mismatched() + ", unsupported=" + unsupported()
                + ", failed=" + failed() + ", skipped=" + skippedByMode() + '}';
    }
}
