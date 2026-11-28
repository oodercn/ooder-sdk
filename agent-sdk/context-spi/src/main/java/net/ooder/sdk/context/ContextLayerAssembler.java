package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 多源合成器（**L1 多源合并语义**的唯一实现）。
 *
 * <p>问题：L1（RULE）是"规则层"，天然多源 —— 系统指令、流程定义、路由规则、红线规则、
 * 权限策略各自来自不同写入方。若共用一个地址，后写者会静默覆盖先写者（历史上
 * legacy SYSTEM/PROCESS 两层都存在此问题）。</p>
 *
 * <p>本类定义 L1 多源合并为**两步**：</p>
 * <ol>
 *   <li><b>写侧分区</b>：每个源写自己的分区地址 {@code {folder}/{source}}，
 *       源内用 {@link MergeOp#REPLACE}（源自己声明"我的最新状态"），源间互不影响；</li>
 *   <li><b>读侧合成</b>：按**显式优先级**合成一个逻辑视图 ——
 *       高优先级源的非 null 值胜出；同键被低优先级源写成不同值 → 记入
 *       {@link AssembledView#conflicts()}（**保留而非静默覆盖**）；引用按 hash 并入。</li>
 * </ol>
 *
 * <p>优先级由调用方以 {@link LinkedHashMap} 的迭代顺序声明（先者优先级高），
 * 不隐式依赖名称或写入时间。</p>
 */
public final class ContextLayerAssembler {

    private ContextLayerAssembler() {
    }

    /**
     * 合成多个源分区。
     *
     * @param store   上下文存储
     * @param layer   目标层（仅用于结果标注与校验）
     * @param sources 源名 → 源分区地址；**迭代顺序即优先级**（先者优先）
     */
    public static AssembledView assemble(ContextStore store,
                                         ContextLayer layer,
                                         Map<String, ContextAddress> sources) {
        if (store == null || layer == null || sources == null || sources.isEmpty()) {
            throw new ContextContractException("assemble.args_invalid",
                    "多源合成需要 store / layer / 非空 sources");
        }

        Map<String, Object> merged = new LinkedHashMap<>();
        Map<String, String> ownerByKey = new LinkedHashMap<>();
        Map<String, List<String>> conflicts = new LinkedHashMap<>();
        List<String> present = new ArrayList<>();
        List<ContextRef> refs = new ArrayList<>();
        Set<String> refHashes = new HashSet<>();
        List<String> sourceNames = new ArrayList<>(sources.keySet());

        for (Map.Entry<String, ContextAddress> entry : sources.entrySet()) {
            String sourceName = entry.getKey();
            ContextAddress address = entry.getValue();
            if (address == null) {
                continue;
            }
            ContextView view = store.read(address);
            if (!view.exists()) {
                continue;
            }
            present.add(sourceName);

            for (Map.Entry<String, Object> value : view.values().entrySet()) {
                String key = value.getKey();
                Object incoming = value.getValue();
                if (incoming == null) {
                    continue;
                }
                Object existing = merged.get(key);
                if (existing == null) {
                    merged.put(key, incoming);
                    ownerByKey.put(key, sourceName);
                    continue;
                }
                if (!MergeFunctions.deepEquals(existing, incoming)) {
                    conflicts.computeIfAbsent(key, k -> new ArrayList<>()).add(sourceName);
                }
            }

            for (ContextRef ref : view.refs()) {
                if (refHashes.add(ref.hash())) {
                    refs.add(ref);
                }
            }
        }

        return new AssembledView(layer, merged, refs, ownerByKey, conflicts, sourceNames, present);
    }

    /**
     * 便捷构造：L1 规则层的源分区地址 = {@code ruleFolder/{source}}。
     *
     * @param ruleFolder 规则层目录地址（形如 {@code instctx/{pid}/_/rule}）
     */
    public static ContextAddress sourceAddress(ContextAddress ruleFolder, String source) {
        return ruleFolder.appendKey(source);
    }
}
