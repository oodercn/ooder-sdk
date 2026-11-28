package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 上下文时间线（**L4 追加语义**的唯一实现）。
 *
 * <p>L4（MEMORY）定义为 append-only：历史不可改写。本类把这条语义落成可执行规则：</p>
 * <ol>
 *   <li>每次追加分配一个**新地址** {@code {folder}/{seq}}，序号零填充 12 位 →
 *       字典序即数值序，取最新无需读取全部条目；</li>
 *   <li>写入算子固定 {@link MergeOp#APPEND} —— 新地址上等价于创建，已存在地址上等价于拒绝改写；</li>
 *   <li>序号一律来自 {@link #next(ContextAddress)}（基于目录既有条目推导），**不使用进程内计数器**；</li>
 *   <li>序号同时写入文档（{@link ContextKey.Memory#SEQ}），供读侧与验收取证。</li>
 * </ol>
 *
 * <p>并发说明：跨进程并发追加可能分配到相同序号，此时后写者会被 {@code APPEND_ONLY}
 * 段级语义或 APPEND 冲突拒绝（fail-closed），不会静默覆盖。跨进程强一致需 CAS 序号，
 * 属后续批次。</p>
 */
public class ContextTimeline implements ContextSequence {

    /** 序号格式：零填充 12 位（字典序 = 数值序）。 */
    public static final String SEQ_FORMAT = "%012d";

    private static final Pattern NUMERIC = Pattern.compile("\\d+");

    private final ContextStore store;

    public ContextTimeline(ContextStore store) {
        if (store == null) {
            throw new ContextContractException("timeline.store_null", "时间线需要 ContextStore");
        }
        this.store = store;
    }

    public ContextStore store() {
        return store;
    }

    @Override
    public long next(ContextAddress folder) {
        long max = 0L;
        for (String entry : entries(folder)) {
            max = Math.max(max, Long.parseLong(entry));
        }
        return max + 1L;
    }

    /** 时间线上的全部序号（升序）。 */
    public List<String> entries(ContextAddress folder) {
        List<String> names = new ArrayList<>();
        for (String child : store.children(folder)) {
            if (NUMERIC.matcher(child).matches()) {
                names.add(child);
            }
        }
        Collections.sort(names);
        return names;
    }

    /** 最新一条（无条目返回 empty）。 */
    public Optional<ContextView> latest(ContextAddress folder) {
        List<String> names = entries(folder);
        if (names.isEmpty()) {
            return Optional.empty();
        }
        ContextView view = store.read(entryAddress(folder, Long.parseLong(names.get(names.size() - 1))));
        return view.exists() ? Optional.of(view) : Optional.empty();
    }

    /** 全部条目（按序号升序）。 */
    public List<ContextView> history(ContextAddress folder) {
        List<ContextView> views = new ArrayList<>();
        for (String name : entries(folder)) {
            ContextView view = store.read(entryAddress(folder, Long.parseLong(name)));
            if (view.exists()) {
                views.add(view);
            }
        }
        return views;
    }

    /**
     * 追加一条记录（分配新序号 + {@link MergeOp#APPEND}）。
     *
     * @return 写入后的视图（即新条目本身）
     */
    public ContextView append(ContextAddress folder,
                              ContextLayer layer,
                              Map<String, Object> payload,
                              List<ContextRef> refs,
                              ContextScope scope,
                              String owner,
                              String reason) {
        long seq = next(folder);
        ContextAddress address = entryAddress(folder, seq);
        ContextDelta delta = ContextDelta.builder()
                .address(address)
                .layer(layer)
                .op(MergeOp.APPEND)
                .scope(scope)
                .owner(owner)
                .reason(reason)
                .payload(payload)
                .refs(refs)
                .put(ContextKey.Memory.SEQ, seq)
                .deriveId()
                .build();
        ApplyResult result = store.apply(delta);
        if (!result.isOk()) {
            throw new ContextContractException("timeline.append_failed",
                    "追加失败: " + address.toUri() + " → " + result.status() + " " + result.detail());
        }
        return result.view();
    }

    /** 由目录地址与序号构造条目地址（目录键 + 序号键）。 */
    public static ContextAddress entryAddress(ContextAddress folder, long seq) {
        return folder.appendKey(String.format(SEQ_FORMAT, seq));
    }
}
