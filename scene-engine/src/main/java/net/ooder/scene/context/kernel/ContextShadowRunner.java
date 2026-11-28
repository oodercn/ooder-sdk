package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ApplyResult;
import net.ooder.sdk.context.AssembledView;
import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextDelta;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextLayerAssembler;
import net.ooder.sdk.context.ContextStore;
import net.ooder.sdk.context.ContextTimeline;
import net.ooder.sdk.context.ContextView;
import net.ooder.sdk.context.MergeFunctions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 双跑影子比对执行器。
 *
 * <p>职责边界（重要）：**只观测，不改变权威**。在 {@link ContextKernelMode#SHADOW} 下
 * legacy 路径照旧执行并作为唯一对外结果；内核侧按
 * {@link LegacyLayerBridge#plan} 给出的等价改写并行执行，再把结果与
 * 「等价语义下的期望视图」做**严格比对**（键集合 + 值深比较 + 引用数）。</p>
 *
 * <p>比对刻意不比较 {@code version}/{@code fingerprint} —— 两者是各自存储的内部状态，
 * 本就不该相等。</p>
 *
 * <p>同时提供 L1 规则层的**读侧多源合成**入口 {@link #assembleRule(String)}，
 * 与写侧源分区（{@link LegacyLayerBridge#plan}）构成完整的 L1 多源合并闭环。</p>
 */
public class ContextShadowRunner {

    private static final Logger log = LoggerFactory.getLogger(ContextShadowRunner.class);

    private final ContextStore kernelStore;
    private final ContextKernelMode mode;
    private final ContextTimeline timeline;
    private final ContextBlobWriter blobWriter;
    private final ShadowStats stats = new ShadowStats();

    public ContextShadowRunner(ContextStore kernelStore, ContextKernelMode mode) {
        this(kernelStore, mode, null);
    }

    public ContextShadowRunner(ContextStore kernelStore, ContextKernelMode mode, ContextBlobWriter blobWriter) {
        if (kernelStore == null) {
            throw new IllegalArgumentException("ContextShadowRunner 需要 ContextStore");
        }
        this.kernelStore = kernelStore;
        this.mode = mode == null ? ContextKernelMode.LEGACY : mode;
        this.timeline = new ContextTimeline(kernelStore);
        this.blobWriter = blobWriter;
        log.info("[ContextKernel] 影子比对执行器初始化: mode={} (legacy=唯一权威, shadow=并行比对, kernel=内核权威), blobWriter={}",
                this.mode.code(), blobWriter == null ? "未装配" : "已装配");
    }

    public ContextKernelMode mode() {
        return mode;
    }

    public ShadowStats stats() {
        return stats;
    }

    public ContextStore kernelStore() {
        return kernelStore;
    }

    public ContextTimeline timeline() {
        return timeline;
    }

    /**
     * legacy 层写入的影子入口：由 {@code ContextLayerManager} 在完成 legacy 写入后调用。
     *
     * <p>仅 {@code ephemeral} 一层保持不可表达（不持久化）；其余五层均在批 2 完成等价改写。</p>
     */
    public ShadowOutcome shadowLegacyLayerWrite(String processInstId,
                                                String activityId,
                                                String legacyLayerKey,
                                                Map<String, Object> data) {
        if (!mode.isEnabled()) {
            stats.recordSkipped();
            return ShadowOutcome.skipped();
        }
        LegacyWritePlan plan;
        try {
            plan = LegacyLayerBridge.plan(processInstId, activityId, legacyLayerKey, data, timeline, blobWriter);
        } catch (RuntimeException e) {
            stats.recordFailed();
            return ShadowOutcome.failed("构造等价改写计划失败: " + e.getMessage());
        }
        if (!plan.expressible()) {
            stats.recordUnsupported(legacyLayerKey, plan.reason());
            log.debug("[ContextKernel] 语义缺口: legacy层={} → 新层={} 原因={}",
                    legacyLayerKey, plan.layer(), plan.reason());
            return ShadowOutcome.unsupported(legacyLayerKey, plan.reason());
        }
        return shadowApply(plan.toDelta(processInstId, activityId), plan.expectedView());
    }

    /**
     * 内核侧执行一次增量并与期望视图比对。
     *
     * @param delta        等价改写后的增量
     * @param expectedView 等价语义下的期望视图
     */
    public ShadowOutcome shadowApply(ContextDelta delta, ContextView expectedView) {
        if (!mode.isEnabled()) {
            stats.recordSkipped();
            return ShadowOutcome.skipped();
        }
        stats.recordShadowed();
        ApplyResult result;
        try {
            result = kernelStore.apply(delta);
        } catch (RuntimeException e) {
            stats.recordFailed();
            log.warn("[ContextKernel] 内核侧执行异常(已忽略，不影响 legacy): {} msg={}", delta.describe(), e.getMessage());
            return ShadowOutcome.failed(e.getMessage());
        }

        if (!result.isOk()) {
            String detail = result.status().code() + ": " + result.detail();
            stats.recordMismatch(delta.address().toUri() + " → " + detail);
            log.warn("[ContextKernel] 影子不一致(内核未接受): {} status={} detail={}",
                    delta.describe(), result.status(), result.detail());
            return ShadowOutcome.mismatch(result.view(), detail);
        }

        if (matches(result.view(), expectedView)) {
            stats.recordMatched();
            return ShadowOutcome.matched(result.view());
        }

        String diff = describeDifference(result.view(), expectedView);
        stats.recordMismatch(delta.address().toUri() + " → " + diff);
        log.warn("[ContextKernel] 影子不一致: {} kernel={} expected={} diff={}",
                delta.describe(), result.view().values().keySet(),
                expectedView == null ? null : expectedView.values().keySet(), diff);
        return ShadowOutcome.mismatch(result.view(), diff);
    }

    /**
     * L1 规则层读侧多源合成（与写侧源分区构成完整的多源合并闭环）。
     *
     * <p>优先级取自 {@link LegacyLayerBridge#ruleSourcePriority()}（先者优先）；
     * 同键冲突保留在 {@link AssembledView#conflicts()}，不静默覆盖。</p>
     */
    public AssembledView assembleRule(String processInstId) {
        ContextAddress folder = LegacyLayerBridge.layerFolder(processInstId, null, ContextLayer.RULE);
        Map<String, ContextAddress> sources = new LinkedHashMap<>();
        for (String source : LegacyLayerBridge.ruleSourcePriority()) {
            sources.put(source, ContextLayerAssembler.sourceAddress(folder, source));
        }
        return ContextLayerAssembler.assemble(kernelStore, ContextLayer.RULE, sources);
    }

    /** 语义比对：键集合一致 + 逐值深比较 + 引用数一致。 */
    public boolean matches(ContextView kernel, ContextView expected) {
        if (kernel == null || expected == null) {
            return kernel == expected;
        }
        if (!kernel.values().keySet().equals(expected.values().keySet())) {
            return false;
        }
        for (Map.Entry<String, Object> entry : expected.values().entrySet()) {
            if (!MergeFunctions.deepEquals(entry.getValue(), kernel.get(entry.getKey()))) {
                return false;
            }
        }
        return kernel.refs().size() == expected.refs().size();
    }

    private static String describeDifference(ContextView kernel, ContextView expected) {
        if (expected == null) {
            return "期望视图缺失";
        }
        Set<String> kernelKeys = new LinkedHashSet<>(kernel.values().keySet());
        Set<String> expectedKeys = new LinkedHashSet<>(expected.values().keySet());
        Set<String> missingInKernel = new LinkedHashSet<>(expectedKeys);
        missingInKernel.removeAll(kernelKeys);
        Set<String> extraInKernel = new LinkedHashSet<>(kernelKeys);
        extraInKernel.removeAll(expectedKeys);

        StringBuilder sb = new StringBuilder();
        if (!missingInKernel.isEmpty()) {
            sb.append("内核缺失键=").append(missingInKernel);
        }
        if (!extraInKernel.isEmpty()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append("内核多余键=").append(extraInKernel);
        }
        for (String key : expectedKeys) {
            if (kernelKeys.contains(key) && !MergeFunctions.deepEquals(expected.get(key), kernel.get(key))) {
                if (sb.length() > 0) {
                    sb.append("; ");
                }
                sb.append("值不同键=").append(key);
            }
        }
        if (kernel.refs().size() != expected.refs().size()) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append("引用数不同=").append(kernel.refs().size()).append('/').append(expected.refs().size());
        }
        return sb.length() == 0 ? "语义一致但被判为不一致（内部错误）" : sb.toString();
    }
}
