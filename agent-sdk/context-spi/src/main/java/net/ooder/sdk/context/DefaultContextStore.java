package net.ooder.sdk.context;

import java.util.ArrayList;
import java.util.List;

/**
 * 统一迭代算法的默认实现（**全仓唯一写路径**）。
 *
 * <p>九步算法：</p>
 * <ol>
 *   <li>校验：layer/op/scope/owner/reason 必填、层↔算子匹配 —— 由 {@link ContextDelta} 与
 *       {@link ContextScope} 的构造期校验前置完成（fail-fast）；</li>
 *   <li>归一：地址归一 —— 由 {@link ContextAddress#of} 构造期完成；</li>
 *   <li>读当前：{@link #read(ContextAddress)}；</li>
 *   <li>乐观锁：声明了 baseVersion 且不匹配 → {@link ApplyStatus#CONFLICT}（可重试）；</li>
 *   <li>合并：{@link MergeFunctions#apply}（纯函数）；</li>
 *   <li>幂等：{@code deltaId} 已处理**且**结果已体现在当前状态 → {@link ApplyStatus#REPLAYED}
 *       （必须先合并再判定，否则「同一内容在中间被别的写入改写后再次提交」会被误判为重放而丢写）；</li>
 *   <li>不变式：{@link ContextInvariants#check}（违规 fail-closed）；</li>
 *   <li>持久化：{@link ContextStorage#save}，按段的 {@link WriteSemantics} 原子执行；</li>
 *   <li>审计 + 幂等登记。</li>
 * </ol>
 *
 * <p>宿主（scene-engine / ooder-pro / aiserver）只提供 {@link ContextStorage} 实现，
 * **不得重新实现本流程** —— 这是「避免多重定义」的结构性保证。</p>
 */
public class DefaultContextStore implements ContextStore {

    private final ContextStorage storage;
    private final ContextAuditSink auditSink;

    public DefaultContextStore(ContextStorage storage) {
        this(storage, null);
    }

    public DefaultContextStore(ContextStorage storage, ContextAuditSink auditSink) {
        if (storage == null) {
            throw new ContextContractException("store.storage_null", "ContextStore 需要 ContextStorage");
        }
        this.storage = storage;
        this.auditSink = auditSink;
    }

    public ContextStorage storage() {
        return storage;
    }

    @Override
    public ContextView read(ContextAddress address) {
        ContextView view = storage.load(address);
        return view == null ? ContextView.empty(address) : view;
    }

    @Override
    public ApplyResult apply(ContextDelta delta) {
        if (delta == null) {
            throw new ContextContractException("delta.null", "增量为空");
        }
        ContextView cur = read(delta.address());

        // 5) 乐观锁
        if (delta.hasVersionExpectation() && delta.baseVersion() != cur.version()) {
            return ApplyResult.conflict(cur,
                    "version_mismatch expected=" + delta.baseVersion() + " actual=" + cur.version());
        }

        // 6) 合并（纯函数）
        ContextView next;
        try {
            next = MergeFunctions.apply(cur, delta);
        } catch (ContextContractException e) {
            return ApplyResult.rejected(cur, e.code() + ": " + e.getMessage());
        }

        // 3) 幂等（I4）：仅当本次写入的结果**已体现在当前状态**中时才算重放。
        //    deltaId 由「内容指纹」派生，故「同一内容 → 中间被别的写入改写 → 再次提交同一内容」
        //    会命中同一 deltaId；此时若直接跳过，就会丢掉一次真实的状态改写，使内核与 legacy
        //    分叉（B7 影子比对实测暴露：内核 21 键 vs 期望 25 键）。因此先合并、再判定重放。
        if (storage.seen(delta.deltaId())
                && next.fingerprint() != null
                && next.fingerprint().equals(cur.fingerprint())) {
            return ApplyResult.replayed(cur);
        }

        // 7) 不变式（fail-closed）
        try {
            ContextInvariants.check(delta, cur, next);
        } catch (ContextContractException e) {
            return ApplyResult.rejected(cur, e.code() + ": " + e.getMessage());
        }

        // 内容未变 → 免写（幂等登记仍要落，避免下次重复计算）
        if (cur.exists() && next.fingerprint() != null && next.fingerprint().equals(cur.fingerprint())) {
            storage.markSeen(delta.deltaId());
            return ApplyResult.applied(cur);
        }

        // 8) 持久化（按段级写语义）
        try {
            storage.save(delta.address(), next, delta.address().segment().writeSemantics());
        } catch (ContextContractException e) {
            return ApplyResult.rejected(cur, e.code() + ": " + e.getMessage());
        }

        // 9) 幂等登记 + 审计
        storage.markSeen(delta.deltaId());
        if (auditSink != null) {
            auditSink.onApplied(delta, next);
        }
        return ApplyResult.applied(next);
    }

    @Override
    public List<ApplyResult> applyAll(List<ContextDelta> deltas) {
        List<ApplyResult> results = new ArrayList<>();
        if (deltas == null || deltas.isEmpty()) {
            return results;
        }
        for (ContextDelta delta : deltas) {
            try {
                results.add(apply(delta));
            } catch (RuntimeException e) {
                ContextView cur = read(delta.address());
                results.add(ApplyResult.rejected(cur, "apply_failed: " + e.getMessage()));
            }
        }
        return results;
    }

    @Override
    public ApplyResult apply(ContextEnvelope envelope) {
        if (envelope == null) {
            throw new ContextContractException("envelope.null", "信封为空");
        }
        ApplyResult last = null;
        for (ContextDelta delta : envelope.deltas()) {
            last = apply(delta);
            if (!last.isOk()) {
                return last;
            }
        }
        return last;
    }

    @Override
    public boolean exists(ContextAddress address) {
        return storage.exists(address);
    }

    @Override
    public List<String> children(ContextAddress folder) {
        return storage.children(folder);
    }

    @Override
    public boolean seen(String deltaId) {
        return storage.seen(deltaId);
    }
}
