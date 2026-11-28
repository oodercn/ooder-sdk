package net.ooder.scene.context.kernel;

import net.ooder.sdk.context.ContextAddress;
import net.ooder.sdk.context.ContextBlobWriter;
import net.ooder.sdk.context.ContextContractException;
import net.ooder.sdk.context.ContextLayer;
import net.ooder.sdk.context.ContextRef;
import net.ooder.sdk.context.ContextStore;
import net.ooder.sdk.context.ContextTimeline;
import net.ooder.sdk.context.ContextView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 内核权威网关（批 3：写路径切流）。
 *
 * <p>把「legacy 层键」的读写翻译为内核地址的读写，供 {@code ContextLayerManager} 在
 * {@link ContextKernelMode#KERNEL} 模式下委托。**仅在该模式下生效**；legacy/shadow 模式下
 * {@link #isKernelAuthoritative()} 为 false，调用方不得进入内核分支。</p>
 *
 * <p>读写语义映射（与 {@link LegacyLayerBridge} 的写侧改写一一对应）：</p>
 * <table>
 *   <caption>内核权威模式下的层读写</caption>
 *   <tr><th>legacy 层</th><th>写</th><th>读</th></tr>
 *   <tr><td>WORKING</td><td>REPLACE 到 {@code .../working}</td><td>直读该文档</td></tr>
 *   <tr><td>HISTORY</td><td>APPEND 到 {@code .../memory/{seq}}</td><td><b>取最新快照</b></td></tr>
 *   <tr><td>KNOWLEDGE</td><td>APPEND 到 {@code .../knowledge/{内容指纹}}</td>
 *       <td><b>条目聚合</b>（内容寻址 ⇒ 多版本共存，按条目合并）</td></tr>
 *   <tr><td>SYSTEM / PROCESS</td><td>REPLACE 到 {@code .../rule/{source}}</td><td>直读该源分区</td></tr>
 *   <tr><td>EPHEMERAL</td><td>不落盘（抛异常，由调用方回退本地缓存）</td><td>返回 null</td></tr>
 * </table>
 *
 * <p><b>已知语义差异</b>：legacy 的 KNOWLEDGE 是"单文档覆盖"，内核的 L5 是"内容寻址累积"，
 * 因此内核读返回的是**条目合并结果**（不再是单文档）。这是 L5 引用式语义的既定结果，
 * 不是缺陷；需要"某一个知识版本"时应按地址精确读取。</p>
 */
public class ContextKernelGateway {

    private static final Logger log = LoggerFactory.getLogger(ContextKernelGateway.class);

    private final ContextStore store;
    private final ContextKernelMode mode;
    private final ContextTimeline timeline;
    private final ContextBlobWriter blobWriter;

    public ContextKernelGateway(ContextStore store, ContextKernelMode mode, ContextBlobWriter blobWriter) {
        if (store == null) {
            throw new IllegalArgumentException("ContextKernelGateway 需要 ContextStore");
        }
        this.store = store;
        this.mode = mode == null ? ContextKernelMode.LEGACY : mode;
        this.timeline = new ContextTimeline(store);
        this.blobWriter = blobWriter;
        log.info("[ContextKernel] 内核权威网关初始化: mode={} (仅 kernel 模式生效), blobWriter={}",
                this.mode.code(), blobWriter == null ? "未装配" : "已装配");
    }

    public ContextKernelMode mode() {
        return mode;
    }

    /** 内核是否为权威。调用方**必须**据此决定是否走内核分支。 */
    public boolean isKernelAuthoritative() {
        return mode.isKernel();
    }

    public ContextStore store() {
        return store;
    }

    // ===== 写 =====

    /**
     * 以内核为权威写入一个 legacy 层。
     *
     * @throws ContextContractException 该层不可表达（如 EPHEMERAL）或写入被拒
     */
    public ContextView write(String processInstId, String activityId,
                             String legacyLayerKey, Map<String, Object> data) {
        LegacyWritePlan plan = LegacyLayerBridge.plan(processInstId, activityId, legacyLayerKey,
                data, timeline, blobWriter);
        if (!plan.expressible()) {
            throw new ContextContractException("gateway.not_expressible",
                    "legacy 层在内核中不可表达: " + legacyLayerKey + " — " + plan.reason());
        }
        if (!isKernelAuthoritative()) {
            throw new ContextContractException("gateway.not_authoritative",
                    "非 kernel 模式不得经内核写入: " + mode.code());
        }
        var result = store.apply(plan.toDelta(processInstId, activityId));
        if (!result.isOk()) {
            throw new ContextContractException("gateway.write_failed",
                    "内核写入失败: " + plan.address().toUri() + " → " + result.status() + " " + result.detail());
        }
        return result.view();
    }

    // ===== 读 =====

    /**
     * 以内核为权威读取一个 legacy 层。
     *
     * @return 层内容；不存在或该层不落盘时返回 {@code null}
     */
    public Map<String, Object> read(String processInstId, String activityId, String legacyLayerKey) {
        ContextLayer layer = LegacyLayerBridge.mapLayer(legacyLayerKey);
        if (layer == null) {
            return null;
        }
        if (LegacyLayerBridge.KEY_EPHEMERAL.equals(legacyLayerKey)) {
            return null; // 不落盘，由调用方回退本地缓存
        }
        if (LegacyLayerBridge.KEY_HISTORY.equals(legacyLayerKey)) {
            Optional<ContextView> latest =
                    timeline.latest(LegacyLayerBridge.layerFolder(processInstId, activityId, ContextLayer.MEMORY));
            return latest.map(view -> new LinkedHashMap<>(view.values())).orElse(null);
        }
        if (LegacyLayerBridge.KEY_KNOWLEDGE.equals(legacyLayerKey)) {
            return readKnowledgeEntries(
                    LegacyLayerBridge.layerFolder(processInstId, activityId, ContextLayer.KNOWLEDGE));
        }
        if (LegacyLayerBridge.KEY_SYSTEM.equals(legacyLayerKey) || LegacyLayerBridge.KEY_PROCESS.equals(legacyLayerKey)) {
            // L1 源分区：与写侧共用同一地址构造，避免"写 A 读 B"
            return readDocument(LegacyLayerBridge.ruleSourceAddress(processInstId, legacyLayerKey));
        }
        return readDocument(LegacyLayerBridge.layerFolder(processInstId, activityId, layer));
    }

    /** 读取单个文档（不存在返回 null）。 */
    private Map<String, Object> readDocument(ContextAddress address) {
        ContextView view = store.read(address);
        return view.exists() ? new LinkedHashMap<>(view.values()) : null;
    }

    /**
     * 聚合 L5 知识条目：内容寻址使多版本共存，读取时按条目合并（键先到先得 + 引用按 hash 并入）。
     */
    private Map<String, Object> readKnowledgeEntries(ContextAddress folder) {
        List<String> children = new ArrayList<>(store.children(folder));
        if (children.isEmpty()) {
            return null;
        }
        java.util.Collections.sort(children);
        Map<String, Object> merged = new LinkedHashMap<>();
        Set<String> refHashes = new HashSet<>();
        List<ContextRef> refs = new ArrayList<>();
        for (String child : children) {
            ContextView view = store.read(folder.appendKey(child));
            if (!view.exists()) {
                continue;
            }
            for (Map.Entry<String, Object> entry : view.values().entrySet()) {
                if (entry.getValue() != null) {
                    merged.putIfAbsent(entry.getKey(), entry.getValue());
                }
            }
            for (ContextRef ref : view.refs()) {
                if (refHashes.add(ref.hash())) {
                    refs.add(ref);
                }
            }
        }
        if (merged.isEmpty() && refs.isEmpty()) {
            return null;
        }
        return merged;
    }
}
